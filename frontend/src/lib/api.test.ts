import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { api, ApiError, errorMessage, getAccessToken, qs, setAccessToken, setSessionLostHandler } from './api'

const json = (status: number, body: unknown) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

describe('api client', () => {
  beforeEach(() => setAccessToken(null))
  afterEach(() => { vi.unstubAllGlobals(); setSessionLostHandler(null) })

  it('sends the bearer token and parses JSON', async () => {
    setAccessToken('abc')
    const f = vi.fn(async () => json(200, { ok: true }))
    vi.stubGlobal('fetch', f)
    expect(await api('/api/v1/x')).toEqual({ ok: true })
    expect(new Headers((f.mock.calls[0] as unknown as [string, RequestInit])[1].headers).get('Authorization')).toBe('Bearer abc')
  })

  it('turns problem responses into ApiError with the server code', async () => {
    vi.stubGlobal('fetch', vi.fn(async () => json(409, { code: 'NOT_EDITABLE', title: 'Only drafts can be edited', status: 409 })))
    const err = (await api('/api/v1/x').catch((e: unknown) => e)) as ApiError
    expect(err).toBeInstanceOf(ApiError)
    expect(err.body.code).toBe('NOT_EDITABLE')
    expect(errorMessage(err)).toBe('Only drafts can be edited')
  })

  it('refreshes once on 401 and retries the original request with the new token', async () => {
    setAccessToken('old')
    const f = vi.fn(async (url: string, init?: RequestInit) => {
      if (url === '/api/v1/auth/refresh') return json(200, { accessToken: 'new', expiresInSeconds: 600, user: {} })
      const auth = new Headers(init?.headers).get('Authorization')
      return auth === 'Bearer new' ? json(200, { data: 1 }) : json(401, { code: 'UNAUTHENTICATED', title: 'x', status: 401 })
    })
    vi.stubGlobal('fetch', f)
    expect(await api('/api/v1/orders')).toEqual({ data: 1 })
    expect(getAccessToken()).toBe('new')
    expect(f.mock.calls.filter((c) => c[0] === '/api/v1/auth/refresh')).toHaveLength(1)
    const refreshCall = f.mock.calls.find((c) => c[0] === '/api/v1/auth/refresh')!
    expect(new Headers(refreshCall[1]?.headers).get('X-Requested-With')).toBeTruthy()
  })

  it('signs the user out when the refresh fails', async () => {
    setAccessToken('old')
    const lost = vi.fn()
    setSessionLostHandler(lost)
    vi.stubGlobal('fetch', vi.fn(async () => json(401, { code: 'UNAUTHENTICATED', title: 'x', status: 401 })))
    await expect(api('/api/v1/orders')).rejects.toBeInstanceOf(ApiError)
    expect(lost).toHaveBeenCalled()
    expect(getAccessToken()).toBeNull()
  })

  it('builds query strings without empty values', () => {
    expect(qs({ q: 'a b', status: '', page: 0, x: undefined })).toBe('?q=a+b&page=0')
    expect(qs({})).toBe('')
  })
})
