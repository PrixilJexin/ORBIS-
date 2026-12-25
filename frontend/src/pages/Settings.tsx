import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useFieldArray, useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { z } from 'zod'
import { api, download, errorMessage, post, put } from '../lib/api'
import { useAuth } from '../auth/AuthContext'
import { useAction } from '../lib/hooks'
import { label } from '../lib/format'
import { plain } from '../lib/validation'
import { ROLES, type Organization, type Page, type Role, type User, type WorkflowBand } from '../lib/types'
import { Alert, Badge, Button, Card, Empty, Field, Input, Modal, PageHeader, Pager, Select, StatusBadge, Table, Td } from '../components/ui'
import { formatIban, isValidBic, isValidIban } from '../lib/iban'
import { ExchangeRatesCard } from '../components/ExchangeRates'
import { ErrorLine, QueryState } from '../components/Shared'

// ---------- organization ----------
const orgSchema = z.object({
  legalName: z.string().min(1, 'Required').max(200),
  country: z.string().regex(/^[A-Za-z]{2}$/, '2-letter code'),
  currency: z.string().regex(/^[A-Za-z]{3}$/, '3-letter code'),
  timeZone: z.string().min(1, 'Required').max(64),
  taxId: z.string().max(64).optional(),
  address: z.string().max(500).optional(),
  contactEmail: z.union([z.email('Invalid e-mail'), z.literal('')]).optional(),
  contactPhone: z.string().max(64).optional(),
  segregationOfDuties: z.boolean(),
  allowNegativeStock: z.boolean(),
  requireMfa: z.boolean(),
  budgetBlocking: z.boolean(),
  priceTolerancePercent: z.string().regex(/^(100|\d{1,2})(\.\d{1,2})?$/, 'Use 0–100'),
})
type OrgForm = z.infer<typeof orgSchema>

function OrganizationTab() {
  const { can } = useAuth()
  const q = useQuery({ queryKey: ['organization'], queryFn: () => api<Organization>('/api/v1/organization') })
  return (
    <div className="grid gap-4">
      <QueryState q={q}>{q.data && <OrgFormView org={q.data} canEdit={can('ORG_MANAGE')} />}</QueryState>
      {q.data && can('INVOICE_PAY') && <BankAccountCard org={q.data} canEdit={can('ORG_MANAGE')} />}
      {q.data && <ExchangeRatesCard base={q.data.currency} canEdit={can('ORG_MANAGE') || can('BUDGET_MANAGE')} />}
      {can('DATA_EXPORT') && <ExportCard />}
      {can('ORG_DELETE') && q.data && <DeleteOrgCard name={q.data.legalName} />}
    </div>
  )
}

function BankAccountCard({ org, canEdit }: { org: Organization; canEdit: boolean }) {
  const [iban, setIban] = useState(formatIban(org.iban))
  const [bic, setBic] = useState(org.bic ?? '')
  const save = useAction(() => put<Organization>('/api/v1/organization/bank-account', { iban: iban || null, bic: bic || null }), [['organization']])
  const ibanOk = !iban || isValidIban(iban)
  const bicOk = !bic || isValidBic(bic)
  return (
    <Card title="Bank account for supplier payments">
      <p className="mb-3 text-sm text-slate-600">Payment runs pay suppliers from this account. Changes are recorded in the audit log.</p>
      <form className="grid gap-3 sm:grid-cols-3" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
        <Field label="IBAN" error={ibanOk ? undefined : 'Not a valid IBAN (check the digits)'}>{(id) => <Input id={id} value={iban} disabled={!canEdit} autoComplete="off" onChange={(e) => setIban(e.target.value)} />}</Field>
        <Field label="BIC (optional)" error={bicOk ? undefined : '8 or 11 letters and digits'}>{(id) => <Input id={id} value={bic} disabled={!canEdit} maxLength={11} autoComplete="off" onChange={(e) => setBic(e.target.value)} />}</Field>
        {canEdit && <div className="flex items-end"><Button type="submit" disabled={!ibanOk || !bicOk || save.isPending}>Save bank account</Button></div>}
      </form>
      {save.isSuccess && <Alert tone="success">Bank account saved.</Alert>}
      <ErrorLine message={save.message} />
    </Card>
  )
}

function DeleteOrgCard({ name }: { name: string }) {
  const { logout } = useAuth()
  const [open, setOpen] = useState(false)
  const [confirmName, setConfirmName] = useState('')
  const [password, setPassword] = useState('')
  const del = useAction(() => post<{ purgeAfter: string }>('/api/v1/organization/deletion', { password, confirmName }), [], () => {
    // every session of the organization has just ended, this one included
    void logout()
  })
  const matches = confirmName.trim().toLowerCase() === name.trim().toLowerCase()
  return (
    <Card title="Delete organization">
      <p className="mb-3 text-sm text-slate-600">Deleting signs everyone out immediately. All data and documents are erased for good after 30 days; until then ORBIS support can restore the organization. Download an export first if you want to keep a copy.</p>
      <Button variant="danger" onClick={() => setOpen(true)}>Delete organization…</Button>
      {open && (
        <Modal open title="Delete this organization?" onClose={() => setOpen(false)}>
          <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); del.mutate(undefined) }}>
            <Alert tone="warning">Everyone in {name} loses access now. After 30 days nothing can be recovered.</Alert>
            <Field label={`Type the organization's name (${name})`}>{(id) => <Input id={id} value={confirmName} onChange={(e) => setConfirmName(e.target.value)} autoComplete="off" />}</Field>
            <Field label="Your password">{(id) => <Input id={id} type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" />}</Field>
            <ErrorLine message={del.message} />
            <div className="flex justify-end gap-2"><Button variant="secondary" onClick={() => setOpen(false)}>Cancel</Button><Button type="submit" variant="danger" disabled={!matches || !password || del.isPending}>Delete organization</Button></div>
          </form>
        </Modal>
      )}
    </Card>
  )
}

function ExportCard() {
  const [documents, setDocuments] = useState(true)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const run = async () => {
    setBusy(true)
    setError(null)
    try {
      await download(`/api/v1/organization/export?documents=${documents}`, 'orbis-export.zip')
    } catch (e) {
      setError(errorMessage(e))
    } finally {
      setBusy(false)
    }
  }
  return (
    <Card title="Export all data">
      <p className="mb-3 text-sm text-slate-600">Download a ZIP with everything your organization has stored: suppliers, requisitions, orders, receipts, stock, invoices, credit notes, approvals, users and the audit log as JSON, plus uploaded documents. Passwords and other secrets are never included.</p>
      <label className="mb-3 flex items-center gap-2 text-sm"><input type="checkbox" checked={documents} onChange={(e) => setDocuments(e.target.checked)} /> Include uploaded documents</label>
      <Button disabled={busy} onClick={() => void run()}>{busy ? 'Preparing export…' : 'Download export'}</Button>
      <ErrorLine message={error} />
    </Card>
  )
}
function OrgFormView({ org, canEdit }: { org: Organization; canEdit: boolean }) {
  const f = useForm<OrgForm>({ resolver: zodResolver(orgSchema), defaultValues: { ...org, priceTolerancePercent: plain(org.priceTolerancePercent), taxId: org.taxId ?? '', address: org.address ?? '', contactEmail: org.contactEmail ?? '', contactPhone: org.contactPhone ?? '' } })
  const [saved, setSaved] = useState(false)
  const save = useAction((v: OrgForm) => put('/api/v1/organization', { ...v, country: v.country.toUpperCase(), currency: v.currency.toUpperCase(), taxId: v.taxId || null, address: v.address || null, contactEmail: v.contactEmail || null, contactPhone: v.contactPhone || null }), [['organization']], () => setSaved(true))
  const e = f.formState.errors
  const txt = (name: keyof OrgForm, text: string, props: object = {}) => <Field label={text} error={e[name]?.message as string | undefined}>{(id) => <Input id={id} disabled={!canEdit} {...props} {...f.register(name as never)} />}</Field>
  return (
    <Card title="Organization profile">
      <form noValidate className="space-y-4" onSubmit={f.handleSubmit((v) => { setSaved(false); save.mutate(v) })}>
        <div className="grid gap-3 sm:grid-cols-2">
          {txt('legalName', 'Legal name')}{txt('taxId', 'Tax ID')}{txt('country', 'Country (ISO)', { maxLength: 2 })}{txt('currency', 'Currency (ISO)', { maxLength: 3 })}
          {txt('timeZone', 'Time zone')}{txt('address', 'Address')}{txt('contactEmail', 'Contact e-mail', { type: 'email' })}{txt('contactPhone', 'Contact phone')}
        </div>
        <fieldset className="space-y-2 rounded-md border border-slate-200 p-3">
          <legend className="px-1 text-xs font-medium text-slate-700">Controls</legend>
          <label className="flex items-start gap-2 text-sm"><input type="checkbox" disabled={!canEdit} {...f.register('segregationOfDuties')} /><span><strong>Segregation of duties</strong> – the person who submits a record cannot approve it.</span></label>
          <label className="flex items-start gap-2 text-sm"><input type="checkbox" disabled={!canEdit} {...f.register('allowNegativeStock')} /><span><strong>Allow negative stock</strong> – let consumption exceed on-hand quantity.</span></label>
          <label className="flex items-start gap-2 text-sm"><input type="checkbox" disabled={!canEdit} {...f.register('requireMfa')} /><span><strong>Require two-step sign-in</strong> – every user must set up an authenticator app before they can use ORBIS.</span></label>
          <label className="flex items-start gap-2 text-sm"><input type="checkbox" disabled={!canEdit} {...f.register('budgetBlocking')} /><span><strong>Block spending over budget</strong> – refuse requisitions, orders and invoices without an order that exceed their department's budget, instead of only warning finance.</span></label>
          {txt('priceTolerancePercent', 'Invoice price tolerance (%)', { inputMode: 'decimal' })}
        </fieldset>
        <ErrorLine message={save.message} />
        {saved && <Alert tone="success">Saved.</Alert>}
        {canEdit && <Button type="submit" disabled={save.isPending}>Save changes</Button>}
      </form>
    </Card>
  )
}

// ---------- users ----------
function InviteDialog({ onClose }: { onClose: () => void }) {
  const [email, setEmail] = useState('')
  const [role, setRole] = useState<Role>('EMPLOYEE')
  const [link, setLink] = useState<string | null>(null)
  const [mailed, setMailed] = useState(false)
  const inv = useAction(() => post<{ token: string | null }>('/api/v1/organization/invitations', { email, role }), [['users']], (r) => {
    if (r.token) setLink(`${window.location.origin}/accept-invitation?token=${encodeURIComponent(r.token)}`)
    else setMailed(true)
  })
  return (
    <Modal open title="Invite a colleague" onClose={onClose}>
      {mailed ? (
        <div className="space-y-3">
          <Alert tone="success">Invitation sent to {email}. The link in the e-mail is valid for 7 days.</Alert>
          <div className="flex justify-end"><Button onClick={onClose}>Done</Button></div>
        </div>
      ) : link ? (
        <div className="space-y-3">
          <Alert tone="success">Invitation created for {email}. E-mail delivery is not configured, so share this one-time link yourself. It is shown only now.</Alert>
          <Input readOnly aria-label="Invitation link" value={link} onFocus={(e) => e.target.select()} />
          <div className="flex justify-end gap-2"><Button variant="secondary" onClick={() => navigator.clipboard?.writeText(link)}>Copy link</Button><Button onClick={onClose}>Done</Button></div>
        </div>
      ) : (
        <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); inv.mutate(undefined) }}>
          <Field label="E-mail">{(id) => <Input id={id} type="email" required value={email} onChange={(e) => setEmail(e.target.value)} />}</Field>
          <Field label="Role">{(id) => <Select id={id} value={role} onChange={(e) => setRole(e.target.value as Role)}>{ROLES.map((r) => <option key={r} value={r}>{label(r)}</option>)}</Select>}</Field>
          <ErrorLine message={inv.message} />
          <div className="flex justify-end gap-2"><Button variant="secondary" onClick={onClose}>Cancel</Button><Button type="submit" disabled={!email || inv.isPending}>Create invitation</Button></div>
        </form>
      )}
    </Modal>
  )
}

function RolesDialog({ u, onClose }: { u: User; onClose: () => void }) {
  const [sel, setSel] = useState<Set<Role>>(new Set(u.roles))
  const save = useAction(() => put(`/api/v1/users/${u.id}/roles`, { roles: [...sel] }), [['users']], onClose)
  return (
    <Modal open title={`Roles for ${u.fullName}`} onClose={onClose}>
      <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
        {ROLES.map((r) => <label key={r} className="flex items-center gap-2 text-sm"><input type="checkbox" checked={sel.has(r)} onChange={(e) => setSel((s) => { const n = new Set(s); if (e.target.checked) n.add(r); else n.delete(r); return n })} />{label(r)}</label>)}
        <ErrorLine message={save.message} />
        <div className="flex justify-end gap-2"><Button variant="secondary" onClick={onClose}>Cancel</Button><Button type="submit" disabled={!sel.size || save.isPending}>Save roles</Button></div>
      </form>
    </Modal>
  )
}

function UsersTab() {
  const { can, user: me } = useAuth()
  const [page, setPage] = useState(0)
  const [inviting, setInviting] = useState(false)
  const [editing, setEditing] = useState<User | null>(null)
  const res = useQuery({ queryKey: ['users', page], queryFn: () => api<Page<User>>(`/api/v1/users?page=${page}&size=20`) })
  const status = useAction((v: { id: string; status: string }) => put(`/api/v1/users/${v.id}/status`, { status: v.status }), [['users']])
  const erase = useAction((id: string) => post(`/api/v1/users/${id}/erase`), [['users']])
  const erased = (u: User) => u.email.endsWith('@erased.invalid')
  return (
    <Card title="Team members" actions={can('USER_INVITE') && <Button onClick={() => setInviting(true)}>Invite user</Button>}>
      <ErrorLine message={status.message ?? erase.message} />
      <QueryState q={res}>
        {!res.data?.items.length ? <Empty>No users.</Empty> : (
          <Table head={['Name', 'E-mail', 'Roles', 'Status', '']}>
            {res.data.items.map((u) => (
              <tr key={u.id}>
                <Td>{u.fullName}{u.id === me?.id && <Badge>You</Badge>}</Td><Td>{u.email}</Td><Td>{u.roles.map(label).join(', ')}</Td><Td><StatusBadge status={u.status} /></Td>
                <Td className="space-x-1 text-right">{can('USER_ROLE_MANAGE') && u.id !== me?.id && !erased(u) && <>
                  <Button variant="ghost" onClick={() => setEditing(u)}>Roles</Button>
                  <Button variant="ghost" onClick={() => status.mutate({ id: u.id, status: u.status === 'DISABLED' ? 'ACTIVE' : 'DISABLED' })}>{u.status === 'DISABLED' ? 'Enable' : 'Disable'}</Button>
                </>}
                {can('USER_ERASE') && u.status === 'DISABLED' && !erased(u) && <Button variant="ghost" aria-label={`Erase personal data of ${u.fullName}`} onClick={() => window.confirm(`Erase the name and e-mail of ${u.fullName} for good? Their orders, invoices and approvals stay, shown as "Former user". This cannot be undone.`) && erase.mutate(u.id)}>Erase data</Button>}
                {erased(u) && <span className="text-xs text-slate-500">Data erased</span>}</Td>
              </tr>
            ))}
          </Table>
        )}
        <Pager page={res.data} onPage={setPage} />
      </QueryState>
      {inviting && <InviteDialog onClose={() => setInviting(false)} />}
      {editing && <RolesDialog u={editing} onClose={() => setEditing(null)} />}
    </Card>
  )
}

// ---------- workflow ----------
const wfSchema = z.object({
  bands: z.array(z.object({
    name: z.string().min(1, 'Required').max(100),
    minAmount: z.string().regex(/^\d{1,15}(\.\d{1,2})?$/, 'Use a number like 1000'),
    steps: z.array(z.object({ role: z.enum(ROLES as [Role, ...Role[]]), deadlineHours: z.coerce.number().int().min(1).max(720) })).min(1, 'Add a step'),
  })).min(1, 'Add a band'),
})
type WfForm = z.input<typeof wfSchema>

function WorkflowEditor({ entityType, initial }: { entityType: string; initial: WorkflowBand[] }) {
  const f = useForm<WfForm, unknown, z.output<typeof wfSchema>>({ resolver: zodResolver(wfSchema), defaultValues: { bands: initial } })
  const bands = useFieldArray({ control: f.control, name: 'bands' })
  const [saved, setSaved] = useState(false)
  const save = useAction((v: z.output<typeof wfSchema>) => put('/api/v1/workflow/definitions', { entityType, bands: v.bands }), [['workflow']], () => setSaved(true))
  const e = f.formState.errors
  return (
    <form noValidate className="space-y-3" onSubmit={f.handleSubmit((v) => { setSaved(false); save.mutate(v) })}>
      <p className="text-sm text-slate-600">The band with the highest minimum amount that does not exceed the record amount applies. Steps run in order; each step needs one person with that role.</p>
      {bands.fields.map((b, i) => (
        <Card key={b.id} title={`Band ${i + 1}`} actions={<Button variant="ghost" disabled={bands.fields.length === 1} onClick={() => bands.remove(i)}>Remove band</Button>}>
          <div className="mb-3 grid gap-3 sm:grid-cols-2">
            <Field label="Name" error={e.bands?.[i]?.name?.message}>{(id) => <Input id={id} {...f.register(`bands.${i}.name`)} />}</Field>
            <Field label="From amount" error={e.bands?.[i]?.minAmount?.message}>{(id) => <Input id={id} inputMode="decimal" {...f.register(`bands.${i}.minAmount`)} />}</Field>
          </div>
          <Steps control={f.control} register={f.register} i={i} />
        </Card>
      ))}
      <div className="flex gap-2"><Button variant="secondary" onClick={() => bands.append({ name: '', minAmount: '0', steps: [{ role: 'DEPARTMENT_MANAGER', deadlineHours: 48 }] })}>Add band</Button></div>
      <ErrorLine message={save.message} />
      {saved && <Alert tone="success">Workflow saved. It applies to records submitted from now on; approvals already in progress are unchanged.</Alert>}
      <Button type="submit" disabled={save.isPending}>Save workflow</Button>
    </form>
  )
}
function Steps({ control, register, i }: { control: ReturnType<typeof useForm<WfForm, unknown, z.output<typeof wfSchema>>>['control']; register: ReturnType<typeof useForm<WfForm, unknown, z.output<typeof wfSchema>>>['register']; i: number }) {
  const steps = useFieldArray({ control, name: `bands.${i}.steps` })
  return (
    <div className="space-y-2">
      {steps.fields.map((s, j) => (
        <div key={s.id} className="flex flex-wrap items-end gap-2">
          <span className="pb-2 text-sm text-slate-500">Step {j + 1}</span>
          <Field label="Role">{(id) => <Select id={id} {...register(`bands.${i}.steps.${j}.role`)}>{ROLES.map((r) => <option key={r} value={r}>{label(r)}</option>)}</Select>}</Field>
          <Field label="Deadline (hours)">{(id) => <Input id={id} type="number" min={1} max={720} className="w-28" {...register(`bands.${i}.steps.${j}.deadlineHours`)} />}</Field>
          <Button variant="ghost" aria-label={`Remove step ${j + 1}`} disabled={steps.fields.length === 1} onClick={() => steps.remove(j)}>✕</Button>
        </div>
      ))}
      <Button variant="secondary" onClick={() => steps.append({ role: 'FINANCE_MANAGER', deadlineHours: 48 })}>Add step</Button>
    </div>
  )
}

function WorkflowTab() {
  const [entity, setEntity] = useState('REQUISITION')
  const q = useQuery({ queryKey: ['workflow', entity], queryFn: () => api<{ bands: WorkflowBand[] }>(`/api/v1/workflow/definitions?entityType=${entity}`) })
  return (
    <div className="space-y-4">
      <Field label="Record type" className="max-w-xs">{(id) => <Select id={id} value={entity} onChange={(e) => setEntity(e.target.value)}>{['REQUISITION', 'PURCHASE_ORDER', 'INVOICE'].map((t) => <option key={t} value={t}>{label(t)}</option>)}</Select>}</Field>
      <QueryState q={q}>{q.data && <WorkflowEditor key={entity + JSON.stringify(q.data.bands)} entityType={entity} initial={q.data.bands.map((b) => ({ ...b, minAmount: String(b.minAmount) }))} />}</QueryState>
    </div>
  )
}

const TITLES = { organization: 'Organization', users: 'Users & roles', workflow: 'Approval workflows' } as const
export default function Settings({ tab }: { tab: keyof typeof TITLES }) {
  return (
    <>
      <PageHeader title={TITLES[tab]} />
      {tab === 'organization' && <OrganizationTab />}
      {tab === 'users' && <UsersTab />}
      {tab === 'workflow' && <WorkflowTab />}
    </>
  )
}
