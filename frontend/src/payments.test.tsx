import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { mkUser, mockApi, renderApp } from './test/helpers'
import { setAccessToken } from './lib/api'
import { formatIban, isValidBic, isValidIban } from './lib/iban'

afterEach(() => { cleanup(); vi.unstubAllGlobals(); vi.restoreAllMocks(); setAccessToken(null) })
const bell = { 'GET /api/v1/notifications/unread-count': { body: { count: 0 } } }
const fm = mkUser(['INVOICE_READ', 'INVOICE_PAY'], ['FINANCE_MANAGER'])
const payable = [
  { invoiceId: 'i1', number: 'INV-1', supplierId: 's1', supplierName: 'Acme', supplierInvoiceNumber: 'A-1', dueDate: '2026-01-10', currency: 'EUR', grandTotal: '119.00', credited: '11.90', netPayable: '107.10', supplierIban: 'DE02120300000000202051', inRun: null },
  { invoiceId: 'i2', number: 'INV-2', supplierId: 's2', supplierName: 'No Bank Ltd', supplierInvoiceNumber: 'B-1', dueDate: '2026-01-11', currency: 'EUR', grandTotal: '50.00', credited: '0', netPayable: '50.00', supplierIban: null, inRun: null },
  { invoiceId: 'i3', number: 'INV-3', supplierId: 's1', supplierName: 'Acme', supplierInvoiceNumber: 'A-2', dueDate: '2026-01-12', currency: 'EUR', grandTotal: '20.00', credited: '0', netPayable: '20.00', supplierIban: 'DE02120300000000202051', inRun: 'PAY-2026-000001' },
  { invoiceId: 'i4', number: 'INV-4', supplierId: 's1', supplierName: 'Acme', supplierInvoiceNumber: 'A-3', dueDate: '2026-01-12', currency: 'USD', grandTotal: '80.00', credited: '0', netPayable: '80.00', supplierIban: 'DE02120300000000202051', inRun: null },
]
const run = { id: 'r1', number: 'PAY-2026-000002', status: 'DRAFT', executionDate: '2026-12-26', currency: 'EUR', total: '107.10', itemCount: 1, debtorName: 'Org', debtorIban: 'DE89370400440532013000',
  createdBy: 'u1', sepaAvailable: true, items: [{ id: 'x', invoiceId: 'i1', invoiceNumber: 'INV-1', creditorName: 'Acme', creditorIban: 'DE02120300000000202051', amount: '107.10', remittance: 'Invoice A-1 / INV-1' }], createdAt: '2026-12-25T00:00:00Z' }

describe('IBAN check', () => {
  it('validates the mod-97 checksum and formats in groups', () => {
    expect(isValidIban('DE89 3704 0044 0532 0130 00')).toBe(true)
    expect(isValidIban('DE89370400440532013001')).toBe(false)
    expect(isValidBic('COBADEFFXXX')).toBe(true)
    expect(isValidBic('COBA1EFF')).toBe(false)
    expect(formatIban('de89370400440532013000')).toBe('DE89 3704 0044 0532 0130 00')
  })
})

describe('payment runs', () => {
  it('only lets payable invoices of one currency be chosen, and creates the run', async () => {
    const { calls } = mockApi({ user: fm, handlers: { ...bell, 'GET /api/v1/payment-runs/payable': { body: payable }, 'POST /api/v1/payment-runs': { status: 201, body: run }, 'GET /api/v1/payment-runs/r1': { body: run } } })
    renderApp('/payments/new')
    const first = await screen.findByRole('checkbox', { name: 'Pay INV-1' })
    expect(screen.getByRole('checkbox', { name: 'Pay INV-2' })).toBeDisabled()          // supplier has no IBAN
    expect(screen.getByText('No IBAN on supplier')).toBeInTheDocument()
    expect(screen.getByRole('checkbox', { name: 'Pay INV-3' })).toBeDisabled()          // already in a run
    expect(screen.queryByRole('checkbox', { name: 'Pay INV-4' })).toBeNull()             // other currency
    await userEvent.click(screen.getByRole('button', { name: 'Select all payable' }))
    expect(first).toBeChecked()
    await userEvent.click(screen.getByRole('button', { name: 'Create payment run' }))
    await waitFor(() => expect(calls.some((c) => c.method === 'POST' && c.path === '/api/v1/payment-runs')).toBe(true))
    expect((calls.find((c) => c.method === 'POST' && c.path === '/api/v1/payment-runs')!.body as { invoiceIds: string[] }).invoiceIds).toEqual(['i1'])
    expect(await screen.findByRole('heading', { name: 'PAY-2026-000002' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Download SEPA file' })).toBeInTheDocument()
  })

  it('confirms a run after asking', async () => {
    vi.spyOn(window, 'confirm').mockReturnValue(true)
    const { calls } = mockApi({ user: fm, handlers: { ...bell, 'GET /api/v1/payment-runs/r1': { body: run }, 'POST /api/v1/payment-runs/r1/confirm': { body: { ...run, status: 'CONFIRMED' } } } })
    renderApp('/payments/r1')
    await userEvent.click(await screen.findByRole('button', { name: 'Confirm as paid' }))
    await waitFor(() => expect(calls.some((c) => c.path === '/api/v1/payment-runs/r1/confirm')).toBe(true))
  })
})
