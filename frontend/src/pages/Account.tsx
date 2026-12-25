import { useEffect, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import QRCode from 'qrcode'
import { useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { z } from 'zod'
import { api, del, post, put } from '../lib/api'
import { useAuth } from '../auth/AuthContext'
import { useAction } from '../lib/hooks'
import { dateTime, describeDevice, label } from '../lib/format'
import type { SessionInfo, User } from '../lib/types'
import { Alert, Badge, Button, Card, DL, Field, Input, PageHeader } from '../components/ui'
import { ErrorLine } from '../components/Shared'

const schema = z
  .object({ currentPassword: z.string().min(1, 'Required'), newPassword: z.string().min(12, 'Use at least 12 characters').max(128), confirm: z.string() })
  .refine((v) => v.newPassword === v.confirm, { message: 'The passwords do not match', path: ['confirm'] })
type Form = z.infer<typeof schema>

function PasswordCard() {
  const [done, setDone] = useState(false)
  const f = useForm<Form>({ resolver: zodResolver(schema) })
  const change = useAction((v: Form) => post('/api/v1/auth/change-password', { currentPassword: v.currentPassword, newPassword: v.newPassword }), [], () => { setDone(true); f.reset() })
  const e = f.formState.errors
  return (
    <Card title="Change password">
      <form className="max-w-md space-y-3" noValidate onSubmit={f.handleSubmit((v) => { setDone(false); change.mutate(v) })}>
        <Field label="Current password" error={e.currentPassword?.message}>{(id) => <Input id={id} type="password" autoComplete="current-password" {...f.register('currentPassword')} />}</Field>
        <Field label="New password" hint="At least 12 characters" error={e.newPassword?.message}>{(id) => <Input id={id} type="password" autoComplete="new-password" {...f.register('newPassword')} />}</Field>
        <Field label="Repeat the new password" error={e.confirm?.message}>{(id) => <Input id={id} type="password" autoComplete="new-password" {...f.register('confirm')} />}</Field>
        <ErrorLine message={change.message} />
        {done && <Alert tone="success">Password changed. Your other sessions were signed out.</Alert>}
        <Button type="submit" disabled={change.isPending}>Change password</Button>
      </form>
    </Card>
  )
}

function RecoveryCodesList({ codes, onDone }: { codes: string[]; onDone: () => void }) {
  return (
    <div className="space-y-3">
      <Alert tone="warning">Save these recovery codes somewhere safe. Each works once if you lose your phone. They are shown only now.</Alert>
      <ul aria-label="Recovery codes" className="grid grid-cols-2 gap-1 rounded-md bg-slate-50 p-3 font-mono text-sm">{codes.map((c) => <li key={c}>{c}</li>)}</ul>
      <div className="flex gap-2">
        <Button variant="secondary" onClick={() => navigator.clipboard?.writeText(codes.join('\n'))}>Copy</Button>
        <Button onClick={onDone}>I have saved them</Button>
      </div>
    </div>
  )
}

function MfaCard({ user, onChange }: { user: User; onChange: () => Promise<void> }) {
  const [setup, setSetup] = useState<{ secret: string; otpauthUri: string } | null>(null)
  const [qr, setQr] = useState<string | null>(null)
  const [code, setCode] = useState('')
  const [password, setPassword] = useState('')
  const [codes, setCodes] = useState<string[] | null>(null)
  const [mode, setMode] = useState<'idle' | 'disable' | 'regenerate'>('idle')
  const status = useQuery({ queryKey: ['mfa'], enabled: user.mfaEnabled, queryFn: () => api<{ remainingRecoveryCodes: number }>('/api/v1/auth/mfa') })
  useEffect(() => {
    if (setup) QRCode.toDataURL(setup.otpauthUri, { margin: 1, width: 192 }).then(setQr).catch(() => setQr(null))
  }, [setup])
  const start = useAction(() => post<{ secret: string; otpauthUri: string }>('/api/v1/auth/mfa/setup'), [], (r) => { setSetup(r); setCode('') })
  const enable = useAction(() => post<{ codes: string[] }>('/api/v1/auth/mfa/enable', { code: code.trim() }), [['mfa']], (r) => { setCodes(r.codes); setSetup(null); setCode('') })
  const disable = useAction(() => post('/api/v1/auth/mfa/disable', { password, code: code.trim() }), [], async () => { setMode('idle'); setCode(''); setPassword(''); await onChange() })
  const regen = useAction(() => post<{ codes: string[] }>('/api/v1/auth/mfa/recovery-codes', { code: code.trim() }), [['mfa']], (r) => { setCodes(r.codes); setMode('idle'); setCode('') })

  if (codes) return <Card title="Two-step sign-in"><RecoveryCodesList codes={codes} onDone={() => { setCodes(null); void onChange() }} /></Card>
  return (
    <Card title="Two-step sign-in">
      {!user.mfaEnabled && !setup && (
        <div className="space-y-2">
          <p className="text-sm text-slate-600">Protect your account with a code from an authenticator app (Microsoft Authenticator, Google Authenticator, 1Password …) in addition to your password.</p>
          <Button disabled={start.isPending} onClick={() => start.mutate(undefined)}>Set up two-step sign-in</Button>
          <ErrorLine message={start.message} />
        </div>
      )}
      {!user.mfaEnabled && setup && (
        <form className="max-w-md space-y-3" onSubmit={(e) => { e.preventDefault(); enable.mutate(undefined) }}>
          <p className="text-sm text-slate-600">1. Scan this code with your authenticator app, or type the key in.</p>
          {qr && <img src={qr} alt="QR code for your authenticator app" width={192} height={192} className="rounded border border-slate-200" />}
          <p className="break-all font-mono text-sm" aria-label="Setup key">{setup.secret.replace(/(.{4})/g, '$1 ').trim()}</p>
          <Field label="2. Enter the 6-digit code it shows">{(id) => <Input id={id} inputMode="numeric" autoComplete="one-time-code" value={code} onChange={(e) => setCode(e.target.value)} />}</Field>
          <ErrorLine message={enable.message} />
          <div className="flex gap-2"><Button variant="secondary" onClick={() => setSetup(null)}>Cancel</Button><Button type="submit" disabled={enable.isPending || code.trim().length !== 6}>Turn on</Button></div>
        </form>
      )}
      {user.mfaEnabled && mode === 'idle' && (
        <div className="space-y-2">
          <p className="flex items-center gap-2 text-sm"><Badge tone="green">On</Badge> Sign-in asks for a code from your authenticator app.{status.data && ` ${status.data.remainingRecoveryCodes} recovery codes left.`}</p>
          <div className="flex gap-2">
            <Button variant="secondary" onClick={() => setMode('regenerate')}>New recovery codes</Button>
            <Button variant="secondary" onClick={() => setMode('disable')}>Turn off</Button>
          </div>
        </div>
      )}
      {user.mfaEnabled && mode !== 'idle' && (
        <form className="max-w-md space-y-3" onSubmit={(e) => { e.preventDefault(); if (mode === 'disable') disable.mutate(undefined); else regen.mutate(undefined) }}>
          {mode === 'disable' && <Field label="Password">{(id) => <Input id={id} type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} />}</Field>}
          <Field label="Authenticator or recovery code">{(id) => <Input id={id} autoComplete="one-time-code" value={code} onChange={(e) => setCode(e.target.value)} />}</Field>
          <ErrorLine message={mode === 'disable' ? disable.message : regen.message} />
          <div className="flex gap-2">
            <Button variant="secondary" onClick={() => { setMode('idle'); setCode(''); setPassword('') }}>Cancel</Button>
            <Button type="submit" disabled={disable.isPending || regen.isPending || code.trim().length < 6}>{mode === 'disable' ? 'Turn off two-step sign-in' : 'Create new codes'}</Button>
          </div>
        </form>
      )}
    </Card>
  )
}

function SessionsCard() {
  const { logout } = useAuth()
  const q = useQuery({ queryKey: ['sessions'], queryFn: () => api<SessionInfo[]>('/api/v1/auth/sessions') })
  const end = useAction((id: string) => del(`/api/v1/auth/sessions/${id}`), [['sessions']])
  const others = useAction(() => post<{ revoked: number }>('/api/v1/auth/sessions/revoke-others'), [['sessions']])
  const list = q.data ?? []
  return (
    <Card title="Signed-in devices" actions={list.length > 1 && <Button variant="secondary" disabled={others.isPending} onClick={() => window.confirm('Sign out on all other devices?') && others.mutate(undefined)}>Sign out all other devices</Button>}>
      {q.isError ? <ErrorLine message="Could not load your devices" /> : (
        <ul className="divide-y divide-slate-100">
          {list.map((s) => (
            <li key={s.id} className="flex flex-wrap items-center justify-between gap-2 py-2 text-sm">
              <span>
                <span className="font-medium">{describeDevice(s.userAgent)}</span> {s.current && <Badge tone="green">This device</Badge>}
                <span className="block text-xs text-slate-500">{s.ipAddress ?? 'unknown address'} · signed in {dateTime(s.createdAt)} · last active {dateTime(s.lastUsedAt)}</span>
              </span>
              {s.current
                ? <Button variant="ghost" onClick={() => void logout()}>Sign out this device</Button>
                : <Button variant="secondary" disabled={end.isPending} aria-label={`Sign out ${describeDevice(s.userAgent)}`} onClick={() => end.mutate(s.id)}>Sign out</Button>}
            </li>
          ))}
        </ul>
      )}
      {others.data && <p className="mt-2 text-sm text-slate-600">{others.data.revoked === 1 ? '1 device was' : `${others.data.revoked} devices were`} signed out.</p>}
      <ErrorLine message={end.message ?? others.message} />
    </Card>
  )
}

export default function Account() {
  const { user, updateUser } = useAuth()
  const [resent, setResent] = useState(false)
  const resend = useAction(() => post('/api/v1/auth/resend-verification'), [], () => setResent(true))
  const prefs = useAction((on: boolean) => put<User>('/api/v1/auth/me/preferences', { emailNotifications: on }), [], (u) => updateUser(u))
  const reload = async () => updateUser(await api<User>('/api/v1/auth/me'))
  if (!user) return null
  return (
    <>
      <PageHeader title="My account" />
      <div className="grid gap-4">
        <Card title="Profile">
          <DL items={[
            ['Name', user.fullName],
            ['E-mail', <span key="e" className="flex items-center gap-2">{user.email} {user.emailVerified ? <Badge tone="green">Confirmed</Badge> : <Badge tone="amber">Not confirmed</Badge>}</span>],
            ['Roles', user.roles.map(label).join(', ')],
          ]} />
          {!user.emailVerified && (
            <div className="mt-3 space-y-2">
              <Button variant="secondary" disabled={resend.isPending || resent} onClick={() => resend.mutate(undefined)}>{resent ? 'Link sent' : 'Send a new confirmation link'}</Button>
              <ErrorLine message={resend.message} />
            </div>
          )}
        </Card>
        <Card title="Notifications">
          <label className="flex items-center gap-2 text-sm">
            <input type="checkbox" checked={user.emailNotifications} disabled={prefs.isPending} onChange={(e) => prefs.mutate(e.target.checked)} />
            Also send my notifications (approval requests, decisions, escalations, alerts) by e-mail
          </label>
          <ErrorLine message={prefs.message} />
        </Card>
        <MfaCard user={user} onChange={reload} />
        <PasswordCard />
        <SessionsCard />
      </div>
    </>
  )
}
