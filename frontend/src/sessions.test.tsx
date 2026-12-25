import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { mkUser, mockApi, renderApp } from './test/helpers'
import { setAccessToken } from './lib/api'
import { describeDevice } from './lib/format'

afterEach(() => { cleanup(); vi.unstubAllGlobals(); vi.restoreAllMocks(); setAccessToken(null) })
const bell = { 'GET /api/v1/notifications/unread-count': { body: { count: 0 } }, 'GET /api/v1/auth/mfa': { body: { remainingRecoveryCodes: 0 } } }

const sessions = [
  { id: 's1', userAgent: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36', ipAddress: '10.0.0.5', createdAt: '2026-12-20T09:00:00Z', lastUsedAt: '2026-12-25T08:00:00Z', expiresAt: '2027-01-08T08:00:00Z', current: true },
  { id: 's2', userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1', ipAddress: '192.0.2.7', createdAt: '2026-12-21T09:00:00Z', lastUsedAt: '2026-12-24T18:00:00Z', expiresAt: '2027-01-07T18:00:00Z', current: false },
]

describe('device names', () => {
  it('turns user agents into something people recognise', () => {
    expect(describeDevice(sessions[0].userAgent)).toBe('Chrome on Windows')
    expect(describeDevice(sessions[1].userAgent)).toBe('Safari on iOS')
    expect(describeDevice('Mozilla/5.0 (Windows NT 10.0) Gecko/20100101 Firefox/133.0')).toBe('Firefox on Windows')
    expect(describeDevice('Mozilla/5.0 (Macintosh) Chrome/131.0 Safari/537.36 Edg/131.0')).toBe('Edge on macOS')
    expect(describeDevice(null)).toBe('Unknown device')
    expect(describeDevice('curl/8.5.0')).toBe('curl/8.5.0')
  })
})

describe('signed-in devices', () => {
  it('lists devices and signs another one out', async () => {
    const { calls } = mockApi({ user: mkUser(['ORG_READ']), handlers: { ...bell, 'GET /api/v1/auth/sessions': { body: sessions }, 'DELETE /api/v1/auth/sessions/s2': { status: 204 } } })
    renderApp('/account')
    expect(await screen.findByText('Chrome on Windows')).toBeInTheDocument()
    expect(screen.getByText('This device')).toBeInTheDocument()
    expect(screen.getByText(/192\.0\.2\.7/)).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Sign out Safari on iOS' }))
    await waitFor(() => expect(calls.some((c) => c.method === 'DELETE' && c.path === '/api/v1/auth/sessions/s2')).toBe(true))
  })

  it('signs out all other devices after confirmation', async () => {
    vi.spyOn(window, 'confirm').mockReturnValue(true)
    const { calls } = mockApi({ user: mkUser(['ORG_READ']), handlers: { ...bell, 'GET /api/v1/auth/sessions': { body: sessions }, 'POST /api/v1/auth/sessions/revoke-others': { body: { revoked: 1 } } } })
    renderApp('/account')
    await userEvent.click(await screen.findByRole('button', { name: 'Sign out all other devices' }))
    expect(await screen.findByText('1 device was signed out.')).toBeInTheDocument()
    expect(calls.filter((c) => c.path === '/api/v1/auth/sessions/revoke-others')).toHaveLength(1)
  })
})

describe('organization export', () => {
  const org = { id: 't1', legalName: 'Acme GmbH', country: 'DE', status: 'ACTIVE', requireMfa: false }

  it('lets owners download everything, optionally without documents', async () => {
    vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: vi.fn(() => 'blob:x'), revokeObjectURL: vi.fn() }))
    const { calls } = mockApi({ user: mkUser(['ORG_READ', 'ORG_MANAGE', 'DATA_EXPORT'], ['ORG_OWNER']), handlers: { ...bell, 'GET /api/v1/organization': { body: org }, 'GET /api/v1/organization/export': { body: {} } } })
    renderApp('/settings/organization')
    await userEvent.click(await screen.findByLabelText('Include uploaded documents'))
    await userEvent.click(screen.getByRole('button', { name: 'Download export' }))
    await waitFor(() => expect(calls.some((c) => c.path === '/api/v1/organization/export?documents=false')).toBe(true))
  })

  it('is not offered to people who may not export', async () => {
    mockApi({ user: mkUser(['ORG_READ']), handlers: { ...bell, 'GET /api/v1/organization': { body: org } } })
    renderApp('/settings/organization')
    expect(await screen.findByText('Organization profile')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Download export' })).toBeNull()
  })
})
