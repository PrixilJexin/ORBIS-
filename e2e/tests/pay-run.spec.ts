import { expect, test, type APIRequestContext } from '@playwright/test'
import { readFileSync } from 'node:fs'
import { PASSWORD, signIn, uniq } from './helpers'

type Session = { token: string; email: string }

async function call<T = Record<string, unknown>>(api: APIRequestContext, s: Session | null, method: 'GET' | 'POST' | 'PUT', path: string, data?: unknown): Promise<T> {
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

test('a service invoice without an order is entered, approved, paid in a payment run and exported as SEPA', async ({ browser, request }) => {
  const tag = uniq()
  const ownerEmail = `owner-${tag}@e2e.test`
  const reg = await call<{ accessToken: string }>(request, null, 'POST', '/api/v1/auth/register', { organizationName: `E2E ${tag} GmbH`, country: 'DE', email: ownerEmail, fullName: 'Olivia Owner', password: PASSWORD })
  const owner = { token: reg.accessToken, email: ownerEmail }
  const pm = await invite(request, owner, 'PROCUREMENT_MANAGER', tag)
  const fm = await invite(request, owner, 'FINANCE_MANAGER', tag)
  // bank details: the ISO 13616 example accounts, valid check digits but not real customers
  await call(request, owner, 'PUT', '/api/v1/organization/bank-account', { iban: 'DE89370400440532013000', bic: 'COBADEFFXXX' })
  const supplierName = `Stadtwerke ${tag}`
  await call(request, pm, 'POST', '/api/v1/suppliers', { legalName: supplierName, country: 'DE', iban: 'DE02120300000000202051', bic: 'BYLADEM1001' })
  await call(request, owner, 'PUT', '/api/v1/budgets', { department: 'Facilities', year: new Date().getFullYear(), amount: '5000' })

  // procurement enters the electricity bill, which has no purchase order
  const pmPage = await (await browser.newContext()).newPage()
  await signIn(pmPage, pm.email)
  await pmPage.goto('/invoices')
  await pmPage.getByRole('button', { name: 'New invoice' }).click()
  const form = pmPage.getByRole('dialog', { name: 'New invoice' })
  await form.getByLabel('Without a purchase order (services, utilities, subscriptions)').check()
  const supplierSelect = form.getByLabel('Supplier', { exact: true })
  await expect(supplierSelect.locator('option', { hasText: supplierName })).toHaveCount(1)
  await supplierSelect.selectOption((await supplierSelect.locator('option', { hasText: supplierName }).getAttribute('value'))!)
  await form.getByLabel('Department (budget)').fill('Facilities')
  await form.getByLabel('Supplier invoice number').fill(`EL-${tag}`)
  const today = new Date().toISOString().slice(0, 10)
  await form.getByLabel('Invoice date').fill(today)
  await form.getByLabel('Due date').fill(today)
  await form.getByLabel("Total on the supplier's invoice (gross)").fill('238.00')
  await form.getByLabel('Category').fill('Utilities')
  await form.getByLabel('Description').fill('Electricity, December')
  await form.getByLabel('Quantity').fill('1')
  await form.getByLabel('Unit price').fill('200')
  await form.getByLabel('Tax %').fill('19')
  await form.getByRole('button', { name: 'Save draft' }).click()
  await Promise.all([
    pmPage.waitForResponse((r) => /\/api\/v1\/invoices\/[^/]+\/submit$/.test(r.url()) && r.ok()),
    pmPage.getByRole('button', { name: 'Submit & match' }).click(),
  ])
  await expect(pmPage.getByText('Pending approval').first()).toBeVisible()
  const invoiceNumber = (await pmPage.getByRole('heading', { level: 1 }).textContent())!.trim()

  // finance approves it, then puts it in a payment run
  const fmPage = await (await browser.newContext()).newPage()
  await signIn(fmPage, fm.email)
  await fmPage.goto('/invoices')
  await fmPage.getByRole('link', { name: invoiceNumber }).click()
  await Promise.all([
    fmPage.waitForResponse((r) => /\/approve$/.test(r.url()) && r.ok()),
    fmPage.getByRole('button', { name: 'Approve' }).click(),
  ])
  await fmPage.goto('/payments/new')
  await fmPage.getByLabel(`Pay ${invoiceNumber}`).check()
  await expect(fmPage.getByText(/1 invoice\(s\) · .*238[.,]00/)).toBeVisible()
  await fmPage.getByRole('button', { name: 'Create payment run' }).click()
  await expect(fmPage.getByText('Draft').first()).toBeVisible()
  const runUrl = fmPage.url()

  // the owner, not the creator, confirms the bank accepted it and downloads the SEPA file
  const ownerPage = await (await browser.newContext()).newPage()
  await signIn(ownerPage, owner.email)
  await ownerPage.goto(new URL(runUrl).pathname)
  const download = ownerPage.waitForEvent('download')
  await ownerPage.getByRole('button', { name: 'Download SEPA file' }).click()
  const xml = readFileSync((await (await download).path())!, 'utf8')
  expect(xml).toContain('pain.001.001.09')
  expect(xml).toContain('DE02120300000000202051')
  expect(xml).toContain('<InstdAmt Ccy="EUR">238.00</InstdAmt>')
  ownerPage.once('dialog', (d) => d.accept())
  await Promise.all([
    ownerPage.waitForResponse((r) => /\/payment-runs\/[^/]+\/confirm$/.test(r.url()) && r.ok()),
    ownerPage.getByRole('button', { name: 'Confirm as paid' }).click(),
  ])
  await expect(ownerPage.getByText('Confirmed').first()).toBeVisible()
  await ownerPage.goto('/invoices')
  await expect(ownerPage.getByRole('row', { name: new RegExp(invoiceNumber) }).getByText('Paid', { exact: true })).toBeVisible()

  // the paid bill counts against the facilities budget
  await ownerPage.goto('/budgets')
  await expect(ownerPage.getByRole('row', { name: /Facilities/ }).getByText(/238[.,]00/).first()).toBeVisible()
})
