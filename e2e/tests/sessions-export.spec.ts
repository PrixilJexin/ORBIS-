import { expect, test } from '@playwright/test'
import { registerOrg, signIn } from './helpers'

test('a device signed out from another one loses access at once', async ({ browser }) => {
  const laptop = await (await browser.newContext()).newPage()
  const { email } = await registerOrg(laptop)

  const phone = await (await browser.newContext({ userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Version/18.0 Mobile/15E148 Safari/604.1' })).newPage()
  await signIn(phone, email)

  await laptop.goto('/account')
  await expect(laptop.getByRole('heading', { name: 'My account' })).toBeVisible()
  await expect(laptop.getByText('This device', { exact: true })).toBeVisible()
  await laptop.getByRole('button', { name: 'Sign out Safari on iOS' }).click()
  await expect(laptop.getByText('Safari on iOS')).toHaveCount(0)

  // the phone's next request fails, the refresh is refused, and it lands on the sign-in page
  await phone.getByRole('link', { name: 'Suppliers' }).click()
  await expect(phone.getByRole('heading', { name: 'Sign in' })).toBeVisible()
})

test('an owner downloads the organization export as a ZIP', async ({ page }) => {
  await registerOrg(page)
  await page.goto('/settings/organization')
  const [download] = await Promise.all([
    page.waitForEvent('download'),
    page.getByRole('button', { name: 'Download export' }).click(),
  ])
  expect(download.suggestedFilename()).toMatch(/^orbis-export-[0-9a-f]{8}-\d{4}-\d{2}-\d{2}\.zip$/)
  const path = await download.path()
  const fs = await import('node:fs')
  const bytes = fs.readFileSync(path)
  expect(bytes.subarray(0, 2).toString()).toBe('PK')
  expect(bytes.toString('latin1')).toContain('manifest.json')
})
