import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { mkUser, mockApi, renderApp } from './test/helpers'
import { setAccessToken } from './lib/api'

afterEach(() => { cleanup(); vi.unstubAllGlobals(); setAccessToken(null) })

describe('authentication', () => {
  it('redirects anonymous visitors to the sign-in page', async () => {
    mockApi({ user: null })
    renderApp('/suppliers')
    expect(await screen.findByRole('heading', { name: 'Sign in' })).toBeInTheDocument()
  })

  it('validates the sign-in form before calling the server', async () => {
    const { calls } = mockApi({ user: null })
    renderApp('/login')
    await userEvent.click(await screen.findByRole('button', { name: 'Sign in' }))
    expect(await screen.findByText('Enter a valid e-mail address')).toBeInTheDocument()
    expect(calls.some((c) => c.path === '/api/v1/auth/login')).toBe(false)
  })

  it('shows the server error for wrong credentials and stays on the page', async () => {
    mockApi({ user: null, handlers: { 'POST /api/v1/auth/login': { status: 401, body: { code: 'INVALID_CREDENTIALS', title: 'E-mail or password is incorrect', status: 401 } } } })
    renderApp('/login')
    await userEvent.type(await screen.findByLabelText('E-mail'), 'a@b.de')
    await userEvent.type(screen.getByLabelText('Password'), 'wrong-password')
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('E-mail or password is incorrect')
  })

  it('signs in and lands on the dashboard', async () => {
    const user = mkUser(['REQ_CREATE', 'REQ_READ'])
    mockApi({ user: null, handlers: { 'POST /api/v1/auth/login': { body: { accessToken: 'tok', expiresInSeconds: 600, user } }, 'GET /api/v1/notifications/unread-count': { body: { count: 0 } } } })
    renderApp('/login')
    await userEvent.type(await screen.findByLabelText('E-mail'), 'a@b.de')
    await userEvent.type(screen.getByLabelText('Password'), 'correct horse battery')
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(await screen.findByRole('heading', { name: /Welcome, Ada/ })).toBeInTheDocument()
  })

  it('requires a 12 character password to register', async () => {
    mockApi({ user: null })
    renderApp('/register')
    await userEvent.type(await screen.findByLabelText('Organization name'), 'Acme GmbH')
    await userEvent.type(screen.getByLabelText('Your name'), 'Ada')
    await userEvent.type(screen.getByLabelText('E-mail'), 'ada@acme.de')
    await userEvent.type(screen.getByLabelText('Password'), 'short')
    await userEvent.click(screen.getByRole('button', { name: 'Create organization' }))
    expect(await screen.findByText('Use at least 12 characters')).toBeInTheDocument()
  })
})

describe('role-aware navigation', () => {
  const base = { 'GET /api/v1/notifications/unread-count': { body: { count: 3 } } }

  it('shows only what the role may use', async () => {
    mockApi({ user: mkUser(['REQ_CREATE', 'REQ_READ', 'STOCK_READ']), handlers: base })
    renderApp('/')
    const nav = await screen.findByRole('navigation', { name: 'Main' })
    expect(within(nav).getByRole('link', { name: 'Requisitions' })).toBeInTheDocument()
    expect(within(nav).getByRole('link', { name: 'Stock' })).toBeInTheDocument()
    expect(within(nav).queryByRole('link', { name: 'Invoices' })).toBeNull()
    expect(within(nav).queryByRole('link', { name: 'Integrations' })).toBeNull()
    expect(within(nav).queryByRole('link', { name: 'Audit log' })).toBeNull()
  })

  it('blocks direct navigation to a page the role lacks', async () => {
    mockApi({ user: mkUser(['REQ_READ']), handlers: base })
    renderApp('/settings/integrations')
    expect(await screen.findByRole('heading', { name: 'You do not have access to this page' })).toBeInTheDocument()
  })

  it('shows the unread notification count', async () => {
    mockApi({ user: mkUser(['REQ_READ']), handlers: base })
    renderApp('/')
    expect(await screen.findByLabelText('Notifications, 3 unread')).toBeInTheDocument()
  })
})

describe('approvals inbox', () => {
  const user = mkUser(['APPROVAL_DECIDE', 'PO_READ'], ['DEPARTMENT_MANAGER'])
  const inbox = [{ taskId: 'task-1', instanceId: 'i1', entityType: 'PURCHASE_ORDER', entityId: 'po-1', entityRef: 'PO-2026-000001', stepNo: 1, role: 'DEPARTMENT_MANAGER', amount: '1500.00', currency: 'EUR', submitterName: 'Grace', dueAt: null, overdue: true }]

  it('lists waiting items and requires a reason to reject', async () => {
    const { calls } = mockApi({ user, handlers: {
      'GET /api/v1/notifications/unread-count': { body: { count: 0 } },
      'GET /api/v1/approvals/inbox': { body: inbox },
      'POST /api/v1/approvals/task-1/reject': { body: {} },
    } })
    renderApp('/approvals')
    expect(await screen.findByRole('link', { name: 'PO-2026-000001' })).toBeInTheDocument()
    expect(screen.getByText('€1,500.00')).toBeInTheDocument()
    expect(screen.getByText('Overdue')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Reject' }))
    const dialog = await screen.findByRole('dialog', { name: /Reject PO-2026-000001/ })
    const submit = within(dialog).getByRole('button', { name: 'Reject' })
    expect(submit).toBeDisabled()
    await userEvent.type(within(dialog).getByLabelText(/Reason/), 'Over budget')
    await userEvent.click(submit)
    await waitFor(() => expect(calls.find((c) => c.path === '/api/v1/approvals/task-1/reject')?.body).toEqual({ comment: 'Over budget' }))
  })

  it('shows an empty state when nothing is waiting', async () => {
    mockApi({ user, handlers: { 'GET /api/v1/notifications/unread-count': { body: { count: 0 } }, 'GET /api/v1/approvals/inbox': { body: [] } } })
    renderApp('/approvals')
    expect(await screen.findByText('Nothing is waiting for you.')).toBeInTheDocument()
  })
})
