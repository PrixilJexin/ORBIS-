import { createHmac } from 'node:crypto'
import { expect, test } from '@playwright/test'
import { PASSWORD, registerOrg } from './helpers'

/** RFC 6238 code, written independently of the backend so the browser test checks real interoperability. */
function totp(base32: string, offsetSteps = 0): string {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'
  let bits = ''
  for (const c of base32.replace(/\s/g, '').toUpperCase()) bits += alphabet.indexOf(c).toString(2).padStart(5, '0')
  const key = Buffer.from(bits.match(/.{8}/g)!.map((b) => parseInt(b, 2)))
  const counter = Buffer.alloc(8)
  counter.writeBigUInt64BE(BigInt(Math.floor(Date.now() / 1000 / 30) + offsetSteps))
  const h = createHmac('sha1', key).update(counter).digest()
  const o = h[h.length - 1] & 15
  return String((h.readUInt32BE(o) & 0x7fffffff) % 1_000_000).padStart(6, '0')
}

test('two-step sign-in: enrol with an authenticator app, then sign in with a code', async ({ page }) => {
  const { email } = await registerOrg(page)
  await page.getByRole('link', { name: /Olivia Owner/ }).click()
  await page.getByRole('button', { name: 'Set up two-step sign-in' }).click()
  await expect(page.getByRole('img', { name: 'QR code for your authenticator app' })).toBeVisible()
  const secret = (await page.getByLabel('Setup key').textContent())!.replace(/\s/g, '')
  await page.getByLabel(/Enter the 6-digit code/).fill(totp(secret))
  await page.getByRole('button', { name: 'Turn on' }).click()
  await expect(page.getByRole('list', { name: 'Recovery codes' }).getByRole('listitem')).toHaveCount(10)
  await page.getByRole('button', { name: 'I have saved them' }).click()
  await expect(page.getByText('Sign-in asks for a code from your authenticator app.')).toBeVisible()

  await page.getByRole('button', { name: 'Sign out', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible()
  await page.getByLabel('E-mail', { exact: true }).fill(email)
  await page.getByLabel('Password').fill(PASSWORD)
  await page.getByRole('button', { name: 'Sign in' }).click()
  await expect(page.getByRole('heading', { name: 'Two-step sign-in' })).toBeVisible()
  await page.getByLabel('Code').fill(totp(secret, 1))   // the current step was spent on enrolment
  await page.getByRole('button', { name: 'Verify' }).click()
  await expect(page.getByRole('heading', { name: /Welcome, Olivia/ })).toBeVisible()
})

test('suppliers can be imported from a spreadsheet export', async ({ page }) => {
  await registerOrg(page)
  await page.getByRole('link', { name: 'Suppliers' }).click()
  await page.getByRole('button', { name: 'Import CSV' }).click()
  const dlg = page.getByRole('dialog', { name: 'Import suppliers from CSV' })
  const csv = '\uFEFFcode;legalName;country;email\r\nIMP-1;Imported One GmbH;DE;ap@one.example\r\nIMP-2;"Two; Partners BV";NL;\r\n'
  await dlg.getByLabel('CSV file').setInputFiles({ name: 'suppliers.csv', mimeType: 'text/csv', buffer: Buffer.from(csv) })
  await dlg.getByRole('button', { name: 'Check file' }).click()
  await expect(dlg.getByText('All 2 rows are valid. Nothing has been imported yet.')).toBeVisible()
  await dlg.getByRole('button', { name: 'Import 2 suppliers' }).click()
  await expect(dlg.getByText('Imported 2 suppliers.')).toBeVisible()
  await dlg.getByRole('button', { name: 'Done' }).click()
  await expect(page.getByText('Two; Partners BV')).toBeVisible()
  await expect(page.getByText('Imported One GmbH')).toBeVisible()
})

test('forgot password always answers the same way', async ({ page }) => {
  await page.goto('/login')
  await page.getByRole('link', { name: 'Forgot your password?' }).click()
  // the sign-in page has an "E-mail" field too: wait until the reset form is the one on screen
  await expect(page.getByRole('heading', { name: 'Reset your password' })).toBeVisible()
  await page.getByLabel('E-mail').fill('nobody-at-all@e2e.test')
  await page.getByRole('button', { name: 'Send reset link' }).click()
  await expect(page.getByText(/If an account exists for nobody-at-all@e2e.test/)).toBeVisible()
})
