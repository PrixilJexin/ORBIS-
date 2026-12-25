import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, Route, Routes, useNavigate, useParams } from 'react-router-dom'
import { useFieldArray, useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { z } from 'zod'
import { api, post, put, qs } from '../lib/api'
import { useAuth } from '../auth/AuthContext'
import { useAction } from '../lib/hooks'
import { date, isoDay, label, money, qty } from '../lib/format'
import type { Page, Requisition, RequisitionSummary, Supplier, HistoryItem } from '../lib/types'
import { Button, Card, DL, Empty, Field, Input, Modal, PageHeader, Pager, Select, StatusBadge, Table, Td, Textarea, Alert } from '../components/ui'
import { decimal, plain } from '../lib/validation'
import { BudgetHint } from '../components/BudgetHint'
import { Attachments, ApprovalTrail, CommentDialog, Comments, ErrorLine, History, QueryState } from '../components/Shared'


const lineSchema = z.object({
  description: z.string().min(1, 'Required').max(300),
  sku: z.string().max(64).optional(),
  quantity: decimal('Quantity').refine((v) => Number(v) > 0, 'Must be greater than 0'),
  unit: z.string().min(1, 'Required').max(16),
  estimatedUnitCost: decimal('Cost'),
})
const schema = z.object({
  department: z.string().min(1, 'Required').max(100),
  priority: z.enum(['LOW', 'MEDIUM', 'HIGH', 'URGENT']),
  requiredDate: z.string().min(1, 'Required'),
  justification: z.string().min(1, 'Required').max(4000),
  lines: z.array(lineSchema).min(1, 'Add at least one line'),
})
type Form = z.infer<typeof schema>

function RequisitionForm({ initial, onClose, onSaved }: { initial?: Requisition; onClose: () => void; onSaved: (r: Requisition) => void }) {
  const f = useForm<Form>({
    resolver: zodResolver(schema),
    defaultValues: initial
      ? { department: initial.department ?? '', priority: initial.priority as Form['priority'], requiredDate: initial.requiredDate ?? '', justification: initial.justification ?? '', lines: initial.lines.map((l) => ({ description: l.description, sku: l.sku ?? '', quantity: plain(l.quantity), unit: l.unit ?? '', estimatedUnitCost: plain(l.estimatedUnitCost) })) }
      : { priority: 'MEDIUM', lines: [{ description: '', quantity: '1', unit: 'pcs', estimatedUnitCost: '0' }] },
  })
  const lines = useFieldArray({ control: f.control, name: 'lines' })
  const save = useAction(
    (v: Form) => {
      const body = { ...v, lines: v.lines.map((l) => ({ ...l, sku: l.sku || null })) }
      return initial ? put<Requisition>(`/api/v1/requisitions/${initial.id}`, body) : post<Requisition>('/api/v1/requisitions', body)
    },
    [['requisitions']],
    onSaved,
  )
  const e = f.formState.errors
  return (
    <Modal open title={initial ? `Edit ${initial.number}` : 'New requisition'} onClose={onClose} wide>
      <form noValidate className="space-y-3" onSubmit={f.handleSubmit((v) => save.mutate(v))}>
        <div className="grid gap-3 sm:grid-cols-3">
          <Field label="Department" error={e.department?.message}>{(id) => <Input id={id} {...f.register('department')} />}</Field>
          <Field label="Priority">{(id) => <Select id={id} {...f.register('priority')}>{['LOW', 'MEDIUM', 'HIGH', 'URGENT'].map((p) => <option key={p} value={p}>{label(p)}</option>)}</Select>}</Field>
          <Field label="Required by" error={e.requiredDate?.message}>{(id) => <Input id={id} type="date" min={isoDay()} {...f.register('requiredDate')} />}</Field>
        </div>
        <BudgetHint department={f.watch('department')} amount={(f.watch('lines') ?? []).reduce((s, l) => s + (Number(l.quantity) || 0) * (Number(l.estimatedUnitCost) || 0), 0)} />
        <Field label="Justification" error={e.justification?.message}>{(id) => <Textarea id={id} {...f.register('justification')} />}</Field>
        <fieldset className="space-y-2">
          <legend className="text-xs font-medium text-slate-700">Items</legend>
          {lines.fields.map((field, i) => (
            <div key={field.id} className="grid grid-cols-12 gap-2 rounded-md bg-slate-50 p-2">
              <Field className="col-span-12 sm:col-span-4" label="Description" error={e.lines?.[i]?.description?.message}>{(id) => <Input id={id} {...f.register(`lines.${i}.description`)} />}</Field>
              <Field className="col-span-6 sm:col-span-2" label="SKU">{(id) => <Input id={id} {...f.register(`lines.${i}.sku`)} />}</Field>
              <Field className="col-span-3 sm:col-span-2" label="Quantity" error={e.lines?.[i]?.quantity?.message}>{(id) => <Input id={id} inputMode="decimal" {...f.register(`lines.${i}.quantity`)} />}</Field>
              <Field className="col-span-3 sm:col-span-1" label="Unit" error={e.lines?.[i]?.unit?.message}>{(id) => <Input id={id} {...f.register(`lines.${i}.unit`)} />}</Field>
              <Field className="col-span-9 sm:col-span-2" label="Est. unit cost" error={e.lines?.[i]?.estimatedUnitCost?.message}>{(id) => <Input id={id} inputMode="decimal" {...f.register(`lines.${i}.estimatedUnitCost`)} />}</Field>
              <div className="col-span-3 flex items-end sm:col-span-1"><Button variant="ghost" aria-label={`Remove line ${i + 1}`} disabled={lines.fields.length === 1} onClick={() => lines.remove(i)}>✕</Button></div>
            </div>
          ))}
          {e.lines?.root?.message && <p role="alert" className="text-xs text-red-600">{e.lines.root.message}</p>}
          {typeof e.lines?.message === 'string' && <p role="alert" className="text-xs text-red-600">{e.lines.message}</p>}
          <Button variant="secondary" onClick={() => lines.append({ description: '', quantity: '1', unit: 'pcs', estimatedUnitCost: '0' })}>Add line</Button>
        </fieldset>
        <p className="text-xs text-slate-500">Totals are calculated by the server when you save.</p>
        <ErrorLine message={save.message} />
        <div className="flex justify-end gap-2"><Button variant="secondary" onClick={onClose}>Cancel</Button><Button type="submit" disabled={save.isPending}>Save draft</Button></div>
      </form>
    </Modal>
  )
}

function ConvertDialog({ r, onClose, onDone }: { r: Requisition; onClose: () => void; onDone: (poId: string) => void }) {
  const suppliers = useQuery({ queryKey: ['suppliers', 'active'], queryFn: () => api<Page<Supplier>>('/api/v1/suppliers?status=ACTIVE&size=100') })
  const [supplierId, setSupplierId] = useState('')
  const [expected, setExpected] = useState('')
  const [tax, setTax] = useState('19')
  const [address, setAddress] = useState('')
  const [terms, setTerms] = useState('')
  const convert = useAction(() => post<{ id: string }>(`/api/v1/requisitions/${r.id}/convert`, { supplierId, expectedDeliveryDate: expected || null, deliveryAddress: address || null, paymentTerms: terms || null, taxRate: tax }), [['requisitions'], ['purchase-orders']], (po) => onDone(po.id))
  return (
    <Modal open title={`Create purchase order from ${r.number}`} onClose={onClose}>
      <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); convert.mutate(undefined) }}>
        <Field label="Supplier">{(id) => <Select id={id} required value={supplierId} onChange={(e) => setSupplierId(e.target.value)}><option value="">Choose…</option>{suppliers.data?.items.map((s) => <option key={s.id} value={s.id}>{s.code} – {s.legalName}</option>)}</Select>}</Field>
        <div className="grid grid-cols-2 gap-3">
          <Field label="Expected delivery">{(id) => <Input id={id} type="date" value={expected} onChange={(e) => setExpected(e.target.value)} />}</Field>
          <Field label="Tax rate (%)">{(id) => <Input id={id} inputMode="decimal" value={tax} onChange={(e) => setTax(e.target.value)} />}</Field>
        </div>
        <Field label="Delivery address">{(id) => <Input id={id} value={address} onChange={(e) => setAddress(e.target.value)} />}</Field>
        <Field label="Payment terms">{(id) => <Input id={id} value={terms} onChange={(e) => setTerms(e.target.value)} />}</Field>
        <ErrorLine message={convert.message} />
        <div className="flex justify-end gap-2"><Button variant="secondary" onClick={onClose}>Cancel</Button><Button type="submit" disabled={!supplierId || convert.isPending}>Create purchase order</Button></div>
      </form>
    </Modal>
  )
}

function Detail() {
  const { id = '' } = useParams()
  const { can, user } = useAuth()
  const nav = useNavigate()
  const q = useQuery({ queryKey: ['requisitions', id], queryFn: () => api<Requisition>(`/api/v1/requisitions/${id}`) })
  const hist = useQuery({ queryKey: ['requisitions', id, 'history'], queryFn: () => api<HistoryItem[]>(`/api/v1/requisitions/${id}/history`) })
  const [editing, setEditing] = useState(false)
  const [converting, setConverting] = useState(false)
  const [dlg, setDlg] = useState<'reject' | 'request-info' | null>(null)
  const inv = [['requisitions'], ['approvals'], ['notifications'], ['purchase-orders']]
  const act = useAction((p: { path: string; body?: unknown }) => post(`/api/v1/requisitions/${id}/${p.path}`, p.body), inv, () => setDlg(null))
  const r = q.data
  const mine = r?.requesterId === user?.id
  return (
    <QueryState q={q}>
      {r && (
        <>
          <PageHeader title={r.number} subtitle={`Requested by ${r.requesterName}`} actions={
            <>
              <StatusBadge status={r.status} />
              {r.status === 'DRAFT' && can('REQ_CREATE') && mine && <>
                <Button variant="secondary" onClick={() => setEditing(true)}>Edit</Button>
                <Button disabled={act.isPending} onClick={() => act.mutate({ path: 'submit' })}>Submit for approval</Button>
              </>}
              {['DRAFT', 'SUBMITTED', 'UNDER_REVIEW'].includes(r.status) && can('REQ_CREATE') && mine && <Button variant="secondary" onClick={() => window.confirm('Cancel this requisition?') && act.mutate({ path: 'cancel' })}>Cancel</Button>}
              {['SUBMITTED', 'UNDER_REVIEW'].includes(r.status) && can('APPROVAL_DECIDE') && !mine && <>
                <Button disabled={act.isPending} onClick={() => act.mutate({ path: 'approve', body: { comment: '' } })}>Approve</Button>
                <Button variant="secondary" onClick={() => setDlg('request-info')}>Ask for info</Button>
                <Button variant="danger" onClick={() => setDlg('reject')}>Reject</Button>
              </>}
              {r.status === 'APPROVED' && can('PO_WRITE') && <Button onClick={() => setConverting(true)}>Create purchase order</Button>}
            </>
          } />
          <div className="space-y-4">
            <ErrorLine message={act.message} />
            {r.rejectionReason && <Alert tone="warning">Decision comment: {r.rejectionReason}</Alert>}
            <Card title="Details"><DL items={[['Department', r.department], ['Priority', label(r.priority)], ['Required by', date(r.requiredDate)], ['Estimated total', money(r.totalEstimate, r.currency)], ['Created', date(r.createdAt)], ['Justification', r.justification]]} /></Card>
            <Card title="Items">
              <Table head={['#', 'Description', 'SKU', 'Quantity', 'Est. unit cost', 'Line total']}>
                {r.lines.map((l) => <tr key={l.lineNo}><Td>{l.lineNo}</Td><Td>{l.description}</Td><Td>{l.sku ?? '–'}</Td><Td>{qty(l.quantity)} {l.unit}</Td><Td>{money(l.estimatedUnitCost, r.currency)}</Td><Td>{money(l.lineTotal, r.currency)}</Td></tr>)}
              </Table>
            </Card>
            <ApprovalTrail entityType="REQUISITION" entityId={r.id} />
            <Comments path={`/api/v1/requisitions/${id}/comments`} canWrite={can('REQ_READ')} />
            <Attachments ownerType="REQUISITION" ownerId={r.id} canWrite={can('REQ_CREATE') && mine && r.status === 'DRAFT'} />
            <Card title="History"><History items={hist.data} /></Card>
          </div>
          {editing && <RequisitionForm initial={r} onClose={() => setEditing(false)} onSaved={() => setEditing(false)} />}
          {converting && <ConvertDialog r={r} onClose={() => setConverting(false)} onDone={(poId) => nav(`/purchase-orders/${poId}`)} />}
          {dlg && <CommentDialog open title={dlg === 'reject' ? 'Reject requisition' : 'Request more information'} required confirmLabel={label(dlg)} busy={act.isPending} error={act.message} onClose={() => setDlg(null)} onSubmit={(comment) => act.mutate({ path: dlg, body: { comment } })} />}
        </>
      )}
    </QueryState>
  )
}

function List() {
  const { can } = useAuth()
  const nav = useNavigate()
  const [q, setQ] = useState('')
  const [status, setStatus] = useState('')
  const [page, setPage] = useState(0)
  const [creating, setCreating] = useState(false)
  const res = useQuery({ queryKey: ['requisitions', 'list', q, status, page], queryFn: () => api<Page<RequisitionSummary>>(`/api/v1/requisitions${qs({ q, status, page, size: 20 })}`) })
  return (
    <>
      <PageHeader title="Purchase requisitions" actions={can('REQ_CREATE') && <Button onClick={() => setCreating(true)}>New requisition</Button>} />
      <Card>
        <div className="mb-3 flex flex-wrap gap-3">
          <Input aria-label="Search requisitions" className="max-w-xs" placeholder="Search number or department…" value={q} onChange={(e) => { setQ(e.target.value); setPage(0) }} />
          <Select aria-label="Status" className="max-w-52" value={status} onChange={(e) => { setStatus(e.target.value); setPage(0) }}>
            <option value="">All statuses</option>
            {['DRAFT', 'SUBMITTED', 'UNDER_REVIEW', 'APPROVED', 'REJECTED', 'CANCELLED', 'CONVERTED_TO_PURCHASE_ORDER'].map((s) => <option key={s} value={s}>{label(s)}</option>)}
          </Select>
        </div>
        <QueryState q={res}>
          {!res.data?.items.length ? <Empty>No requisitions yet.</Empty> : (
            <Table head={['Number', 'Requester', 'Department', 'Priority', 'Required by', 'Estimate', 'Status']}>
              {res.data.items.map((r) => (
                <tr key={r.id}>
                  <Td><Link className="text-indigo-700 hover:underline" to={r.id}>{r.number}</Link></Td><Td>{r.requesterName}</Td><Td>{r.department ?? '–'}</Td><Td>{label(r.priority)}</Td><Td>{date(r.requiredDate)}</Td><Td>{money(r.totalEstimate, r.currency)}</Td><Td><StatusBadge status={r.status} /></Td>
                </tr>
              ))}
            </Table>
          )}
          <Pager page={res.data} onPage={setPage} />
        </QueryState>
      </Card>
      {creating && <RequisitionForm onClose={() => setCreating(false)} onSaved={(r) => nav(r.id)} />}
    </>
  )
}

export default function Requisitions() {
  return (
    <Routes>
      <Route index element={<List />} />
      <Route path=":id" element={<Detail />} />
    </Routes>
  )
}
