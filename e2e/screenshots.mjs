// Captures the README screenshots from a stack seeded with scripts/seed-demo.mjs.
//   node e2e/screenshots.mjs <demo-domain> [base-url]
import { chromium } from '@playwright/test'

const domain = process.argv[2]
const base = process.argv[3] ?? 'http://localhost:8081'
const password = 'Demo-Passw0rd-2026'
if (!domain) throw new Error('usage: node e2e/screenshots.mjs <demo-domain> [base-url]')
const out = new URL('../docs/screenshots/', import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1')

const browser = await chromium.launch()

async function session(user) {
  const ctx = await browser.newContext({ viewport: { width: 1440, height: 900 }, deviceScaleFactor: 1 })
  const page = await ctx.newPage()
  await page.goto(`${base}/login`)
  await page.getByLabel('E-mail').fill(`${user}@${domain}`)
  await page.getByLabel('Password').fill(password)
  await page.getByRole('button', { name: 'Sign in' }).click()
  await page.getByRole('navigation', { name: 'Main' }).waitFor()
  return page
}
async function shot(page, name, { full = false } = {}) {
  await page.locator('[role=status]:has-text("Loading")').first().waitFor({ state: 'detached' }).catch(() => {})
  await page.waitForTimeout(500)
  await page.screenshot({ path: `${out}${name}.png`, fullPage: full })
  console.log('saved', name)
}

// owner: dashboard, reports, stock, integrations
let p = await session('owner')
await shot(p, '01-dashboard')
await p.goto(`${base}/reports`)
await p.getByText('Spend by month').waitFor()
await shot(p, '02-reports', { full: true })
await p.goto(`${base}/stock`)
await p.getByRole('tab', { name: 'Dashboard' }).click()
await p.getByText('Inbound vs outbound').waitFor()
await shot(p, '03-stock-dashboard', { full: true })
await p.goto(`${base}/settings/integrations`)
await p.getByText('API keys').first().waitFor()
await shot(p, '07-integrations')
await p.goto(`${base}/audit`)
await p.getByText('Append-only record').waitFor()
await shot(p, '08-audit-log')

// finance: invoice list and the three-way match of the invoice with exceptions
p = await session('fm')
await p.goto(`${base}/invoices`)
await p.getByRole('link', { name: /^INV-/ }).first().waitFor()
await shot(p, '04-invoices')
await p.getByRole('combobox', { name: 'Status' }).selectOption('MATCH_EXCEPTION')
await p.getByRole('link', { name: /^INV-/ }).first().click()
await p.getByText('Three-way match').waitFor()
await p.getByText('Exceptions', { exact: true }).waitFor()
await shot(p, '05-three-way-match', { full: true })

// finance: budgets and a confirmed payment run
await p.goto(`${base}/budgets`)
await p.getByText('Facilities').first().waitFor()
await shot(p, '09-budgets')
await p.goto(`${base}/payments`)
await p.getByRole('link', { name: /^PAY-/ }).first().click()
await p.getByText('Confirmed').first().waitFor()
await shot(p, '10-payment-run')

// department manager: approval inbox
p = await session('dm')
await p.goto(`${base}/approvals`)
await p.getByRole('heading', { name: 'Approvals' }).waitFor()
await shot(p, '06-approvals')

await browser.close()
