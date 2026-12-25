import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { mkUser, mockApi, renderApp } from './test/helpers'
import { setAccessToken } from './lib/api'

afterEach(() => { cleanup(); vi.unstubAllGlobals(); setAccessToken(null) })
const bell = { 'GET /api/v1/notifications/unread-count': { body: { count: 0 } } }

describe('two-step sign-in', () => {
  it('asks for the code after a correct password and only then signs in', async () => {
    const user = mkUser(['REQ_CREATE', 'REQ_READ'])
    const { calls } = mockApi({ user: null, handlers: {
      ...bell,
      'POST /api/v1/auth/login': { body: { mfaRequired: true, challenge: 'ch-1', expiresInSeconds: 300 } },
      'POST /api/v1/auth/login/mfa': (_u, init) => JSON.parse(String(init.body)).code === '123456'
        ? { body: { accessToken: 'tok', expiresInSeconds: 600, user: { ...user, mfaEnabled: true } } }
        : { status: 401, body: { code: 'INVALID_MFA_CODE', title: 'That code is not correct', status: 401 } },
    } })
    renderApp('/login')
    await userEvent.type(await screen.findByLabelText('E-mail'), 'a@b.de')
    await userEvent.type(screen.getByLabelText('Password'), 'correct horse battery')
    await userEvent.click(screen.getByRole('button', { name: 'Sign in' }))
    expect(await screen.findByRole('heading', { name: 'Two-step sign-in' })).toBeInTheDocument()

    await userEvent.type(screen.getByLabelText('Code'), '999999')
    await userEvent.click(screen.getByRole('button', { name: 'Verify' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('That code is not correct')

    await userEvent.clear(screen.getByLabelText('Code'))
    await userEvent.type(screen.getByLabelText('Code'), '123456')
    await userEvent.click(screen.getByRole('button', { name: 'Verify' }))
    expect(await screen.findByRole('heading', { name: /Welcome, Ada/ })).toBeInTheDocument()
    expect(calls.filter((c) => c.path === '/api/v1/auth/login/mfa').map((c) => (c.body as { challenge: string }).challenge)).toEqual(['ch-1', 'ch-1'])
  })

  it('enrols: shows the key, confirms a code and shows the recovery codes once', async () => {
    const user = mkUser(['REQ_READ'])
    mockApi({ user, handlers: {
      ...bell,
      'POST /api/v1/auth/mfa/setup': { body: { secret: 'JBSWY3DPEHPK3PXP', otpauthUri: 'otpauth://totp/ORBIS:a%40b.de?secret=JBSWY3DPEHPK3PXP&issuer=ORBIS' } },
      'POST /api/v1/auth/mfa/enable': { body: { codes: ['abcde-fghjk', 'mnpqr-stuvw'] } },
      'GET /api/v1/auth/me': { body: { ...user, mfaEnabled: true } },
      'GET /api/v1/auth/mfa': { body: { remainingRecoveryCodes: 2 } },
    } })
    renderApp('/account')
    await userEvent.click(await screen.findByRole('button', { name: 'Set up two-step sign-in' }))
    expect(await screen.findByLabelText('Setup key')).toHaveTextContent('JBSW Y3DP EHPK 3PXP')
    expect(screen.getByRole('button', { name: 'Turn on' })).toBeDisabled()
    await userEvent.type(screen.getByLabelText(/Enter the 6-digit code/), '123456')
    await userEvent.click(screen.getByRole('button', { name: 'Turn on' }))
    const list = await screen.findByRole('list', { name: 'Recovery codes' })
    expect(within(list).getAllByRole('listitem').map((li) => li.textContent)).toEqual(['abcde-fghjk', 'mnpqr-stuvw'])
    await userEvent.click(screen.getByRole('button', { name: 'I have saved them' }))
    expect(await screen.findByText(/2 recovery codes left/)).toBeInTheDocument()
    expect(screen.queryByRole('list', { name: 'Recovery codes' })).not.toBeInTheDocument()
  })

  it('sends users whose organization requires it to set it up first', async () => {
    mockApi({ user: { ...mkUser(['SUPPLIER_READ']), mfaSetupRequired: true }, handlers: { ...bell } })
    renderApp('/suppliers')
    expect(await screen.findByRole('heading', { name: 'My account' })).toBeInTheDocument()
    expect(screen.getByText(/Your organization requires two-step sign-in/)).toBeInTheDocument()
  })
})

describe('approvals inbox freshness', () => {
  it('reloads the inbox when the page opens, even if the dashboard just loaded it', async () => {
    const dm = mkUser(['APPROVAL_DECIDE', 'REQ_READ_ALL'], ['DEPARTMENT_MANAGER'])
    let inbox: unknown[] = []
    const { calls } = mockApi({ user: dm, handlers: {
      ...bell,
      'GET /api/v1/approvals/inbox': () => ({ body: inbox }),
      'GET /api/v1/analytics/overview': { status: 403, body: { code: 'FORBIDDEN', title: 'no', status: 403 } },
      'GET /api/v1/users': { body: { items: [], page: 0, size: 100, totalElements: 0, totalPages: 0 } },
    } })
    renderApp('/')
    await screen.findByRole('heading', { name: /Welcome, Ada/ })
    // a requisition arrives after the dashboard loaded the (empty) inbox
    inbox = [{ taskId: 't1', instanceId: 'i1', entityType: 'REQUISITION', entityId: 'r1', entityRef: 'PR-2026-000042', amount: '300.00', currency: 'EUR', submitterId: 'u9', submitterName: 'Olivia', stepOrder: 1, totalSteps: 1, role: 'DEPARTMENT_MANAGER', dueAt: null, overdue: false, createdAt: '2026-12-25T10:00:00Z' }]
    await userEvent.click(screen.getByRole('link', { name: 'Approvals' }))
    expect(await screen.findByText('PR-2026-000042')).toBeInTheDocument()
    expect(calls.filter((c) => c.path === '/api/v1/approvals/inbox').length).toBeGreaterThanOrEqual(2)
  })
})
