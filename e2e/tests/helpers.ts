import { expect, type Page } from '@playwright/test'

export const PASSWORD = 'e2e-Password-12345'
export const uniq = () => `${Date.now().toString(36)}${Math.random().toString(36).slice(2, 6)}`

export async function registerOrg(page: Page, tag = uniq()) {
  const email = `owner-${tag}@e2e.test`
  await page.goto('/register')
  await page.getByLabel('Organization name').fill(`E2E ${tag} GmbH`)
  await page.getByLabel('Your name').fill('Olivia Owner')
  await page.getByLabel('E-mail').fill(email)
  await page.getByLabel('Password').fill(PASSWORD)
  await page.getByRole('button', { name: 'Create organization' }).click()
  await expect(page.getByRole('heading', { name: /Welcome, Olivia/ })).toBeVisible()
  return { email, tag }
}

export async function signIn(page: Page, email: string) {
  await page.goto('/login')
  await page.getByLabel('E-mail').fill(email)
  await page.getByLabel('Password').fill(PASSWORD)
  await page.getByRole('button', { name: 'Sign in' }).click()
  await expect(page.getByRole('navigation', { name: 'Main' })).toBeVisible()
}
