"""Load test for a running ORBIS stack: concurrent users doing a realistic mix of reads and writes.

Run it against an organization that already holds data, such as one made by scripts/realdata/validate.py:

    python -I scripts/load/load.py --domain realdata-xxxx.example --users 50 --seconds 90

Reports throughput, error rate and p50/p95/p99 latency per operation. Only the standard library is used.
"""
import argparse, json, random, statistics, threading, time, urllib.error, urllib.request
from collections import defaultdict

PASSWORD = 'Demo-Passw0rd-2026'


def call(base, method, path, token=None, body=None):
    req = urllib.request.Request(base + path, method=method, data=None if body is None else json.dumps(body).encode(),
                                 headers={'Content-Type': 'application/json', **({'Authorization': 'Bearer ' + token} if token else {})})
    with urllib.request.urlopen(req, timeout=30) as r:
        t = r.read()
        return json.loads(t) if t else None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--base', default='http://localhost:8081'); ap.add_argument('--domain', required=True)
    ap.add_argument('--users', type=int, default=50); ap.add_argument('--seconds', type=int, default=90)
    a = ap.parse_args()
    tok = {k: call(a.base, 'POST', '/api/v1/auth/login', body=dict(email=f'{k}@{a.domain}', password=PASSWORD))['accessToken'] for k in ('owner', 'pm', 'fm')}
    pos = call(a.base, 'GET', '/api/v1/purchase-orders?size=100', tok['pm'])
    po_ids = [p['id'] for p in pos.get('items', pos.get('content', []))]
    invs = call(a.base, 'GET', '/api/v1/invoices?size=100', tok['fm'])
    inv_ids = [i['id'] for i in invs.get('items', invs.get('content', []))]
    supplier = call(a.base, 'GET', '/api/v1/suppliers?size=1', tok['pm'])
    supplier_id = supplier.get('items', supplier.get('content'))[0]['id']

    # (name, weight, role, method, path or callable, body or callable)
    ops = [
        ('list orders', 20, 'pm', 'GET', lambda: f'/api/v1/purchase-orders?size=25&page={random.randint(0, 20)}', None),
        ('order detail', 20, 'pm', 'GET', lambda: f'/api/v1/purchase-orders/{random.choice(po_ids)}', None),
        ('list invoices', 15, 'fm', 'GET', lambda: f'/api/v1/invoices?size=25&page={random.randint(0, 20)}', None),
        ('invoice detail', 15, 'fm', 'GET', lambda: f'/api/v1/invoices/{random.choice(inv_ids)}', None),
        ('search suppliers', 10, 'pm', 'GET', lambda: '/api/v1/suppliers?size=25&q=' + random.choice(['inc', 'llc', 'co', 'chicago', 'service']), None),
        ('dashboard', 8, 'owner', 'GET', lambda: '/api/v1/analytics/overview', None),
        ('finance report', 3, 'owner', 'GET', lambda: '/api/v1/analytics/finance?from=2010-01-01&to=2011-12-31', None),
        ('budgets', 4, 'fm', 'GET', lambda: '/api/v1/budgets?year=2011', None),
        ('create order', 5, 'pm', 'POST', lambda: '/api/v1/purchase-orders',
         lambda: dict(supplierId=supplier_id, deliveryAddress='London', department='Trading',
                      lines=[dict(description='Load test item', quantity=str(random.randint(1, 20)), unitPrice='3.50', taxRate='20')])),
    ]
    weights = [o[1] for o in ops]
    lat = defaultdict(list); errors = defaultdict(int); stop = time.time() + a.seconds; lock = threading.Lock()

    def worker():
        while time.time() < stop:
            name, _, role, method, path, body = random.choices(ops, weights)[0]
            t0 = time.perf_counter()
            try:
                call(a.base, method, path(), tok[role], body() if body else None); ok = True
            except (urllib.error.URLError, TimeoutError, ConnectionError) as e:
                ok = False
            ms = (time.perf_counter() - t0) * 1000
            with lock:
                lat[name].append(ms)
                if not ok: errors[name] += 1

    threads = [threading.Thread(target=worker, daemon=True) for _ in range(a.users)]
    t_start = time.time()
    for t in threads: t.start()
    for t in threads: t.join()
    elapsed = time.time() - t_start

    def pct(xs, p): xs = sorted(xs); return xs[min(len(xs) - 1, int(len(xs) * p))]
    total = sum(len(v) for v in lat.values()); errs = sum(errors.values()); everything = [x for v in lat.values() for x in v]
    print(f'{a.users} concurrent users for {elapsed:.0f}s: {total} requests, {total / elapsed:.1f} req/s, {errs} errors ({100 * errs / max(total, 1):.2f}%)')
    print(f'{"operation":18s} {"count":>6s} {"p50 ms":>8s} {"p95 ms":>8s} {"p99 ms":>8s} {"errors":>6s}')
    for name, *_ in ops:
        v = lat[name]
        if v: print(f'{name:18s} {len(v):6d} {statistics.median(v):8.0f} {pct(v, .95):8.0f} {pct(v, .99):8.0f} {errors[name]:6d}')
    print(f'{"all":18s} {total:6d} {statistics.median(everything):8.0f} {pct(everything, .95):8.0f} {pct(everything, .99):8.0f} {errs:6d}')


if __name__ == '__main__': main()
