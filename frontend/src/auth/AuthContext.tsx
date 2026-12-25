import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import { api, post, refreshSession, setAccessToken, setSessionLostHandler, type TokenResponse } from '../lib/api'
import type { Permission, User } from '../lib/types'

interface AuthState {
  user: User | null
  loading: boolean
  /** Resolves with a challenge when the account uses two-step sign-in; the session starts only after completeMfa. */
  login(email: string, password: string): Promise<{ mfaChallenge?: string }>
  completeMfa(challenge: string, code: string): Promise<void>
  register(input: { organizationName: string; country: string; fullName: string; email: string; password: string }): Promise<void>
  acceptInvitation(input: { token: string; fullName: string; password: string }): Promise<void>
  logout(): Promise<void>
  can(permission: Permission): boolean
  /** Replaces the signed-in user after a profile change (preferences, verification). */
  updateUser(u: User): void
}

const Ctx = createContext<AuthState | null>(null)

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(null)
  const [loading, setLoading] = useState(true)
  const qc = useQueryClient()

  const adopt = useCallback((t: TokenResponse) => {
    setAccessToken(t.accessToken)
    setUser(t.user)
  }, [])

  useEffect(() => {
    setSessionLostHandler(() => {
      setUser(null)
      qc.clear()
    })
    let cancelled = false
    refreshSession().then((t) => {
      if (cancelled) return
      if (t) setUser(t.user)
      setLoading(false)
    })
    return () => {
      cancelled = true
      setSessionLostHandler(null)
    }
  }, [qc])

  const value = useMemo<AuthState>(
    () => ({
      user,
      loading,
      async login(email, password) {
        const r = await post<TokenResponse | { mfaRequired: true; challenge: string }>('/api/v1/auth/login', { email, password })
        if ('mfaRequired' in r && r.mfaRequired) return { mfaChallenge: r.challenge }
        adopt(r as TokenResponse)
        return {}
      },
      async completeMfa(challenge, code) {
        adopt(await post<TokenResponse>('/api/v1/auth/login/mfa', { challenge, code }))
      },
      async register(input) {
        adopt(await post<TokenResponse>('/api/v1/auth/register', input))
      },
      async acceptInvitation(input) {
        adopt(await post<TokenResponse>('/api/v1/auth/accept-invitation', input))
      },
      async logout() {
        try {
          await api('/api/v1/auth/logout', { method: 'POST', headers: { 'X-Requested-With': 'orbis-web' } })
        } finally {
          setAccessToken(null)
          setUser(null)
          qc.clear()
        }
      },
      can: (p) => !!user?.permissions.includes(p),
      updateUser: setUser,
    }),
    [user, loading, adopt, qc],
  )
  return <Ctx.Provider value={value}>{children}</Ctx.Provider>
}

export function useAuth(): AuthState {
  const v = useContext(Ctx)
  if (!v) throw new Error('useAuth must be used inside AuthProvider')
  return v
}
