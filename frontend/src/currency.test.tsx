import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { mkUser, mockApi, renderApp } from './test/helpers'
import { setAccessToken } from './lib/api'

afterEach(() => { cleanup(); vi.unstubAllGlobals(); setAccessToken(null) })
const bell = { 'GET /api/v1/notifications/unread-count': { body: { count: 0 } } }
const org = { id: 't1', legalName: 'Acme Inc', country: 'US', currency: 'USD', status: 'ACTIVE', requireMfa: false, priceTolerancePercent: '2.00', budgetBlocking: false, segregationOfDuties: true, allowNegativeStock: false, timeZone: 'UTC' }

describe('exchange rates', () => {
  it('are listed against the base currency and can be added; ECB import is offered only for euro organizations', async () => {
    const { calls } = mockApi({ user: mkUser(['ORG_READ', 'ORG_MANAGE']), handlers: { ...bell, 'GET /api/v1/organization': { body: org },
      'GET /api/v1/exchange-rates': { body: [{ id: 'r1', currency: 'EUR', baseCurrency: 'USD', rateDate: '2026-12-01', rate: '1.08000000', source: 'MANUAL' }] },
      'PUT /api/v1/exchange-rates': { body: {} } } })
    renderApp('/settings/organization')
    expect(await screen.findByText('1.080000')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Import ECB reference rates' })).toBeNull()
    await userEvent.type(screen.getByLabelText('Currency', { selector: 'input[placeholder="USD"]' }), 'gbp')
    await userEvent.type(screen.getByLabelText('1 unit in USD'), '1.27')
    await userEvent.click(screen.getByRole('button', { name: 'Save rate' }))
    await waitFor(() => expect(calls.find((c) => c.method === 'PUT' && c.path === '/api/v1/exchange-rates')?.body).toMatchObject({ currency: 'GBP', rate: '1.27' }))
  })

  it('dashboard amounts use the base currency and say when documents could not be converted', async () => {
    mockApi({ user: mkUser(['ANALYTICS_READ', 'ORG_READ']), handlers: { ...bell, 'GET /api/v1/organization': { body: org },
      'GET /api/v1/analytics/overview': { body: { openRequisitions: 0, pendingApprovals: 0, openPurchaseOrders: 0, spendInPeriod: '1500.00', invoicesAwaitingApproval: 0, invoicesWithMatchExceptions: 0,
        payablesOutstanding: '0', payablesOverdue: '0', inventoryValue: '0', lowStockProducts: 0, outOfStockProducts: 0, unconvertedDocuments: 2, baseCurrency: 'USD' } } } })
    renderApp('/')
    expect(await screen.findByText('US$1,500.00')).toBeInTheDocument()
    expect(screen.getByText(/2 order\(s\) or invoice\(s\) in a foreign currency have no exchange rate/)).toBeInTheDocument()
  })
})
