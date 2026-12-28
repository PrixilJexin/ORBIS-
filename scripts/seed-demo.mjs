#!/usr/bin/env node
// Demo data for LOCAL DEVELOPMENT ONLY.
//
// Drives the real HTTP API as six different users (one per role), so every record is created through the same
// validation, permission checks, approval chains and audit trail as in normal use. Nothing here is shipped in the
// backend, and the demo password below must never be used anywhere real.
//
//   docker compose up -d --build
//   node scripts/seed-demo.mjs [base-url]        (default http://localhost:8081)
//
// Needs Node 18+. Safe to run again: each run creates a new organization with a unique suffix.

const BASE = (process.argv[2] ?? process.env.ORBIS_URL ?? 'http://localhost:8081').replace(/\/$/, '')
const PASSWORD = 'Demo-Passw0rd-2026'
const suffix = Date.now().toString(36).slice(-4)
const domain = `nordlicht-${suffix}.example`

class Api {
  constructor(name) { this.name = name; this.token = '' }
  async call(method, path, body, { allow = [] } = {}) {
    const res = await fetch(BASE + path, {
      method,
      headers: { 'Content-Type': 'application/json', ...(this.token ? { Authorization: `Bearer ${this.token}` } : {}) },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
    const text = await res.text()
    const json = text ? JSON.parse(text) : null
    if (!res.ok && !allow.includes(res.status)) {
      throw new Error(`${this.name}: ${method} ${path} -> ${res.status} ${text.slice(0, 400)}`)
    }
    return json
  }
  get = (p) => this.call('GET', p)
  post = (p, b) => this.call('POST', p, b ?? {})
  put = (p, b) => this.call('PUT', p, b)
}

const log = (m) => console.log(m)
const day = (offset = 0) => new Date(Date.now() + offset * 86_400_000).toISOString().slice(0, 10)
const money = (n) => n.toFixed(2)

async function main() {
  // ---------- organization and people ----------
  const owner = new Api('owner')
  const reg = await owner.post('/api/v1/auth/register', { organizationName: 'Nordlicht Maschinenbau GmbH', country: 'DE', email: `owner@${domain}`, fullName: 'Olivia Hartmann', password: PASSWORD })
  owner.token = reg.accessToken
  await owner.put('/api/v1/organization', { legalName: 'Nordlicht Maschinenbau GmbH', country: 'DE', currency: 'EUR', timeZone: 'Europe/Berlin', taxId: 'DE811234567', address: 'Hafenstraße 12, 20457 Hamburg', contactEmail: `office@${domain}`, contactPhone: '+49 40 123456', segregationOfDuties: true, allowNegativeStock: false, priceTolerancePercent: '2.00' })

  const people = {
    pm: ['PROCUREMENT_MANAGER', 'Paul Brandt'],
    dm: ['DEPARTMENT_MANAGER', 'Dana Keller'],
    fm: ['FINANCE_MANAGER', 'Felix Vogel'],
    wm: ['WAREHOUSE_MANAGER', 'Wiebke Lang'],
    emp: ['EMPLOYEE', 'Emil Schneider'],
  }
  const u = { owner }
  for (const [key, [role, fullName]] of Object.entries(people)) {
    const email = `${key}@${domain}`
    const inv = await owner.post('/api/v1/organization/invitations', { email, role })
    const api = new Api(key)
    const t = await api.post('/api/v1/auth/accept-invitation', { token: inv.token, fullName, password: PASSWORD })
    api.token = t.accessToken
    u[key] = api
  }
  log(`Organization created with 6 users (password for all: ${PASSWORD})`)

  // ---------- master data ----------
  const supplierDefs = [
    ['STAHL-01', 'Stahlwerk Rhein-Ruhr AG', 'DE', 'Raw materials', 'Net 30'],
    ['HYD-02', 'Hydraulik Nord GmbH', 'DE', 'Components', 'Net 30'],
    ['ELEK-03', 'Elektro Bauteile Müller KG', 'DE', 'Electronics', 'Net 14'],
    ['PACK-04', 'EuroPack Verpackungen BV', 'NL', 'Packaging', 'Net 45'],
    ['WERK-05', 'Werkzeug-Zentrale Süd GmbH', 'DE', 'Tools', 'Net 30'],
    ['LOG-06', 'Baltic Logistics Sp. z o.o.', 'PL', 'Services', 'Net 14'],
  ]
  const suppliers = {}
  for (const [code, legalName, country, category, paymentTerms] of supplierDefs) {
    suppliers[code] = await u.pm.post('/api/v1/suppliers', { code, legalName, country, category, paymentTerms, email: `sales@${code.toLowerCase()}.example`, contactPerson: 'Sales desk', address: `${country} – head office` })
  }

  const hamburg = await owner.post('/api/v1/warehouses', { code: 'HAM', name: 'Hamburg main warehouse', address: 'Hafenstraße 12, Hamburg' })
  const leipzig = await owner.post('/api/v1/warehouses', { code: 'LEJ', name: 'Leipzig spare parts', address: 'Industrieweg 4, Leipzig' })

  const productDefs = [
    ['STL-S235-10', 'Steel plate S235 10 mm', 'Raw materials', 'kg', '60', '1.85'],
    ['STL-TUBE-40', 'Steel tube 40×40', 'Raw materials', 'm', '40', '6.20'],
    ['HYD-CYL-80', 'Hydraulic cylinder 80 mm', 'Components', 'pcs', '8', '214.00'],
    ['HYD-HOSE-12', 'Hydraulic hose 12 mm', 'Components', 'm', '50', '8.90'],
    ['ELE-PLC-24', 'PLC controller 24 V', 'Electronics', 'pcs', '5', '389.00'],
    ['ELE-SENS-IND', 'Inductive sensor M12', 'Electronics', 'pcs', '25', '14.50'],
    ['ELE-CAB-5X', 'Control cable 5×1.5', 'Electronics', 'm', '100', '2.35'],
    ['PAK-BOX-L', 'Shipping carton L', 'Packaging', 'pcs', '200', '1.10'],
    ['PAK-PAL-EUR', 'Euro pallet EPAL', 'Packaging', 'pcs', '30', '11.90'],
    ['TLS-DRILL-HSS', 'HSS drill set', 'Tools', 'set', '6', '48.00'],
    ['TLS-GRIND-125', 'Grinding disc 125 mm', 'Tools', 'pcs', '100', '2.80'],
    ['TLS-GLOVE-L', 'Safety gloves L', 'Tools', 'pair', '40', '3.40'],
  ]
  const products = {}
  for (const [sku, name, category, unit, reorderThreshold, unitCost] of productDefs) {
    products[sku] = await u.pm.post('/api/v1/products', { sku, name, category, unit, reorderThreshold, unitCost })
  }

  // opening stock (adjustments are audited and recorded as movements)
  const opening = {
    'STL-S235-10': [900, 300], 'STL-TUBE-40': [420, 0], 'HYD-CYL-80': [14, 6], 'HYD-HOSE-12': [220, 60],
    'ELE-PLC-24': [9, 3], 'ELE-SENS-IND': [60, 40], 'ELE-CAB-5X': [900, 150], 'PAK-BOX-L': [1200, 0],
    'PAK-PAL-EUR': [140, 0], 'TLS-DRILL-HSS': [11, 4], 'TLS-GRIND-125': [380, 120], 'TLS-GLOVE-L': [160, 60],
  }
  for (const [sku, [ham, lej]] of Object.entries(opening)) {
    if (ham) await owner.post('/api/v1/inventory/adjust', { warehouseId: hamburg.id, productId: products[sku].id, quantityDelta: String(ham), reason: 'Opening balance' })
    if (lej) await owner.post('/api/v1/inventory/adjust', { warehouseId: leipzig.id, productId: products[sku].id, quantityDelta: String(lej), reason: 'Opening balance' })
  }
  log('Suppliers, warehouses, products and opening stock created')

  // ---------- helpers for the procure-to-pay flows ----------
  const orderLines = (items) => items.map(([sku, quantity, unitPrice, taxRate = '19']) => ({ description: products[sku].name, sku, quantity: String(quantity), unitPrice: String(unitPrice), taxRate }))

  async function purchaseOrder(supplierCode, items, { send = true, orderDate = day(-20) } = {}) {
    // Segregation of duties: the submitter cannot approve. Orders above 1,000 need the procurement manager's
    // approval too, so the owner raises those and the procurement manager raises the small ones.
    const approx = items.reduce((t, [, q, p, tax = 19]) => t + Number(q) * Number(p) * (1 + Number(tax) / 100), 0)
    const creator = approx > 1000 ? owner : u.pm
    const po = await creator.post('/api/v1/purchase-orders', {
      supplierId: suppliers[supplierCode].id, orderDate, expectedDeliveryDate: day(-6), deliveryAddress: 'Hafenstraße 12, 20457 Hamburg',
      paymentTerms: suppliers[supplierCode].paymentTerms, lines: orderLines(items),
    })
    await creator.post(`/api/v1/purchase-orders/${po.id}/submit`)
    // amount band: up to 1,000 -> department manager; above -> + procurement manager, then finance and owner
    for (const who of [u.dm, u.pm, u.fm]) {
      const cur = await creator.get(`/api/v1/purchase-orders/${po.id}`)
      if (cur.status === 'APPROVED') break
      await who.post(`/api/v1/purchase-orders/${po.id}/approve`, { comment: 'Approved' })
    }
    let cur = await creator.get(`/api/v1/purchase-orders/${po.id}`)
    if (send && cur.status === 'APPROVED') cur = await creator.post(`/api/v1/purchase-orders/${po.id}/send`)
    return cur
  }

  async function receive(po, warehouse, note, fraction = 1, { damaged = {} } = {}) {
    const exp = await u.wm.get(`/api/v1/goods-receipts/expected/${po.id}`)
    const lines = exp.lines.map((l) => {
      const got = Math.max(1, Math.floor(Number(l.remaining) * fraction))
      return { poLineId: l.poLineId, receivedQuantity: String(got), damagedQuantity: String(damaged[l.lineNo] ?? 0), rejectedQuantity: '0' }
    })
    return u.wm.post('/api/v1/goods-receipts', { purchaseOrderId: po.id, warehouseId: warehouse.id, deliveryNote: note, receiptDate: day(-3), lines })
  }

  async function invoice(po, number, { creator = u.pm, qtyFactor = 1, priceFactor = 1, due = 14 } = {}) {
    const lines = po.lines.map((l) => ({ poLineId: l.id, description: l.description, quantity: String(Math.max(1, Math.round(Number(l.quantity) * qtyFactor))), unitPrice: money(Number(l.unitPrice) * priceFactor), taxRate: String(Number(l.taxRate)) }))
    const net = lines.reduce((s, l) => s + Math.round(Number(l.quantity) * Number(l.unitPrice) * 100) / 100, 0)
    const gross = lines.reduce((s, l) => { const n = Math.round(Number(l.quantity) * Number(l.unitPrice) * 100) / 100; return s + n + Math.round(n * Number(l.taxRate)) / 100 }, 0)
    void net
    const inv = await creator.post('/api/v1/invoices', { purchaseOrderId: po.id, supplierInvoiceNumber: number, invoiceDate: day(-2), dueDate: day(due), declaredTotal: money(gross), lines })
    return creator.post(`/api/v1/invoices/${inv.id}/submit`)
  }

  // ---------- flow 1: requisition -> PO -> full receipt -> matched invoice -> paid ----------
  const req1 = await u.emp.post('/api/v1/requisitions', { department: 'Production', priority: 'HIGH', requiredDate: day(10), justification: 'Hydraulic presses 3 and 4 need new cylinders after the March inspection', lines: [{ description: 'Hydraulic cylinder 80 mm', sku: 'HYD-CYL-80', quantity: '4', unit: 'pcs', estimatedUnitCost: '214.00' }] })
  await u.emp.post(`/api/v1/requisitions/${req1.id}/submit`)
  await u.dm.post(`/api/v1/requisitions/${req1.id}/approve`, { comment: 'Needed for the inspection findings' })
  const po1 = await owner.post(`/api/v1/requisitions/${req1.id}/convert`, { supplierId: suppliers['HYD-02'].id, expectedDeliveryDate: day(-6), deliveryAddress: 'Hafenstraße 12, 20457 Hamburg', paymentTerms: 'Net 30', taxRate: '19' })
  await owner.post(`/api/v1/purchase-orders/${po1.id}/submit`)
  await u.dm.post(`/api/v1/purchase-orders/${po1.id}/approve`, { comment: 'OK' })
  await u.pm.post(`/api/v1/purchase-orders/${po1.id}/approve`, { comment: 'Within budget' })
  await owner.post(`/api/v1/purchase-orders/${po1.id}/send`)
  const po1Full = await owner.get(`/api/v1/purchase-orders/${po1.id}`)
  await receive(po1Full, hamburg, 'LS-4411')
  const inv1 = await invoice(po1Full, 'HN-2026-0412')
  await u.fm.post(`/api/v1/invoices/${inv1.id}/approve`, { comment: 'Matches PO and goods receipt' })
  await u.fm.post(`/api/v1/invoices/${inv1.id}/pay`, { paymentReference: 'SEPA-2026-0099', paidAt: day(-1) })

  // ---------- flow 2: partial delivery, then an invoice for more than was received (match exception) ----------
  const po2 = await purchaseOrder('STAHL-01', [['STL-S235-10', 400, '1.85'], ['STL-TUBE-40', 150, '6.20']])
  await receive(po2, hamburg, 'LS-88213', 0.5)
  await invoice(po2, 'SRR-77120', { qtyFactor: 1 }) // bills everything although only half arrived

  // ---------- flow 3: price 9 % above the order, finance overrides with a reason ----------
  const po3 = await purchaseOrder('ELEK-03', [['ELE-SENS-IND', 40, '14.50'], ['ELE-CAB-5X', 200, '2.35']])
  await receive(po3, hamburg, 'LS-5532')
  const inv3 = await invoice(po3, 'EBM-30211', { priceFactor: 1.09 })
  const inv3Full = await u.fm.get(`/api/v1/invoices/${inv3.id}`)
  for (const ex of inv3Full.exceptions.filter((e) => e.status === 'OPEN')) {
    await u.fm.post(`/api/v1/invoices/${inv3.id}/exceptions/${ex.id}/override`, { note: 'Steel surcharge agreed by phone on 12 March; supplier will credit next order' })
  }
  // the creator re-runs the match (overrides survive it); finance then approves – it must not be the same person
  const inv3Now = await u.pm.post(`/api/v1/invoices/${inv3.id}/submit`)
  if (inv3Now.status === 'PENDING_APPROVAL') await u.fm.post(`/api/v1/invoices/${inv3.id}/approve`, { comment: 'Approved after override' })

  // ---------- flow 4: fully received and matched, awaiting finance approval ----------
  const po4 = await purchaseOrder('PACK-04', [['PAK-BOX-L', 800, '1.10'], ['PAK-PAL-EUR', 60, '11.90']])
  await receive(po4, hamburg, 'LS-EP-3390')
  await invoice(po4, 'EP-2026-1180')

  // ---------- flow 5: a big order moving through the approval chain (still waiting) ----------
  const big = await owner.post('/api/v1/purchase-orders', { supplierId: suppliers['HYD-02'].id, orderDate: day(-1), expectedDeliveryDate: day(21), deliveryAddress: 'Hafenstraße 12, 20457 Hamburg', paymentTerms: 'Net 30', lines: orderLines([['HYD-CYL-80', 60, '214.00'], ['HYD-HOSE-12', 500, '8.90']]) })
  await owner.post(`/api/v1/purchase-orders/${big.id}/submit`)
  await u.dm.post(`/api/v1/purchase-orders/${big.id}/approve`, { comment: 'Budget confirmed for Q2' })

  // ---------- flow 6: requisitions in other states ----------
  const wait = await u.emp.post('/api/v1/requisitions', { department: 'Maintenance', priority: 'MEDIUM', requiredDate: day(14), justification: 'Replacement PLC for the paint line spare cabinet', lines: [{ description: 'PLC controller 24 V', sku: 'ELE-PLC-24', quantity: '2', unit: 'pcs', estimatedUnitCost: '389.00' }] })
  await u.emp.post(`/api/v1/requisitions/${wait.id}/submit`)
  const rej = await u.emp.post('/api/v1/requisitions', { department: 'Office', priority: 'LOW', requiredDate: day(30), justification: 'Premium gloves for the showroom', lines: [{ description: 'Safety gloves L', sku: 'TLS-GLOVE-L', quantity: '300', unit: 'pair', estimatedUnitCost: '3.40' }] })
  await u.emp.post(`/api/v1/requisitions/${rej.id}/submit`)
  await u.dm.post(`/api/v1/requisitions/${rej.id}/reject`, { comment: 'Stock is sufficient for the year – please reuse the existing supply' })
  await u.emp.post('/api/v1/requisitions', { department: 'Production', priority: 'URGENT', requiredDate: day(5), justification: 'Drill bits worn out on line 2', lines: [{ description: 'HSS drill set', sku: 'TLS-DRILL-HSS', quantity: '6', unit: 'set', estimatedUnitCost: '48.00' }] })

  // ---------- stock movements that raise low-stock and out-of-stock alerts ----------
  await u.wm.post('/api/v1/inventory/consume', { warehouseId: hamburg.id, productId: products['TLS-DRILL-HSS'].id, quantity: '9', reason: 'Line 2 tooling change' })
  await u.wm.post('/api/v1/inventory/consume', { warehouseId: hamburg.id, productId: products['ELE-PLC-24'].id, quantity: '9', reason: 'Paint line retrofit' })
  await u.wm.post('/api/v1/inventory/consume', { warehouseId: leipzig.id, productId: products['ELE-PLC-24'].id, quantity: '3', reason: 'Spare cabinet built' })
  await u.wm.post('/api/v1/inventory/transfer', { fromWarehouseId: hamburg.id, toWarehouseId: leipzig.id, productId: products['TLS-GRIND-125'].id, quantity: '80', reason: 'Rebalance spare parts' })
  await u.wm.post('/api/v1/inventory/reserve', { warehouseId: hamburg.id, productId: products['HYD-CYL-80'].id, quantity: '6', reason: 'Reserved for press 3 service' })

  // ---------- budgets, bills without an order and a payment run ----------
  const year = new Date().getFullYear()
  for (const [department, amount] of [['Maintenance', '40000'], ['Production', '250000'], ['Facilities', '18000'], ['Office', '6000']]) {
    await u.fm.put('/api/v1/budgets', { department, year, amount })
  }
  // bank details: the ISO 13616 / German Bundesbank example accounts (valid check digits, not real customers)
  await owner.put('/api/v1/organization/bank-account', { iban: 'DE89370400440532013000', bic: 'COBADEFFXXX' })
  const energy = await u.pm.post('/api/v1/suppliers', { code: 'UTIL-07', legalName: 'Elbstrom Versorgung GmbH', country: 'DE', category: 'Utilities', paymentTerms: 'Net 14', iban: 'DE02120300000000202051', bic: 'BYLADEM1001' })
  const saas = await u.pm.post('/api/v1/suppliers', { code: 'SOFT-08', legalName: 'Kontor Cloud Software GmbH', country: 'DE', category: 'Software', paymentTerms: 'Net 30', iban: 'DE02500105170137075030', bic: 'INGDDEFFXXX' })
  const bills = []
  for (const [supplier, department, category, description, net, no] of [
    [energy, 'Facilities', 'Utilities', 'Electricity, hall 1 and 2', '2140.00', 'EL-2412'],
    [energy, 'Facilities', 'Utilities', 'Water and waste water', '386.50', 'WA-2412'],
    [saas, 'Office', 'Software subscriptions', 'ERP add-on licences, 25 users', '1250.00', 'KC-88213'],
  ]) {
    const gross = money(Number(net) * 1.19)
    const inv = await u.pm.post('/api/v1/invoices', { supplierId: supplier.id, department, supplierInvoiceNumber: no, invoiceDate: day(-6), dueDate: day(8), declaredTotal: gross,
      lines: [{ category, description, quantity: '1', unitPrice: net, taxRate: '19' }] })
    await u.pm.post(`/api/v1/invoices/${inv.id}/submit`)
    await u.fm.post(`/api/v1/invoices/${inv.id}/approve`, { comment: 'Checked against the contract' })
    bills.push(inv)
  }
  const run = await u.fm.post('/api/v1/payment-runs', { executionDate: day(1), invoiceIds: bills.slice(0, 2).map((b) => b.id) })
  await owner.post(`/api/v1/payment-runs/${run.id}/confirm`)
  log('Budgets, three bills without an order and a confirmed payment run created')

  // ---------- integrations ----------
  await owner.post('/api/v1/integrations/api-keys', { name: 'BI dashboard (read-only)', scopes: ['PURCHASE_ORDERS_READ', 'INVENTORY_READ'], expiresInDays: 180 })
  await owner.post('/api/v1/integrations/sap/preview/purchase-orders')

  log('\nDemo data ready. Sign in at ' + BASE + ' with any of these (password for all: ' + PASSWORD + '):')
  for (const [key, [role]] of [['owner', ['Organization owner']], ...Object.entries(people)]) log(`  ${`${key}@${domain}`.padEnd(42)} ${role.toLowerCase().replace(/_/g, ' ')}`)
  console.log(JSON.stringify({ domain, password: PASSWORD }))
}

main().catch((e) => { console.error(e.message ?? e); process.exit(1) })
