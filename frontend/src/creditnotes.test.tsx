import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { mkUser, mockApi, renderApp } from './test/helpers'
import { setAccessToken } from './lib/api'

afterEach(() => { cleanup(); vi.unstubAllGlobals(); setAccessToken(null) })

const invoice = {
  id: 'inv1', number: 'INV-2026-000001', supplierName: 'Acme', supplierId: 's', purchaseOrderId: 'p', purchaseOrderNumber: 'PO-1', supplierInvoiceNumber: 'A-9', invoiceDate: '2026-03-01', dueDate: '2026-03-31', currency: 'EUR',
  subtotal: '50.00', taxTotal: '9.50', grandTotal: '59.50', declaredTotal: '59.50', status: 'APPROVED', openExceptions: 0, createdBy: 'someone-else', createdByName: 'Grace',
  creditedTotal: '11.90', netPayable: '47.60',
  lines: [{ id: 'il1', lineNo: 1, poLineId: 'pl1', poLineNo: 1, sku: 'S', description: 'Widget', quantity: '10', unitPrice: '5.0000', taxRate: '19.00', lineSubtotal: '50.00', lineTax: '9.50', lineTotal: '59.50' }],
  exceptions: [],
}
const creditable = [{ invoiceLineId: 'il1', lineNo: 1, description: 'Widget', invoicedQuantity: '10', unitPrice: '5.0000', taxRate: '19.00', lineSubtotal: '50.00', creditedSubtotal: '10.00', remainingSubtotal: '40.00' }]
const pending = { id: 'cn1', number: 'CN-2026-000001', invoiceId: 'inv1', invoiceNumber: invoice.number, supplierName: 'Acme', supplierCreditNumber: 'CR-1', creditDate: '2026-03-05', reason: 'RETURN', currency: 'EUR', grandTotal: '11.90', status: 'PENDING_APPROVAL' }
const base = {
  'GET /api/v1/notifications/unread-count': { body: { count: 0 } },
  'GET /api/v1/invoices/inv1': { body: invoice },
  'GET /api/v1/invoices/inv1/match': { body: { priceTolerancePercent: '2', computedTotal: '59.50', declaredTotal: '59.50', matched: true, lines: [], exceptions: [] } },
  'GET /api/v1/invoices/inv1/history': { body: [] },
  'GET /api/v1/invoices/inv1/creditable': { body: creditable },
  'GET /api/v1/approvals/instances': { body: [] },
  'GET /api/v1/attachments': { body: [] },
}

describe('credit notes on an invoice', () => {
  it('shows what is credited and enters a credit note for chosen lines only', async () => {
    const { calls } = mockApi({ user: mkUser(['INVOICE_READ', 'INVOICE_WRITE'], ['PROCUREMENT_MANAGER']), handlers: {
      ...base,
      'GET /api/v1/invoices/inv1/credit-notes': { body: [] },
      'POST /api/v1/credit-notes': { status: 201, body: { ...pending, id: 'cn2', status: 'DRAFT' } },
      'POST /api/v1/credit-notes/cn2/submit': { body: { ...pending, id: 'cn2' } },
    } })
    renderApp('/invoices/inv1')
    expect(await screen.findByText('Net payable')).toBeInTheDocument()
    // approved invoices are corrected with a credit note, never cancelled
    expect(screen.queryByRole('button', { name: 'Cancel' })).toBeNull()

    await userEvent.click(await screen.findByRole('button', { name: 'New credit note' }))
    const dialog = await screen.findByRole('dialog', { name: /Credit note for/ })
    await userEvent.type(within(dialog).getByLabelText('Supplier credit note number'), 'CR-77')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Submit for approval' }))
    expect(await within(dialog).findByText('Choose at least one line to credit')).toBeInTheDocument()

    await userEvent.click(await within(dialog).findByLabelText('Credit line 1'))
    await userEvent.type(within(dialog).getByLabelText('Quantity for line 1'), '2')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Submit for approval' }))
    await waitFor(() => expect(calls.some((c) => c.method === 'POST' && c.path === '/api/v1/credit-notes/cn2/submit')).toBe(true))
    const sent = calls.find((c) => c.method === 'POST' && c.path === '/api/v1/credit-notes')!.body as Record<string, unknown>
    expect(sent).toMatchObject({ invoiceId: 'inv1', supplierCreditNumber: 'CR-77', reason: 'RETURN', lines: [{ invoiceLineId: 'il1', quantity: '2', unitPrice: '5' }] })
    // the tax rate always comes from the invoice line, so the client never sends one
    expect(JSON.stringify(sent)).not.toContain('taxRate')
  })

  it('lets a finance manager reject a pending credit note only with a reason', async () => {
    const { calls } = mockApi({ user: mkUser(['INVOICE_READ', 'INVOICE_OVERRIDE', 'INVOICE_PAY'], ['FINANCE_MANAGER']), handlers: {
      ...base,
      'GET /api/v1/invoices/inv1/credit-notes': { body: [pending] },
      'POST /api/v1/credit-notes/cn1/reject': { body: { ...pending, status: 'DRAFT' } },
    } })
    renderApp('/invoices/inv1')
    expect(await screen.findByText('CN-2026-000001')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Submit' })).toBeNull()
    await userEvent.click(screen.getByRole('button', { name: 'Reject' }))
    const dialog = await screen.findByRole('dialog', { name: 'Reject CN-2026-000001' })
    const confirm = within(dialog).getByRole('button', { name: 'Reject' })
    expect(confirm).toBeDisabled()
    await userEvent.type(within(dialog).getByLabelText(/Reason/), 'Wrong quantity')
    await userEvent.click(confirm)
    await waitFor(() => expect(calls.find((c) => c.path === '/api/v1/credit-notes/cn1/reject')?.body).toEqual({ comment: 'Wrong quantity' }))
  })

  it('opens the invoice from a credit-note notification link', async () => {
    mockApi({ user: mkUser(['INVOICE_READ']), handlers: {
      ...base,
      'GET /api/v1/credit-notes/cn1': { body: { ...pending, lines: [], createdBy: 'x' } },
      'GET /api/v1/invoices/inv1/credit-notes': { body: [pending] },
    } })
    renderApp('/invoices/credit-notes/cn1')
    expect(await screen.findByRole('heading', { name: 'INV-2026-000001' })).toBeInTheDocument()
    expect(await screen.findByText('CN-2026-000001')).toBeInTheDocument()
  })
})
