import type { ReactNode } from 'react'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { MemoryRouter } from 'react-router-dom'
import { render } from '@testing-library/react'
import { vi } from 'vitest'
import { AuthProvider } from '../auth/AuthContext'
import { AppRoutes, QUERY_DEFAULTS } from '../App'
import type { User } from '../lib/types'

export const mkUser = (permissions: string[], roles: User['roles'] = ['EMPLOYEE']): User => ({ id: 'u1', tenantId: 't1', email: 'a@b.de', fullName: 'Ada Lovelace', status: 'ACTIVE', roles, permissions, emailVerified: true, emailNotifications: true, mfaEnabled: false, mfaSetupRequired: false })

type Handler = (url: URL, init: RequestInit) => { status?: number; body?: unknown } | undefined
export interface Call { method: string; path: string; body?: unknown; headers: Headers }

/** Installs a fetch stub. Unknown routes answer 404 so a missing mock fails loudly instead of hanging. */
export function mockApi(opts: { user?: User | null; handlers?: Record<string, Handler | { status?: number; body?: unknown }> } = {}) {
  const calls: Call[] = []
  const stub = vi.fn(async (input: RequestInfo | URL, init: RequestInit = {}) => {
    const url = new URL(String(input), 'http://localhost')
    const method = (init.method ?? 'GET').toUpperCase()
    calls.push({ method, path: url.pathname + url.search, body: typeof init.body === 'string' ? JSON.parse(init.body) : init.body ?? undefined, headers: new Headers(init.headers) })
    const key = `${method} ${url.pathname}`
    let res: { status?: number; body?: unknown } | undefined
    if (key === 'POST /api/v1/auth/refresh') res = opts.user ? { body: { accessToken: 'tok', expiresInSeconds: 600, user: opts.user } } : { status: 401, body: { code: 'UNAUTHENTICATED', title: 'Not signed in', status: 401 } }
    else {
      const h = opts.handlers?.[key]
      res = typeof h === 'function' ? h(url, init) : h
    }
    res ??= { status: 404, body: { code: 'NOT_FOUND', title: `no mock for ${key}`, status: 404 } }
    const status = res.status ?? 200
    return new Response(status === 204 ? null : JSON.stringify(res.body ?? {}), { status, headers: { 'Content-Type': 'application/json' } })
  })
  vi.stubGlobal('fetch', stub)
  return { calls, stub }
}

export function renderApp(path = '/') {
  const qc = new QueryClient({ defaultOptions: QUERY_DEFAULTS })
  const wrap = (children: ReactNode) => (
    <QueryClientProvider client={qc}>
      <MemoryRouter initialEntries={[path]}>
        <AuthProvider>{children}</AuthProvider>
      </MemoryRouter>
    </QueryClientProvider>
  )
  return render(wrap(<AppRoutes />))
}
