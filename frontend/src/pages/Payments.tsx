import { useMemo, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, Route, Routes, useNavigate, useParams } from 'react-router-dom'
import { api, download, post, qs } from '../lib/api'
import { useAuth } from '../auth/AuthContext'
import { useAction } from '../lib/hooks'
import { date, isoDay, label, money } from '../lib/format'
import { formatIban } from '../lib/iban'
import type { Page, PayableInvoice, PaymentRun, PaymentRunSummary } from '../lib/types'
import { Alert, Button, Card, DL, Empty, Field, Input, PageHeader, Pager, Select, StatusBadge, Table, Td } from '../components/ui'
import { ErrorLine, QueryState } from '../components/Shared'

/** Approved invoices to choose from; one currency per run, suppliers without an IBAN cannot be chosen. */
function NewRun() {
  const nav = useNavigate()
  const q = useQuery({ queryKey: ['payment-runs', 'payable'], queryFn: () => api<PayableInvoice[]>('/api/v1/payment-runs/payable') })
  const [sel, setSel] = useState<Set<string>>(new Set())
  const [execDate, setExecDate] = useState(isoDay(1))
  const [dueBy, setDueBy] = useState('')
  const all = q.data ?? []
  const currencies = useMemo(() => [...new Set(all.map((p) => p.currency))].sort(), [all])
  const [currency, setCurrency] = useState('')
  const cur = currency || currencies[0] || ''
  const rows = all.filter((p) => p.currency === cur && (!dueBy || p.dueDate <= dueBy))
  const selectable = (p: PayableInvoice) => !p.inRun && !!p.supplierIban && Number(p.netPayable) > 0
  const chosen = rows.filter((p) => sel.has(p.invoiceId))
  const total = chosen.reduce((s, p) => s + Number(p.netPayable) * 100, 0) / 100
  const toggle = (id: string, on: boolean) => setSel((s) => { const n = new Set(s); if (on) n.add(id); else n.delete(id); return n })
  const create = useAction(() => post<PaymentRun>('/api/v1/payment-runs', { executionDate: execDate, invoiceIds: chosen.map((p) => p.invoiceId) }), [['payment-runs']], (r) => nav(`/payments/${r.id}`))
  return (
    <>
      <PageHeader title="New payment run" subtitle="Choose approved invoices. Amounts are what is still owed after approved credit notes." />
      <Card>
        <div className="mb-3 flex flex-wrap items-end gap-3">
          <Field label="Currency">{(id) => <Select id={id} value={cur} onChange={(e) => { setCurrency(e.target.value); setSel(new Set()) }}>{currencies.map((c) => <option key={c}>{c}</option>)}</Select>}</Field>
          <Field label="Due on or before">{(id) => <Input id={id} type="date" value={dueBy} onChange={(e) => setDueBy(e.target.value)} />}</Field>
          <Field label="Execution date">{(id) => <Input id={id} type="date" min={isoDay()} value={execDate} onChange={(e) => setExecDate(e.target.value)} />}</Field>
          <Button variant="secondary" onClick={() => setSel(new Set(rows.filter(selectable).map((p) => p.invoiceId)))}>Select all payable</Button>
        </div>
        <QueryState q={q}>
          {!rows.length ? <Empty>No approved invoices waiting for payment.</Empty> : (
            <Table head={['', 'Invoice', 'Supplier', 'Supplier invoice', 'Due', 'Total', 'Credited', 'To pay', 'Account']}>
              {rows.map((p) => (
                <tr key={p.invoiceId}>
                  <Td><input type="checkbox" aria-label={`Pay ${p.number}`} disabled={!selectable(p)} checked={sel.has(p.invoiceId)} onChange={(e) => toggle(p.invoiceId, e.target.checked)} /></Td>
                  <Td><Link className="text-indigo-700 hover:underline" to={`/invoices/${p.invoiceId}`}>{p.number}</Link></Td>
                  <Td>{p.supplierName}</Td><Td>{p.supplierInvoiceNumber}</Td>
                  <Td className={p.dueDate < isoDay() ? 'font-semibold text-red-600' : ''}>{date(p.dueDate)}</Td>
                  <Td>{money(p.grandTotal, p.currency)}</Td><Td>{Number(p.credited) > 0 ? money(p.credited, p.currency) : '–'}</Td><Td>{money(p.netPayable, p.currency)}</Td>
                  <Td>{p.inRun ? <span className="text-xs text-slate-500">In {p.inRun}</span> : p.supplierIban ? <span className="font-mono text-xs">{formatIban(p.supplierIban)}</span> : <span className="text-xs text-red-600">No IBAN on supplier</span>}</Td>
                </tr>
              ))}
            </Table>
          )}
        </QueryState>
        <div className="mt-3 flex flex-wrap items-center justify-end gap-3">
          <span className="text-sm text-slate-700">{chosen.length} invoice(s){cur && ` · ${money(total.toFixed(2), cur)}`}</span>
          <Button disabled={!chosen.length || create.isPending} onClick={() => create.mutate(undefined)}>Create payment run</Button>
        </div>
        <ErrorLine message={create.message} />
      </Card>
    </>
  )
}

function Detail() {
  const { id = '' } = useParams()
  const { user } = useAuth()
  const q = useQuery({ queryKey: ['payment-runs', id], queryFn: () => api<PaymentRun>(`/api/v1/payment-runs/${id}`) })
  const [dlErr, setDlErr] = useState<string | null>(null)
  const act = useAction((path: string) => post<PaymentRun>(`/api/v1/payment-runs/${id}/${path}`), [['payment-runs'], ['invoices'], ['analytics']])
  const r = q.data
  const get = async (file: string, name: string) => {
    setDlErr(null)
    try { await download(`/api/v1/payment-runs/${id}/${file}`, name); await q.refetch() } catch (e) { setDlErr(e instanceof Error ? e.message : 'Download failed') }
  }
  const mine = !!r && r.createdBy === user?.id
  return (
    <QueryState q={q}>
      {r && (
        <>
          <PageHeader title={r.number} subtitle={`${r.itemCount} payment(s) · ${money(r.total, r.currency)} · execution ${date(r.executionDate)}`} actions={
            <>
              <StatusBadge status={r.status} />
              {r.status !== 'CANCELLED' && <>
                {r.sepaAvailable && <Button variant="secondary" onClick={() => get('sepa.xml', `${r.number}.xml`)}>Download SEPA file</Button>}
                <Button variant="secondary" onClick={() => get('payments.csv', `${r.number}.csv`)}>Download CSV</Button>
              </>}
              {r.status === 'DRAFT' && <>
                <Button disabled={act.isPending} title={mine ? 'With segregation of duties, someone else must confirm a run you created' : undefined}
                  onClick={() => window.confirm(`Confirm that the bank accepted ${r.number}? All ${r.itemCount} invoices will be marked paid.`) && act.mutate('confirm')}>Confirm as paid</Button>
                <Button variant="secondary" onClick={() => window.confirm('Cancel this payment run? Its invoices become available for another run.') && act.mutate('cancel')}>Cancel run</Button>
              </>}
            </>
          } />
          <div className="space-y-4">
            <ErrorLine message={act.message ?? dlErr} />
            {r.status === 'DRAFT' && <Alert tone="info">Download the SEPA file (or the CSV), upload it in your online banking, and confirm here once the bank has accepted it. The file's message id is {r.number}, so the bank refuses it if it is uploaded twice.</Alert>}
            <Card title="Details"><DL items={[['Pay from', `${r.debtorName} · ${formatIban(r.debtorIban)}${r.debtorBic ? ` · ${r.debtorBic}` : ''}`], ['Status', label(r.status)], ['Created by', r.createdByName], ['File downloaded', r.exportedAt ? date(r.exportedAt) : 'Not yet'], ['Confirmed', r.confirmedAt ? `${date(r.confirmedAt)} by ${r.confirmedByName}` : '–']]} /></Card>
            <Card title="Payments">
              <Table head={['Invoice', 'Payee', 'IBAN', 'BIC', 'Reference', 'Amount']}>
                {r.items.map((i) => <tr key={i.id}><Td><Link className="text-indigo-700 hover:underline" to={`/invoices/${i.invoiceId}`}>{i.invoiceNumber}</Link></Td><Td>{i.creditorName}</Td><Td className="font-mono text-xs">{formatIban(i.creditorIban)}</Td><Td>{i.creditorBic ?? '–'}</Td><Td>{i.remittance}</Td><Td>{money(i.amount, r.currency)}</Td></tr>)}
              </Table>
            </Card>
          </div>
        </>
      )}
    </QueryState>
  )
}

function List() {
  const nav = useNavigate()
  const [status, setStatus] = useState('')
  const [page, setPage] = useState(0)
  const res = useQuery({ queryKey: ['payment-runs', 'list', status, page], queryFn: () => api<Page<PaymentRunSummary>>(`/api/v1/payment-runs${qs({ status, page, size: 20 })}`) })
  return (
    <>
      <PageHeader title="Payment runs" actions={<Button onClick={() => nav('new')}>New payment run</Button>} />
      <Card>
        <Select aria-label="Status" className="mb-3 max-w-52" value={status} onChange={(e) => { setStatus(e.target.value); setPage(0) }}>
          <option value="">All statuses</option>
          {['DRAFT', 'CONFIRMED', 'CANCELLED'].map((s) => <option key={s} value={s}>{label(s)}</option>)}
        </Select>
        <QueryState q={res}>
          {!res.data?.items.length ? <Empty>No payment runs yet.</Empty> : (
            <Table head={['Number', 'Execution date', 'Payments', 'Total', 'Status']}>
              {res.data.items.map((r) => <tr key={r.id}><Td><Link className="text-indigo-700 hover:underline" to={r.id}>{r.number}</Link></Td><Td>{date(r.executionDate)}</Td><Td>{r.itemCount}</Td><Td>{money(r.total, r.currency)}</Td><Td><StatusBadge status={r.status} /></Td></tr>)}
            </Table>
          )}
          <Pager page={res.data} onPage={setPage} />
        </QueryState>
      </Card>
    </>
  )
}

export default function Payments() {
  return (
    <Routes>
      <Route index element={<List />} />
      <Route path="new" element={<NewRun />} />
      <Route path=":id" element={<Detail />} />
    </Routes>
  )
}
