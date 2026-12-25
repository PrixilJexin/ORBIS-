import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, Navigate, Route, Routes, useNavigate, useParams } from 'react-router-dom'
import { useFieldArray, useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { z } from 'zod'
import { api, post, put, qs } from '../lib/api'
import { useAuth } from '../auth/AuthContext'
import { useAction } from '../lib/hooks'
import { date, isoDay, label, money, qty } from '../lib/format'
import type { HistoryItem, Invoice, InvoiceSummary, MatchView, Page, PurchaseOrder, PurchaseOrderSummary } from '../lib/types'
import { Alert, Badge, Button, Card, DL, Empty, Field, Input, Modal, PageHeader, Pager, Select, StatusBadge, Table, Td, Textarea } from '../components/ui'
import { ApprovalTrail, Attachments, CommentDialog, ErrorLine, History, QueryState } from '../components/Shared'
import { decimal, plain } from '../lib/validation'
import { CreditNotesPanel } from '../components/CreditNotes'
import type { CreditNote } from '../lib/types'

const schema = z.object({
  purchaseOrderId: z.string().min(1, 'Choose a purchase order'),
  supplierInvoiceNumber: z.string().min(1, 'Required').max(64),
  invoiceDate: z.string().min(1, 'Required'),
  dueDate: z.string().min(1, 'Required'),
  declaredTotal: z.string().regex(/^\d{1,17}(\.\d{1,2})?$/, 'Total: use a number like 119.00 (max 2 decimals)'),
  notes: z.string().max(1000).optional(),
  lines: z.array(z.object({
    poLineId: z.string().min(1),
    description: z.string().min(1, 'Required').max(300),
    quantity: decimal('Quantity').refine((v) => Number(v) > 0, 'Must be greater than 0'),
    unitPrice: decimal('Price'),
    taxRate: z.string().regex(/^(100|\d{1,2})(\.\d{1,2})?$/, 'Use 0–100, max 2 decimals'),
  })).min(1, 'Add at least one line'),
})
type Form = z.infer<typeof schema>

function InvoiceForm({ initial, onClose, onSaved }: { initial?: Invoice; onClose: () => void; onSaved: (i: Invoice) => void }) {
  const orders = useQuery({ queryKey: ['purchase-orders', 'invoiceable'], queryFn: async () => {
    const r = await Promise.all(['SENT', 'PARTIALLY_RECEIVED', 'FULLY_RECEIVED', 'CLOSED'].map((s) => api<Page<PurchaseOrderSummary>>(`/api/v1/purchase-orders?status=${s}&size=100`)))
    return r.flatMap((p) => p.items)
  } })
  const f = useForm<Form>({
    resolver: zodResolver(schema),
    defaultValues: initial
      ? { purchaseOrderId: initial.purchaseOrderId, supplierInvoiceNumber: initial.supplierInvoiceNumber, invoiceDate: initial.invoiceDate, dueDate: initial.dueDate, declaredTotal: plain(initial.declaredTotal), notes: initial.notes ?? '', lines: initial.lines.map((l) => ({ poLineId: l.poLineId, description: l.description, quantity: plain(l.quantity), unitPrice: plain(l.unitPrice), taxRate: plain(l.taxRate) })) }
      : { invoiceDate: isoDay(), dueDate: isoDay(30), declaredTotal: '0', lines: [] },
  })
  const lines = useFieldArray({ control: f.control, name: 'lines' })
  const [loadErr, setLoadErr] = useState<string | null>(null)
  const poId = f.watch('purchaseOrderId')
  const loadLines = async (id: string) => {
    setLoadErr(null)
    f.setValue('purchaseOrderId', id)
    if (!id) return lines.replace([])
    try {
      const po = await api<PurchaseOrder>(`/api/v1/purchase-orders/${id}`)
      lines.replace(po.lines.map((l) => ({ poLineId: l.id, description: l.description, quantity: plain(l.quantity), unitPrice: plain(l.unitPrice), taxRate: plain(l.taxRate) })))
    } catch (e) {
      setLoadErr(e instanceof Error ? e.message : 'Could not load the order')
    }
  }
  const save = useAction((v: Form) => {
    const body = { ...v, notes: v.notes || null }
    return initial ? put<Invoice>(`/api/v1/invoices/${initial.id}`, body) : post<Invoice>('/api/v1/invoices', body)
  }, [['invoices']], onSaved)
  const e = f.formState.errors
  return (
    <Modal open title={initial ? `Edit ${initial.number}` : 'New invoice'} onClose={onClose} wide>
      <form noValidate className="space-y-3" onSubmit={f.handleSubmit((v) => save.mutate(v))}>
        <div className="grid gap-3 sm:grid-cols-2">
          <Field label="Purchase order" error={e.purchaseOrderId?.message}>{(id) => <Select id={id} value={poId ?? ''} disabled={!!initial} onChange={(ev) => loadLines(ev.target.value)}><option value="">Choose…</option>{orders.data?.map((p) => <option key={p.id} value={p.id}>{p.number} – {p.supplierName}</option>)}</Select>}</Field>
          <Field label="Supplier invoice number" error={e.supplierInvoiceNumber?.message}>{(id) => <Input id={id} {...f.register('supplierInvoiceNumber')} />}</Field>
          <Field label="Invoice date" error={e.invoiceDate?.message}>{(id) => <Input id={id} type="date" {...f.register('invoiceDate')} />}</Field>
          <Field label="Due date" error={e.dueDate?.message}>{(id) => <Input id={id} type="date" {...f.register('dueDate')} />}</Field>
          <Field label="Total on the supplier's invoice (gross)" hint="Used as a cross-check against the computed total" error={e.declaredTotal?.message}>{(id) => <Input id={id} inputMode="decimal" {...f.register('declaredTotal')} />}</Field>
        </div>
        {loadErr && <Alert>{loadErr}</Alert>}
        <fieldset className="space-y-2">
          <legend className="text-xs font-medium text-slate-700">Invoiced items (prefilled from the order — change to what the supplier actually billed)</legend>
          {!lines.fields.length && <p className="text-sm text-slate-500">Choose a purchase order to load its lines.</p>}
          {lines.fields.map((field, i) => (
            <div key={field.id} className="grid grid-cols-12 gap-2 rounded-md bg-slate-50 p-2">
              <Field className="col-span-12 sm:col-span-5" label="Description" error={e.lines?.[i]?.description?.message}>{(id) => <Input id={id} {...f.register(`lines.${i}.description`)} />}</Field>
              <Field className="col-span-4 sm:col-span-2" label="Quantity" error={e.lines?.[i]?.quantity?.message}>{(id) => <Input id={id} inputMode="decimal" {...f.register(`lines.${i}.quantity`)} />}</Field>
              <Field className="col-span-4 sm:col-span-2" label="Unit price" error={e.lines?.[i]?.unitPrice?.message}>{(id) => <Input id={id} inputMode="decimal" {...f.register(`lines.${i}.unitPrice`)} />}</Field>
              <Field className="col-span-3 sm:col-span-2" label="Tax %" error={e.lines?.[i]?.taxRate?.message}>{(id) => <Input id={id} inputMode="decimal" {...f.register(`lines.${i}.taxRate`)} />}</Field>
              <div className="col-span-1 flex items-end"><Button variant="ghost" aria-label={`Remove line ${i + 1}`} onClick={() => lines.remove(i)}>✕</Button></div>
            </div>
          ))}
          {typeof e.lines?.message === 'string' && <p role="alert" className="text-xs text-red-600">{e.lines.message}</p>}
        </fieldset>
        <Field label="Notes">{(id) => <Textarea id={id} {...f.register('notes')} />}</Field>
        <ErrorLine message={save.message} />
        <div className="flex justify-end gap-2"><Button variant="secondary" onClick={onClose}>Cancel</Button><Button type="submit" disabled={save.isPending}>Save draft</Button></div>
      </form>
    </Modal>
  )
}

const CODE_HELP: Record<string, string> = {
  NO_RECEIPT: 'No goods have been received for this line yet.',
  QUANTITY_EXCEEDS_RECEIVED: 'Invoiced more than was received and not yet billed.',
  PRICE_VARIANCE: 'Unit price differs from the order beyond the tolerance.',
  TAX_RATE_MISMATCH: 'Tax rate differs from the order.',
  TOTAL_MISMATCH: 'Computed total differs from the total on the supplier invoice.',
}

function MatchPanel({ id, status, canOverride, mine }: { id: string; status: string; canOverride: boolean; mine: boolean }) {
  const q = useQuery({ queryKey: ['invoices', id, 'match'], queryFn: () => api<MatchView>(`/api/v1/invoices/${id}/match`) })
  const [target, setTarget] = useState<string | null>(null)
  const override = useAction((v: { exId: string; note: string }) => post(`/api/v1/invoices/${id}/exceptions/${v.exId}/override`, { note: v.note }), [['invoices']], () => setTarget(null))
  const m = q.data
  return (
    <Card title="Three-way match" actions={m && <Badge tone={m.matched ? 'green' : 'red'}>{m.matched ? 'Matched' : 'Not matched'}</Badge>}>
      <QueryState q={q}>
        {m && (
          <div className="space-y-4">
            <p className="text-sm text-slate-600">Price tolerance {qty(m.priceTolerancePercent)}% · computed total {money(m.computedTotal)} · declared total {money(m.declaredTotal)}</p>
            <Table head={['PO line', 'Item', 'Ordered', 'Received', 'Billed by other invoices', 'This invoice', 'PO price', 'Invoice price', 'Variance', 'Tax (PO / inv.)']}>
              {m.lines.map((l) => (
                <tr key={l.poLineId}>
                  <Td>{l.poLineNo}</Td><Td>{l.sku ?? l.description}</Td><Td>{qty(l.orderedQuantity)}</Td><Td>{qty(l.receivedQuantity)}</Td><Td>{qty(l.invoicedByOthers)}</Td>
                  <Td className={Number(l.invoicedQuantity) + Number(l.invoicedByOthers) > Number(l.receivedQuantity) ? 'font-semibold text-red-600' : ''}>{qty(l.invoicedQuantity)}</Td>
                  <Td>{money(l.poUnitPrice)}</Td><Td>{money(l.invoiceUnitPrice)}</Td>
                  <Td className={l.priceWithinTolerance ? '' : 'font-semibold text-red-600'}>{qty(l.priceVariancePercent)}%</Td>
                  <Td>{qty(l.poTaxRate)} / {qty(l.invoiceTaxRate)}</Td>
                </tr>
              ))}
            </Table>
            {m.exceptions.length > 0 && (
              <div>
                <h3 className="mb-2 text-sm font-semibold">Exceptions</h3>
                <ul className="space-y-2">
                  {m.exceptions.map((x) => (
                    <li key={x.id} className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-slate-200 p-2 text-sm">
                      <span><StatusBadge status={x.status} /> <strong>{label(x.code)}</strong> – {x.message || CODE_HELP[x.code]}
                        {x.status === 'OVERRIDDEN' && <span className="block text-xs text-slate-500">Overridden by {x.resolvedByName}: {x.resolutionNote}</span>}</span>
                      {x.status === 'OPEN' && canOverride && status === 'MATCH_EXCEPTION' && <Button variant="secondary" disabled={mine} title={mine ? 'You cannot override exceptions on your own invoice' : undefined} onClick={() => setTarget(x.id)}>Override…</Button>}
                    </li>
                  ))}
                </ul>
              </div>
            )}
          </div>
        )}
      </QueryState>
      {target && <CommentDialog open title="Override match exception" required minLength={5} confirmLabel="Override" busy={override.isPending} error={override.message} onClose={() => setTarget(null)} onSubmit={(note) => override.mutate({ exId: target, note })} />}
    </Card>
  )
}

function PayDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const [ref, setRef] = useState('')
  const [paidAt, setPaidAt] = useState(isoDay())
  const pay = useAction(() => post(`/api/v1/invoices/${id}/pay`, { paymentReference: ref, paidAt }), [['invoices'], ['analytics']], onClose)
  return (
    <Modal open title="Record payment" onClose={onClose}>
      <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); pay.mutate(undefined) }}>
        <Field label="Payment reference">{(i) => <Input id={i} required value={ref} onChange={(e) => setRef(e.target.value)} maxLength={100} />}</Field>
        <Field label="Paid on">{(i) => <Input id={i} type="date" max={isoDay()} value={paidAt} onChange={(e) => setPaidAt(e.target.value)} />}</Field>
        <ErrorLine message={pay.message} />
        <div className="flex justify-end gap-2"><Button variant="secondary" onClick={onClose}>Cancel</Button><Button type="submit" disabled={!ref.trim() || pay.isPending}>Mark as paid</Button></div>
      </form>
    </Modal>
  )
}

function Detail() {
  const { id = '' } = useParams()
  const { can, user } = useAuth()
  const q = useQuery({ queryKey: ['invoices', id], queryFn: () => api<Invoice>(`/api/v1/invoices/${id}`) })
  const hist = useQuery({ queryKey: ['invoices', id, 'history'], queryFn: () => api<HistoryItem[]>(`/api/v1/invoices/${id}/history`) })
  const [editing, setEditing] = useState(false)
  const [paying, setPaying] = useState(false)
  const [rejecting, setRejecting] = useState(false)
  const act = useAction((p: { path: string; body?: unknown }) => post(`/api/v1/invoices/${id}/${p.path}`, p.body), [['invoices'], ['approvals'], ['notifications'], ['analytics']], () => setRejecting(false))
  const i = q.data
  const mine = !!user && i?.createdBy === user.id
  const write = can('INVOICE_WRITE')
  return (
    <QueryState q={q}>
      {i && (
        <>
          <PageHeader title={i.number} subtitle={`${i.supplierName} · supplier invoice ${i.supplierInvoiceNumber}`} actions={
            <>
              <StatusBadge status={i.status} />
              {write && ['DRAFT', 'MATCH_EXCEPTION'].includes(i.status) && <>
                <Button variant="secondary" onClick={() => setEditing(true)}>Edit</Button>
                <Button disabled={act.isPending} onClick={() => act.mutate({ path: 'submit' })}>{i.status === 'DRAFT' ? 'Submit & match' : 'Re-run match'}</Button>
              </>}
              {i.status === 'PENDING_APPROVAL' && can('APPROVAL_DECIDE') && <>
                <Button disabled={act.isPending} onClick={() => act.mutate({ path: 'approve', body: { comment: '' } })}>Approve</Button>
                <Button variant="danger" onClick={() => setRejecting(true)}>Reject</Button>
              </>}
              {i.status === 'APPROVED' && can('INVOICE_PAY') && <Button onClick={() => setPaying(true)}>Record payment</Button>}
              {write && ['DRAFT', 'MATCH_EXCEPTION', 'PENDING_APPROVAL'].includes(i.status) && <Button variant="secondary" onClick={() => window.confirm('Cancel this invoice?') && act.mutate({ path: 'cancel' })}>Cancel</Button>}
            </>
          } />
          <div className="space-y-4">
            <ErrorLine message={act.message} />
            {i.status === 'MATCH_EXCEPTION' && <Alert tone="warning">This invoice did not match the purchase order and goods received. Fix the invoice and re-run the match, or ask a finance manager to override each exception with a reason.</Alert>}
            <Card title="Details"><DL items={[['Purchase order', can('PO_READ') ? <Link className="text-indigo-700 hover:underline" to={`/purchase-orders/${i.purchaseOrderId}`}>{i.purchaseOrderNumber}</Link> : i.purchaseOrderNumber], ['Invoice date', date(i.invoiceDate)], ['Due date', date(i.dueDate)], ['Net', money(i.subtotal, i.currency)], ['Tax', money(i.taxTotal, i.currency)], ['Total', money(i.grandTotal, i.currency)], ['Declared total', money(i.declaredTotal, i.currency)], ['Created by', i.createdByName], ['Payment', i.paidAt ? `${i.paymentReference} on ${date(i.paidAt)}` : '–'], ...(Number(i.creditedTotal) > 0 ? [['Credited', money(i.creditedTotal, i.currency)], ['Net payable', money(i.netPayable, i.currency)]] as [string, string][] : []), ['Notes', i.notes]]} /></Card>
            <Card title="Invoice lines"><Table head={['#', 'PO line', 'Description', 'Quantity', 'Unit price', 'Tax %', 'Total']}>{i.lines.map((l) => <tr key={l.id}><Td>{l.lineNo}</Td><Td>{l.poLineNo}</Td><Td>{l.description}</Td><Td>{qty(l.quantity)}</Td><Td>{money(l.unitPrice, i.currency)}</Td><Td>{qty(l.taxRate)}</Td><Td>{money(l.lineTotal, i.currency)}</Td></tr>)}</Table></Card>
            {i.status !== 'DRAFT' && <MatchPanel id={i.id} status={i.status} canOverride={can('INVOICE_OVERRIDE')} mine={mine} />}
            <CreditNotesPanel invoice={i} />
            <ApprovalTrail entityType="INVOICE" entityId={i.id} />
            <Attachments ownerType="INVOICE" ownerId={i.id} canWrite={write && ['DRAFT', 'MATCH_EXCEPTION'].includes(i.status)} />
            <Card title="History"><History items={hist.data} /></Card>
          </div>
          {editing && <InvoiceForm initial={i} onClose={() => setEditing(false)} onSaved={() => setEditing(false)} />}
          {paying && <PayDialog id={i.id} onClose={() => setPaying(false)} />}
          {rejecting && <CommentDialog open title="Reject invoice" required confirmLabel="Reject" busy={act.isPending} error={act.message} onClose={() => setRejecting(false)} onSubmit={(comment) => act.mutate({ path: 'reject', body: { comment } })} />}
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
  const res = useQuery({ queryKey: ['invoices', 'list', q, status, page], queryFn: () => api<Page<InvoiceSummary>>(`/api/v1/invoices${qs({ q, status, page, size: 20 })}`) })
  return (
    <>
      <PageHeader title="Invoices" actions={can('INVOICE_WRITE') && <Button onClick={() => setCreating(true)}>New invoice</Button>} />
      <Card>
        <div className="mb-3 flex flex-wrap gap-3">
          <Input aria-label="Search invoices" className="max-w-xs" placeholder="Search number or supplier…" value={q} onChange={(e) => { setQ(e.target.value); setPage(0) }} />
          <Select aria-label="Status" className="max-w-52" value={status} onChange={(e) => { setStatus(e.target.value); setPage(0) }}>
            <option value="">All statuses</option>
            {['DRAFT', 'MATCH_EXCEPTION', 'PENDING_APPROVAL', 'APPROVED', 'PAID', 'CANCELLED'].map((s) => <option key={s} value={s}>{label(s)}</option>)}
          </Select>
        </div>
        <QueryState q={res}>
          {!res.data?.items.length ? <Empty>No invoices yet.</Empty> : (
            <Table head={['Number', 'Supplier', 'Supplier invoice', 'PO', 'Date', 'Due', 'Total', 'Status']}>
              {res.data.items.map((i) => <tr key={i.id}><Td><Link className="text-indigo-700 hover:underline" to={i.id}>{i.number}</Link></Td><Td>{i.supplierName}</Td><Td>{i.supplierInvoiceNumber}</Td><Td>{i.purchaseOrderNumber}</Td><Td>{date(i.invoiceDate)}</Td><Td>{date(i.dueDate)}</Td><Td>{money(i.grandTotal, i.currency)}</Td><Td><StatusBadge status={i.status} /></Td></tr>)}
            </Table>
          )}
          <Pager page={res.data} onPage={setPage} />
        </QueryState>
      </Card>
      {creating && <InvoiceForm onClose={() => setCreating(false)} onSaved={(i) => nav(i.id)} />}
    </>
  )
}

/** Notifications link to a credit note; it is shown on its invoice. */
function CreditNoteRedirect() {
  const { id = '' } = useParams()
  const q = useQuery({ queryKey: ['credit-notes', id], queryFn: () => api<CreditNote>(`/api/v1/credit-notes/${id}`) })
  return <QueryState q={q}>{q.data && <Navigate replace to={`/invoices/${q.data.invoiceId}#cn-${id}`} />}</QueryState>
}

export default function Invoices() {
  return (
    <Routes>
      <Route index element={<List />} />
      <Route path="credit-notes/:id" element={<CreditNoteRedirect />} />
      <Route path=":id" element={<Detail />} />
    </Routes>
  )
}
