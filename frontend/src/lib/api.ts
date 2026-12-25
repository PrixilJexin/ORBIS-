export interface ApiErrorBody {
  code: string
  title: string
  status: number
  correlationId?: string
  errors?: { field: string; message: string }[]
}

export class ApiError extends Error {
  readonly body: ApiErrorBody
  constructor(body: ApiErrorBody) {
    super(body.title)
    this.body = body
  }
  get status() {
    return this.body.status
  }
}

export interface TokenResponse {
  accessToken: string
  expiresInSeconds: number
  user: import('./types').User
}

// The access token lives in memory only. The refresh token is an HttpOnly cookie the page cannot read.
let accessToken: string | null = null
let onSessionLost: (() => void) | null = null
export const setAccessToken = (t: string | null) => {
  accessToken = t
}
export const getAccessToken = () => accessToken
export const setSessionLostHandler = (fn: (() => void) | null) => {
  onSessionLost = fn
}

async function toError(res: Response): Promise<ApiError> {
  const body = (await res.json().catch(() => null)) as ApiErrorBody | null
  return new ApiError(body && body.code ? body : { code: 'UNKNOWN', title: res.statusText || 'Request failed', status: res.status })
}

let refreshing: Promise<TokenResponse | null> | null = null

/** Exchanges the refresh cookie for a new access token. Concurrent callers share one request. */
export function refreshSession(): Promise<TokenResponse | null> {
  if (refreshing) return refreshing
  const p = (async () => {
    try {
      const res = await fetch('/api/v1/auth/refresh', {
        method: 'POST',
        credentials: 'include',
        headers: { 'X-Requested-With': 'orbis-web' },
      })
      if (!res.ok) return null
      const t = (await res.json()) as TokenResponse
      accessToken = t.accessToken
      return t
    } catch {
      return null
    }
  })()
  refreshing = p
  // Registered before any caller awaits p, so the slot is free again as soon as the request settles.
  void p.finally(() => {
    if (refreshing === p) refreshing = null
  })
  return p
}

async function send(path: string, init: RequestInit, retry: boolean): Promise<Response> {
  const headers = new Headers(init.headers)
  if (init.body && !(init.body instanceof FormData) && !headers.has('Content-Type')) headers.set('Content-Type', 'application/json')
  if (accessToken) headers.set('Authorization', `Bearer ${accessToken}`)
  const res = await fetch(path, { ...init, headers, credentials: 'include' })
  const isAuthCall = path.startsWith('/api/v1/auth/')
  if (res.status === 401 && retry && !isAuthCall) {
    const t = await refreshSession()
    if (t) return send(path, init, false)
    accessToken = null
    onSessionLost?.()
  }
  return res
}

const MUTATING = new Set(['POST', 'PUT', 'PATCH', 'DELETE'])

/** A random key; crypto.randomUUID exists only on HTTPS and localhost. */
export function newIdempotencyKey(): string {
  if (typeof crypto.randomUUID === 'function') return crypto.randomUUID()
  return Array.from(crypto.getRandomValues(new Uint8Array(16)), (b) => b.toString(16).padStart(2, '0')).join('')
}

/**
 * Changes carry an Idempotency-Key, so if the connection drops before the answer arrives the request is sent once
 * more with the same key: the server then returns the original result instead of acting twice.
 */
async function sendOnce(path: string, init: RequestInit): Promise<Response> {
  const method = (init.method ?? 'GET').toUpperCase()
  if (!MUTATING.has(method) || path.startsWith('/api/v1/auth/')) return send(path, init, true)
  const headers = new Headers(init.headers)
  if (!headers.has('Idempotency-Key')) headers.set('Idempotency-Key', newIdempotencyKey())
  const keyed = { ...init, headers }
  try {
    return await send(path, keyed, true)
  } catch (e) {
    if (!(e instanceof TypeError)) throw e   // fetch rejects with TypeError only for network failures
    return send(path, keyed, true)
  }
}

/** Thin fetch wrapper: bearer token in memory, one transparent refresh on 401, uniform error type. */
export async function api<T>(path: string, init: RequestInit = {}): Promise<T> {
  const res = await sendOnce(path, init)
  if (!res.ok) throw await toError(res)
  if (res.status === 204) return undefined as T
  const text = await res.text()   // 202 Accepted and some 201s carry no body
  return (text ? JSON.parse(text) : undefined) as T
}

export const post = <T>(path: string, body?: unknown) => api<T>(path, { method: 'POST', body: body === undefined ? undefined : JSON.stringify(body) })
export const put = <T>(path: string, body?: unknown) => api<T>(path, { method: 'PUT', body: body === undefined ? undefined : JSON.stringify(body) })
export const del = <T>(path: string) => api<T>(path, { method: 'DELETE' })

export function qs(params: Record<string, string | number | boolean | undefined | null>): string {
  const p = new URLSearchParams()
  for (const [k, v] of Object.entries(params)) if (v !== undefined && v !== null && v !== '') p.set(k, String(v))
  const s = p.toString()
  return s ? `?${s}` : ''
}

/** Downloads an authenticated file (PDF, CSV, attachment) and hands it to the browser. */
export async function download(path: string, fallbackName: string): Promise<void> {
  const res = await send(path, {}, true)
  if (!res.ok) throw await toError(res)
  const cd = res.headers.get('Content-Disposition') ?? ''
  const m = /filename\*?=(?:UTF-8'')?"?([^";]+)"?/i.exec(cd)
  const name = m ? decodeURIComponent(m[1]) : fallbackName
  const url = URL.createObjectURL(await res.blob())
  const a = document.createElement('a')
  a.href = url
  a.download = name
  document.body.appendChild(a)
  a.click()
  a.remove()
  setTimeout(() => URL.revokeObjectURL(url), 10_000)
}

export function upload<T>(path: string, form: FormData): Promise<T> {
  return api<T>(path, { method: 'POST', body: form })
}

export function errorMessage(e: unknown): string {
  if (e instanceof ApiError) {
    const fields = e.body.errors?.map((f) => `${f.field}: ${f.message}`).join('; ')
    return fields ? `${e.body.title} (${fields})` : e.body.title
  }
  return e instanceof Error ? e.message : 'Unexpected error'
}
