import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { api, post } from '../lib/api'
import { useAuth } from '../auth/AuthContext'
import { useAction } from '../lib/hooks'
import { dateTime, label, money } from '../lib/format'
import type { InboxItem, Page, User } from '../lib/types'
import { Badge, Button, Card, Empty, Field, Modal, PageHeader, Select, Table, Td } from '../components/ui'
import { CommentDialog, ErrorLine, QueryState } from '../components/Shared'

const PATHS = { REQUISITION: '/requisitions', PURCHASE_ORDER: '/purchase-orders', INVOICE: '/invoices' } as const

type Dialog = { kind: 'approve' | 'reject' | 'request-info'; item: InboxItem } | { kind: 'delegate'; item: InboxItem } | null

function DelegateDialog({ item, onClose, onDone }: { item: InboxItem; onClose: () => void; onDone: () => void }) {
  const users = useQuery({ queryKey: ['users', 'all'], queryFn: () => api<Page<User>>('/api/v1/users?size=100') })
  const [userId, setUserId] = useState('')
  const act = useAction(() => post(`/api/v1/approvals/${item.taskId}/delegate`, { userId, comment: '' }), [['approvals']], onDone)
  const { user } = useAuth()
  return (
    <Modal open title={`Delegate ${item.entityRef}`} onClose={onClose}>
      <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); act.mutate(undefined) }}>
        <Field label="Delegate to">
          {(id) => (
            <Select id={id} value={userId} onChange={(e) => setUserId(e.target.value)} required>
              <option value="">Choose a colleague…</option>
              {users.data?.items.filter((u) => u.id !== user?.id && u.status === 'ACTIVE').map((u) => <option key={u.id} value={u.id}>{u.fullName} ({u.roles.map(label).join(', ')})</option>)}
            </Select>
          )}
        </Field>
        <ErrorLine message={act.message} />
        <div className="flex justify-end gap-2">
          <Button variant="secondary" onClick={onClose}>Cancel</Button>
          <Button type="submit" disabled={!userId || act.isPending}>Delegate</Button>
        </div>
      </form>
    </Modal>
  )
}

export default function Approvals() {
  const { can } = useAuth()
  // A work queue must never show a cached list: the dashboard shares this query, and with the global staleTime an
  // approver opening this page right after the dashboard would see 'nothing waiting' although a request had arrived.
  const q = useQuery({ queryKey: ['approvals', 'inbox'], queryFn: () => api<InboxItem[]>('/api/v1/approvals/inbox'), refetchOnMount: 'always', refetchInterval: 30_000 })
  const [dialog, setDialog] = useState<Dialog>(null)
  const invalidate = [['approvals'], ['requisitions'], ['purchase-orders'], ['invoices'], ['notifications'], ['analytics']]
  const decide = useAction(
    (v: { taskId: string; kind: string; comment: string }) => post(`/api/v1/approvals/${v.taskId}/${v.kind}`, { comment: v.comment }),
    invalidate,
    () => setDialog(null),
  )
  return (
    <>
      <PageHeader title="Approvals" subtitle="Items waiting for your decision" />
      <Card>
        <QueryState q={q}>
          {!q.data?.length ? <Empty>Nothing is waiting for you.</Empty> : (
            <Table head={['Record', 'Type', 'Amount', 'Submitted by', 'Step', 'Due', '']}>
              {q.data.map((i) => (
                <tr key={i.taskId}>
                  <Td><Link className="text-indigo-700 hover:underline" to={`${PATHS[i.entityType]}/${i.entityId}`}>{i.entityRef}</Link></Td>
                  <Td>{label(i.entityType)}</Td>
                  <Td>{money(i.amount, i.currency)}</Td>
                  <Td>{i.submitterName}</Td>
                  <Td>{i.stepNo} · {label(i.role)}</Td>
                  <Td>{dateTime(i.dueAt)} {i.overdue && <Badge tone="red">Overdue</Badge>}</Td>
                  <Td className="space-x-1 whitespace-nowrap text-right">
                    <Button onClick={() => setDialog({ kind: 'approve', item: i })}>Approve</Button>
                    <Button variant="secondary" onClick={() => setDialog({ kind: 'request-info', item: i })}>Ask for info</Button>
                    <Button variant="danger" onClick={() => setDialog({ kind: 'reject', item: i })}>Reject</Button>
                    {can('USER_READ') && <Button variant="ghost" onClick={() => setDialog({ kind: 'delegate', item: i })}>Delegate</Button>}
                  </Td>
                </tr>
              ))}
            </Table>
          )}
        </QueryState>
      </Card>
      {dialog && dialog.kind !== 'delegate' && (
        <CommentDialog
          open
          title={`${label(dialog.kind)} ${dialog.item.entityRef}`}
          required={dialog.kind !== 'approve'}
          confirmLabel={label(dialog.kind)}
          busy={decide.isPending}
          error={decide.message}
          onClose={() => setDialog(null)}
          onSubmit={(comment) => decide.mutate({ taskId: dialog.item.taskId, kind: dialog.kind, comment })}
        />
      )}
      {dialog?.kind === 'delegate' && <DelegateDialog item={dialog.item} onClose={() => setDialog(null)} onDone={() => setDialog(null)} />}
    </>
  )
}
