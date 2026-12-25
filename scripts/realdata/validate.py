#!/usr/bin/env python3
"""
Real-data validation harness for ORBIS (LOCAL DEVELOPMENT ONLY).

Loads *real* public data through the real HTTP API and checks ORBIS's answers against an independent oracle:
  * UCI "Online Retail II" (2010-2011 sheet): real products, quantities, unit prices of a UK wholesaler.
    Each real invoice becomes one purchase order per supplier, which is then received, invoiced and matched.
  * City of Chicago "Contracts" open data: real vendor names/addresses used as the supplier master data.

Faults (price drift, over-invoicing, missing receipt, tax and total mismatches) are injected into a seeded random
subset of invoices. The oracle below recomputes, from the raw numbers only, which exceptions ORBIS must raise and what
every total must be. ORBIS passes only if it agrees on every purchase order, every invoice, every stock level and the
analytics totals.

Getting the data (public, no account needed):
  * https://archive.ics.uci.edu/static/public/502/online+retail+ii.zip  (CC BY 4.0) -> unzip, then export the sheet
    "Year 2010-2011" of online_retail_II.xlsx to Year_2010-2011.csv (pandas: read_excel(..., sheet_name=None)).
  * https://data.cityofchicago.org/resource/rsxa-ify5.csv?$limit=50000&$where=award_amount>0  -> save as chi_po.csv
Put both files in one directory and point --data at it. Run against a local stack only: it registers a new
organization per run and creates hundreds of records.

Usage: python -I validate.py --data <dir with Year_2010-2011.csv and chi_po.csv> [--base http://localhost:8081] [--orders 300]
"""
import argparse, csv, json, random, sys, time, urllib.request, urllib.error, uuid
from collections import Counter, defaultdict
from decimal import Decimal, ROUND_HALF_UP
import re

PASSWORD = 'Demo-Passw0rd-2026'
TAX = Decimal('20')          # UK VAT, the retailer's jurisdiction
TOLERANCE = Decimal('2.00')  # org price tolerance, percent


def q2(x): return Decimal(x).quantize(Decimal('0.01'), rounding=ROUND_HALF_UP)


class Api:
    retried = 0   # transport errors retried
    replayed = 0  # answers served from an earlier attempt
    def __init__(self, base, name): self.base, self.name, self.token, self.creds = base, name, '', None

    def login(self):
        r = self.raw('POST', '/api/v1/auth/login', {'email': self.creds[0], 'password': self.creds[1]}, auth=False)
        self.token = r['accessToken']

    def raw(self, method, path, body=None, auth=True, allow=()):
        # One key per logical call: a retry after a dropped connection is answered from the first attempt, never run twice.
        key = None if method == 'GET' or path.startswith('/api/v1/auth/') else str(uuid.uuid4())
        for attempt in range(4):
            headers = {'Content-Type': 'application/json', **({'Authorization': 'Bearer ' + self.token} if auth and self.token else {})}
            if key: headers['Idempotency-Key'] = key
            req = urllib.request.Request(self.base + path, method=method, data=None if body is None else json.dumps(body).encode(), headers=headers)
            try:
                with urllib.request.urlopen(req, timeout=60) as r:
                    t = r.read().decode()
                    if r.headers.get('Idempotent-Replayed'): Api.replayed += 1
                    return json.loads(t) if t else None
            except urllib.error.HTTPError as e:
                t = e.read().decode()
                if e.code == 409 and key and 'IDEMPOTENCY_REQUEST_IN_PROGRESS' in t: time.sleep(2); continue
                if e.code == 401 and self.creds and auth and attempt == 0:
                    self.login(); continue
                if e.code == 429: time.sleep(3); continue
                if e.code in allow: return {'__status': e.code, '__body': t}
                raise RuntimeError(f'{self.name} {method} {path} -> {e.code} {t[:300]}')
            except (TimeoutError, urllib.error.URLError, ConnectionError) as e:
                Api.retried += 1
                print(f'  retrying {method} {path} after a transport error ({e})', flush=True)
                time.sleep(1 + attempt)
        raise RuntimeError('retries exhausted ' + path)

    get = lambda s, p: s.raw('GET', p)
    post = lambda s, p, b=None, **k: s.raw('POST', p, {} if b is None else b, **k)
    put = lambda s, p, b: s.raw('PUT', p, b)


def load_retail(path, n_orders, n_products, rng):
    rows = list(csv.DictReader(open(path, encoding='utf-8')))
    ok = [r for r in rows if r['Invoice'] and not r['Invoice'].startswith('C') and r['Country'] == 'United Kingdom'
          and re.fullmatch(r'\d{5}[A-Za-z]{0,2}', r['StockCode'] or '') and r['Description'] and float(r['Quantity']) > 0 and float(r['Price']) > 0]
    cnt = Counter(r['StockCode'] for r in ok)
    top = {sc for sc, _ in cnt.most_common(n_products)}
    desc = {}
    price_mode = defaultdict(Counter)
    for r in ok:
        if r['StockCode'] in top:
            desc.setdefault(r['StockCode'], Counter())[r['Description'].strip()] += 1
            price_mode[r['StockCode']][r['Price']] += 1
    products = {sc: dict(name=desc[sc].most_common(1)[0][0][:200], cost=price_mode[sc].most_common(1)[0][0]) for sc in top}
    by_inv = defaultdict(list)
    for r in ok:
        if r['StockCode'] in top: by_inv[r['Invoice']].append(r)
    invs = []
    for inv, lines in by_inv.items():
        merged = {}
        for l in lines:  # one PO line per product per invoice (the oracle must not rely on duplicates)
            k = (l['StockCode'], l['Price'])
            merged[k] = merged.get(k, 0) + int(float(l['Quantity']))
        ls = [(sc, pr, q) for (sc, pr), q in merged.items()]
        if len({sc for sc, _, _ in ls}) != len(ls) or not 1 <= len(ls) <= 10: continue
        gross = sum(q2(Decimal(pr) * q) * Decimal('1.2') for _, pr, q in ls)
        if 100 <= gross <= 950:   # stay inside the single-approver band (<= 1,000) so one approval chain is exercised cleanly
            invs.append((inv, ls, lines[0]['InvoiceDate']))
    invs.sort(key=lambda x: x[0])
    rng.shuffle(invs)
    return products, invs[:n_orders]


def load_vendors(path, n):
    seen, out = set(), []
    for r in csv.DictReader(open(path, encoding='utf-8')):
        name = (r['vendor_name'] or '').strip()
        if not name or name.upper() in seen: continue
        seen.add(name.upper())
        out.append(dict(name=name, addr=' '.join(filter(None, [r['address_1'], r['city'], r['state'], r['zip']])).strip(), vid=r['vendor_id']))
        if len(out) >= n: break
    return out


def expected_findings(po_lines, inv_lines, received, declared, grand):
    """Independent oracle. po_lines: {lineNo: (price, taxRate)}; inv_lines: {lineNo: (qty, price, tax)}; received: {lineNo: qty}."""
    f = set()
    for ln, (qty, price, tax) in inv_lines.items():
        pprice, ptax = po_lines[ln]
        rec = received.get(ln, 0)
        if rec <= 0: f.add(('NO_RECEIPT', ln))
        elif qty > rec: f.add(('QUANTITY_EXCEEDS_RECEIVED', ln))
        var = (price - pprice) / pprice * 100
        if abs(var) > TOLERANCE: f.add(('PRICE_VARIANCE', ln))
        if tax != ptax: f.add(('TAX_RATE_MISMATCH', ln))
    if declared is not None and declared != grand: f.add(('TOTAL_MISMATCH', None))
    return f


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--data', required=True); ap.add_argument('--base', default='http://localhost:8081')
    ap.add_argument('--orders', type=int, default=300); ap.add_argument('--products', type=int, default=120)
    ap.add_argument('--vendors', type=int, default=400); ap.add_argument('--out', default='report.json')
    a = ap.parse_args()
    rng = random.Random(20261225)
    products, invs = load_retail(f'{a.data}/Year_2010-2011.csv', a.orders, a.products, rng)
    vendors = load_vendors(f'{a.data}/chi_po.csv', a.vendors)
    print(f'real data: {len(products)} products, {len(invs)} invoices, {len(vendors)} distinct Chicago vendors')

    suffix = format(int(time.time()) % 10**6, 'x'); domain = f'realdata-{suffix}.example'
    findings = []   # discrepancies between ORBIS and the oracle
    def bad(kind, detail): findings.append(dict(kind=kind, detail=detail)); print('  MISMATCH', kind, detail)

    owner = Api(a.base, 'owner')
    reg = owner.post('/api/v1/auth/register', dict(organizationName='Real Data Wholesale Ltd', country='GB', email=f'owner@{domain}', fullName='Olivia Owner', password=PASSWORD))
    owner.token = reg['accessToken']; owner.creds = (f'owner@{domain}', PASSWORD)
    owner.put('/api/v1/organization', dict(legalName='Real Data Wholesale Ltd', country='GB', currency='GBP', timeZone='Europe/London', segregationOfDuties=True, allowNegativeStock=False, priceTolerancePercent=str(TOLERANCE)))
    users = {}
    for key, role in dict(pm='PROCUREMENT_MANAGER', dm='DEPARTMENT_MANAGER', fm='FINANCE_MANAGER', wm='WAREHOUSE_MANAGER').items():
        inv = owner.post('/api/v1/organization/invitations', dict(email=f'{key}@{domain}', role=role))
        u = Api(a.base, key); t = u.post('/api/v1/auth/accept-invitation', dict(token=inv['token'], fullName=key.upper(), password=PASSWORD))
        u.token = t['accessToken']; u.creds = (f'{key}@{domain}', PASSWORD); users[key] = u
    pm, dm, fm, wm = users['pm'], users['dm'], users['fm'], users['wm']

    # ---- suppliers: real Chicago vendors (first 8 trade, the rest exercise master-data volume, search and paging) ----
    t0 = time.time(); sup, errs = [], 0
    for i, v in enumerate(vendors):
        try:
            sup.append(pm.post('/api/v1/suppliers', dict(code=f'CHI-{i:04d}', legalName=v['name'][:200], country='US', category='Trade', paymentTerms='Net 30', email=f'ap{i}@vendor.example', contactPerson='Accounts', address=v['addr'][:300])))
        except Exception as e:
            errs += 1; bad('supplier-create', f'{v["name"]!r}: {e}')
    print(f'suppliers created: {len(sup)}/{len(vendors)} in {time.time()-t0:.1f}s')
    lst = pm.get('/api/v1/suppliers?size=1')
    total_sup = lst.get('totalElements', lst.get('total'))
    if total_sup != len(sup): bad('supplier-count', f'api says {total_sup}, created {len(sup)}')
    probe = vendors[7]['name'].split()[0]
    hits = pm.get('/api/v1/suppliers?size=200&q=' + urllib.request.quote(probe))
    items = hits.get('content', hits.get('items', []))
    if not any(vendors[7]['name'][:20].lower() in (s.get('legalName') or '').lower() for s in items): bad('supplier-search', f'search for {probe!r} did not find {vendors[7]["name"]!r}')
    trade = sup[:8]

    # ---- products and warehouse ----
    wh = owner.post('/api/v1/warehouses', dict(code='MAIN', name='Main warehouse', address='London'))
    prod = {}
    for sc, p in products.items():
        try: prod[sc] = pm.post('/api/v1/products', dict(sku=sc, name=p['name'], category='Giftware', unit='pcs', reorderThreshold='10', unitCost=p['cost']))
        except Exception as e: bad('product-create', f'{sc} {p["name"]!r}: {e}')
    print(f'products created: {len(prod)}/{len(products)}')
    sup_of = lambda sc: trade[int(sc[:5]) % len(trade)]

    # ---- purchase-to-pay for every real invoice ----
    plan = ['clean'] * 56 + ['price_up'] * 10 + ['price_small'] * 5 + ['over_qty'] * 9 + ['no_receipt'] * 5 + ['tax'] * 5 + ['total'] * 5 + ['price_down'] * 5
    expected_stock = Counter(); spend_by_supplier = Counter(); stats = Counter(); confusion = Counter()
    total_po_value = Decimal(0); n_done = 0; oracle_codes = Counter(); oracle_paid = Decimal(0)
    for n, (inv_no, lines, date) in enumerate(invs):
        scenario = rng.choice(plan)
        groups = defaultdict(list)
        for sc, pr, qty in lines: groups[sup_of(sc)['id']].append((sc, Decimal(pr), qty))
        for sid, ls in groups.items():
            try:
                po = pm.post('/api/v1/purchase-orders', dict(supplierId=sid, orderDate=date[:10], expectedDeliveryDate=date[:10], deliveryAddress='London', paymentTerms='Net 30',
                             lines=[dict(description=products[sc]['name'], sku=sc, quantity=str(q), unitPrice=str(p), taxRate=str(TAX)) for sc, p, q in ls]))
                # oracle: totals are sums of half-up rounded lines (ADR 0004)
                net = sum(q2(p * q) for _, p, q in ls); tax = sum(q2(q2(p * q) * TAX / 100) for _, p, q in ls); gross = net + tax
                got = Decimal(str(po.get('grandTotal', po.get('total'))))
                if got != gross: bad('po-total', f'{inv_no}: ORBIS {got} vs oracle {gross}')
                total_po_value += gross; spend_by_supplier[sid] += gross
                pm.post(f'/api/v1/purchase-orders/{po["id"]}/submit')
                for who in (dm, owner):                   # band <= 1,000: department manager approves
                    cur = pm.get(f'/api/v1/purchase-orders/{po["id"]}')
                    if cur['status'] == 'APPROVED': break
                    who.post(f'/api/v1/purchase-orders/{po["id"]}/approve', dict(comment='ok'))
                cur = pm.post(f'/api/v1/purchase-orders/{po["id"]}/send')
                po_full = pm.get(f'/api/v1/purchase-orders/{po["id"]}')
                lineno = {l['sku']: l for l in po_full['lines']}
                # receipt
                received = {}
                if scenario != 'no_receipt':
                    rl = []
                    for sc, p, qty in ls:
                        got_q = qty if scenario != 'over_qty' else max(0, qty // 2)
                        if got_q > 0: rl.append(dict(poLineId=lineno[sc]['id'], receivedQuantity=str(got_q), damagedQuantity='0', rejectedQuantity='0'))
                        received[lineno[sc]['lineNo']] = got_q; expected_stock[sc] += got_q
                    if rl: wm.post('/api/v1/goods-receipts', dict(purchaseOrderId=po['id'], warehouseId=wh['id'], deliveryNote=f'DN-{inv_no}-{sid[:4]}', receiptDate=date[:10], lines=rl))
                # invoice
                inv_lines, body_lines = {}, []
                for sc, p, qty in ls:
                    pl = lineno[sc]; price = p; tax_rate = TAX
                    if scenario == 'price_up': price = q2(p * Decimal('1.05'))
                    elif scenario == 'price_down': price = q2(p * Decimal('0.95'))
                    elif scenario == 'price_small': price = q2(p * Decimal('1.01'))
                    elif scenario == 'tax': tax_rate = Decimal('5')
                    inv_lines[pl['lineNo']] = (Decimal(qty), price, tax_rate)
                    body_lines.append(dict(poLineId=pl['id'], description=products[sc]['name'], quantity=str(qty), unitPrice=str(price), taxRate=str(tax_rate)))
                inv_net = sum(q2(pr * qty) for qty, pr, _ in inv_lines.values()); inv_gross = sum(q2(pr * qty) + q2(q2(pr * qty) * t / 100) for qty, pr, t in inv_lines.values())
                declared = inv_gross + (Decimal('1.00') if scenario == 'total' else 0)
                i = pm.post('/api/v1/invoices', dict(purchaseOrderId=po['id'], supplierInvoiceNumber=f'SI-{inv_no}-{sid[:4]}', invoiceDate=date[:10], dueDate=date[:10], declaredTotal=str(declared), lines=body_lines))
                i = pm.post(f'/api/v1/invoices/{i["id"]}/submit')
                full = fm.get(f'/api/v1/invoices/{i["id"]}')
                actual = {(e['code'] if 'code' in e else e['type'], next((l['lineNo'] for l in po_full['lines'] if l['id'] == e.get('poLineId')), None)) for e in full.get('exceptions', [])}
                want = expected_findings({pl['lineNo']: (Decimal(str(pl['unitPrice'])), Decimal(str(pl['taxRate']))) for pl in po_full['lines']},
                                         {k: (v[0], v[1], v[2]) for k, v in inv_lines.items()}, received, declared, inv_gross)
                want_status = 'MATCH_EXCEPTION' if want else 'PENDING_APPROVAL'
                if actual != want: bad('match-exceptions', f'{inv_no} [{scenario}] expected {sorted(want, key=str)} got {sorted(actual, key=str)}')
                if full['status'] != want_status: bad('invoice-status', f'{inv_no} [{scenario}] expected {want_status} got {full["status"]}')
                if Decimal(str(full.get('grandTotal'))) != inv_gross: bad('invoice-total', f'{inv_no}: ORBIS {full.get("grandTotal")} vs oracle {inv_gross}')
                oracle_codes.update(c for c, _ in want)
                confusion[(scenario, 'flagged' if actual else 'clean')] += 1
                # clean invoices continue to approval and payment (finance, not the creator)
                if want_status == 'PENDING_APPROVAL' and actual == want:
                    fm.post(f'/api/v1/invoices/{i["id"]}/approve', dict(comment='matched'))
                    fm.post(f'/api/v1/invoices/{i["id"]}/pay', dict(paymentReference=f'PAY-{inv_no}', paidAt=date[:10]))
                    stats['paid'] += 1; oracle_paid += inv_gross
                stats['pos'] += 1; n_done += 1
            except Exception as e:
                stats['errors'] += 1; bad('flow-error', f'{inv_no} [{scenario}]: {e}')
        if (n + 1) % 25 == 0: print(f'  {n+1}/{len(invs)} real invoices processed, {len(findings)} mismatches so far')

    # ---- stock oracle ----
    by_sku = defaultdict(Decimal); page = 0
    while True:
        st = pm.get(f'/api/v1/inventory/stock?size=100&page={page}')
        for r in st['items']: by_sku[r.get('sku') or r.get('productSku')] += Decimal(str(r.get('onHand', r.get('quantity', 0))))
        page += 1
        if page >= st.get('totalPages', 1): break
    for sc, q in expected_stock.items():
        if by_sku.get(sc, Decimal(0)) != Decimal(q): bad('stock', f'{sc}: ORBIS {by_sku.get(sc)} vs oracle {q}')

    # ---- analytics oracle ----
    an = {}
    rng_q = '?from=2009-01-01&to=2012-12-31'
    for k in ('overview', 'procurement', 'finance', 'inventory'):
        try: an[k] = owner.get(f'/api/v1/analytics/{k}{rng_q}')
        except Exception as e: bad('analytics', f'{k}: {e}')
    if 'overview' in an and Decimal(str(an['overview']['spendInPeriod'])) != total_po_value: bad('analytics-spend', f"ORBIS {an['overview']['spendInPeriod']} vs oracle {total_po_value}")
    if 'finance' in an:
        got_codes = {e['code']: e['count'] for e in an['finance']['exceptionsByCode']}
        if got_codes != dict(oracle_codes): bad('analytics-exception-codes', f'ORBIS {got_codes} vs oracle {dict(oracle_codes)}')
        if Decimal(str(an['finance']['paidInPeriod'])) != oracle_paid: bad('analytics-paid', f"ORBIS {an['finance']['paidInPeriod']} vs oracle {oracle_paid}")
    if 'procurement' in an:
        got_sup = {s['supplierId']: Decimal(str(s['spend'])) for s in an['procurement']['spendBySupplier']}
        if got_sup != dict(spend_by_supplier): bad('analytics-spend-by-supplier', 'per-supplier spend differs from oracle')
    report = dict(orders=stats['pos'], paid=stats['paid'], errors=stats['errors'], oracle_po_value=str(total_po_value), oracle_spend_by_supplier={k: str(v) for k, v in spend_by_supplier.items()},
                  confusion={f'{k[0]}->{k[1]}': v for k, v in confusion.items()}, mismatches=findings, analytics=an)
    json.dump(report, open(a.out, 'w'), indent=1, default=str)
    print(f'\n== {stats["pos"]} purchase orders, {stats["paid"]} invoices paid, {stats["errors"]} flow errors, {len(findings)} mismatches')
    print(f'   transport retries {Api.retried}, answers replayed via Idempotency-Key {Api.replayed}')
    for k, v in sorted(confusion.items()): print(f'   {k[0]:12s} -> {k[1]:8s} {v}')
    print(f'oracle total PO value: {total_po_value}')
    sys.exit(1 if findings else 0)


if __name__ == '__main__': main()
