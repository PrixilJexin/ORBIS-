import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { mkUser, mockApi, renderApp } from './test/helpers'
import { setAccessToken } from './lib/api'

afterEach(() => { cleanup(); vi.unstubAllGlobals(); setAccessToken(null) })
const unread = { 'GET /api/v1/notifications/unread-count': { body: { count: 0 } } }
const empty = { body: { items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 } }

describe('requisition form', () => {
  const user = mkUser(['REQ_CREATE', 'REQ_READ'])

  it('rejects malformed quantities and never sends computed totals', async () => {
    const { calls } = mockApi({ user, handlers: { ...unread, 'GET /api/v1/requisitions': empty, 'POST /api/v1/requisitions': { status: 201, body: { id: 'r1' } } } })
    renderApp('/requisitions')
    await userEvent.click(await screen.findByRole('button', { name: 'New requisition' }))
    const dialog = await screen.findByRole('dialog', { name: 'New requisition' })
    await userEvent.type(within(dialog).getByLabelText('Description'), 'Laptops')
    const q = within(dialog).getByLabelText('Quantity')
    await userEvent.clear(q)
    await userEvent.type(q, '1,5')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save draft' }))
    expect(await within(dialog).findByText(/Quantity: use a number/)).toBeInTheDocument()
    expect(calls.some((c) => c.method === 'POST' && c.path === '/api/v1/requisitions')).toBe(false)

    await userEvent.clear(q)
    await userEvent.type(q, '2')
    const cost = within(dialog).getByLabelText('Est. unit cost')
    await userEvent.clear(cost)
    await userEvent.type(cost, '999.90')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save draft' }))
    // the server requires these, so the form asks for them instead of failing after the round trip
    expect((await within(dialog).findAllByText('Required')).length).toBe(3)
    await userEvent.type(within(dialog).getByLabelText('Department'), 'IT')
    await userEvent.type(within(dialog).getByLabelText('Justification'), 'Replace broken screens')
    await userEvent.type(within(dialog).getByLabelText('Required by'), '2099-01-31')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save draft' }))
    await waitFor(() => expect(calls.some((c) => c.method === 'POST' && c.path === '/api/v1/requisitions')).toBe(true))
    const body = calls.find((c) => c.method === 'POST' && c.path === '/api/v1/requisitions')!.body as { lines: Record<string, unknown>[] } & Record<string, unknown>
    expect(body.lines[0]).toMatchObject({ description: 'Laptops', quantity: '2', unit: 'pcs', estimatedUnitCost: '999.90' })
    expect(body).toMatchObject({ department: 'IT', requiredDate: '2099-01-31' })
    expect(body).not.toHaveProperty('totalEstimate')
  })

  it('hides the create button from roles that cannot create', async () => {
    mockApi({ user: mkUser(['REQ_READ']), handlers: { ...unread, 'GET /api/v1/requisitions': empty } })
    renderApp('/requisitions')
    expect(await screen.findByText('No requisitions yet.')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'New requisition' })).toBeNull()
  })
})

describe('supplier form', () => {
  it('requires code and legal name and normalizes empty optional fields to null', async () => {
    const { calls } = mockApi({ user: mkUser(['SUPPLIER_READ', 'SUPPLIER_WRITE']), handlers: { ...unread, 'GET /api/v1/suppliers': empty, 'POST /api/v1/suppliers': { status: 201, body: { id: 's1' } } } })
    renderApp('/suppliers')
    await userEvent.click(await screen.findByRole('button', { name: 'New supplier' }))
    const dialog = await screen.findByRole('dialog', { name: 'New supplier' })
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save supplier' }))
    expect(await within(dialog).findByText(/2–32 letters, digits or hyphens/)).toBeInTheDocument()
    expect(within(dialog).getByText('Required')).toBeInTheDocument()
    await userEvent.type(within(dialog).getByLabelText('Supplier code'), 'ACME')
    await userEvent.type(within(dialog).getByLabelText('Legal name'), 'Acme GmbH')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save supplier' }))
    await waitFor(() => expect(calls.find((c) => c.method === 'POST' && c.path === '/api/v1/suppliers')).toBeTruthy())
    expect(calls.find((c) => c.method === 'POST' && c.path === '/api/v1/suppliers')!.body).toMatchObject({ code: 'ACME', legalName: 'Acme GmbH', email: null, vatId: null })
  })
})

describe('invoice match view', () => {
  const invoice = {
    id: 'inv1', number: 'INV-2026-000001', supplierName: 'Acme', supplierId: 's', purchaseOrderId: 'p', purchaseOrderNumber: 'PO-1', supplierInvoiceNumber: 'A-9', invoiceDate: '2026-03-01', dueDate: '2026-03-31', currency: 'EUR',
    subtotal: '100.00', taxTotal: '19.00', grandTotal: '119.00', declaredTotal: '119.00', status: 'MATCH_EXCEPTION', openExceptions: 1, createdBy: 'someone-else', createdByName: 'Grace',
    lines: [], exceptions: [],
  }
  const match = {
    priceTolerancePercent: '2.00', computedTotal: '119.00', declaredTotal: '119.00', matched: false, exceptions: [{ id: 'ex1', code: 'QUANTITY_EXCEEDS_RECEIVED', message: 'Invoiced 10, only 6 received', status: 'OPEN' }],
    lines: [{ poLineId: 'l1', poLineNo: 1, sku: 'SKU-1', description: 'Widget', orderedQuantity: '10', receivedQuantity: '6', invoicedByOthers: '0', invoicedQuantity: '10', poUnitPrice: '10.00', invoiceUnitPrice: '10.00', priceVariancePercent: '0', priceWithinTolerance: true, poTaxRate: '19', invoiceTaxRate: '19' }],
  }
  const handlers = { ...unread, 'GET /api/v1/invoices/inv1': { body: invoice }, 'GET /api/v1/invoices/inv1/match': { body: match }, 'GET /api/v1/invoices/inv1/history': { body: [] }, 'GET /api/v1/approvals/instances': { body: [] }, 'GET /api/v1/attachments': { body: [] } }

  it('lets a finance manager override an open exception only with a reason', async () => {
    const { calls } = mockApi({ user: mkUser(['INVOICE_READ', 'INVOICE_WRITE', 'INVOICE_OVERRIDE'], ['FINANCE_MANAGER']), handlers: { ...handlers, 'POST /api/v1/invoices/inv1/exceptions/ex1/override': { body: invoice } } })
    renderApp('/invoices/inv1')
    expect(await screen.findByText('Not matched')).toBeInTheDocument()
    expect(screen.getByText(/Invoiced 10, only 6 received/)).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Override…' }))
    const dialog = await screen.findByRole('dialog', { name: 'Override match exception' })
    const confirm = within(dialog).getByRole('button', { name: 'Override' })
    expect(confirm).toBeDisabled()
    await userEvent.type(within(dialog).getByLabelText(/Reason/), 'Supplier will ship the rest Monday')
    await userEvent.click(confirm)
    await waitFor(() => expect(calls.find((c) => c.path.endsWith('/override'))?.body).toEqual({ note: 'Supplier will ship the rest Monday' }))
  })

  it('does not offer overrides to roles without the permission', async () => {
    mockApi({ user: mkUser(['INVOICE_READ', 'INVOICE_WRITE']), handlers })
    renderApp('/invoices/inv1')
    expect(await screen.findByText('Not matched')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Override…' })).toBeNull()
  })

  it('disables overriding on your own invoice (segregation of duties)', async () => {
    const me = mkUser(['INVOICE_READ', 'INVOICE_OVERRIDE'], ['FINANCE_MANAGER'])
    mockApi({ user: me, handlers: { ...handlers, 'GET /api/v1/invoices/inv1': { body: { ...invoice, createdBy: me.id } } } })
    renderApp('/invoices/inv1')
    expect(await screen.findByRole('button', { name: 'Override…' })).toBeDisabled()
  })
})

describe('goods receipt form', () => {
  it('blocks booking when damaged plus rejected exceeds received', async () => {
    const user = mkUser(['GOODS_READ', 'GOODS_RECEIVE'])
    const po = { id: 'po1', number: 'PO-1', supplierName: 'Acme', status: 'SENT' }
    mockApi({ user, handlers: {
      ...unread,
      'GET /api/v1/purchase-orders': (u) => ({ body: { items: u.searchParams.get('status') === 'SENT' ? [po] : [], page: 0, size: 100, totalElements: 1, totalPages: 1 } }),
      'GET /api/v1/warehouses': { body: [{ id: 'w1', code: 'MAIN', name: 'Main', status: 'ACTIVE' }] },
      'GET /api/v1/goods-receipts/expected/po1': { body: { purchaseOrderId: 'po1', number: 'PO-1', status: 'SENT', receivable: true, lines: [{ poLineId: 'l1', lineNo: 1, sku: 'S', description: 'Widget', ordered: '10', received: '0', remaining: '10' }] } },
    } })
    renderApp('/receipts/new?po=po1')
    await screen.findByRole('option', { name: 'MAIN – Main' })
    await userEvent.selectOptions(screen.getByLabelText('Warehouse'), 'w1')
    await userEvent.type(screen.getByLabelText('Delivery note no.'), 'DN-1')
    await userEvent.type(await screen.findByLabelText('Received quantity line 1'), '5')
    const book = screen.getByRole('button', { name: 'Book receipt' })
    await waitFor(() => expect(book).toBeEnabled())
    await userEvent.clear(screen.getByLabelText('Damaged quantity line 1'))
    await userEvent.type(screen.getByLabelText('Damaged quantity line 1'), '4')
    await userEvent.clear(screen.getByLabelText('Rejected quantity line 1'))
    await userEvent.type(screen.getByLabelText('Rejected quantity line 1'), '2')
    expect(await screen.findByText(/damaged plus rejected cannot exceed/)).toBeInTheDocument()
    expect(book).toBeDisabled()
  })
})
