import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { mkUser, mockApi, renderApp } from './test/helpers'
import { setAccessToken } from './lib/api'

afterEach(() => { cleanup(); vi.unstubAllGlobals(); setAccessToken(null) })
const empty = { items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 }
const base = {
  'GET /api/v1/notifications/unread-count': { body: { count: 0 } },
  'GET /api/v1/purchase-orders': { body: empty },
  'GET /api/v1/suppliers': { body: { ...empty, items: [{ id: 's1', code: 'EON', legalName: 'E.ON Energie', status: 'ACTIVE' }], totalElements: 1, totalPages: 1 } },
}
const saved = {
  id: 'inv9', number: 'INV-2026-000009', supplierId: 's1', supplierName: 'E.ON Energie', purchaseOrderId: null, purchaseOrderNumber: null, supplierInvoiceNumber: 'EL-12',
  invoiceDate: '2026-12-01', dueDate: '2026-12-15', currency: 'EUR', subtotal: '420.00', taxTotal: '79.80', grandTotal: '499.80', declaredTotal: null, status: 'DRAFT',
  creditedTotal: '0', netPayable: '499.80', openExceptions: 0, exceptions: [], createdAt: '2026-12-01T00:00:00Z',
  lines: [{ id: 'l1', lineNo: 1, poLineId: null, poLineNo: null, category: 'Utilities', description: 'Electricity December', quantity: '1', unitPrice: '420.00', taxRate: '19', lineSubtotal: '420.00', lineTax: '79.80', lineTotal: '499.80' }],
}

describe('invoices without a purchase order', () => {
  it('are entered with a supplier, category and description, and sent without order fields', async () => {
    const { calls } = mockApi({ user: mkUser(['INVOICE_READ', 'INVOICE_WRITE', 'PO_READ', 'SUPPLIER_READ']), handlers: { ...base, 'GET /api/v1/invoices': { body: empty }, 'POST /api/v1/invoices': { status: 201, body: saved },
      'GET /api/v1/invoices/inv9': { body: saved }, 'GET /api/v1/invoices/inv9/history': { body: [] }, 'GET /api/v1/invoices/inv9/credit-notes': { body: [] }, 'GET /api/v1/approvals/instances': { body: [] }, 'GET /api/v1/attachments': { body: [] } } })
    renderApp('/invoices')
    await userEvent.click(await screen.findByRole('button', { name: 'New invoice' }))
    const dialog = await screen.findByRole('dialog', { name: 'New invoice' })
    await userEvent.click(within(dialog).getByLabelText(/Without a purchase order/))
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save draft' }))
    expect(await within(dialog).findByText('Choose a supplier')).toBeInTheDocument()

    await waitFor(() => expect(within(dialog).getByRole('option', { name: 'E.ON Energie (EON)' })).toBeInTheDocument())
    await userEvent.selectOptions(within(dialog).getByLabelText('Supplier'), 's1')
    await userEvent.type(within(dialog).getByLabelText('Supplier invoice number'), 'EL-12')
    await userEvent.type(within(dialog).getByLabelText('Category'), 'Utilities')
    await userEvent.type(within(dialog).getByLabelText('Description'), 'Electricity December')
    await userEvent.clear(within(dialog).getByLabelText('Unit price'))
    await userEvent.type(within(dialog).getByLabelText('Unit price'), '420')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Save draft' }))

    await waitFor(() => expect(calls.some((c) => c.method === 'POST' && c.path === '/api/v1/invoices')).toBe(true))
    const body = calls.find((c) => c.method === 'POST' && c.path === '/api/v1/invoices')!.body as Record<string, unknown>
    expect(body).toMatchObject({ purchaseOrderId: null, supplierId: 's1', currency: null, supplierInvoiceNumber: 'EL-12' })
    expect(body).not.toHaveProperty('mode')
    expect(body.lines).toEqual([{ category: 'Utilities', description: 'Electricity December', quantity: '1', unitPrice: '420', taxRate: '19' }])

    // the detail page explains that there is no three-way match and shows categories
    expect(await screen.findByText(/has no purchase order, so there is no three-way match/)).toBeInTheDocument()
    expect(screen.getByRole('cell', { name: 'Utilities' })).toBeInTheDocument()
  })

  it('show "No PO" in the list', async () => {
    mockApi({ user: mkUser(['INVOICE_READ']), handlers: { ...base, 'GET /api/v1/invoices': { body: { ...empty, items: [saved], totalElements: 1, totalPages: 1 } } } })
    renderApp('/invoices')
    expect(await screen.findByText('No PO')).toBeInTheDocument()
  })
})
