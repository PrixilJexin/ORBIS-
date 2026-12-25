import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useNavigate } from 'react-router-dom'
import { api, post, qs } from '../lib/api'
import { useAction } from '../lib/hooks'
import { dateTime } from '../lib/format'
import type { NotificationItem, Page } from '../lib/types'
import { Button, Card, Empty, PageHeader, Pager } from '../components/ui'
import { ErrorLine, QueryState } from '../components/Shared'

const PATHS: Record<string, string> = {
  PurchaseRequisition: '/requisitions', Requisition: '/requisitions', REQUISITION: '/requisitions',
  PurchaseOrder: '/purchase-orders', PURCHASE_ORDER: '/purchase-orders',
  Invoice: '/invoices', INVOICE: '/invoices',
  CREDIT_NOTE: '/invoices/credit-notes', CreditNote: '/invoices/credit-notes',
  Product: '/stock', PRODUCT: '/stock',
}

export default function Notifications() {
  const [page, setPage] = useState(0)
  const [unreadOnly, setUnreadOnly] = useState(false)
  const nav = useNavigate()
  const q = useQuery({ queryKey: ['notifications', 'list', page, unreadOnly], queryFn: () => api<Page<NotificationItem>>(`/api/v1/notifications${qs({ page, size: 20, unreadOnly })}`) })
  const read = useAction((id: string) => post(`/api/v1/notifications/${id}/read`), [['notifications']])
  const readAll = useAction(() => post('/api/v1/notifications/read-all'), [['notifications']])
  const open = (n: NotificationItem) => {
    if (!n.read) read.mutate(n.id)
    const base = n.entityType && PATHS[n.entityType]
    if (base && n.entityId) nav(base === '/stock' ? base : `${base}/${n.entityId}`)
  }
  return (
    <>
      <PageHeader title="Notifications" actions={
        <>
          <label className="flex items-center gap-2 text-sm"><input type="checkbox" checked={unreadOnly} onChange={(e) => { setUnreadOnly(e.target.checked); setPage(0) }} /> Unread only</label>
          <Button variant="secondary" disabled={readAll.isPending} onClick={() => readAll.mutate(undefined)}>Mark all as read</Button>
        </>
      } />
      <ErrorLine message={read.message ?? readAll.message} />
      <Card>
        <QueryState q={q}>
          {!q.data?.items.length ? <Empty>You are all caught up.</Empty> : (
            <ul className="divide-y divide-slate-100">
              {q.data.items.map((n) => (
                <li key={n.id}>
                  <button type="button" onClick={() => open(n)} className="flex w-full items-start gap-3 px-2 py-3 text-left hover:bg-slate-50">
                    <span aria-hidden className={`mt-1.5 h-2 w-2 shrink-0 rounded-full ${n.read ? 'bg-transparent' : 'bg-indigo-600'}`} />
                    <span className="min-w-0 flex-1">
                      <span className={`block text-sm ${n.read ? '' : 'font-semibold'}`}>{n.title}</span>
                      <span className="block text-sm text-slate-600">{n.message}</span>
                      <span className="text-xs text-slate-400">{dateTime(n.createdAt)}{n.read ? '' : ' · unread'}</span>
                    </span>
                  </button>
                </li>
              ))}
            </ul>
          )}
          <Pager page={q.data} onPage={setPage} />
        </QueryState>
      </Card>
    </>
  )
}
