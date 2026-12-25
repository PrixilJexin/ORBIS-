import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { mkUser, mockApi, renderApp } from './test/helpers'
import { setAccessToken } from './lib/api'

afterEach(() => { cleanup(); vi.unstubAllGlobals(); setAccessToken(null) })
const bell = { 'GET /api/v1/notifications/unread-count': { body: { count: 0 } } }

describe('password reset and e-mail verification', () => {
  it('links from sign-in to the reset form and shows the same answer for any address', async () => {
    const { calls } = mockApi({ user: null, handlers: { 'POST /api/v1/auth/forgot-password': { status: 202 } } })
    renderApp('/login')
    await userEvent.click(await screen.findByRole('link', { name: 'Forgot your password?' }))
    await userEvent.type(await screen.findByLabelText('E-mail'), 'someone@example.com')
    await userEvent.click(screen.getByRole('button', { name: 'Send reset link' }))
    expect(await screen.findByText(/If an account exists for someone@example.com/)).toBeInTheDocument()
    expect(calls.find((c) => c.path === '/api/v1/auth/forgot-password')?.body).toEqual({ email: 'someone@example.com' })
  })

  it('checks that both passwords match before sending the reset', async () => {
    const { calls } = mockApi({ user: null, handlers: { 'POST /api/v1/auth/reset-password': { status: 204 } } })
    renderApp('/reset-password?token=abc')
    await userEvent.type(await screen.findByLabelText('New password'), 'Brand-new-passw0rd!')
    await userEvent.type(screen.getByLabelText('Repeat the new password'), 'Different-passw0rd!')
    await userEvent.click(screen.getByRole('button', { name: 'Set new password' }))
    expect(await screen.findByText('The passwords do not match')).toBeInTheDocument()
    expect(calls.some((c) => c.path === '/api/v1/auth/reset-password')).toBe(false)

    await userEvent.clear(screen.getByLabelText('Repeat the new password'))
    await userEvent.type(screen.getByLabelText('Repeat the new password'), 'Brand-new-passw0rd!')
    await userEvent.click(screen.getByRole('button', { name: 'Set new password' }))
    expect(await screen.findByText(/Your password was changed/)).toBeInTheDocument()
    expect(calls.find((c) => c.path === '/api/v1/auth/reset-password')?.body).toEqual({ token: 'abc', password: 'Brand-new-passw0rd!' })
  })

  it('shows the server message for an expired reset link', async () => {
    mockApi({ user: null, handlers: { 'POST /api/v1/auth/reset-password': { status: 400, body: { code: 'INVALID_RESET_TOKEN', title: 'The reset link is invalid or has expired', status: 400 } } } })
    renderApp('/reset-password?token=old')
    await userEvent.type(await screen.findByLabelText('New password'), 'Brand-new-passw0rd!')
    await userEvent.type(screen.getByLabelText('Repeat the new password'), 'Brand-new-passw0rd!')
    await userEvent.click(screen.getByRole('button', { name: 'Set new password' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('The reset link is invalid or has expired')
  })

  it('confirms the e-mail address exactly once', async () => {
    const { calls } = mockApi({ user: null, handlers: { 'POST /api/v1/auth/verify-email': { status: 204 } } })
    renderApp('/verify-email?token=t1')
    expect(await screen.findByText(/your e-mail address is confirmed/)).toBeInTheDocument()
    expect(calls.filter((c) => c.path === '/api/v1/auth/verify-email')).toHaveLength(1)
  })

  it('reminds unconfirmed users and lets them resend the link', async () => {
    const user = { ...mkUser(['REQ_CREATE', 'REQ_READ']), emailVerified: false }
    const { calls } = mockApi({ user, handlers: { ...bell, 'POST /api/v1/auth/resend-verification': { status: 202 } } })
    renderApp('/account')
    expect(await screen.findByText(/Please confirm your e-mail address/)).toBeInTheDocument()
    await userEvent.click(await screen.findByRole('button', { name: 'Send a new confirmation link' }))
    expect(await screen.findByRole('button', { name: 'Link sent' })).toBeDisabled()
    expect(calls.some((c) => c.method === 'POST' && c.path === '/api/v1/auth/resend-verification')).toBe(true)
  })

  it('changes the password and turns e-mail notifications off', async () => {
    const user = mkUser(['REQ_CREATE', 'REQ_READ'])
    const { calls } = mockApi({ user, handlers: { ...bell, 'POST /api/v1/auth/change-password': { status: 204 }, 'PUT /api/v1/auth/me/preferences': { body: { ...user, emailNotifications: false } } } })
    renderApp('/account')
    await userEvent.type(await screen.findByLabelText('Current password'), 'Old-passw0rd-123')
    await userEvent.type(screen.getByLabelText('New password'), 'Brand-new-passw0rd!')
    await userEvent.type(screen.getByLabelText('Repeat the new password'), 'Brand-new-passw0rd!')
    await userEvent.click(screen.getByRole('button', { name: 'Change password' }))
    expect(await screen.findByText(/Password changed/)).toBeInTheDocument()

    const box = screen.getByRole('checkbox', { name: /send my notifications/ })
    expect(box).toBeChecked()
    await userEvent.click(box)
    await waitFor(() => expect(screen.getByRole('checkbox', { name: /send my notifications/ })).not.toBeChecked())
    expect(calls.find((c) => c.path === '/api/v1/auth/me/preferences')?.body).toEqual({ emailNotifications: false })
  })

  it('tells the inviter the invitation was e-mailed when the server sends it', async () => {
    const owner = mkUser(['USER_READ', 'USER_INVITE', 'USER_ROLE_MANAGE'], ['ORG_OWNER'])
    mockApi({ user: owner, handlers: { ...bell, 'GET /api/v1/users': { body: { items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 } }, 'POST /api/v1/organization/invitations': { status: 201, body: { id: 'i1', email: 'x@y.de', role: 'EMPLOYEE', expiresAt: '2027-01-01T00:00:00Z', token: null } } } })
    renderApp('/settings/users')
    await userEvent.click(await screen.findByRole('button', { name: /Invite/ }))
    await userEvent.type(await screen.findByLabelText('E-mail'), 'x@y.de')
    await userEvent.click(screen.getByRole('button', { name: 'Create invitation' }))
    expect(await screen.findByText(/Invitation sent to x@y.de/)).toBeInTheDocument()
    expect(screen.queryByLabelText('Invitation link')).not.toBeInTheDocument()
  })
})

describe('CSV import', () => {
  const pm = mkUser(['SUPPLIER_READ', 'SUPPLIER_WRITE'], ['PROCUREMENT_MANAGER'])
  const list = { 'GET /api/v1/suppliers': { body: { items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 } } }
  const pick = async () => {
    await userEvent.click(await screen.findByRole('button', { name: 'Import CSV' }))
    await userEvent.upload(screen.getByLabelText('CSV file'), new File(['code,legalName\nA-1,Acme\n'], 'suppliers.csv', { type: 'text/csv' }))
  }

  it('checks the file first and imports only after a clean check', async () => {
    const { calls } = mockApi({ user: pm, handlers: { ...bell, ...list, 'POST /api/v1/suppliers/import': (url) => ({ body: url.searchParams.get('dryRun') === 'true' ? { dryRun: true, rows: 1, imported: 0, errors: [] } : { dryRun: false, rows: 1, imported: 1, errors: [] } }) } })
    renderApp('/suppliers')
    await pick()
    await userEvent.click(screen.getByRole('button', { name: 'Check file' }))
    expect(await screen.findByText(/All 1 rows are valid/)).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Import 1 suppliers' }))
    expect(await screen.findByText('Imported 1 suppliers.')).toBeInTheDocument()
    expect(calls.filter((c) => c.path.startsWith('/api/v1/suppliers/import')).map((c) => c.path)).toEqual(['/api/v1/suppliers/import?dryRun=true', '/api/v1/suppliers/import?dryRun=false'])
  })

  it('lists the problems of a bad file and offers no import', async () => {
    mockApi({ user: pm, handlers: { ...bell, ...list, 'POST /api/v1/suppliers/import': { body: { dryRun: true, rows: 1, imported: 0, errors: [{ row: 2, field: 'country', message: 'must be a 2-letter ISO country code' }] } } } })
    renderApp('/suppliers')
    await pick()
    await userEvent.click(screen.getByRole('button', { name: 'Check file' }))
    expect(await screen.findByText(/1 problem found/)).toBeInTheDocument()
    expect(screen.getByText('must be a 2-letter ISO country code')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /^Import \d/ })).not.toBeInTheDocument()
  })

  it('hides the import for users who cannot create suppliers', async () => {
    mockApi({ user: mkUser(['SUPPLIER_READ']), handlers: { ...bell, ...list } })
    renderApp('/suppliers')
    expect(await screen.findByRole('heading', { name: 'Suppliers' })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Import CSV' })).not.toBeInTheDocument()
  })
})
