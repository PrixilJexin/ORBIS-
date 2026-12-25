import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Bar, BarChart, CartesianGrid, Legend, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { api, download, qs } from '../lib/api'
import { useAction } from '../lib/hooks'
import { isoDay, label, money } from '../lib/format'
import { Button, Card, Empty, Field, Input, PageHeader, Stat, Table, Tabs, Td } from '../components/ui'
import { useBaseCurrency } from '../lib/hooks'
import { ErrorLine, QueryState } from '../components/Shared'

type Row = Record<string, string | number | null>
const num = (v: unknown) => Number(v ?? 0)

function Chart({ title, rows, x, bars, format }: { title: string; rows: Row[] | undefined; x: string; bars: { key: string; name: string; color: string }[]; format?: (n: number) => string }) {
  return (
    <Card title={title}>
      {!rows?.length ? <Empty>No data in this period.</Empty> : (
        <div role="img" aria-label={title} className="h-64">
          <ResponsiveContainer width="100%" height="100%">
            <BarChart data={rows.map((r) => ({ ...r, ...Object.fromEntries(bars.map((b) => [b.key, num(r[b.key])])) }))}>
              <CartesianGrid strokeDasharray="3 3" vertical={false} />
              <XAxis dataKey={x} tick={{ fontSize: 11 }} interval={0} tickFormatter={(v) => { const s = label(String(v)); return s.length > 12 ? `${s.slice(0, 11)}…` : s }} />
              <YAxis tick={{ fontSize: 11 }} width={60} tickFormatter={(v) => (format ? format(Number(v)) : String(v))} />
              <Tooltip formatter={(v) => (format ? format(Number(v)) : String(v))} />
              {bars.length > 1 && <Legend />}
              {bars.map((b) => <Bar key={b.key} dataKey={b.key} name={b.name} fill={b.color} radius={[3, 3, 0, 0]} />)}
            </BarChart>
          </ResponsiveContainer>
        </div>
      )}
    </Card>
  )
}

function Procurement({ qsr }: { qsr: string }) {
  const q = useQuery({ queryKey: ['analytics', 'procurement', qsr], queryFn: () => api<Record<string, Row[]>>(`/api/v1/analytics/procurement${qsr}`) })
  const d = q.data
  const cur = useBaseCurrency()
  const eur = (n: number) => money(n, cur)
  return (
    <QueryState q={q}>
      <div className="grid gap-4 lg:grid-cols-2">
        <Chart title="Spend by month" rows={d?.spendByMonth} x="month" bars={[{ key: 'spend', name: 'Spend', color: '#4f46e5' }]} format={eur} />
        <Chart title="Top suppliers by spend" rows={d?.spendBySupplier} x="supplier" bars={[{ key: 'spend', name: 'Spend', color: '#0891b2' }]} format={eur} />
        <Chart title="Orders by status" rows={d?.ordersByStatus} x="status" bars={[{ key: 'count', name: 'Orders', color: '#4f46e5' }]} />
        <Chart title="Requisitions by status" rows={d?.requisitionsByStatus} x="status" bars={[{ key: 'count', name: 'Requisitions', color: '#7c3aed' }]} />
        <Card title="Approval turnaround" className="lg:col-span-1">
          {!d?.approvalTurnaroundHours?.length ? <Empty>No completed approvals.</Empty> : (
            <Table head={['Record type', 'Approvals', 'Average hours']}>
              {d.approvalTurnaroundHours.map((r) => <tr key={String(r.entityType)}><Td>{label(String(r.entityType))}</Td><Td>{r.approvals}</Td><Td>{r.avgHours}</Td></tr>)}
            </Table>
          )}
        </Card>
        <Card title="Supplier performance">
          {!d?.supplierPerformance?.length ? <Empty>No received orders.</Empty> : (
            <Table head={['Supplier', 'Orders', 'Measured deliveries', 'On time', 'On time %']}>
              {d.supplierPerformance.map((r, i) => (
                <tr key={i}>
                  <Td>{r.supplier}</Td><Td>{r.orders}</Td><Td>{r.measuredDeliveries ?? '–'}</Td>
                  <Td>{r.onTimeDeliveries ?? '–'}</Td><Td>{r.onTimePercent == null ? '–' : `${r.onTimePercent}%`}</Td>
                </tr>
              ))}
            </Table>
          )}
        </Card>
      </div>
    </QueryState>
  )
}

function Inventory({ qsr }: { qsr: string }) {
  const q = useQuery({ queryKey: ['analytics', 'inventory', qsr], queryFn: () => api<Record<string, Row[] | number | string>>(`/api/v1/analytics/inventory${qsr}`) })
  const d = q.data
  const cur = useBaseCurrency()
  return (
    <QueryState q={q}>
      <div className="mb-4 grid grid-cols-2 gap-3 lg:grid-cols-4">
        <Stat title="Total stock value" value={money(d?.totalValue as string, cur)} />
        <Stat title="Low-stock products" value={String(d?.lowStockProducts ?? 0)} tone={num(d?.lowStockProducts) ? 'amber' : undefined} />
      </div>
      <div className="grid gap-4 lg:grid-cols-2">
        <Chart title="Valuation by category" rows={d?.valuationByCategory as Row[]} x="category" bars={[{ key: 'value', name: 'Value', color: '#4f46e5' }]} format={(n) => money(n, cur)} />
        <Chart title="Movements by type" rows={d?.movementsByType as Row[]} x="type" bars={[{ key: 'movements', name: 'Movements', color: '#0891b2' }]} />
        <Chart title="Most consumed products" rows={d?.topConsumed as Row[]} x="sku" bars={[{ key: 'quantity', name: 'Quantity', color: '#7c3aed' }]} />
      </div>
    </QueryState>
  )
}

function Finance({ qsr }: { qsr: string }) {
  const q = useQuery({ queryKey: ['analytics', 'finance', qsr], queryFn: () => api<Record<string, Row[] | number | string>>(`/api/v1/analytics/finance${qsr}`) })
  const d = q.data
  const cur = useBaseCurrency()
  return (
    <QueryState q={q}>
      <div className="mb-4 grid grid-cols-2 gap-3 lg:grid-cols-4">
        <Stat title="Paid in period" value={money(d?.paidInPeriod as string, cur)} />
        <Stat title="Invoices in period" value={String(d?.invoicesInPeriod ?? 0)} />
        <Stat title="Invoices with exceptions" value={String(d?.invoicesWithExceptions ?? 0)} />
        <Stat title="Exception rate" value={`${d?.exceptionRatePercent ?? 0}%`} />
      </div>
      <div className="grid gap-4 lg:grid-cols-2">
        <Chart title="Invoices by status" rows={d?.invoicesByStatus as Row[]} x="status" bars={[{ key: 'total', name: 'Total', color: '#4f46e5' }]} format={(n) => money(n, cur)} />
        <Chart title="Payables aging" rows={d?.payablesAging as Row[]} x="bucket" bars={[{ key: 'total', name: 'Total', color: '#dc2626' }]} format={(n) => money(n, cur)} />
        <Chart title="Match exceptions by cause" rows={d?.exceptionsByCode as Row[]} x="code" bars={[{ key: 'count', name: 'Exceptions', color: '#f59e0b' }]} />
        <Chart title="Spend without a purchase order, by category (net)" rows={d?.nonPoSpendByCategory as Row[]} x="category" bars={[{ key: 'net', name: 'Net', color: '#0d9488' }]} format={(n) => money(n, cur)} />
      </div>
    </QueryState>
  )
}

const EXPORTS = [
  ['purchase-orders', 'Purchase orders'],
  ['invoices', 'Invoices'],
  ['supplier-spend', 'Supplier spend'],
  ['inventory-valuation', 'Inventory valuation'],
] as const

export default function Reports() {
  const [tab, setTab] = useState('procurement')
  const [from, setFrom] = useState(isoDay(-90))
  const [to, setTo] = useState(isoDay())
  const qsr = qs({ from, to })
  const exp = useAction((r: string) => download(`/api/v1/analytics/export/${r}.csv${qsr}`, `${r}.csv`))
  return (
    <>
      <PageHeader title="Reports" subtitle="Analytics for the selected period" />
      <Card className="mb-4">
        <div className="flex flex-wrap items-end gap-3">
          <Field label="From">{(id) => <Input id={id} type="date" value={from} max={to} onChange={(e) => setFrom(e.target.value)} />}</Field>
          <Field label="To">{(id) => <Input id={id} type="date" value={to} min={from} onChange={(e) => setTo(e.target.value)} />}</Field>
          <div className="ml-auto flex flex-wrap gap-2">
            {EXPORTS.map(([k, t]) => <Button key={k} variant="secondary" disabled={exp.isPending} onClick={() => exp.mutate(k)}>CSV: {t}</Button>)}
          </div>
        </div>
        <div className="mt-2"><ErrorLine message={exp.message} /></div>
      </Card>
      <Tabs tabs={[{ id: 'procurement', label: 'Procurement' }, { id: 'inventory', label: 'Inventory' }, { id: 'finance', label: 'Finance' }]} active={tab} onChange={setTab} />
      {tab === 'procurement' && <Procurement qsr={qsr} />}
      {tab === 'inventory' && <Inventory qsr={qsr} />}
      {tab === 'finance' && <Finance qsr={qsr} />}
    </>
  )
}
