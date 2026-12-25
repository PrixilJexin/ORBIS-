import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, Route, Routes, useNavigate, useParams } from 'react-router-dom'
import { useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { z } from 'zod'
import { api, post, put, qs } from '../lib/api'
import { useAuth } from '../auth/AuthContext'
import { useAction } from '../lib/hooks'
import { label, money, date } from '../lib/format'
import type { Page, PurchaseOrderSummary, Supplier } from '../lib/types'
import { ImportDialog } from '../components/ImportDialog'
import { Button, Card, DL, Empty, Field, Input, Modal, PageHeader, Pager, Select, StatusBadge, Table, Td, Textarea } from '../components/ui'
import { formatIban, isValidBic, isValidIban } from '../lib/iban'
import { ErrorLine, QueryState } from '../components/Shared'

const opt = z.string().max(500).optional()
const schema = z.object({
  code: z.string().regex(/^[A-Za-z0-9-]{2,32}$/, '2–32 letters, digits or hyphens'),
  legalName: z.string().min(1, 'Required').max(200),
  tradingName: opt,
  contactPerson: opt,
  email: z.union([z.email('Invalid e-mail'), z.literal('')]).optional(),
  phone: opt,
  address: opt,
  country: z.union([z.string().regex(/^[A-Za-z]{2}$/, '2-letter code'), z.literal('')]).optional(),
  vatId: z.union([z.string().regex(/^[A-Za-z0-9 ]{4,32}$/, '4–32 letters or digits'), z.literal('')]).optional(),
  paymentTerms: opt,
  bankAccountRef: opt,
  iban: z.string().optional().refine((v) => !v || isValidIban(v), 'Not a valid IBAN (check the digits)'),
  bic: z.string().optional().refine((v) => !v || isValidBic(v), '8 or 11 letters and digits'),
  category: opt,
  notes: z.string().max(2000).optional(),
})
type Form = z.infer<typeof schema>

/** Empty strings become null so optional fields are cleared rather than stored as blanks. */
const clean = (v: Form) => Object.fromEntries(Object.entries(v).map(([k, x]) => [k, x === '' ? null : x]))

export function SupplierForm({ initial, onClose, onSaved }: { initial?: Supplier; onClose: () => void; onSaved: (s: Supplier) => void }) {
  const f = useForm<Form>({ resolver: zodResolver(schema), defaultValues: { code: '', legalName: '', ...Object.fromEntries(Object.entries(initial ?? {}).map(([k, v]) => [k, v ?? ''])) } })
  const save = useAction((v: Form) => (initial ? put<Supplier>(`/api/v1/suppliers/${initial.id}`, clean(v)) : post<Supplier>('/api/v1/suppliers', clean(v))), [['suppliers']], onSaved)
  const e = f.formState.errors
  const text = (name: keyof Form, text: string, props: object = {}) => (
    <Field label={text} error={e[name]?.message as string | undefined}>{(id) => <Input id={id} {...props} {...f.register(name)} />}</Field>
  )
  return (
    <Modal open title={initial ? 'Edit supplier' : 'New supplier'} onClose={onClose} wide>
      <form noValidate className="space-y-3" onSubmit={f.handleSubmit((v) => save.mutate(v))}>
        <div className="grid gap-3 sm:grid-cols-2">
          {text('code', 'Supplier code')}
          {text('legalName', 'Legal name')}
          {text('tradingName', 'Trading name')}
          {text('category', 'Category')}
          {text('contactPerson', 'Contact person')}
          {text('email', 'E-mail', { type: 'email' })}
          {text('phone', 'Phone')}
          {text('country', 'Country (ISO)', { maxLength: 2 })}
          {text('vatId', 'VAT ID')}
          {text('paymentTerms', 'Payment terms')}
          {text('iban', 'IBAN', { autoComplete: 'off' })}
          {text('bic', 'BIC (optional)', { autoComplete: 'off', maxLength: 11 })}
          {text('bankAccountRef', 'Other bank reference')}
        </div>
        <Field label="Address">{(id) => <Textarea id={id} {...f.register('address')} />}</Field>
        <Field label="Notes">{(id) => <Textarea id={id} {...f.register('notes')} />}</Field>
        <ErrorLine message={save.message} />
        <div className="flex justify-end gap-2">
          <Button variant="secondary" onClick={onClose}>Cancel</Button>
          <Button type="submit" disabled={save.isPending}>Save supplier</Button>
        </div>
      </form>
    </Modal>
  )
}

function List() {
  const { can } = useAuth()
  const nav = useNavigate()
  const [q, setQ] = useState('')
  const [status, setStatus] = useState('')
  const [page, setPage] = useState(0)
  const [creating, setCreating] = useState(false)
  const [importing, setImporting] = useState(false)
  const res = useQuery({ queryKey: ['suppliers', 'list', q, status, page], queryFn: () => api<Page<Supplier>>(`/api/v1/suppliers${qs({ q, status, page, size: 20 })}`) })
  return (
    <>
      <PageHeader title="Suppliers" actions={can('SUPPLIER_WRITE') && <div className="flex gap-2"><Button variant="secondary" onClick={() => setImporting(true)}>Import CSV</Button><Button onClick={() => setCreating(true)}>New supplier</Button></div>} />
      {importing && <ImportDialog what="suppliers" path="/api/v1/suppliers/import" template="/api/v1/suppliers/import-template.csv" invalidate={['suppliers']} onClose={() => setImporting(false)} />}
      <Card>
        <div className="mb-3 flex flex-wrap gap-3">
          <Input aria-label="Search suppliers" className="max-w-xs" placeholder="Search name or code…" value={q} onChange={(e) => { setQ(e.target.value); setPage(0) }} />
          <Select aria-label="Status" className="max-w-40" value={status} onChange={(e) => { setStatus(e.target.value); setPage(0) }}>
            <option value="">All statuses</option>
            {['ACTIVE', 'INACTIVE', 'BLOCKED', 'ARCHIVED'].map((s) => <option key={s} value={s}>{label(s)}</option>)}
          </Select>
        </div>
        <QueryState q={res}>
          {!res.data?.items.length ? <Empty>No suppliers found.</Empty> : (
            <Table head={['Code', 'Name', 'Category', 'Country', 'Payment terms', 'Status']}>
              {res.data.items.map((s) => (
                <tr key={s.id}>
                  <Td><Link className="text-indigo-700 hover:underline" to={s.id}>{s.code}</Link></Td>
                  <Td>{s.legalName}</Td><Td>{s.category ?? '–'}</Td><Td>{s.country ?? '–'}</Td><Td>{s.paymentTerms ?? '–'}</Td>
                  <Td><StatusBadge status={s.status} /></Td>
                </tr>
              ))}
            </Table>
          )}
          <Pager page={res.data} onPage={setPage} />
        </QueryState>
      </Card>
      {creating && <SupplierForm onClose={() => setCreating(false)} onSaved={(s) => nav(s.id)} />}
    </>
  )
}

function Detail() {
  const { id = '' } = useParams()
  const { can } = useAuth()
  const [editing, setEditing] = useState(false)
  const q = useQuery({ queryKey: ['suppliers', id], queryFn: () => api<Supplier>(`/api/v1/suppliers/${id}`) })
  const h = useQuery({ queryKey: ['suppliers', id, 'history'], enabled: can('PO_READ'), queryFn: () => api<{ orderCount: number; openOrders: number; committedSpend: string; recentOrders: PurchaseOrderSummary[] }>(`/api/v1/suppliers/${id}/purchase-history`) })
  const setStatus = useAction((status: string) => put(`/api/v1/suppliers/${id}/status`, { status }), [['suppliers']])
  const archive = useAction(() => post(`/api/v1/suppliers/${id}/archive`), [['suppliers']])
  const s = q.data
  return (
    <QueryState q={q}>
      {s && (
        <>
          <PageHeader title={s.legalName} subtitle={`Supplier ${s.code}`} actions={can('SUPPLIER_WRITE') && (
            <>
              <StatusBadge status={s.status} />
              <Select aria-label="Change status" className="w-36" value="" onChange={(e) => e.target.value && setStatus.mutate(e.target.value)}>
                <option value="">Set status…</option>
                {['ACTIVE', 'INACTIVE', 'BLOCKED'].filter((x) => x !== s.status).map((x) => <option key={x} value={x}>{label(x)}</option>)}
              </Select>
              <Button variant="secondary" onClick={() => setEditing(true)}>Edit</Button>
              {s.status !== 'ARCHIVED' && <Button variant="secondary" onClick={() => window.confirm('Archive this supplier? It will no longer be selectable for new orders.') && archive.mutate(undefined)}>Archive</Button>}
            </>
          )} />
          <div className="space-y-4">
            <ErrorLine message={setStatus.message ?? archive.message} />
            <Card title="Details"><DL items={[['Trading name', s.tradingName], ['Contact', s.contactPerson], ['E-mail', s.email], ['Phone', s.phone], ['Country', s.country], ['VAT ID', s.vatId], ['Payment terms', s.paymentTerms], ['Category', s.category], ['IBAN', formatIban(s.iban) || '–'], ['BIC', s.bic], ['Other bank reference', s.bankAccountRef], ['Address', s.address], ['Notes', s.notes]]} /></Card>
            {h.data && (
              <Card title="Purchase history">
                <DL items={[['Orders', h.data.orderCount], ['Open orders', h.data.openOrders], ['Committed spend', money(h.data.committedSpend)]]} />
                {h.data.recentOrders.length > 0 && (
                  <Table className="mt-3" head={['Order', 'Date', 'Status', 'Total']}>
                    {h.data.recentOrders.map((o) => <tr key={o.id}><Td><Link className="text-indigo-700 hover:underline" to={`/purchase-orders/${o.id}`}>{o.number}</Link></Td><Td>{date(o.orderDate)}</Td><Td><StatusBadge status={o.status} /></Td><Td>{money(o.grandTotal, o.currency)}</Td></tr>)}
                  </Table>
                )}
              </Card>
            )}
          </div>
          {editing && <SupplierForm initial={s} onClose={() => setEditing(false)} onSaved={() => setEditing(false)} />}
        </>
      )}
    </QueryState>
  )
}

export default function Suppliers() {
  return (
    <Routes>
      <Route index element={<List />} />
      <Route path=":id" element={<Detail />} />
    </Routes>
  )
}
