import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { api, qs } from '../lib/api'
import { dateTime } from '../lib/format'
import type { AuditEntry, Page } from '../lib/types'
import { Button, Card, Empty, Field, Input, Modal, PageHeader, Pager, Table, Td } from '../components/ui'
import { QueryState } from '../components/Shared'

export default function Audit() {
  const [f, setF] = useState({ entityType: '', action: '', from: '', to: '' })
  const [applied, setApplied] = useState(f)
  const [page, setPage] = useState(0)
  const [sel, setSel] = useState<AuditEntry | null>(null)
  const q = useQuery({
    queryKey: ['audit', applied, page],
    queryFn: () => api<Page<AuditEntry>>(`/api/v1/audit-logs${qs({ ...applied, from: applied.from ? `${applied.from}T00:00:00Z` : '', to: applied.to ? `${applied.to}T23:59:59Z` : '', page, size: 25 })}`),
  })
  return (
    <>
      <PageHeader title="Audit log" subtitle="Append-only record of who did what. Entries cannot be edited or deleted." />
      <Card className="mb-4">
        <form className="flex flex-wrap items-end gap-3" onSubmit={(e) => { e.preventDefault(); setPage(0); setApplied(f) }}>
          <Field label="Record type">{(id) => <Input id={id} placeholder="e.g. PurchaseOrder" value={f.entityType} onChange={(e) => setF({ ...f, entityType: e.target.value })} />}</Field>
          <Field label="Action">{(id) => <Input id={id} placeholder="e.g. PO_APPROVED" value={f.action} onChange={(e) => setF({ ...f, action: e.target.value })} />}</Field>
          <Field label="From">{(id) => <Input id={id} type="date" value={f.from} onChange={(e) => setF({ ...f, from: e.target.value })} />}</Field>
          <Field label="To">{(id) => <Input id={id} type="date" value={f.to} onChange={(e) => setF({ ...f, to: e.target.value })} />}</Field>
          <Button type="submit">Filter</Button>
        </form>
      </Card>
      <Card>
        <QueryState q={q}>
          {!q.data?.items.length ? <Empty>No entries match.</Empty> : (
            <Table head={['When', 'User', 'Action', 'Record', '']}>
              {q.data.items.map((a) => (
                <tr key={a.id}>
                  <Td className="whitespace-nowrap">{dateTime(a.createdAt)}</Td>
                  <Td>{a.userName ?? 'system'}</Td>
                  <Td className="font-mono text-xs">{a.action}</Td>
                  <Td>{a.entityType} <span className="text-xs text-slate-400">{a.entityId?.slice(0, 8)}</span></Td>
                  <Td className="text-right"><Button variant="ghost" onClick={() => setSel(a)}>Details</Button></Td>
                </tr>
              ))}
            </Table>
          )}
          <Pager page={q.data} onPage={setPage} />
        </QueryState>
      </Card>
      <Modal open={!!sel} title={sel?.action ?? ''} onClose={() => setSel(null)} wide>
        {sel && (
          <div className="grid gap-3 md:grid-cols-2">
            <div><p className="mb-1 text-xs font-medium text-slate-500">Before</p><pre className="overflow-x-auto rounded bg-slate-50 p-2 text-xs">{JSON.stringify(sel.previous ?? null, null, 2)}</pre></div>
            <div><p className="mb-1 text-xs font-medium text-slate-500">After</p><pre className="overflow-x-auto rounded bg-slate-50 p-2 text-xs">{JSON.stringify(sel.updated ?? null, null, 2)}</pre></div>
          </div>
        )}
      </Modal>
    </>
  )
}
