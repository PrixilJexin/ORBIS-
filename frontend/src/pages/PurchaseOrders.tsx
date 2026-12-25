import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, Route, Routes, useNavigate, useParams } from 'react-router-dom'
import { useFieldArray, useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { z } from 'zod'
import { api, download, post, put, qs } from '../lib/api'
import { useAuth } from '../auth/AuthContext'
import { useAction } from '../lib/hooks'
import { date, isoDay, label, money, qty } from '../lib/format'
import type { HistoryItem, Page, PurchaseOrder, PurchaseOrderSummary, Supplier } from '../lib/types'
import { Button, Card, DL, Empty, Field, Input, Modal, PageHeader, Pager, Select, StatusBadge, Table, Td } from '../components/ui'
import { ApprovalTrail, CommentDialog, ErrorLine, History, QueryState } from '../components/Shared'
import { BudgetHint } from '../components/BudgetHint'
import { decimal, plain } from '../lib/validation'

const schema = z.object({
  supplierId: z.string().min(1, 'Choose a supplier'),
  orderDate: z.string().min(1, 'Required'),
  expectedDeliveryDate: z.string().optional(),
  deliveryAddress: z.string().max(500).optional(),
  paymentTerms: z.string().max(64).optional(),
  department: z.string().max(100).optional(),
  currency: z.string().regex(/^[A-Z]{3}$/, 'Three capital letters, e.g. USD').or(z.literal('')).optional(),
  lines: z.array(z.object({
    description: z.string().min(1, 'Required').max(300),
    sku: z.string().max(64).optional(),
    quantity: decimal('Quantity').refine((v) => Number(v) > 0, 'Must be greater than 0'),
    unitPrice: decimal('Price'),
    taxRate: z.string().regex(/^(100|\d{1,2})(\.\d{1,4})?$/, 'Use 0–100'),
  })).min(1, 'Add at least one line'),
})
type Form = z.infer<typeof schema>

function OrderForm({ initial, onClose, onSaved }: { initial?: PurchaseOrder; onClose: () => void; onSaved: (p: PurchaseOrder) => void }) {
  const suppliers = useQuery({ queryKey: ['suppliers', 'active'], queryFn: () => api<Page<Supplier>>('/api/v1/suppliers?status=ACTIVE&size=100') })
  const f = useForm<Form>({
    resolver: zodResolver(schema),
    defaultValues: initial
      ? { supplierId: initial.supplierId, orderDate: initial.orderDate, expectedDeliveryDate: initial.expectedDeliveryDate ?? '', deliveryAddress: initial.deliveryAddress ?? '', paymentTerms: initial.paymentTerms ?? '', department: initial.department ?? '', currency: initial.currency, lines: initial.lines.map((l) => ({ description: l.description, sku: l.sku ?? '', quantity: plain(l.quantity), unitPrice: plain(l.unitPrice), taxRate: plain(l.taxRate) })) }
      : { orderDate: isoDay(), lines: [{ description: '', quantity: '1', unitPrice: '0', taxRate: '19' }] },
  })
  const lines = useFieldArray({ control: f.control, name: 'lines' })
  const save = useAction(
    (v: Form) => {
      const body = { ...v, expectedDeliveryDate: v.expectedDeliveryDate || null, deliveryAddress: v.deliveryAddress || null, paymentTerms: v.paymentTerms || null, department: v.department || null, currency: v.currency || null, lines: v.lines.map((l) => ({ ...l, sku: l.sku || null })) }
      return initial ? put<PurchaseOrder>(`/api/v1/purchase-orders/${initial.id}`, body) : post<PurchaseOrder>('/api/v1/purchase-orders', body)
    },
    [['purchase-orders']],
    onSaved,
  )
  const e = f.formState.errors
  return (
    <Modal open title={initial ? `Edit ${initial.number}` : 'New purchase order'} onClose={onClose} wide>
      <form noValidate className="space-y-3" onSubmit={f.handleSubmit((v) => save.mutate(v))}>
        <div className="grid gap-3 sm:grid-cols-2">
          <Field label="Supplier" error={e.supplierId?.message}>{(id) => <Select id={id} {...f.register('supplierId')}><option value="">Choose…</option>{suppliers.data?.items.map((s) => <option key={s.id} value={s.id}>{s.code} – {s.legalName}</option>)}</Select>}</Field>
          <Field label="Payment terms">{(id) => <Input id={id} {...f.register('paymentTerms')} />}</Field>
          <Field label="Department (budget)">{(id) => <Input id={id} {...f.register('department')} />}</Field>
          <Field label="Currency" hint="Leave empty for the organization's currency" error={f.formState.errors.currency?.message}>{(id) => <Input id={id} maxLength={3} placeholder="EUR" {...f.register('currency', { setValueAs: (x: string) => (x ?? '').toUpperCase() })} />}</Field>
          <Field label="Order date" error={e.orderDate?.message}>{(id) => <Input id={id} type="date" {...f.register('orderDate')} />}</Field>
          <Field label="Expected delivery">{(id) => <Input id={id} type="date" {...f.register('expectedDeliveryDate')} />}</Field>
        </div>
        <Field label="Delivery address">{(id) => <Input id={id} {...f.register('deliveryAddress')} />}</Field>
        <BudgetHint department={f.watch('department')} date={f.watch('orderDate')} amount={(f.watch('lines') ?? []).reduce((s, l) => s + (Number(l.quantity) || 0) * (Number(l.unitPrice) || 0) * (1 + (Number(l.taxRate) || 0) / 100), 0)} />
        <fieldset className="space-y-2">
          <legend className="text-xs font-medium text-slate-700">Order lines</legend>
          {lines.fields.map((field, i) => (
            <div key={field.id} className="grid grid-cols-12 gap-2 rounded-md bg-slate-50 p-2">
              <Field className="col-span-12 sm:col-span-4" label="Description" error={e.lines?.[i]?.description?.message}>{(id) => <Input id={id} {...f.register(`lines.${i}.description`)} />}</Field>
              <Field className="col-span-6 sm:col-span-2" label="SKU">{(id) => <Input id={id} {...f.register(`lines.${i}.sku`)} />}</Field>
              <Field className="col-span-3 sm:col-span-2" label="Quantity" error={e.lines?.[i]?.quantity?.message}>{(id) => <Input id={id} inputMode="decimal" {...f.register(`lines.${i}.quantity`)} />}</Field>
              <Field className="col-span-3 sm:col-span-1" label="Unit price" error={e.lines?.[i]?.unitPrice?.message}>{(id) => <Input id={id} inputMode="decimal" {...f.register(`lines.${i}.unitPrice`)} />}</Field>
              <Field className="col-span-9 sm:col-span-2" label="Tax %" error={e.lines?.[i]?.taxRate?.message}>{(id) => <Input id={id} inputMode="decimal" {...f.register(`lines.${i}.taxRate`)} />}</Field>
              <div className="col-span-3 flex items-end sm:col-span-1"><Button variant="ghost" aria-label={`Remove line ${i + 1}`} disabled={lines.fields.length === 1} onClick={() => lines.remove(i)}>✕</Button></div>
            </div>
          ))}
          {typeof e.lines?.message === 'string' && <p role="alert" className="text-xs text-red-600">{e.lines.message}</p>}
          <Button variant="secondary" onClick={() => lines.append({ description: '', quantity: '1', unitPrice: '0', taxRate: '19' })}>Add line</Button>
        </fieldset>
        <p className="text-xs text-slate-500">Subtotal, tax and total are calculated by the server when you save.</p>
        <ErrorLine message={save.message} />
        <div className="flex justify-end gap-2"><Button variant="secondary" onClick={onClose}>Cancel</Button><Button type="submit" disabled={save.isPending}>Save draft</Button></div>
      </form>
    </Modal>
  )
}

function Detail() {
  const { id = '' } = useParams()
  const { can, user } = useAuth()
  const q = useQuery({ queryKey: ['purchase-orders', id], queryFn: () => api<PurchaseOrder>(`/api/v1/purchase-orders/${id}`) })
  const hist = useQuery({ queryKey: ['purchase-orders', id, 'history'], queryFn: () => api<HistoryItem[]>(`/api/v1/purchase-orders/${id}/history`) })
  const [editing, setEditing] = useState(false)
  const [dlg, setDlg] = useState(false)
  const inv = [['purchase-orders'], ['approvals'], ['notifications']]
  const act = useAction((p: { path: string; body?: unknown }) => post(`/api/v1/purchase-orders/${id}/${p.path}`, p.body), inv, () => setDlg(false))
  const pdf = useAction(() => download(`/api/v1/purchase-orders/${id}/pdf`, 'purchase-order.pdf'))
  const p = q.data
  const write = can('PO_WRITE')
  const mine = p?.createdBy === user?.id
  return (
    <QueryState q={q}>
      {p && (
        <>
          <PageHeader title={p.number} subtitle={p.supplierName} actions={
            <>
              <StatusBadge status={p.status} />
              <Button variant="secondary" disabled={pdf.isPending} onClick={() => pdf.mutate(undefined)}>Download PDF</Button>
              {write && p.status === 'DRAFT' && <>
                <Button variant="secondary" onClick={() => setEditing(true)}>Edit</Button>
                <Button disabled={act.isPending} onClick={() => act.mutate({ path: 'submit' })}>Submit for approval</Button>
              </>}
              {p.status === 'PENDING_APPROVAL' && can('APPROVAL_DECIDE') && !mine && <>
                <Button disabled={act.isPending} onClick={() => act.mutate({ path: 'approve', body: { comment: '' } })}>Approve</Button>
                <Button variant="danger" onClick={() => setDlg(true)}>Reject</Button>
              </>}
              {write && p.status === 'APPROVED' && <Button disabled={act.isPending} onClick={() => act.mutate({ path: 'send' })}>Mark as sent</Button>}
              {write && ['SENT', 'PARTIALLY_RECEIVED', 'FULLY_RECEIVED'].includes(p.status) && <Button variant="secondary" onClick={() => window.confirm('Close this order?') && act.mutate({ path: 'close' })}>Close</Button>}
              {write && ['DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'SENT'].includes(p.status) && <Button variant="secondary" onClick={() => window.confirm('Cancel this order?') && act.mutate({ path: 'cancel' })}>Cancel</Button>}
              {can('GOODS_RECEIVE') && ['SENT', 'PARTIALLY_RECEIVED'].includes(p.status) && <Link className="text-sm text-indigo-700 hover:underline" to={`/receipts/new?po=${p.id}`}>Receive goods</Link>}
            </>
          } />
          <div className="space-y-4">
            <ErrorLine message={act.message ?? pdf.message} />
            <Card title="Details"><DL items={[['Supplier', can('SUPPLIER_READ') ? <Link className="text-indigo-700 hover:underline" to={`/suppliers/${p.supplierId}`}>{p.supplierName}</Link> : p.supplierName], ['Order date', date(p.orderDate)], ['Expected delivery', date(p.expectedDeliveryDate)], ['Payment terms', p.paymentTerms], ['Department', p.department], ['Delivery address', p.deliveryAddress], ['Sent', date(p.sentAt)]]} /></Card>
            <Card title="Order lines">
              <Table head={['#', 'Description', 'SKU', 'Quantity', 'Unit price', 'Tax %', 'Net', 'Tax', 'Total']}>
                {p.lines.map((l) => <tr key={l.id}><Td>{l.lineNo}</Td><Td>{l.description}</Td><Td>{l.sku ?? '–'}</Td><Td>{qty(l.quantity)}</Td><Td>{money(l.unitPrice, p.currency)}</Td><Td>{qty(l.taxRate)}</Td><Td>{money(l.lineSubtotal, p.currency)}</Td><Td>{money(l.lineTax, p.currency)}</Td><Td>{money(l.lineTotal, p.currency)}</Td></tr>)}
              </Table>
              <dl className="ml-auto mt-3 w-64 space-y-1 text-sm">
                <div className="flex justify-between"><dt>Subtotal</dt><dd>{money(p.subtotal, p.currency)}</dd></div>
                <div className="flex justify-between"><dt>Tax</dt><dd>{money(p.taxTotal, p.currency)}</dd></div>
                <div className="flex justify-between border-t pt-1 font-semibold"><dt>Total</dt><dd>{money(p.grandTotal, p.currency)}</dd></div>
              </dl>
            </Card>
            <ApprovalTrail entityType="PURCHASE_ORDER" entityId={p.id} />
            <Card title="History"><History items={hist.data} /></Card>
          </div>
          {editing && <OrderForm initial={p} onClose={() => setEditing(false)} onSaved={() => setEditing(false)} />}
          {dlg && <CommentDialog open title="Reject purchase order" required confirmLabel="Reject" busy={act.isPending} error={act.message} onClose={() => setDlg(false)} onSubmit={(comment) => act.mutate({ path: 'reject', body: { comment } })} />}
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
  const res = useQuery({ queryKey: ['purchase-orders', 'list', q, status, page], queryFn: () => api<Page<PurchaseOrderSummary>>(`/api/v1/purchase-orders${qs({ q, status, page, size: 20 })}`) })
  return (
    <>
      <PageHeader title="Purchase orders" actions={can('PO_WRITE') && <Button onClick={() => setCreating(true)}>New purchase order</Button>} />
      <Card>
        <div className="mb-3 flex flex-wrap gap-3">
          <Input aria-label="Search purchase orders" className="max-w-xs" placeholder="Search number or supplier…" value={q} onChange={(e) => { setQ(e.target.value); setPage(0) }} />
          <Select aria-label="Status" className="max-w-52" value={status} onChange={(e) => { setStatus(e.target.value); setPage(0) }}>
            <option value="">All statuses</option>
            {['DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'SENT', 'PARTIALLY_RECEIVED', 'FULLY_RECEIVED', 'CLOSED', 'CANCELLED'].map((s) => <option key={s} value={s}>{label(s)}</option>)}
          </Select>
        </div>
        <QueryState q={res}>
          {!res.data?.items.length ? <Empty>No purchase orders yet.</Empty> : (
            <Table head={['Number', 'Supplier', 'Order date', 'Expected', 'Total', 'Status']}>
              {res.data.items.map((o) => <tr key={o.id}><Td><Link className="text-indigo-700 hover:underline" to={o.id}>{o.number}</Link></Td><Td>{o.supplierName}</Td><Td>{date(o.orderDate)}</Td><Td>{date(o.expectedDeliveryDate)}</Td><Td>{money(o.grandTotal, o.currency)}</Td><Td><StatusBadge status={o.status} /></Td></tr>)}
            </Table>
          )}
          <Pager page={res.data} onPage={setPage} />
        </QueryState>
      </Card>
      {creating && <OrderForm onClose={() => setCreating(false)} onSaved={(o) => nav(o.id)} />}
    </>
  )
}

export default function PurchaseOrders() {
  return (
    <Routes>
      <Route index element={<List />} />
      <Route path=":id" element={<Detail />} />
    </Routes>
  )
}
