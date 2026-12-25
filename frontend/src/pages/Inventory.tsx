import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Area, AreaChart, CartesianGrid, Legend, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { z } from 'zod'
import { api, post, put, qs } from '../lib/api'
import { useAuth } from '../auth/AuthContext'
import { useAction } from '../lib/hooks'
import { dateTime, label, money, qty } from '../lib/format'
import type { InventoryDashboard, Movement, Page, Product, StockRow, Warehouse } from '../lib/types'
import { ImportDialog } from '../components/ImportDialog'
import { Badge, Button, Card, Empty, Field, Input, Modal, PageHeader, Pager, Select, Stat, StatusBadge, Table, Tabs, Td, Textarea } from '../components/ui'
import { ErrorLine, QueryState } from '../components/Shared'
import { decimal, plain } from '../lib/validation'

// ---------- products ----------
const productSchema = z.object({
  sku: z.string().regex(/^[A-Za-z0-9._/-]{1,64}$/, 'Letters, digits and . _ / - only'),
  name: z.string().min(1, 'Required').max(200),
  description: z.string().max(1000).optional(),
  category: z.string().max(100).optional(),
  unit: z.string().min(1, 'Required').max(16),
  barcode: z.string().max(64).optional(),
  reorderThreshold: decimal('Threshold'),
  unitCost: decimal('Cost'),
})
type ProductForm = z.infer<typeof productSchema>

function ProductDialog({ initial, onClose }: { initial?: Product; onClose: () => void }) {
  const f = useForm<ProductForm>({
    resolver: zodResolver(productSchema),
    defaultValues: initial ? { ...initial, reorderThreshold: plain(initial.reorderThreshold), unitCost: plain(initial.unitCost), description: initial.description ?? '', category: initial.category ?? '', barcode: initial.barcode ?? '' } : { unit: 'pcs', reorderThreshold: '0', unitCost: '0' },
  })
  const save = useAction((v: ProductForm) => {
    const body = { ...v, description: v.description || null, category: v.category || null, barcode: v.barcode || null, preferredSupplierId: initial?.preferredSupplierId ?? null }
    return initial ? put(`/api/v1/products/${initial.id}`, body) : post('/api/v1/products', body)
  }, [['products'], ['stock']], onClose)
  const e = f.formState.errors
  return (
    <Modal open title={initial ? `Edit ${initial.sku}` : 'New product'} onClose={onClose}>
      <form noValidate className="space-y-3" onSubmit={f.handleSubmit((v) => save.mutate(v))}>
        <div className="grid gap-3 sm:grid-cols-2">
          <Field label="SKU" error={e.sku?.message}>{(id) => <Input id={id} {...f.register('sku')} />}</Field>
          <Field label="Name" error={e.name?.message}>{(id) => <Input id={id} {...f.register('name')} />}</Field>
          <Field label="Category">{(id) => <Input id={id} {...f.register('category')} />}</Field>
          <Field label="Unit" error={e.unit?.message}>{(id) => <Input id={id} {...f.register('unit')} />}</Field>
          <Field label="Reorder threshold" error={e.reorderThreshold?.message}>{(id) => <Input id={id} inputMode="decimal" {...f.register('reorderThreshold')} />}</Field>
          <Field label="Unit cost" error={e.unitCost?.message}>{(id) => <Input id={id} inputMode="decimal" {...f.register('unitCost')} />}</Field>
          <Field label="Barcode">{(id) => <Input id={id} {...f.register('barcode')} />}</Field>
        </div>
        <Field label="Description">{(id) => <Textarea id={id} {...f.register('description')} />}</Field>
        <ErrorLine message={save.message} />
        <div className="flex justify-end gap-2"><Button variant="secondary" onClick={onClose}>Cancel</Button><Button type="submit" disabled={save.isPending}>Save product</Button></div>
      </form>
    </Modal>
  )
}

function Products() {
  const { can } = useAuth()
  const [q, setQ] = useState('')
  const [page, setPage] = useState(0)
  const [dlg, setDlg] = useState<Product | 'new' | null>(null)
  const [importing, setImporting] = useState(false)
  const res = useQuery({ queryKey: ['products', q, page], queryFn: () => api<Page<Product>>(`/api/v1/products${qs({ q, page, size: 20 })}`) })
  const status = useAction((v: { id: string; status: string }) => put(`/api/v1/products/${v.id}/status`, { status: v.status }), [['products']])
  return (
    <>
      <PageHeader title="Products" actions={can('PRODUCT_WRITE') && <div className="flex gap-2"><Button variant="secondary" onClick={() => setImporting(true)}>Import CSV</Button><Button onClick={() => setDlg('new')}>New product</Button></div>} />
      {importing && <ImportDialog what="products" path="/api/v1/products/import" template="/api/v1/products/import-template.csv" invalidate={['products']} onClose={() => setImporting(false)} />}
      <Card>
        <Input aria-label="Search products" className="mb-3 max-w-xs" placeholder="Search SKU or name…" value={q} onChange={(e) => { setQ(e.target.value); setPage(0) }} />
        <ErrorLine message={status.message} />
        <QueryState q={res}>
          {!res.data?.items.length ? <Empty>No products found.</Empty> : (
            <Table head={['SKU', 'Name', 'Category', 'Unit', 'Unit cost', 'Reorder at', 'Status', '']}>
              {res.data.items.map((p) => (
                <tr key={p.id}>
                  <Td className="font-mono text-xs">{p.sku}</Td><Td>{p.name}</Td><Td>{p.category ?? '–'}</Td><Td>{p.unit}</Td><Td>{money(p.unitCost)}</Td><Td>{qty(p.reorderThreshold)}</Td><Td><StatusBadge status={p.status} /></Td>
                  <Td className="space-x-1 text-right">{can('PRODUCT_WRITE') && <>
                    <Button variant="ghost" onClick={() => setDlg(p)}>Edit</Button>
                    <Button variant="ghost" onClick={() => status.mutate({ id: p.id, status: p.status === 'ACTIVE' ? 'DISCONTINUED' : 'ACTIVE' })}>{p.status === 'ACTIVE' ? 'Discontinue' : 'Reactivate'}</Button>
                  </>}</Td>
                </tr>
              ))}
            </Table>
          )}
          <Pager page={res.data} onPage={setPage} />
        </QueryState>
      </Card>
      {dlg && <ProductDialog initial={dlg === 'new' ? undefined : dlg} onClose={() => setDlg(null)} />}
    </>
  )
}

// ---------- warehouses ----------
const whSchema = z.object({ code: z.string().regex(/^[A-Za-z0-9-]{1,16}$/, '1–16 letters, digits or hyphens'), name: z.string().min(1, 'Required').max(200), address: z.string().max(500).optional() })
type WhForm = z.infer<typeof whSchema>
function WarehouseDialog({ initial, onClose }: { initial?: Warehouse; onClose: () => void }) {
  const f = useForm<WhForm>({ resolver: zodResolver(whSchema), defaultValues: initial ? { code: initial.code, name: initial.name, address: initial.address ?? '' } : {} })
  const save = useAction((v: WhForm) => {
    const body = { ...v, address: v.address || null, managerId: initial?.managerId ?? null }
    return initial ? put(`/api/v1/warehouses/${initial.id}`, body) : post('/api/v1/warehouses', body)
  }, [['warehouses']], onClose)
  const e = f.formState.errors
  return (
    <Modal open title={initial ? `Edit ${initial.code}` : 'New warehouse'} onClose={onClose}>
      <form noValidate className="space-y-3" onSubmit={f.handleSubmit((v) => save.mutate(v))}>
        <Field label="Code" error={e.code?.message}>{(id) => <Input id={id} {...f.register('code')} />}</Field>
        <Field label="Name" error={e.name?.message}>{(id) => <Input id={id} {...f.register('name')} />}</Field>
        <Field label="Address">{(id) => <Input id={id} {...f.register('address')} />}</Field>
        <ErrorLine message={save.message} />
        <div className="flex justify-end gap-2"><Button variant="secondary" onClick={onClose}>Cancel</Button><Button type="submit" disabled={save.isPending}>Save warehouse</Button></div>
      </form>
    </Modal>
  )
}
function Warehouses() {
  const { can } = useAuth()
  const [dlg, setDlg] = useState<Warehouse | 'new' | null>(null)
  const res = useQuery({ queryKey: ['warehouses'], queryFn: () => api<Warehouse[]>('/api/v1/warehouses') })
  const status = useAction((v: { id: string; status: string }) => put(`/api/v1/warehouses/${v.id}/status`, { status: v.status }), [['warehouses']])
  return (
    <>
      <PageHeader title="Warehouses" actions={can('WAREHOUSE_WRITE') && <Button onClick={() => setDlg('new')}>New warehouse</Button>} />
      <Card>
        <ErrorLine message={status.message} />
        <QueryState q={res}>
          {!res.data?.length ? <Empty>No warehouses yet.</Empty> : (
            <Table head={['Code', 'Name', 'Address', 'Manager', 'Status', '']}>
              {res.data.map((w) => (
                <tr key={w.id}><Td className="font-mono text-xs">{w.code}</Td><Td>{w.name}</Td><Td>{w.address ?? '–'}</Td><Td>{w.managerName ?? '–'}</Td><Td><StatusBadge status={w.status} /></Td>
                  <Td className="space-x-1 text-right">{can('WAREHOUSE_WRITE') && <>
                    <Button variant="ghost" onClick={() => setDlg(w)}>Edit</Button>
                    <Button variant="ghost" onClick={() => status.mutate({ id: w.id, status: w.status === 'ACTIVE' ? 'INACTIVE' : 'ACTIVE' })}>{w.status === 'ACTIVE' ? 'Deactivate' : 'Activate'}</Button>
                  </>}</Td></tr>
              ))}
            </Table>
          )}
        </QueryState>
      </Card>
      {dlg && <WarehouseDialog initial={dlg === 'new' ? undefined : dlg} onClose={() => setDlg(null)} />}
    </>
  )
}

// ---------- stock ----------
type Op = 'adjust' | 'transfer' | 'reserve' | 'release' | 'consume'
function StockOpDialog({ op, row, warehouses, onClose }: { op: Op; row: StockRow; warehouses: Warehouse[]; onClose: () => void }) {
  const [amount, setAmount] = useState('')
  const [reason, setReason] = useState('')
  const [to, setTo] = useState('')
  const act = useAction(() => {
    const base = { warehouseId: row.warehouseId, productId: row.productId, reason }
    if (op === 'adjust') return post('/api/v1/inventory/adjust', { ...base, quantityDelta: amount })
    if (op === 'transfer') return post('/api/v1/inventory/transfer', { fromWarehouseId: row.warehouseId, toWarehouseId: to, productId: row.productId, quantity: amount, reason })
    return post(`/api/v1/inventory/${op}`, { ...base, quantity: amount })
  }, [['stock'], ['inventory'], ['notifications']], onClose)
  const valid = /^-?\d+(\.\d{1,4})?$/.test(amount) && Number(amount) !== 0 && (op === 'adjust' || Number(amount) > 0) && (op !== 'transfer' || !!to) && (op !== 'adjust' || reason.trim().length > 0)
  return (
    <Modal open title={`${label(op)}: ${row.sku} @ ${row.warehouseCode}`} onClose={onClose}>
      <form className="space-y-3" onSubmit={(e) => { e.preventDefault(); act.mutate(undefined) }}>
        <p className="text-sm text-slate-600">On hand {qty(row.quantity)} · reserved {qty(row.reserved)} · available {qty(row.available)} {row.unit}</p>
        {op === 'transfer' && <Field label="Destination warehouse">{(id) => <Select id={id} value={to} onChange={(e) => setTo(e.target.value)}><option value="">Choose…</option>{warehouses.filter((w) => w.id !== row.warehouseId && w.status === 'ACTIVE').map((w) => <option key={w.id} value={w.id}>{w.code} – {w.name}</option>)}</Select>}</Field>}
        <Field label={op === 'adjust' ? 'Quantity change (use − to reduce)' : 'Quantity'}>{(id) => <Input id={id} inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} />}</Field>
        <Field label={op === 'adjust' ? 'Reason (required)' : 'Reason'}>{(id) => <Input id={id} value={reason} onChange={(e) => setReason(e.target.value)} maxLength={300} />}</Field>
        <ErrorLine message={act.message} />
        <div className="flex justify-end gap-2"><Button variant="secondary" onClick={onClose}>Cancel</Button><Button type="submit" disabled={!valid || act.isPending}>{label(op)}</Button></div>
      </form>
    </Modal>
  )
}

function StockTable() {
  const { can } = useAuth()
  const [wh, setWh] = useState('')
  const [page, setPage] = useState(0)
  const [dlg, setDlg] = useState<{ op: Op; row: StockRow } | null>(null)
  const whs = useQuery({ queryKey: ['warehouses'], queryFn: () => api<Warehouse[]>('/api/v1/warehouses'), enabled: can('WAREHOUSE_READ') })
  const res = useQuery({ queryKey: ['stock', wh, page], queryFn: () => api<Page<StockRow>>(`/api/v1/inventory/stock${qs({ warehouseId: wh, page, size: 20 })}`) })
  return (
    <Card>
      {whs.data && <Select aria-label="Warehouse" className="mb-3 max-w-xs" value={wh} onChange={(e) => { setWh(e.target.value); setPage(0) }}><option value="">All warehouses</option>{whs.data.map((w) => <option key={w.id} value={w.id}>{w.code} – {w.name}</option>)}</Select>}
      <QueryState q={res}>
        {!res.data?.items.length ? <Empty>No stock recorded yet. Stock appears when goods are received or adjusted.</Empty> : (
          <Table head={['SKU', 'Product', 'Warehouse', 'On hand', 'Reserved', 'Available', 'Value', '']}>
            {res.data.items.map((s) => {
              const low = Number(s.quantity) <= Number(s.reorderThreshold)
              return (
                <tr key={s.warehouseId + s.productId}>
                  <Td className="font-mono text-xs">{s.sku}</Td><Td>{s.productName}</Td><Td>{s.warehouseCode}</Td>
                  <Td>{qty(s.quantity)} {s.unit} {Number(s.quantity) <= 0 ? <Badge tone="red">Out</Badge> : low && <Badge tone="amber">Low</Badge>}</Td>
                  <Td>{qty(s.reserved)}</Td><Td>{qty(s.available)}</Td><Td>{money(s.value)}</Td>
                  <Td className="space-x-1 whitespace-nowrap text-right">
                    {can('STOCK_ADJUST') && <Button variant="ghost" onClick={() => setDlg({ op: 'adjust', row: s })}>Adjust</Button>}
                    {can('STOCK_OPERATE') && (['transfer', 'reserve', 'release', 'consume'] as Op[]).map((op) => <Button key={op} variant="ghost" onClick={() => setDlg({ op, row: s })}>{label(op)}</Button>)}
                  </Td>
                </tr>
              )
            })}
          </Table>
        )}
        <Pager page={res.data} onPage={setPage} />
      </QueryState>
      {dlg && <StockOpDialog op={dlg.op} row={dlg.row} warehouses={whs.data ?? []} onClose={() => setDlg(null)} />}
    </Card>
  )
}

function Movements() {
  const [page, setPage] = useState(0)
  const [type, setType] = useState('')
  const res = useQuery({ queryKey: ['stock', 'movements', type, page], queryFn: () => api<Page<Movement>>(`/api/v1/inventory/movements${qs({ type, page, size: 20 })}`) })
  return (
    <Card>
      <Select aria-label="Movement type" className="mb-3 max-w-xs" value={type} onChange={(e) => { setType(e.target.value); setPage(0) }}>
        <option value="">All movement types</option>
        {['GOODS_RECEIPT', 'TRANSFER_OUT', 'TRANSFER_IN', 'ADJUSTMENT', 'RESERVATION', 'RELEASE', 'CONSUMPTION'].map((t) => <option key={t} value={t}>{label(t)}</option>)}
      </Select>
      <QueryState q={res}>
        {!res.data?.items.length ? <Empty>No movements.</Empty> : (
          <Table head={['When', 'Type', 'SKU', 'Warehouse', 'Change', 'After', 'Reason', 'User']}>
            {res.data.items.map((m) => <tr key={m.id}><Td className="whitespace-nowrap">{dateTime(m.createdAt)}</Td><Td>{label(m.type)}</Td><Td className="font-mono text-xs">{m.sku}</Td><Td>{m.warehouseCode}</Td><Td>{qty(m.quantityDelta)}</Td><Td>{qty(m.quantityAfter)}</Td><Td>{m.reason ?? m.referenceType ?? '–'}</Td><Td>{m.userName ?? '–'}</Td></tr>)}
          </Table>
        )}
        <Pager page={res.data} onPage={setPage} />
      </QueryState>
    </Card>
  )
}

function StockDashboard() {
  const res = useQuery({ queryKey: ['inventory', 'dashboard'], queryFn: () => api<InventoryDashboard>('/api/v1/inventory/dashboard?days=30') })
  const d = res.data
  return (
    <QueryState q={res}>
      {d && (
        <div className="space-y-4">
          <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
            <Stat title="Active SKUs" value={d.totalSkus} /><Stat title="Stock value" value={money(d.totalStockValue)} />
            <Stat title="Low stock" value={d.lowStock.length} tone={d.lowStock.length ? 'amber' : undefined} /><Stat title="Out of stock" value={d.outOfStock.length} tone={d.outOfStock.length ? 'red' : undefined} />
          </div>
          <Card title="Inbound vs outbound (30 days)">
            <div role="img" aria-label="Inbound versus outbound stock trend" className="h-64">
              <ResponsiveContainer width="100%" height="100%">
                <AreaChart data={d.trend.map((t) => ({ day: t.day.slice(5), inbound: Number(t.inbound), outbound: Number(t.outbound) }))}>
                  <CartesianGrid strokeDasharray="3 3" vertical={false} /><XAxis dataKey="day" tick={{ fontSize: 11 }} /><YAxis tick={{ fontSize: 11 }} width={50} /><Tooltip /><Legend />
                  <Area type="monotone" dataKey="inbound" name="Inbound" stroke="#059669" fill="#a7f3d0" /><Area type="monotone" dataKey="outbound" name="Outbound" stroke="#dc2626" fill="#fecaca" />
                </AreaChart>
              </ResponsiveContainer>
            </div>
          </Card>
          <div className="grid gap-4 lg:grid-cols-2">
            <Card title="Needs reordering">{!d.lowStock.length && !d.outOfStock.length ? <Empty>All products are above their reorder level.</Empty> : (
              <Table head={['SKU', 'Product', 'On hand', 'Reorder at']}>{[...d.outOfStock, ...d.lowStock].map((p) => <tr key={p.productId}><Td className="font-mono text-xs">{p.sku}</Td><Td>{p.name}</Td><Td>{qty(p.onHand)}</Td><Td>{qty(p.reorderThreshold)}</Td></tr>)}</Table>
            )}</Card>
            <Card title="Stock by warehouse"><Table head={['Warehouse', 'SKUs', 'Quantity', 'Value']}>{d.stockByWarehouse.map((w) => <tr key={w.warehouseId}><Td>{w.code} – {w.name}</Td><Td>{w.skus}</Td><Td>{qty(w.quantity)}</Td><Td>{money(w.value)}</Td></tr>)}</Table></Card>
          </div>
        </div>
      )}
    </QueryState>
  )
}

export default function Inventory({ view }: { view: 'products' | 'stock' | 'warehouses' }) {
  const [tab, setTab] = useState('levels')
  if (view === 'products') return <Products />
  if (view === 'warehouses') return <Warehouses />
  return (
    <>
      <PageHeader title="Stock" subtitle="Quantities per warehouse. Every change is recorded as a movement." />
      <Tabs tabs={[{ id: 'levels', label: 'Stock levels' }, { id: 'movements', label: 'Movements' }, { id: 'dashboard', label: 'Dashboard' }]} active={tab} onChange={setTab} />
      {tab === 'levels' && <StockTable />}
      {tab === 'movements' && <Movements />}
      {tab === 'dashboard' && <StockDashboard />}
    </>
  )
}
