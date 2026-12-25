import { expect, test } from '@playwright/test'
import { PASSWORD, registerOrg, uniq } from './helpers'

test('requisition: owner submits, a department manager approves, owner converts to a purchase order', async ({ browser }) => {
  const owner = await (await browser.newContext()).newPage()
  const { tag } = await registerOrg(owner)
  const supplierCode = `S${uniq().slice(0, 5).toUpperCase()}`

  // a supplier to order from
  await owner.getByRole('link', { name: 'Suppliers' }).click()
  await owner.getByRole('button', { name: 'New supplier' }).click()
  const sd = owner.getByRole('dialog', { name: 'New supplier' })
  await sd.getByLabel('Supplier code').fill(supplierCode)
  await sd.getByLabel('Legal name').fill('Northwind Parts AG')
  await sd.getByRole('button', { name: 'Save supplier' }).click()
  await expect(owner.getByRole('heading', { name: 'Northwind Parts AG' })).toBeVisible()

  // invite a department manager and let them join in their own browser session
  await owner.getByRole('link', { name: 'Users' }).click()
  await owner.getByRole('button', { name: 'Invite user' }).click()
  const inv = owner.getByRole('dialog', { name: 'Invite a colleague' })
  const dmEmail = `dm-${tag}@e2e.test`
  await inv.getByLabel('E-mail').fill(dmEmail)
  await inv.getByLabel('Role').selectOption('DEPARTMENT_MANAGER')
  await inv.getByRole('button', { name: 'Create invitation' }).click()
  const link = await inv.getByLabel('Invitation link').inputValue()
  await inv.getByRole('button', { name: 'Done' }).click()

  const dm = await (await browser.newContext()).newPage()
  await dm.goto(link)
  await dm.getByLabel('Your name').fill('Dana Department')
  await dm.getByLabel('Choose a password').fill(PASSWORD)
  await dm.getByRole('button', { name: 'Join organization' }).click()
  await expect(dm.getByRole('heading', { name: /Welcome, Dana/ })).toBeVisible()
  // least privilege: a department manager has no admin pages
  await expect(dm.getByRole('link', { name: 'Integrations' })).toHaveCount(0)
  await dm.goto('/settings/integrations')
  await expect(dm.getByRole('heading', { name: 'You do not have access to this page' })).toBeVisible()

  // owner raises a requisition and submits it
  await owner.getByRole('link', { name: 'Requisitions' }).click()
  await owner.getByRole('button', { name: 'New requisition' }).click()
  const rd = owner.getByRole('dialog', { name: 'New requisition' })
  await rd.getByLabel('Department').fill('IT')
  await rd.getByLabel('Justification').fill('Replace broken screens in the support office')
  await rd.getByLabel('Required by').fill('2099-12-31')
  await rd.getByLabel('Description').fill('27-inch monitors')
  await rd.getByLabel('Quantity').fill('2')
  await rd.getByLabel('Est. unit cost').fill('150')
  await rd.getByRole('button', { name: 'Save draft' }).click()
  await expect(owner.getByRole('heading', { name: /^PR-/ })).toBeVisible()
  // Wait for the server to commit the submission: the approver's inbox is read in another session right after this,
  // and a UI text that appears early would let that read race the commit (seen right after a backend restart).
  await Promise.all([
    owner.waitForResponse((r) => /\/api\/v1\/requisitions\/[^/]+\/submit$/.test(r.url()) && r.request().method() === 'POST' && r.ok()),
    owner.getByRole('button', { name: 'Submit for approval' }).click(),
  ])
  await expect(owner.getByText('Under review').or(owner.getByText('Submitted')).first()).toBeVisible()
  // segregation of duties: the requester gets no approve button on their own requisition
  await expect(owner.getByRole('button', { name: 'Approve' })).toHaveCount(0)

  // the manager sees it in the inbox and approves
  await dm.getByRole('link', { name: 'Approvals' }).click()
  await expect(dm.getByRole('link', { name: /^PR-/ })).toBeVisible()
  await dm.getByRole('button', { name: 'Approve', exact: true }).click()
  const ad = dm.getByRole('dialog', { name: /^Approve PR-/ })
  await ad.getByRole('button', { name: 'Approve', exact: true }).click()
  await expect(dm.getByText('Nothing is waiting for you.')).toBeVisible()

  // owner sees the decision and turns it into a purchase order
  await owner.reload()
  await expect(owner.getByText('Approved').first()).toBeVisible()
  await owner.getByRole('button', { name: 'Create purchase order' }).click()
  const cd = owner.getByRole('dialog', { name: /Create purchase order from/ })
  await cd.getByLabel('Supplier').selectOption({ label: `${supplierCode} – Northwind Parts AG` })
  await cd.getByRole('button', { name: 'Create purchase order' }).click()
  await expect(owner.getByRole('heading', { name: /^PO-/ })).toBeVisible()
  await expect(owner.getByText('Northwind Parts AG').first()).toBeVisible()
  await expect(owner.getByText('€357.00').first()).toBeVisible() // 300.00 net + 19% tax, computed on the server

  // the owner got a notification when the manager decided
  await owner.getByRole('link', { name: /Notifications/ }).click()
  await expect(owner.getByText(/approved/i).first()).toBeVisible()
})
