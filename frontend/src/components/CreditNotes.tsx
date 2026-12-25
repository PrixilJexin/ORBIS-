import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { api, post } from '../lib/api'
import { useAuth } from '../auth/AuthContext'
import { useAction } from '../lib/hooks'
import { date, isoDay, label, money, qty } from '../lib/format'
import type { CreditableLine, CreditNote, CreditNoteSummary, Invoice } from '../lib/types'
import { Alert, Button, Card, Empty, Field, Input, Modal, Select, StatusBadge, Table, Td, Textarea } from './ui'
import { CommentDialog, ErrorLine, QueryState } from './Shared'

const REASONS = ['RETURN', 'PRICE_CORRECTION', 'DAMAGED', 'OTHER'] as const
const KEYS = [['invoices'], ['credit-notes'], ['analytics'], ['notifications']]
const NUM = /^\d{1,15}(\.\d{1,4})?$/

type Row = { invoiceLineId: string; include: boolean; quantity: string; unitPrice: string }

/** Enter a supplier credit note against an approved or paid invoice. Lines prefill with what can still be credited. */
function CreditNoteForm({ invoice, onClose }: { invoice: Invoice; onClose: () => void }) {
  const creditable = useQuery({ queryKey: ['credit-notes', 'creditable', invoice.id], queryFn: () => api<CreditableLine[]>(`/api/v1/invoices/${invoice.id}/creditable`) })
  const [number, setNumber] = useState('')
  const [creditDate, setCreditDate] = useState(isoDay())
  const [reason, setReason] = useState<(typeof REASONS)[number]>('RETURN')
  const [notes, setNotes] = useState('')
  const [rows, setRows] = useState<Record<string, Row>>({})
  const [localError, setLocalError] = useState<string | null>(null)
  const row = (l: CreditableLine): Row => rows[l.invoiceLineId] ?? { invoiceLineId: l.invoiceLineId, include: false, quantity: '', unitPrice: String(Number(l.unitPrice)) }
  const setRow = (l: CreditableLine, patch: Partial<Row>) => setRows((r) => ({ ...r, [l.invoiceLineId]: { ...row(l), ...patch } }))
  const save = useAction((submit: boolean) => {
    const lines = Object.values(rows).filter((r) => r.include).map((r) => ({ invoiceLineId: r.invoiceLineId, quantity: r.quantity, unitPrice: r.unitPrice }))
    return post<CreditNote>('/api/v1/credit-notes', { invoiceId: invoice.id, supplierCreditNumber: number, creditDate, reason, notes: notes || null, lines })
      .then((cn) => (submit ? post<CreditNote>(`/api/v1/credit-notes/${cn.id}/submit`) : cn))
  }, KEYS, onClose)
  const go = (submit: boolean) => {
    const chosen = Object.values(rows).filter((r) => r.include)
    if (!number.trim()) return setLocalError("Enter the supplier's credit note number")
    if (!chosen.length) return setLocalError('Choose at least one line to credit')
    if (chosen.some((r) => !NUM.test(r.quantity) || Number(r.quantity) <= 0 || !NUM.test(r.unitPrice) || Number(r.unitPrice) <= 0)) {
      return setLocalError('Quantity and unit price must be numbers greater than 0 (max 4 decimals)')
    }
    setLocalError(null)
    save.mutate(submit)
  }
  return (
    <Modal open wide title={`Credit note for ${invoice.number}`} onClose={onClose}>
      <div className="space-y-3">
        <div className="grid gap-3 sm:grid-cols-3">
          <Field label="Supplier credit note number">{(id) => <Input id={id} maxLength={100} value={number} onChange={(e) => setNumber(e.target.value)} />}</Field>
          <Field label="Credit date">{(id) => <Input id={id} type="date" min={invoice.invoiceDate} max={isoDay()} value={creditDate} onChange={(e) => setCreditDate(e.target.value)} />}</Field>
          <Field label="Reason">{(id) => <Select id={id} value={reason} onChange={(e) => setReason(e.target.value as (typeof REASONS)[number])}>{REASONS.map((r) => <option key={r} value={r}>{label(r)}</option>)}</Select>}</Field>
        </div>
        <QueryState q={creditable}>
          <Table head={['Credit', 'Line', 'Description', 'Invoiced', 'Unit price', 'Tax %', 'Still creditable (net)', 'Quantity', 'Unit price credited']}>
            {creditable.data?.map((l) => {
              const r = row(l)
              const none = Number(l.remainingSubtotal) <= 0
              return (
                <tr key={l.invoiceLineId}>
                  <Td><input type="checkbox" aria-label={`Credit line ${l.lineNo}`} disabled={none} checked={r.include} onChange={(e) => setRow(l, { include: e.target.checked })} /></Td>
                  <Td>{l.lineNo}</Td><Td>{l.description}</Td><Td>{qty(l.invoicedQuantity)}</Td><Td>{money(l.unitPrice, invoice.currency)}</Td><Td>{qty(l.taxRate)}</Td>
                  <Td>{money(l.remainingSubtotal, invoice.currency)}</Td>
                  <Td><Input aria-label={`Quantity for line ${l.lineNo}`} inputMode="decimal" className="w-24" disabled={!r.include} value={r.quantity} onChange={(e) => setRow(l, { quantity: e.target.value })} /></Td>
                  <Td><Input aria-label={`Unit price for line ${l.lineNo}`} inputMode="decimal" className="w-28" disabled={!r.include} value={r.unitPrice} onChange={(e) => setRow(l, { unitPrice: e.target.value })} /></Td>
                </tr>
              )
            })}
          </Table>
        </QueryState>
        <p className="text-xs text-slate-500">Returned goods: credit the quantity at the invoiced price. Price correction: credit the full quantity at the price difference. Each line keeps the invoice's tax rate.</p>
        <Field label="Notes">{(id) => <Textarea id={id} maxLength={2000} value={notes} onChange={(e) => setNotes(e.target.value)} />}</Field>
        {localError && <Alert>{localError}</Alert>}
        <ErrorLine message={save.message} />
        <div className="flex justify-end gap-2">
          <Button variant="secondary" onClick={onClose}>Cancel</Button>
          <Button variant="secondary" disabled={save.isPending} onClick={() => go(false)}>Save draft</Button>
          <Button disabled={save.isPending} onClick={() => go(true)}>Submit for approval</Button>
        </div>
      </div>
    </Modal>
  )
}

function SettleDialog({ id, onClose }: { id: string; onClose: () => void }) {
  const [ref, setRef] = useState('')
  const [at, setAt] = useState(isoDay())
  const settle = useAction(() => post(`/api/v1/credit-notes/${id}/settle`, { settlementReference: ref, settledAt: at }), KEYS, onClose)
  return (
    <Modal open title="Record credit settlement" onClose={onClose}>
      <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); settle.mutate(undefined) }}>
        <Field label="Refund or offset reference">{(i) => <Input id={i} required maxLength={100} value={ref} onChange={(e) => setRef(e.target.value)} />}</Field>
        <Field label="Settled on">{(i) => <Input id={i} type="date" max={isoDay()} value={at} onChange={(e) => setAt(e.target.value)} />}</Field>
        <ErrorLine message={settle.message} />
        <div className="flex justify-end gap-2"><Button variant="secondary" onClick={onClose}>Cancel</Button><Button type="submit" disabled={!ref.trim() || settle.isPending}>Mark as settled</Button></div>
      </form>
    </Modal>
  )
}

function CreditNoteRow({ summary, currency }: { summary: CreditNoteSummary; currency: string }) {
  const { can, user } = useAuth()
  const [open, setOpen] = useState(false)
  const [rejecting, setRejecting] = useState(false)
  const [settling, setSettling] = useState(false)
  const detail = useQuery({ queryKey: ['credit-notes', summary.id], queryFn: () => api<CreditNote>(`/api/v1/credit-notes/${summary.id}`), enabled: open })
  const act = useAction((p: { path: string; body?: unknown }) => post(`/api/v1/credit-notes/${summary.id}/${p.path}`, p.body), KEYS, () => setRejecting(false))
  const s = summary.status
  const mine = !!user && detail.data?.createdBy === user.id
  return (
    <>
      <tr id={`cn-${summary.id}`}>
        <Td><button type="button" className="text-indigo-700 hover:underline" aria-expanded={open} onClick={() => setOpen(!open)}>{summary.number}</button></Td>
        <Td>{summary.supplierCreditNumber}</Td><Td>{date(summary.creditDate)}</Td><Td>{label(summary.reason)}</Td>
        <Td>{money(summary.grandTotal, currency)}</Td><Td><StatusBadge status={s} /></Td>
        <Td>
          <div className="flex flex-wrap gap-1">
            {s === 'DRAFT' && can('INVOICE_WRITE') && <Button variant="secondary" disabled={act.isPending} onClick={() => act.mutate({ path: 'submit' })}>Submit</Button>}
            {s === 'PENDING_APPROVAL' && can('INVOICE_OVERRIDE') && <>
              <Button disabled={act.isPending} onClick={() => act.mutate({ path: 'approve', body: {} })}>Approve</Button>
              <Button variant="danger" onClick={() => setRejecting(true)}>Reject</Button>
            </>}
            {s === 'APPROVED' && can('INVOICE_PAY') && <Button variant="secondary" onClick={() => setSettling(true)}>Settle…</Button>}
            {(s === 'DRAFT' || s === 'PENDING_APPROVAL') && can('INVOICE_WRITE') && <Button variant="ghost" onClick={() => window.confirm(`Cancel ${summary.number}?`) && act.mutate({ path: 'cancel' })}>Cancel</Button>}
          </div>
        </Td>
      </tr>
      {act.message && <tr><Td colSpan={7}><ErrorLine message={act.message} /></Td></tr>}
      {open && (
        <tr><Td colSpan={7} className="bg-slate-50">
          <QueryState q={detail}>
            {detail.data && (
              <div className="space-y-1 text-sm">
                {detail.data.lines.map((l) => <div key={l.id}>Line {l.invoiceLineNo}: {qty(l.quantity)} × {money(l.unitPrice, currency)} + {qty(l.taxRate)}% = {money(l.lineTotal, currency)} <span className="text-slate-500">({l.description})</span></div>)}
                <div className="text-slate-600">Entered by {detail.data.createdByName}{detail.data.decidedByName && ` · decided by ${detail.data.decidedByName}`}{detail.data.decisionComment && `: ${detail.data.decisionComment}`}</div>
                {detail.data.settledAt && <div className="text-slate-600">Settled {date(detail.data.settledAt)}, reference {detail.data.settlementReference}</div>}
                {detail.data.notes && <div className="text-slate-600">{detail.data.notes}</div>}
                {mine && s === 'PENDING_APPROVAL' && <div className="text-xs text-amber-700">You entered this credit note, so another finance manager has to approve it.</div>}
              </div>
            )}
          </QueryState>
        </Td></tr>
      )}
      {rejecting && <CommentDialog open title={`Reject ${summary.number}`} required confirmLabel="Reject" busy={act.isPending} error={act.message} onClose={() => setRejecting(false)} onSubmit={(comment) => act.mutate({ path: 'reject', body: { comment } })} />}
      {settling && <SettleDialog id={summary.id} onClose={() => setSettling(false)} />}
    </>
  )
}

export function CreditNotesPanel({ invoice }: { invoice: Invoice }) {
  const { can } = useAuth()
  const [creating, setCreating] = useState(false)
  const q = useQuery({ queryKey: ['credit-notes', 'invoice', invoice.id], queryFn: () => api<CreditNoteSummary[]>(`/api/v1/invoices/${invoice.id}/credit-notes`) })
  const creditable = invoice.status === 'APPROVED' || invoice.status === 'PAID'
  if (!creditable && !q.data?.length) return null
  return (
    <Card title="Credit notes" actions={creditable && can('INVOICE_WRITE') && <Button variant="secondary" onClick={() => setCreating(true)}>New credit note</Button>}>
      <QueryState q={q}>
        {!q.data?.length ? <Empty>No credit notes for this invoice.</Empty> : (
          <Table head={['Number', 'Supplier ref.', 'Date', 'Reason', 'Total', 'Status', '']}>
            {q.data.map((c) => <CreditNoteRow key={c.id} summary={c} currency={invoice.currency} />)}
          </Table>
        )}
      </QueryState>
      {creating && <CreditNoteForm invoice={invoice} onClose={() => setCreating(false)} />}
    </Card>
  )
}
