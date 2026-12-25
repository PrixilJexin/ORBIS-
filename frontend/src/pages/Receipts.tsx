import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, Route, Routes, useNavigate, useParams, useSearchParams } from 'react-router-dom'
import { api, post, qs } from '../lib/api'
import { useAuth } from '../auth/AuthContext'
import { useAction } from '../lib/hooks'
import { date, isoDay, label, qty } from '../lib/format'
import type { ExpectedItems, Page, PurchaseOrderSummary, Receipt, ReceiptSummary, Warehouse } from '../lib/types'
import { Alert, Button, Card, DL, Empty, Field, Input, PageHeader, Pager, Select, Table, Td, Textarea } from '../components/ui'
import { Attachments, ErrorLine, QueryState } from '../components/Shared'

const DEC = /^\d{1,12}(\.\d{1,4})?$/

function NewReceipt() {
  const nav = useNavigate()
  const [params, setParams] = useSearchParams()
  const poId = params.get('po') ?? ''
  const pos = useQuery({ queryKey: ['purchase-orders', 'receivable'], queryFn: async () => {
    const [a, b] = await Promise.all([api<Page<PurchaseOrderSummary>>('/api/v1/purchase-orders?status=SENT&size=100'), api<Page<PurchaseOrderSummary>>('/api/v1/purchase-orders?status=PARTIALLY_RECEIVED&size=100')])
    return [...a.items, ...b.items]
  } })
  const whs = useQuery({ queryKey: ['warehouses'], queryFn: () => api<Warehouse[]>('/api/v1/warehouses') })
  const exp = useQuery({ queryKey: ['receipts', 'expected', poId], enabled: !!poId, queryFn: () => api<ExpectedItems>(`/api/v1/goods-receipts/expected/${poId}`) })
  const [warehouseId, setWarehouseId] = useState('')
  const [note, setNote] = useState('')
  const [rdate, setRdate] = useState(isoDay())
  const [notes, setNotes] = useState('')
  const [vals, setVals] = useState<Record<string, { r: string; d: string; x: string }>>({})
  const get = (id: string) => vals[id] ?? { r: '', d: '0', x: '0' }
  const set = (id: string, k: 'r' | 'd' | 'x', v: string) => setVals((s) => ({ ...s, [id]: { ...get(id), [k]: v } }))
  const lines = (exp.data?.lines ?? []).filter((l) => get(l.poLineId).r !== '' && Number(get(l.poLineId).r) > 0)
  const bad = lines.some((l) => { const v = get(l.poLineId); return ![v.r, v.d, v.x].every((n) => DEC.test(n)) || Number(v.d) + Number(v.x) > Number(v.r) })
  const save = useAction(() => post<{ id: string }>('/api/v1/goods-receipts', {
    purchaseOrderId: poId, warehouseId, deliveryNote: note, receiptDate: rdate, notes: notes || null,
    lines: lines.map((l) => ({ poLineId: l.poLineId, receivedQuantity: get(l.poLineId).r, damagedQuantity: get(l.poLineId).d, rejectedQuantity: get(l.poLineId).x })),
  }), [['receipts'], ['purchase-orders'], ['stock'], ['inventory']], (r) => nav(`/receipts/${r.id}`))
  return (
    <>
      <PageHeader title="Receive goods" subtitle="Record what physically arrived. Only accepted quantities (received minus damaged and rejected) are added to stock." />
      <Card>
        <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
          <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
            <Field label="Purchase order">{(id) => <Select id={id} value={poId} onChange={(e) => { setParams(e.target.value ? { po: e.target.value } : {}); setVals({}) }}><option value="">Choose…</option>{pos.data?.map((p) => <option key={p.id} value={p.id}>{p.number} – {p.supplierName}</option>)}</Select>}</Field>
            <Field label="Warehouse">{(id) => <Select id={id} value={warehouseId} onChange={(e) => setWarehouseId(e.target.value)}><option value="">Choose…</option>{whs.data?.filter((w) => w.status === 'ACTIVE').map((w) => <option key={w.id} value={w.id}>{w.code} – {w.name}</option>)}</Select>}</Field>
            <Field label="Delivery note no." hint="Prevents the same delivery being booked twice">{(id) => <Input id={id} value={note} onChange={(e) => setNote(e.target.value)} maxLength={64} />}</Field>
            <Field label="Receipt date">{(id) => <Input id={id} type="date" max={isoDay()} value={rdate} onChange={(e) => setRdate(e.target.value)} />}</Field>
          </div>
          {exp.isError && <ErrorLine message="Could not load the expected items for this order." />}
          {exp.data && !exp.data.receivable && <Alert tone="warning">This order is {label(exp.data.status)} and cannot receive goods.</Alert>}
          {exp.data?.receivable && (
            <Table head={['#', 'SKU', 'Description', 'Ordered', 'Already received', 'Remaining', 'Received now', 'Damaged', 'Rejected']}>
              {exp.data.lines.map((l) => (
                <tr key={l.poLineId}>
                  <Td>{l.lineNo}</Td><Td>{l.sku ?? '–'}</Td><Td>{l.description}</Td><Td>{qty(l.ordered)}</Td><Td>{qty(l.received)}</Td><Td>{qty(l.remaining)}</Td>
                  <Td><Input aria-label={`Received quantity line ${l.lineNo}`} inputMode="decimal" className="w-24" value={get(l.poLineId).r} onChange={(e) => set(l.poLineId, 'r', e.target.value)} /></Td>
                  <Td><Input aria-label={`Damaged quantity line ${l.lineNo}`} inputMode="decimal" className="w-20" value={get(l.poLineId).d} onChange={(e) => set(l.poLineId, 'd', e.target.value)} /></Td>
                  <Td><Input aria-label={`Rejected quantity line ${l.lineNo}`} inputMode="decimal" className="w-20" value={get(l.poLineId).x} onChange={(e) => set(l.poLineId, 'x', e.target.value)} /></Td>
                </tr>
              ))}
            </Table>
          )}
          <Field label="Notes">{(id) => <Textarea id={id} value={notes} onChange={(e) => setNotes(e.target.value)} maxLength={1000} />}</Field>
          {bad && <Alert tone="warning">Check the quantities: use numbers, and damaged plus rejected cannot exceed what was received.</Alert>}
          <ErrorLine message={save.message} />
          <div className="flex justify-end gap-2"><Button variant="secondary" onClick={() => nav('/receipts')}>Cancel</Button><Button type="submit" disabled={!poId || !warehouseId || !note.trim() || !lines.length || bad || save.isPending}>Book receipt</Button></div>
        </form>
      </Card>
    </>
  )
}

function Detail() {
  const { id = '' } = useParams()
  const { can } = useAuth()
  const q = useQuery({ queryKey: ['receipts', id], queryFn: () => api<Receipt>(`/api/v1/goods-receipts/${id}`) })
  const r = q.data
  return (
    <QueryState q={q}>
      {r && (
        <>
          <PageHeader title={r.number} subtitle={`Delivery note ${r.deliveryNote}`} />
          <div className="space-y-4">
            <Card title="Details"><DL items={[['Purchase order', can('PO_READ') ? <Link className="text-indigo-700 hover:underline" to={`/purchase-orders/${r.purchaseOrderId}`}>{r.purchaseOrderNumber}</Link> : r.purchaseOrderNumber], ['Warehouse', r.warehouseCode], ['Date', date(r.receiptDate)], ['Received by', r.receivedByName], ['Order status now', label(r.purchaseOrderStatus)], ['Notes', r.notes]]} /></Card>
            <Card title="Lines"><Table head={['#', 'SKU', 'Description', 'Received', 'Damaged', 'Rejected', 'Accepted into stock']}>{r.lines.map((l) => <tr key={l.lineNo}><Td>{l.lineNo}</Td><Td>{l.sku ?? '–'}</Td><Td>{l.description}</Td><Td>{qty(l.receivedQuantity)}</Td><Td>{qty(l.damagedQuantity)}</Td><Td>{qty(l.rejectedQuantity)}</Td><Td className="font-medium">{qty(l.acceptedQuantity)}</Td></tr>)}</Table></Card>
            <Attachments ownerType="GOODS_RECEIPT" ownerId={r.id} canWrite={can('GOODS_RECEIVE')} />
          </div>
        </>
      )}
    </QueryState>
  )
}

function List() {
  const { can } = useAuth()
  const [page, setPage] = useState(0)
  const res = useQuery({ queryKey: ['receipts', 'list', page], queryFn: () => api<Page<ReceiptSummary>>(`/api/v1/goods-receipts${qs({ page, size: 20 })}`) })
  return (
    <>
      <PageHeader title="Goods receipts" actions={can('GOODS_RECEIVE') && <Link to="new" className="rounded-md bg-indigo-600 px-3 py-1.5 text-sm font-medium text-white hover:bg-indigo-700">Receive goods</Link>} />
      <Card>
        <QueryState q={res}>
          {!res.data?.items.length ? <Empty>No goods receipts yet.</Empty> : (
            <Table head={['Number', 'Delivery note', 'Date', 'Booked']}>{res.data.items.map((r) => <tr key={r.id}><Td><Link className="text-indigo-700 hover:underline" to={r.id}>{r.number}</Link></Td><Td>{r.deliveryNote}</Td><Td>{date(r.receiptDate)}</Td><Td>{date(r.createdAt)}</Td></tr>)}</Table>
          )}
          <Pager page={res.data} onPage={setPage} />
        </QueryState>
      </Card>
    </>
  )
}

export default function Receipts() {
  const { can } = useAuth()
  return (
    <Routes>
      <Route index element={<List />} />
      {can('GOODS_RECEIVE') && <Route path="new" element={<NewReceipt />} />}
      <Route path=":id" element={<Detail />} />
    </Routes>
  )
}
