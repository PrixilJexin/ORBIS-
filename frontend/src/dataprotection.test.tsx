import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { mkUser, mockApi, renderApp } from './test/helpers'
import { setAccessToken } from './lib/api'

afterEach(() => { cleanup(); vi.unstubAllGlobals(); vi.restoreAllMocks(); setAccessToken(null) })
const bell = { 'GET /api/v1/notifications/unread-count': { body: { count: 0 } } }
const org = { id: 't1', legalName: 'Acme GmbH', country: 'DE', status: 'ACTIVE', requireMfa: false, priceTolerancePercent: '2.00' }
const owner = mkUser(['ORG_READ', 'ORG_MANAGE', 'DATA_EXPORT', 'ORG_DELETE', 'USER_READ', 'USER_ROLE_MANAGE', 'USER_ERASE', 'USER_INVITE'], ['ORG_OWNER'])

describe('deleting the organization', () => {
  it('needs the exact name and the password, then signs out', async () => {
    const { calls } = mockApi({ user: owner, handlers: { ...bell, 'GET /api/v1/organization': { body: org }, 'POST /api/v1/organization/deletion': { status: 202, body: { purgeAfter: '2027-01-24T00:00:00Z' } }, 'POST /api/v1/auth/logout': { status: 204 } } })
    renderApp('/settings/organization')
    await userEvent.click(await screen.findByRole('button', { name: 'Delete organization…' }))
    const dialog = await screen.findByRole('dialog', { name: 'Delete this organization?' })
    const go = within(dialog).getByRole('button', { name: 'Delete organization' })
    await userEvent.type(within(dialog).getByLabelText(/Type the organization's name/), 'Acme')
    await userEvent.type(within(dialog).getByLabelText('Your password'), 'S3cure-passw0rd!')
    expect(go).toBeDisabled()
    await userEvent.type(within(dialog).getByLabelText(/Type the organization's name/), ' gmbh')
    expect(go).toBeEnabled()
    await userEvent.click(go)
    await waitFor(() => expect(calls.some((c) => c.path === '/api/v1/auth/logout')).toBe(true))
    expect(calls.find((c) => c.path === '/api/v1/organization/deletion')?.body).toEqual({ password: 'S3cure-passw0rd!', confirmName: 'Acme gmbh' })
  })

  it('is not offered without the permission', async () => {
    mockApi({ user: mkUser(['ORG_READ', 'ORG_MANAGE']), handlers: { ...bell, 'GET /api/v1/organization': { body: org } } })
    renderApp('/settings/organization')
    expect(await screen.findByText('Organization profile')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Delete organization…' })).toBeNull()
  })
})

describe('erasing a person', () => {
  const users = [
    { id: 'u1', fullName: 'Ada Lovelace', email: 'a@b.de', roles: ['ORG_OWNER'], status: 'ACTIVE' },
    { id: 'u2', fullName: 'Ben Former', email: 'ben@acme.de', roles: ['EMPLOYEE'], status: 'DISABLED' },
    { id: 'u3', fullName: 'Former user 1a2b3c4d', email: 'erased-1a2b@erased.invalid', roles: ['EMPLOYEE'], status: 'DISABLED' },
    { id: 'u4', fullName: 'Cleo Active', email: 'cleo@acme.de', roles: ['EMPLOYEE'], status: 'ACTIVE' },
  ]
  it('is offered only for disabled people whose data is still there, after confirmation', async () => {
    vi.spyOn(window, 'confirm').mockReturnValue(true)
    const { calls } = mockApi({ user: owner, handlers: { ...bell, 'GET /api/v1/users': { body: { items: users, page: 0, size: 20, totalElements: 4, totalPages: 1 } }, 'POST /api/v1/users/u2/erase': { body: users[2] } } })
    renderApp('/settings/users')
    await userEvent.click(await screen.findByRole('button', { name: 'Erase personal data of Ben Former' }))
    await waitFor(() => expect(calls.some((c) => c.method === 'POST' && c.path === '/api/v1/users/u2/erase')).toBe(true))
    expect(screen.queryByRole('button', { name: /Erase personal data of Cleo/ })).toBeNull()
    expect(screen.queryByRole('button', { name: /Erase personal data of Former user/ })).toBeNull()
    expect(screen.getByText('Data erased')).toBeInTheDocument()
  })
})
