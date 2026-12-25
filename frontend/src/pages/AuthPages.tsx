import { useEffect, useRef, useState, type ReactNode } from 'react'
import { useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { z } from 'zod'
import { Link, Navigate, useNavigate, useSearchParams } from 'react-router-dom'
import { useAuth } from '../auth/AuthContext'
import { errorMessage, post } from '../lib/api'
import { Alert, Button, Field, Input } from '../components/ui'

function Shell({ title, children, footer }: { title: string; children: ReactNode; footer?: ReactNode }) {
  return (
    <div className="flex min-h-screen items-center justify-center bg-slate-50 p-4">
      <div className="w-full max-w-sm rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
        <p className="text-lg font-bold tracking-tight text-indigo-700">ORBIS</p>
        <h1 className="mb-4 mt-1 text-xl font-semibold">{title}</h1>
        {children}
        {footer && <p className="mt-4 text-center text-sm text-slate-500">{footer}</p>}
      </div>
    </div>
  )
}

const password = z.string().min(12, 'Use at least 12 characters').max(128)

const loginSchema = z.object({ email: z.email('Enter a valid e-mail address'), password: z.string().min(1, 'Enter your password') })
type LoginForm = z.infer<typeof loginSchema>

function MfaStep({ challenge, onRestart }: { challenge: string; onRestart: () => void }) {
  const { completeMfa } = useAuth()
  const nav = useNavigate()
  const [code, setCode] = useState('')
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  return (
    <Shell title="Two-step sign-in" footer={<button type="button" className="text-indigo-700 hover:underline" onClick={onRestart}>Use a different account</button>}>
      <form
        className="space-y-3"
        noValidate
        onSubmit={async (e) => {
          e.preventDefault()
          setError(null)
          setBusy(true)
          try {
            await completeMfa(challenge, code.trim())
            nav('/')
          } catch (err) {
            setError(errorMessage(err))
          } finally {
            setBusy(false)
          }
        }}
      >
        <p className="text-sm text-slate-600">Enter the 6-digit code from your authenticator app, or one of your recovery codes.</p>
        <Field label="Code">{(id) => <Input id={id} autoComplete="one-time-code" inputMode="text" autoFocus value={code} onChange={(e) => setCode(e.target.value)} />}</Field>
        {error && <Alert>{error}</Alert>}
        <Button type="submit" className="w-full" disabled={busy || code.trim().length < 6}>{busy ? 'Checking…' : 'Verify'}</Button>
      </form>
    </Shell>
  )
}

export function LoginPage() {
  const { user, login } = useAuth()
  const nav = useNavigate()
  const [error, setError] = useState<string | null>(null)
  const [challenge, setChallenge] = useState<string | null>(null)
  const f = useForm<LoginForm>({ resolver: zodResolver(loginSchema) })
  if (user) return <Navigate to="/" replace />
  if (challenge) return <MfaStep challenge={challenge} onRestart={() => { setChallenge(null); f.reset() }} />
  return (
    <Shell title="Sign in" footer={<>New organization? <Link className="text-indigo-700 hover:underline" to="/register">Create an account</Link></>}>
      <form
        className="space-y-3"
        noValidate
        onSubmit={f.handleSubmit(async (v) => {
          setError(null)
          try {
            const r = await login(v.email, v.password)
            if (r.mfaChallenge) setChallenge(r.mfaChallenge)
            else nav('/')
          } catch (e) {
            setError(errorMessage(e))
          }
        })}
      >
        <Field label="E-mail" error={f.formState.errors.email?.message}>{(id) => <Input id={id} type="email" autoComplete="username" {...f.register('email')} />}</Field>
        <Field label="Password" error={f.formState.errors.password?.message}>{(id) => <Input id={id} type="password" autoComplete="current-password" {...f.register('password')} />}</Field>
        <p className="text-right text-sm"><Link className="text-indigo-700 hover:underline" to="/forgot-password">Forgot your password?</Link></p>
        {error && <Alert>{error}</Alert>}
        <Button type="submit" className="w-full" disabled={f.formState.isSubmitting}>{f.formState.isSubmitting ? 'Signing in…' : 'Sign in'}</Button>
      </form>
    </Shell>
  )
}

const registerSchema = z.object({
  organizationName: z.string().min(1, 'Required').max(200),
  country: z.string().regex(/^[A-Za-z]{2}$/, 'Use a 2-letter country code, e.g. DE'),
  fullName: z.string().min(1, 'Required').max(200),
  email: z.email('Enter a valid e-mail address'),
  password,
})
type RegisterForm = z.infer<typeof registerSchema>

export function RegisterPage() {
  const { user, register } = useAuth()
  const nav = useNavigate()
  const [error, setError] = useState<string | null>(null)
  const f = useForm<RegisterForm>({ resolver: zodResolver(registerSchema), defaultValues: { country: 'DE' } })
  if (user) return <Navigate to="/" replace />
  const e = f.formState.errors
  return (
    <Shell title="Create your organization" footer={<>Already registered? <Link className="text-indigo-700 hover:underline" to="/login">Sign in</Link></>}>
      <form
        className="space-y-3"
        noValidate
        onSubmit={f.handleSubmit(async (v) => {
          setError(null)
          try {
            await register({ ...v, country: v.country.toUpperCase() })
            nav('/')
          } catch (err) {
            setError(errorMessage(err))
          }
        })}
      >
        <Field label="Organization name" error={e.organizationName?.message}>{(id) => <Input id={id} {...f.register('organizationName')} />}</Field>
        <Field label="Country (ISO code)" error={e.country?.message}>{(id) => <Input id={id} maxLength={2} {...f.register('country')} />}</Field>
        <Field label="Your name" error={e.fullName?.message}>{(id) => <Input id={id} autoComplete="name" {...f.register('fullName')} />}</Field>
        <Field label="E-mail" error={e.email?.message}>{(id) => <Input id={id} type="email" autoComplete="username" {...f.register('email')} />}</Field>
        <Field label="Password" hint="At least 12 characters" error={e.password?.message}>{(id) => <Input id={id} type="password" autoComplete="new-password" {...f.register('password')} />}</Field>
        {error && <Alert>{error}</Alert>}
        <Button type="submit" className="w-full" disabled={f.formState.isSubmitting}>Create organization</Button>
      </form>
    </Shell>
  )
}

const inviteSchema = z.object({ fullName: z.string().min(1, 'Required').max(200), password })
type InviteForm = z.infer<typeof inviteSchema>

export function AcceptInvitationPage() {
  const { acceptInvitation } = useAuth()
  const [params] = useSearchParams()
  const token = params.get('token') ?? ''
  const nav = useNavigate()
  const [error, setError] = useState<string | null>(null)
  const f = useForm<InviteForm>({ resolver: zodResolver(inviteSchema) })
  return (
    <Shell title="Accept invitation">
      {!token && <Alert>This invitation link is incomplete. Ask your administrator to send a new one.</Alert>}
      <form
        className="space-y-3"
        noValidate
        onSubmit={f.handleSubmit(async (v) => {
          setError(null)
          try {
            await acceptInvitation({ token, ...v })
            nav('/')
          } catch (err) {
            setError(errorMessage(err))
          }
        })}
      >
        <Field label="Your name" error={f.formState.errors.fullName?.message}>{(id) => <Input id={id} {...f.register('fullName')} />}</Field>
        <Field label="Choose a password" hint="At least 12 characters" error={f.formState.errors.password?.message}>{(id) => <Input id={id} type="password" autoComplete="new-password" {...f.register('password')} />}</Field>
        {error && <Alert>{error}</Alert>}
        <Button type="submit" className="w-full" disabled={!token || f.formState.isSubmitting}>Join organization</Button>
      </form>
    </Shell>
  )
}

const forgotSchema = z.object({ email: z.email('Enter a valid e-mail address') })

export function ForgotPasswordPage() {
  const [sent, setSent] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)
  const f = useForm<z.infer<typeof forgotSchema>>({ resolver: zodResolver(forgotSchema) })
  return (
    <Shell title="Reset your password" footer={<Link className="text-indigo-700 hover:underline" to="/login">Back to sign in</Link>}>
      {sent ? (
        <Alert tone="success">If an account exists for {sent}, we have sent it a link to choose a new password. The link expires in one hour.</Alert>
      ) : (
        <form
          className="space-y-3"
          noValidate
          onSubmit={f.handleSubmit(async (v) => {
            setError(null)
            try {
              await post('/api/v1/auth/forgot-password', { email: v.email })
              setSent(v.email)
            } catch (e) {
              setError(errorMessage(e))
            }
          })}
        >
          <Field label="E-mail" error={f.formState.errors.email?.message}>{(id) => <Input id={id} type="email" autoComplete="username" {...f.register('email')} />}</Field>
          {error && <Alert>{error}</Alert>}
          <Button type="submit" className="w-full" disabled={f.formState.isSubmitting}>Send reset link</Button>
        </form>
      )}
    </Shell>
  )
}

const resetSchema = z.object({ password, confirm: z.string() }).refine((v) => v.password === v.confirm, { message: 'The passwords do not match', path: ['confirm'] })

export function ResetPasswordPage() {
  const [params] = useSearchParams()
  const token = params.get('token') ?? ''
  const [done, setDone] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const f = useForm<z.infer<typeof resetSchema>>({ resolver: zodResolver(resetSchema) })
  return (
    <Shell title="Choose a new password" footer={<Link className="text-indigo-700 hover:underline" to="/login">Back to sign in</Link>}>
      {!token && <Alert>This reset link is incomplete. Request a new one from the sign-in page.</Alert>}
      {done ? (
        <Alert tone="success">Your password was changed and all your sessions were signed out. <Link className="font-medium underline" to="/login">Sign in</Link> with the new password.</Alert>
      ) : (
        <form
          className="space-y-3"
          noValidate
          onSubmit={f.handleSubmit(async (v) => {
            setError(null)
            try {
              await post('/api/v1/auth/reset-password', { token, password: v.password })
              setDone(true)
            } catch (e) {
              setError(errorMessage(e))
            }
          })}
        >
          <Field label="New password" hint="At least 12 characters" error={f.formState.errors.password?.message}>{(id) => <Input id={id} type="password" autoComplete="new-password" {...f.register('password')} />}</Field>
          <Field label="Repeat the new password" error={f.formState.errors.confirm?.message}>{(id) => <Input id={id} type="password" autoComplete="new-password" {...f.register('confirm')} />}</Field>
          {error && <Alert>{error}</Alert>}
          <Button type="submit" className="w-full" disabled={!token || f.formState.isSubmitting}>Set new password</Button>
        </form>
      )}
    </Shell>
  )
}

export function VerifyEmailPage() {
  const [params] = useSearchParams()
  const token = params.get('token') ?? ''
  const { user, updateUser } = useAuth()
  const [state, setState] = useState<'pending' | 'ok' | 'error'>(token ? 'pending' : 'error')
  const [error, setError] = useState<string>('This confirmation link is incomplete.')
  const started = useRef(false)
  useEffect(() => {
    if (!token || started.current) return
    started.current = true   // a token works once: never submit it twice (React strict mode runs effects twice)
    post('/api/v1/auth/verify-email', { token })
      .then(() => setState('ok'))
      .catch((e) => { setError(errorMessage(e)); setState('error') })
  }, [token])
  useEffect(() => {
    if (state === 'ok' && user && !user.emailVerified) updateUser({ ...user, emailVerified: true })
  }, [state, user, updateUser])
  return (
    <Shell title="Confirm e-mail address" footer={<Link className="text-indigo-700 hover:underline" to={user ? '/' : '/login'}>{user ? 'Go to ORBIS' : 'Sign in'}</Link>}>
      {state === 'pending' && <p className="text-sm text-slate-600">Confirming…</p>}
      {state === 'ok' && <Alert tone="success">Thank you, your e-mail address is confirmed.</Alert>}
      {state === 'error' && <Alert>{error} You can request a new link under My account.</Alert>}
    </Shell>
  )
}
