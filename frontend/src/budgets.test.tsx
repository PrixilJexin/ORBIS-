import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { mkUser, mockApi, renderApp } from './test/helpers'
import { setAccessToken } from './lib/api'

afterEach(() => { cleanup(); vi.unstubAllGlobals(); setAccessToken(null) })
const bell = { 'GET /api/v1/notifications/unread-count': { body: { count: 0 } } }
const year = new Date().getFullYear()
const marketing = { id: 'b1', department: 'Marketing', year, currency: 'EUR', amount: '1000.00', committed: '500.00', spent: '200.00', inApproval: '0.00', remaining: '300.00', usedPercent: '70.0' }

describe('budgets', () => {
  it('lists budgets with what is left and lets finance set one', async () => {
    const { calls } = mockApi({ user: mkUser(['BUDGET_MANAGE']), handlers: { ...bell, 'GET /api/v1/budgets': { body: [marketing] }, 'PUT /api/v1/budgets': { body: marketing } } })
    renderApp('/budgets')
    expect(await screen.findByRole('cell', { name: 'Marketing' })).toBeInTheDocument()
    expect(screen.getByText('70.0%')).toBeInTheDocument()
    await userEvent.type(screen.getByLabelText('Department'), 'IT')
    await userEvent.type(screen.getByLabelText('Amount'), '25000')
    await userEvent.click(screen.getByRole('button', { name: 'Save budget' }))
    await waitFor(() => expect(calls.find((c) => c.method === 'PUT')?.body).toEqual({ department: 'IT', year, amount: '25000' }))
  })

  it('warns in the requisition form when the department budget would be exceeded', async () => {
    mockApi({ user: mkUser(['REQ_CREATE', 'REQ_READ']), handlers: { ...bell, 'GET /api/v1/requisitions': { body: { items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 } },
      'GET /api/v1/budgets/check': { body: { department: 'Marketing', year, currency: 'EUR', budget: '1000.00', committed: '500.00', spent: '200.00', remaining: '300.00', amount: '0', overBudget: false, blocking: false } } } })
    renderApp('/requisitions')
    await userEvent.click(await screen.findByRole('button', { name: 'New requisition' }))
    await userEvent.type(screen.getByLabelText('Department'), 'Marketing')
    expect(await screen.findByText(/300\.00 left of/)).toBeInTheDocument()
    await userEvent.clear(screen.getByLabelText('Est. unit cost'))
    await userEvent.type(screen.getByLabelText('Est. unit cost'), '400')
    expect(await screen.findByText(/finance will be notified/)).toBeInTheDocument()
  })
})
