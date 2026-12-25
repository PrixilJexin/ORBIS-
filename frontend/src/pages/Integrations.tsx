import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { api, del, post, put, qs } from '../lib/api'
import { useAction } from '../lib/hooks'
import { dateTime, label } from '../lib/format'
import type { Page } from '../lib/types'
import { Alert, Badge, Button, Card, Empty, Field, Input, Modal, PageHeader, Pager, Select, StatusBadge, Table, Tabs, Td, Textarea } from '../components/ui'
import { ErrorLine, QueryState } from '../components/Shared'

interface ApiKey { id: string; name: string; keyPrefix: string; scopes: string[]; expiresAt?: string | null; lastUsedAt?: string | null; active: boolean; createdAt: string }
interface Webhook { id: string; url: string; description?: string | null; events: string[]; active: boolean; createdAt: string }
interface Delivery { id: string; event: string; status: string; attempts: number; nextAttemptAt?: string; lastStatusCode?: number | null; lastError?: string | null; deliveredAt?: string | null; createdAt: string }
interface LogEntry { id: string; source: string; reference?: string | null; success: boolean; statusCode?: number | null; message?: string | null; durationMs?: number | null; createdAt: string }

function Secret({ title, value, onClose, note }: { title: string; value: string; onClose: () => void; note: string }) {
  return (
    <Modal open title={title} onClose={onClose}>
      <div className="space-y-3">
        <Alert tone="warning">{note}</Alert>
        <Input readOnly aria-label={title} className="font-mono text-xs" value={value} onFocus={(e) => e.target.select()} />
        <div className="flex justify-end gap-2"><Button variant="secondary" onClick={() => navigator.clipboard?.writeText(value)}>Copy</Button><Button onClick={onClose}>I have stored it</Button></div>
      </div>
    </Modal>
  )
}

function ApiKeys() {
  const q = useQuery({ queryKey: ['integrations', 'keys'], queryFn: () => api<ApiKey[]>('/api/v1/integrations/api-keys') })
  const scopes = useQuery({ queryKey: ['integrations', 'scopes'], queryFn: () => api<string[]>('/api/v1/integrations/api-scopes') })
  const [open, setOpen] = useState(false)
  const [name, setName] = useState('')
  const [sel, setSel] = useState<string[]>([])
  const [days, setDays] = useState('90')
  const [created, setCreated] = useState<string | null>(null)
  const create = useAction(() => post<{ apiKey: string }>('/api/v1/integrations/api-keys', { name, scopes: sel, expiresInDays: days ? Number(days) : null }), [['integrations']], (r) => { setOpen(false); setCreated(r.apiKey); setName(''); setSel([]) })
  const revoke = useAction((id: string) => del(`/api/v1/integrations/api-keys/${id}`), [['integrations']])
  return (
    <Card title="API keys" actions={<Button onClick={() => setOpen(true)}>Create API key</Button>}>
      <p className="mb-3 text-sm text-slate-600">Keys give read-only access to <code>/api/v1/public/*</code> within the scopes you choose. Send them in the <code>X-API-Key</code> header.</p>
      <ErrorLine message={revoke.message} />
      <QueryState q={q}>
        {!q.data?.length ? <Empty>No API keys yet.</Empty> : (
          <Table head={['Name', 'Key', 'Scopes', 'Expires', 'Last used', 'Status', '']}>
            {q.data.map((k) => <tr key={k.id}><Td>{k.name}</Td><Td className="font-mono text-xs">orbis_{k.keyPrefix}_…</Td><Td>{k.scopes.map(label).join(', ')}</Td><Td>{dateTime(k.expiresAt)}</Td><Td>{dateTime(k.lastUsedAt)}</Td><Td>{k.active ? <Badge tone="green">Active</Badge> : <Badge tone="red">Revoked / expired</Badge>}</Td><Td className="text-right">{k.active && <Button variant="ghost" onClick={() => window.confirm(`Revoke key "${k.name}"? Systems using it will stop working.`) && revoke.mutate(k.id)}>Revoke</Button>}</Td></tr>)}
          </Table>
        )}
      </QueryState>
      <Modal open={open} title="Create API key" onClose={() => setOpen(false)}>
        <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); create.mutate(undefined) }}>
          <Field label="Name">{(id) => <Input id={id} required maxLength={100} value={name} onChange={(e) => setName(e.target.value)} />}</Field>
          <fieldset><legend className="mb-1 text-xs font-medium text-slate-700">Scopes</legend>
            {scopes.data?.map((s) => <label key={s} className="flex items-center gap-2 text-sm"><input type="checkbox" checked={sel.includes(s)} onChange={(e) => setSel((x) => e.target.checked ? [...x, s] : x.filter((y) => y !== s))} />{label(s)}</label>)}
          </fieldset>
          <Field label="Expires after (days)" hint="Leave empty for no expiry">{(id) => <Input id={id} type="number" min={1} max={730} value={days} onChange={(e) => setDays(e.target.value)} />}</Field>
          <ErrorLine message={create.message} />
          <div className="flex justify-end gap-2"><Button variant="secondary" onClick={() => setOpen(false)}>Cancel</Button><Button type="submit" disabled={!name.trim() || !sel.length || create.isPending}>Create key</Button></div>
        </form>
      </Modal>
      {created && <Secret title="Your new API key" value={created} onClose={() => setCreated(null)} note="Copy the key now. For security only a hash is stored, so it cannot be shown again." />}
    </Card>
  )
}

function Deliveries({ hook, onClose }: { hook: Webhook; onClose: () => void }) {
  const [page, setPage] = useState(0)
  const q = useQuery({ queryKey: ['integrations', 'deliveries', hook.id, page], queryFn: () => api<Page<Delivery>>(`/api/v1/integrations/webhooks/${hook.id}/deliveries${qs({ page, size: 10 })}`) })
  const retry = useAction((id: string) => post(`/api/v1/integrations/deliveries/${id}/retry`), [['integrations', 'deliveries']])
  return (
    <Modal open title={`Deliveries – ${hook.url}`} onClose={onClose} wide>
      <ErrorLine message={retry.message} />
      <QueryState q={q}>
        {!q.data?.items.length ? <Empty>No deliveries yet.</Empty> : (
          <Table head={['Event', 'Status', 'Attempts', 'HTTP', 'Error', 'When', '']}>
            {q.data.items.map((d) => <tr key={d.id}><Td>{d.event}</Td><Td><StatusBadge status={d.status} /></Td><Td>{d.attempts}</Td><Td>{d.lastStatusCode ?? '–'}</Td><Td className="max-w-48 truncate">{d.lastError ?? '–'}</Td><Td>{dateTime(d.createdAt)}</Td><Td>{d.status === 'FAILED' && <Button variant="ghost" onClick={() => retry.mutate(d.id)}>Retry</Button>}</Td></tr>)}
          </Table>
        )}
        <Pager page={q.data} onPage={setPage} />
      </QueryState>
    </Modal>
  )
}

function Webhooks() {
  const q = useQuery({ queryKey: ['integrations', 'webhooks'], queryFn: () => api<Webhook[]>('/api/v1/integrations/webhooks') })
  const events = useQuery({ queryKey: ['integrations', 'events'], queryFn: () => api<string[]>('/api/v1/integrations/webhook-events') })
  const [edit, setEdit] = useState<Webhook | 'new' | null>(null)
  const [url, setUrl] = useState('')
  const [desc, setDesc] = useState('')
  const [sel, setSel] = useState<string[]>([])
  const [secret, setSecret] = useState<string | null>(null)
  const [viewing, setViewing] = useState<Webhook | null>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const start = (w: Webhook | 'new') => { setEdit(w); setUrl(w === 'new' ? '' : w.url); setDesc(w === 'new' ? '' : (w.description ?? '')); setSel(w === 'new' ? [] : w.events) }
  const save = useAction(() => edit === 'new' || !edit
    ? post<{ secret: string }>('/api/v1/integrations/webhooks', { url, description: desc || null, events: sel, active: true })
    : put('/api/v1/integrations/webhooks/' + edit.id, { url, description: desc || null, events: sel, active: edit.active }), [['integrations']], (r) => { setEdit(null); if (r && typeof r === 'object' && 'secret' in r) setSecret(String((r as { secret: string }).secret)) })
  const toggle = useAction((w: Webhook) => put('/api/v1/integrations/webhooks/' + w.id, { url: w.url, description: w.description ?? null, events: w.events, active: !w.active }), [['integrations']])
  const rotate = useAction((id: string) => post<{ secret: string }>(`/api/v1/integrations/webhooks/${id}/rotate-secret`), [['integrations']], (r) => setSecret(r.secret))
  const test = useAction((id: string) => post(`/api/v1/integrations/webhooks/${id}/test`), [['integrations']], () => setNotice('A test event was queued. Check the delivery list in a few seconds.'))
  const remove = useAction((id: string) => del(`/api/v1/integrations/webhooks/${id}`), [['integrations']])
  return (
    <Card title="Webhooks" actions={<Button onClick={() => start('new')}>Add endpoint</Button>}>
      <p className="mb-3 text-sm text-slate-600">ORBIS sends signed JSON events to your HTTPS endpoint. Verify <code>X-Orbis-Signature</code> = <code>sha256=HMAC_SHA256(secret, timestamp + "." + body)</code> using the <code>X-Orbis-Timestamp</code> header.</p>
      {notice && <Alert tone="info">{notice}</Alert>}
      <ErrorLine message={toggle.message ?? rotate.message ?? test.message ?? remove.message} />
      <QueryState q={q}>
        {!q.data?.length ? <Empty>No webhook endpoints yet.</Empty> : (
          <Table head={['URL', 'Events', 'Status', '']}>
            {q.data.map((w) => (
              <tr key={w.id}><Td><span className="break-all">{w.url}</span>{w.description && <span className="block text-xs text-slate-500">{w.description}</span>}</Td><Td className="max-w-64 text-xs">{w.events.join(', ')}</Td><Td>{w.active ? <Badge tone="green">Active</Badge> : <Badge>Disabled</Badge>}</Td>
                <Td className="space-x-1 whitespace-nowrap text-right">
                  <Button variant="ghost" onClick={() => setViewing(w)}>Deliveries</Button><Button variant="ghost" onClick={() => test.mutate(w.id)}>Send test</Button><Button variant="ghost" onClick={() => start(w)}>Edit</Button>
                  <Button variant="ghost" onClick={() => toggle.mutate(w)}>{w.active ? 'Disable' : 'Enable'}</Button>
                  <Button variant="ghost" onClick={() => window.confirm('Rotate the signing secret? The old secret stops working immediately.') && rotate.mutate(w.id)}>Rotate secret</Button>
                  <Button variant="ghost" onClick={() => window.confirm('Delete this endpoint and its delivery history?') && remove.mutate(w.id)}>Delete</Button></Td></tr>
            ))}
          </Table>
        )}
      </QueryState>
      <Modal open={!!edit} title={edit === 'new' ? 'Add webhook endpoint' : 'Edit webhook endpoint'} onClose={() => setEdit(null)}>
        <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
          <Field label="Endpoint URL" hint="Must be HTTPS and publicly reachable">{(id) => <Input id={id} type="url" required value={url} onChange={(e) => setUrl(e.target.value)} />}</Field>
          <Field label="Description">{(id) => <Textarea id={id} className="min-h-12" maxLength={200} value={desc} onChange={(e) => setDesc(e.target.value)} />}</Field>
          <fieldset className="max-h-48 overflow-y-auto"><legend className="mb-1 text-xs font-medium text-slate-700">Events</legend>
            {events.data?.map((ev) => <label key={ev} className="flex items-center gap-2 text-sm"><input type="checkbox" checked={sel.includes(ev)} onChange={(e) => setSel((x) => e.target.checked ? [...x, ev] : x.filter((y) => y !== ev))} />{ev}</label>)}
          </fieldset>
          <ErrorLine message={save.message} />
          <div className="flex justify-end gap-2"><Button variant="secondary" onClick={() => setEdit(null)}>Cancel</Button><Button type="submit" disabled={!url || !sel.length || save.isPending}>Save</Button></div>
        </form>
      </Modal>
      {secret && <Secret title="Webhook signing secret" value={secret} onClose={() => setSecret(null)} note="Copy the secret now. It is not shown again; rotate it if you lose it." />}
      {viewing && <Deliveries hook={viewing} onClose={() => setViewing(null)} />}
    </Card>
  )
}

function Logs() {
  const [source, setSource] = useState('')
  const [failed, setFailed] = useState(false)
  const [page, setPage] = useState(0)
  const q = useQuery({ queryKey: ['integrations', 'logs', source, failed, page], queryFn: () => api<Page<LogEntry>>(`/api/v1/integrations/logs${qs({ source, success: failed ? false : undefined, page, size: 20 })}`) })
  return (
    <Card title="Integration log">
      <div className="mb-3 flex flex-wrap items-center gap-3">
        <Select aria-label="Source" className="max-w-48" value={source} onChange={(e) => { setSource(e.target.value); setPage(0) }}><option value="">All sources</option>{['API_KEY', 'WEBHOOK', 'SAP'].map((s) => <option key={s} value={s}>{label(s)}</option>)}</Select>
        <label className="flex items-center gap-2 text-sm"><input type="checkbox" checked={failed} onChange={(e) => { setFailed(e.target.checked); setPage(0) }} /> Failures only</label>
      </div>
      <QueryState q={q}>
        {!q.data?.items.length ? <Empty>No log entries.</Empty> : (
          <Table head={['When', 'Source', 'Reference', 'Result', 'Message']}>
            {q.data.items.map((l) => <tr key={l.id}><Td className="whitespace-nowrap">{dateTime(l.createdAt)}</Td><Td>{label(l.source)}</Td><Td>{l.reference ?? '–'}</Td><Td>{l.success ? <Badge tone="green">OK</Badge> : <Badge tone="red">Failed</Badge>}</Td><Td>{l.message ?? '–'}</Td></tr>)}
          </Table>
        )}
        <Pager page={q.data} onPage={setPage} />
      </QueryState>
    </Card>
  )
}

function Sap() {
  const [kind, setKind] = useState('purchase-orders')
  const [out, setOut] = useState<unknown>(null)
  const run = useAction(() => post(`/api/v1/integrations/sap/preview/${kind}`), [['integrations', 'logs']], setOut)
  return (
    <Card title="SAP adapter (simulation)">
      <Alert tone="info">This builds the IDoc-style payload ORBIS <em>would</em> send to SAP. It is a simulation: nothing is transmitted and no SAP system is connected.</Alert>
      <div className="my-3 flex items-end gap-2">
        <Field label="Preview">{(id) => <Select id={id} value={kind} onChange={(e) => setKind(e.target.value)}><option value="purchase-orders">Purchase orders (ORDERS05)</option><option value="suppliers">Suppliers (LFA1)</option><option value="inventory">Inventory (MARD)</option></Select>}</Field>
        <Button disabled={run.isPending} onClick={() => run.mutate(undefined)}>Build preview</Button>
      </div>
      <ErrorLine message={run.message} />
      {out !== null && <pre className="max-h-96 overflow-auto rounded bg-slate-50 p-3 text-xs">{JSON.stringify(out, null, 2)}</pre>}
    </Card>
  )
}

export default function Integrations() {
  const [tab, setTab] = useState('keys')
  return (
    <>
      <PageHeader title="Integrations" subtitle="API access, webhooks and ERP connectors" />
      <Tabs tabs={[{ id: 'keys', label: 'API keys' }, { id: 'hooks', label: 'Webhooks' }, { id: 'sap', label: 'SAP adapter' }, { id: 'logs', label: 'Logs' }]} active={tab} onChange={setTab} />
      {tab === 'keys' && <ApiKeys />}{tab === 'hooks' && <Webhooks />}{tab === 'sap' && <Sap />}{tab === 'logs' && <Logs />}
    </>
  )
}
