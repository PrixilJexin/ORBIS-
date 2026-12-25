import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { api } from '../lib/api'
import { useAuth } from '../auth/AuthContext'
import { money } from '../lib/format'
import type { InboxItem } from '../lib/types'
import { Card, PageHeader, Stat } from '../components/ui'
import { useBaseCurrency } from '../lib/hooks'
import { QueryState } from '../components/Shared'

interface Overview {
  openRequisitions: number
  pendingApprovals: number
  openPurchaseOrders: number
  spendInPeriod: string
  invoicesAwaitingApproval: number
  invoicesWithMatchExceptions: number
  payablesOutstanding: string
  payablesOverdue: string
  inventoryValue: string
  lowStockProducts: number
  outOfStockProducts: number
  unconvertedDocuments?: number
}

function Kpis() {
  const q = useQuery({ queryKey: ['analytics', 'overview'], queryFn: () => api<Overview>('/api/v1/analytics/overview') })
  const d = q.data
  const cur = useBaseCurrency()
  return (
    <QueryState q={q}>
      {d && (
        <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
          <Stat title="Open requisitions" value={d.openRequisitions} />
          <Stat title="Pending approvals" value={d.pendingApprovals} />
          <Stat title="Open purchase orders" value={d.openPurchaseOrders} />
          <Stat title="Spend (last 90 days)" value={money(d.spendInPeriod, cur)} />
          <Stat title="Invoices awaiting approval" value={d.invoicesAwaitingApproval} />
          <Stat title="Invoices with match exceptions" value={d.invoicesWithMatchExceptions} tone={d.invoicesWithMatchExceptions ? 'red' : undefined} />
          <Stat title="Payables outstanding" value={money(d.payablesOutstanding, cur)} />
          <Stat title="Payables overdue" value={money(d.payablesOverdue, cur)} tone={Number(d.payablesOverdue) > 0 ? 'red' : undefined} />
          <Stat title="Inventory value" value={money(d.inventoryValue, cur)} />
          <Stat title="Low stock products" value={d.lowStockProducts} tone={d.lowStockProducts ? 'amber' : undefined} />
          <Stat title="Out of stock" value={d.outOfStockProducts} tone={d.outOfStockProducts ? 'red' : undefined} />
          {!!d.unconvertedDocuments && <p className="col-span-full text-xs text-amber-700">{d.unconvertedDocuments} order(s) or invoice(s) in a foreign currency have no exchange rate and are not included in the amounts. Add the rates in Settings → Organization.</p>}
        </div>
      )}
    </QueryState>
  )
}

function MyInbox() {
  const q = useQuery({ queryKey: ['approvals', 'inbox'], queryFn: () => api<InboxItem[]>('/api/v1/approvals/inbox') })
  return (
    <Card title="Waiting for your decision" actions={<Link className="text-sm text-indigo-700 hover:underline" to="/approvals">Open inbox</Link>}>
      <QueryState q={q}>
        <p className="text-sm">
          {q.data?.length ? <><strong>{q.data.length}</strong> item(s) need your approval{q.data.some((i) => i.overdue) && <span className="text-red-600"> – some are overdue</span>}.</> : 'Nothing is waiting for you.'}
        </p>
      </QueryState>
    </Card>
  )
}

export default function Dashboard() {
  const { user, can } = useAuth()
  return (
    <>
      <PageHeader title={`Welcome, ${user?.fullName.split(' ')[0] ?? ''}`} subtitle="Here is where things stand in your organization." />
      <div className="space-y-4">
        {can('ANALYTICS_READ') && <Kpis />}
        {can('APPROVAL_DECIDE') && <MyInbox />}
        {!can('ANALYTICS_READ') && (
          <Card title="Quick links">
            <ul className="list-disc space-y-1 pl-5 text-sm">
              {can('REQ_CREATE') && <li><Link className="text-indigo-700 hover:underline" to="/requisitions">Create a purchase requisition</Link></li>}
              {can('STOCK_READ') && <li><Link className="text-indigo-700 hover:underline" to="/stock">Check stock levels</Link></li>}
              {can('GOODS_RECEIVE') && <li><Link className="text-indigo-700 hover:underline" to="/receipts">Receive goods</Link></li>}
            </ul>
          </Card>
        )}
      </div>
    </>
  )
}
