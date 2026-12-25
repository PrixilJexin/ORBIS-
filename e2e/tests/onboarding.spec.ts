import { expect, test } from '@playwright/test'
import { PASSWORD, registerOrg, signIn } from './helpers'

test('a new organization can register, add a supplier, sign out and sign back in', async ({ page }) => {
  const { email } = await registerOrg(page)

  await page.getByRole('link', { name: 'Suppliers' }).click()
  await page.getByRole('button', { name: 'New supplier' }).click()
  const dialog = page.getByRole('dialog', { name: 'New supplier' })
  await dialog.getByLabel('Supplier code').fill('ACME')
  await dialog.getByLabel('Legal name').fill('Acme Industrial GmbH')
  await dialog.getByLabel('Country (ISO)').fill('DE')
  await dialog.getByRole('button', { name: 'Save supplier' }).click()
  await expect(page.getByRole('heading', { name: 'Acme Industrial GmbH' })).toBeVisible()

  await page.getByRole('link', { name: 'Suppliers' }).click()
  await expect(page.getByRole('link', { name: 'ACME' })).toBeVisible()

  // the session survives a reload (refresh cookie) and ends on sign-out
  await page.reload()
  await expect(page.getByRole('link', { name: 'ACME' })).toBeVisible()
  await page.getByRole('button', { name: 'Sign out', exact: true }).click()
  await expect(page).toHaveURL(/\/login$/)
  await page.goto('/suppliers')
  await expect(page).toHaveURL(/\/login$/)

  await signIn(page, email)
  await expect(page.getByRole('heading', { name: /Welcome, Olivia/ })).toBeVisible()
})

test('wrong credentials are rejected without revealing which part was wrong', async ({ page }) => {
  await page.goto('/login')
  await page.getByLabel('E-mail').fill('nobody@e2e.test')
  await page.getByLabel('Password').fill(PASSWORD)
  await page.getByRole('button', { name: 'Sign in' }).click()
  await expect(page.getByRole('alert')).toContainText(/incorrect|invalid/i)
  await expect(page).toHaveURL(/\/login$/)
})

test('registration enforces the password policy in the browser', async ({ page }) => {
  await page.goto('/register')
  await page.getByLabel('Organization name').fill('Weak Pw Inc')
  await page.getByLabel('Your name').fill('Wendy')
  await page.getByLabel('E-mail').fill('wendy@e2e.test')
  await page.getByLabel('Password').fill('short')
  await page.getByRole('button', { name: 'Create organization' }).click()
  await expect(page.getByText('Use at least 12 characters')).toBeVisible()
})
