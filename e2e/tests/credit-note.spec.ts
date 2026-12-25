import { expect, test, type APIRequestContext } from '@playwright/test'
import { PASSWORD, signIn, uniq } from './helpers'

type Session = { token: string; email: string }

async function call<T = Record<string, unknown>>(api: APIRequestContext, s: Session | null, method: 'GET' | 'POST', path: string, data?: unknown): Promise<T> {
  const res = await api.fetch(path, { method, data, headers: s ? { Authorization: `Bearer ${s.token}` } : {} })
  if (!res.ok()) throw new Error(`${method} ${path} -> ${res.status()} ${await res.text()}`)
  return (await res.json()) as T
}

async function invite(api: APIRequestContext, owner: Session, role: string, tag: string): Promise<Session> {
  const email = `${role.toLowerCase().replace('_', '-')}-${tag}@e2e.test`
  const inv = await call<{ token: string }>(api, owner, 'POST', '/api/v1/organization/invitations', { email, role })
  const acc = await call<{ accessToken: string }>(api, null, 'POST', '/api/v1/auth/accept-invitation', { token: inv.token, fullName: `${role} user`, password: PASSWORD })
  return { token: acc.accessToken, email }
}

/** Order 10 x 5.00 (+19%), received in full, invoiced and approved: the starting point for a credit. */
async function approvedInvoice(api: APIRequestContext, tag: string) {
  const email = `owner-${tag}@e2e.test`
  const reg = await call<{ accessToken: string }>(api, null, 'POST', '/api/v1/auth/register', { organizationName: `E2E ${tag} GmbH`, country: 'DE', email, fullName: 'Olivia Owner', password: PASSWORD })
  const owner = { token: reg.accessToken, email }
  const pm = await invite(api, owner, 'PROCUREMENT_MANAGER', tag)
  const dm = await invite(api, owner, 'DEPARTMENT_MANAGER', tag)
  const wm = await invite(api, owner, 'WAREHOUSE_MANAGER', tag)
  const fm = await invite(api, owner, 'FINANCE_MANAGER', tag)

  const supplier = await call<{ id: string }>(api, pm, 'POST', '/api/v1/suppliers', { legalName: 'Northwind Parts AG', country: 'DE' })
  const sku = `CN-${tag}`.toUpperCase()
  await call(api, pm, 'POST', '/api/v1/products', { sku, name: 'Hydraulic hose', unit: 'pcs', category: 'Hydraulics', reorderThreshold: '0', unitCost: '5' })
  const po = await call<{ id: string; lines: { id: string }[] }>(api, pm, 'POST', '/api/v1/purchase-orders', {
    supplierId: supplier.id, deliveryAddress: 'Werkstrasse 1, 70173 Stuttgart',
    lines: [{ sku, description: 'Hydraulic hose', quantity: '10', unitPrice: '5', taxRate: '19' }],
  })
  await call(api, pm, 'POST', `/api/v1/purchase-orders/${po.id}/submit`)
  await call(api, dm, 'POST', `/api/v1/purchase-orders/${po.id}/approve`, { comment: 'ok' })
  await call(api, pm, 'POST', `/api/v1/purchase-orders/${po.id}/send`)
  const wh = await call<{ id: string }>(api, wm, 'POST', '/api/v1/warehouses', { code: `W${tag.slice(0, 4)}`.toUpperCase(), name: 'Main', address: 'Hafenstrasse 5, Hamburg' })
  await call(api, wm, 'POST', '/api/v1/goods-receipts', { purchaseOrderId: po.id, warehouseId: wh.id, deliveryNote: `DN-${tag}`, lines: [{ poLineId: po.lines[0].id, receivedQuantity: '10', damagedQuantity: '0', rejectedQuantity: '0' }] })
  const today = new Date().toISOString().slice(0, 10)
  const due = new Date(Date.now() + 30 * 86_400_000).toISOString().slice(0, 10)
  const inv = await call<{ id: string; number: string }>(api, pm, 'POST', '/api/v1/invoices', {
    purchaseOrderId: po.id, supplierInvoiceNumber: `SI-${tag}`, invoiceDate: today, dueDate: due, declaredTotal: '59.50',
    lines: [{ poLineId: po.lines[0].id, quantity: '10', unitPrice: '5', taxRate: '19' }],
  })
  await call(api, pm, 'POST', `/api/v1/invoices/${inv.id}/submit`)
  await call(api, fm, 'POST', `/api/v1/invoices/${inv.id}/approve`, { comment: 'ok' })
  return { invoice: inv, pm, fm }
}

test('a returned item is credited, approved by finance and lowers what is owed', async ({ browser, request }) => {
  const tag = uniq()
  const { invoice, pm, fm } = await approvedInvoice(request, tag)

  // the procurement manager enters the supplier's credit note for 2 returned hoses
  const pmPage = await (await browser.newContext()).newPage()
  await signIn(pmPage, pm.email)
  await pmPage.goto(`/invoices/${invoice.id}`)
  await expect(pmPage.getByRole('heading', { name: invoice.number })).toBeVisible()
  await expect(pmPage.getByRole('button', { name: 'Cancel' })).toHaveCount(0)
  await pmPage.getByRole('button', { name: 'New credit note' }).click()
  const dialog = pmPage.getByRole('dialog', { name: `Credit note for ${invoice.number}` })
  await dialog.getByLabel('Supplier credit note number').fill(`CR-${tag}`)
  await dialog.getByLabel('Credit line 1').check()
  await dialog.getByLabel('Quantity for line 1').fill('2')
  await Promise.all([
    pmPage.waitForResponse((r) => /\/api\/v1\/credit-notes\/[^/]+\/submit$/.test(r.url()) && r.ok()),
    dialog.getByRole('button', { name: 'Submit for approval' }).click(),
  ])
  const row = pmPage.getByRole('row', { name: new RegExp(`CR-${tag}`) })
  await expect(row.getByText('Pending approval')).toBeVisible()
  await expect(row.getByText(/11[.,]90/)).toBeVisible()
  // entering a credit is not the same as approving it
  await expect(pmPage.getByRole('button', { name: 'Approve' })).toHaveCount(0)

  // finance approves it from the notification
  const fmPage = await (await browser.newContext()).newPage()
  await signIn(fmPage, fm.email)
  await fmPage.goto('/notifications')
  await fmPage.getByText(/Credit note to approve/).first().click()
  await expect(fmPage.getByRole('heading', { name: invoice.number })).toBeVisible()
  await Promise.all([
    fmPage.waitForResponse((r) => /\/api\/v1\/credit-notes\/[^/]+\/approve$/.test(r.url()) && r.ok()),
    fmPage.getByRole('button', { name: 'Approve' }).click(),
  ])
  await expect(fmPage.getByText('Net payable')).toBeVisible()
  await expect(fmPage.getByText(/47[.,]60/)).toBeVisible()

  // and records that the supplier refunded it
  await fmPage.getByRole('button', { name: 'Settle…' }).click()
  const settle = fmPage.getByRole('dialog', { name: 'Record credit settlement' })
  await settle.getByLabel('Refund or offset reference').fill(`REF-${tag}`)
  await settle.getByRole('button', { name: 'Mark as settled' }).click()
  await expect(fmPage.getByRole('row', { name: new RegExp(`CR-${tag}`) }).getByText('Settled', { exact: true })).toBeVisible()
})
