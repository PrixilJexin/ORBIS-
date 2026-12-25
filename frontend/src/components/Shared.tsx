import { useRef, useState, type ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { api, download, errorMessage, post, qs, upload, del } from '../lib/api'
import { useAuth } from '../auth/AuthContext'
import { useAction } from '../lib/hooks'
import { date, dateTime, label } from '../lib/format'
import type { Attachment, CommentItem, HistoryItem, WorkflowInstance } from '../lib/types'
import { Alert, Button, Card, Empty, Modal, Spinner, StatusBadge, Table, Td, Textarea, Field } from './ui'

export function QueryState({ q, children }: { q: { isPending: boolean; isError: boolean; error: unknown }; children: ReactNode }) {
  if (q.isPending) return <Spinner />
  if (q.isError) return <Alert>{errorMessage(q.error)}</Alert>
  return <>{children}</>
}

export function ErrorLine({ message }: { message: string | null }) {
  return message ? <Alert>{message}</Alert> : null
}

export function History({ items }: { items: HistoryItem[] | undefined }) {
  if (!items) return <Spinner />
  if (!items.length) return <Empty>No history yet.</Empty>
  return (
    <ol className="space-y-2">
      {items.map((h, i) => (
        <li key={i} className="flex flex-wrap items-center gap-2 text-sm">
          <span className="w-40 text-xs text-slate-500">{dateTime(h.createdAt)}</span>
          {h.from && <StatusBadge status={h.from} />}
          {h.from && <span aria-hidden>→</span>}
          <StatusBadge status={h.to} />
          <span className="text-slate-600">{h.userName ?? 'system'}</span>
          {h.comment && <span className="text-slate-500">– {h.comment}</span>}
        </li>
      ))}
    </ol>
  )
}

/** Prompts for a comment before a decision (reject / request info / override). */
export function CommentDialog({ open, title, required, minLength = 1, confirmLabel, onClose, onSubmit, busy, error }: { open: boolean; title: string; required?: boolean; minLength?: number; confirmLabel: string; onClose: () => void; onSubmit: (comment: string) => void; busy?: boolean; error?: string | null }) {
  const [text, setText] = useState('')
  return (
    <Modal open={open} title={title} onClose={onClose}>
      <form
        className="space-y-3"
        onSubmit={(e) => {
          e.preventDefault()
          onSubmit(text.trim())
        }}
      >
        <Field label={required ? 'Reason (required)' : 'Comment (optional)'}>{(id) => <Textarea id={id} value={text} onChange={(e) => setText(e.target.value)} maxLength={1000} minLength={minLength} required={required} />}</Field>
        <ErrorLine message={error ?? null} />
        <div className="flex justify-end gap-2">
          <Button variant="secondary" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" disabled={busy || (required && text.trim().length < minLength)}>
            {confirmLabel}
          </Button>
        </div>
      </form>
    </Modal>
  )
}

export function Attachments({ ownerType, ownerId, canWrite }: { ownerType: 'INVOICE' | 'GOODS_RECEIPT' | 'REQUISITION'; ownerId: string; canWrite: boolean }) {
  const key = ['attachments', ownerType, ownerId]
  const q = useQuery({ queryKey: key, queryFn: () => api<Attachment[]>(`/api/v1/attachments${qs({ ownerType, ownerId })}`) })
  const input = useRef<HTMLInputElement>(null)
  const up = useAction(
    (file: File) => {
      const f = new FormData()
      f.set('file', file)
      return upload(`/api/v1/attachments${qs({ ownerType, ownerId })}`, f)
    },
    [key],
    () => {
      if (input.current) input.current.value = ''
    },
  )
  const rm = useAction((id: string) => del(`/api/v1/attachments/${id}`), [key])
  const dl = useAction((a: Attachment) => download(`/api/v1/attachments/${a.id}/download`, a.filename))
  return (
    <Card title="Documents" actions={canWrite && (
      <>
        <input ref={input} type="file" accept="application/pdf,image/png,image/jpeg" className="hidden" aria-label="Upload document" onChange={(e) => e.target.files?.[0] && up.mutate(e.target.files[0])} />
        <Button variant="secondary" disabled={up.isPending} onClick={() => input.current?.click()}>
          {up.isPending ? 'Uploading…' : 'Upload'}
        </Button>
      </>
    )}>
      <div className="space-y-2">
        <ErrorLine message={up.message ?? rm.message ?? dl.message} />
        <QueryState q={q}>
          {!q.data?.length ? (
            <Empty>No documents. PDF, PNG or JPEG up to 10 MB.</Empty>
          ) : (
            <Table head={['File', 'Size', 'Uploaded', '']}>
              {q.data.map((a) => (
                <tr key={a.id}>
                  <Td>{a.filename}</Td>
                  <Td>{(a.sizeBytes / 1024).toFixed(0)} KB</Td>
                  <Td>{dateTime(a.createdAt)} · {a.uploadedByName}</Td>
                  <Td className="space-x-2 text-right">
                    <Button variant="ghost" onClick={() => dl.mutate(a)}>Download</Button>
                    {canWrite && (
                      <Button variant="ghost" onClick={() => window.confirm(`Delete ${a.filename}?`) && rm.mutate(a.id)}>
                        Delete
                      </Button>
                    )}
                  </Td>
                </tr>
              ))}
            </Table>
          )}
        </QueryState>
      </div>
    </Card>
  )
}

export function Comments({ path, canWrite }: { path: string; canWrite: boolean }) {
  const key = ['comments', path]
  const q = useQuery({ queryKey: key, queryFn: () => api<CommentItem[]>(path) })
  const [text, setText] = useState('')
  const add = useAction((t: string) => post(path, { text: t }), [key], () => setText(''))
  return (
    <Card title="Comments">
      <QueryState q={q}>
        {!q.data?.length ? <Empty>No comments.</Empty> : (
          <ul className="mb-3 space-y-2">
            {q.data.map((c) => (
              <li key={c.id} className="rounded-md bg-slate-50 p-2 text-sm">
                <span className="font-medium">{c.userName}</span> <span className="text-xs text-slate-500">{dateTime(c.createdAt)}</span>
                <p className="mt-0.5 whitespace-pre-wrap">{c.text}</p>
              </li>
            ))}
          </ul>
        )}
      </QueryState>
      {canWrite && (
        <form className="space-y-2" onSubmit={(e) => { e.preventDefault(); if (text.trim()) add.mutate(text.trim()) }}>
          <Textarea aria-label="Add a comment" value={text} onChange={(e) => setText(e.target.value)} maxLength={2000} />
          <ErrorLine message={add.message} />
          <Button type="submit" variant="secondary" disabled={add.isPending || !text.trim()}>Add comment</Button>
        </form>
      )}
    </Card>
  )
}

/** Approval trail for a record: who is expected to decide, who did, and when. */
export function ApprovalTrail({ entityType, entityId }: { entityType: string; entityId: string }) {
  const q = useQuery({ queryKey: ['approvals', 'instances', entityType, entityId], queryFn: () => api<WorkflowInstance[]>(`/api/v1/approvals/instances${qs({ entityType, entityId })}`) })
  const { user } = useAuth()
  if (!user) return null
  return (
    <Card title="Approval workflow">
      <QueryState q={q}>
        {!q.data?.length ? <Empty>Not submitted for approval yet.</Empty> : q.data.map((inst) => (
          <div key={inst.id} className="mb-3 last:mb-0">
            <p className="mb-1 text-xs text-slate-500">{inst.definitionName} · started {date(inst.createdAt)} · <StatusBadge status={inst.status} /></p>
            <Table head={['Step', 'Role', 'Status', 'Due', 'Comment']}>
              {inst.tasks.map((t) => (
                <tr key={t.id}>
                  <Td>{t.stepNo}</Td>
                  <Td>{label(t.role)}</Td>
                  <Td><StatusBadge status={t.status} /></Td>
                  <Td>{dateTime(t.dueAt)}</Td>
                  <Td>{t.comment ?? '–'}</Td>
                </tr>
              ))}
            </Table>
          </div>
        ))}
      </QueryState>
    </Card>
  )
}

