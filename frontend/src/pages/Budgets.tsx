import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { api, del, put } from '../lib/api'
import { useAuth } from '../auth/AuthContext'
import { useAction } from '../lib/hooks'
import { money } from '../lib/format'
import type { Budget } from '../lib/types'
import { Button, Card, Empty, Field, Input, PageHeader, Select, Table, Td } from '../components/ui'
import { ErrorLine, QueryState } from '../components/Shared'

function Bar({ b }: { b: Budget }) {
  const total = Number(b.amount) || 1
  const spent = Math.min(100, (Number(b.spent) / total) * 100)
  const committed = Math.min(100 - spent, (Number(b.committed) / total) * 100)
  const over = Number(b.remaining) < 0
  return (
    <div className="h-2 w-40 overflow-hidden rounded bg-slate-200" aria-hidden>
      <div className="flex h-full">
        <div className={over ? 'bg-red-600' : 'bg-indigo-600'} style={{ width: `${spent}%` }} />
        <div className={over ? 'bg-red-300' : 'bg-indigo-300'} style={{ width: `${committed}%` }} />
      </div>
    </div>
  )
}

export default function Budgets() {
  const { can } = useAuth()
  const now = new Date().getFullYear()
  const [year, setYear] = useState(now)
  const [dept, setDept] = useState('')
  const [amount, setAmount] = useState('')
  const q = useQuery({ queryKey: ['budgets', year], queryFn: () => api<Budget[]>(`/api/v1/budgets?year=${year}`) })
  const save = useAction(() => put<Budget>('/api/v1/budgets', { department: dept, year, amount }), [['budgets']], () => { setDept(''); setAmount('') })
  const remove = useAction((id: string) => del(`/api/v1/budgets/${id}`), [['budgets']])
  const manage = can('BUDGET_MANAGE')
  return (
    <>
      <PageHeader title="Budgets" subtitle="Per department and year. Committed = approved orders not yet invoiced; spent = approved and paid invoices, net of credit notes." />
      <Card>
        <Select aria-label="Year" className="mb-3 max-w-32" value={year} onChange={(e) => setYear(Number(e.target.value))}>
          {[now - 1, now, now + 1].map((y) => <option key={y} value={y}>{y}</option>)}
        </Select>
        <QueryState q={q}>
          {!q.data?.length ? <Empty>No budgets for {year}.</Empty> : (
            <Table head={['Department', 'Budget', 'Spent', 'Committed', 'In approval', 'Remaining', 'Used', '']}>
              {q.data.map((b) => (
                <tr key={b.id}>
                  <Td>{b.department}</Td><Td>{money(b.amount, b.currency)}</Td><Td>{money(b.spent, b.currency)}</Td><Td>{money(b.committed, b.currency)}</Td>
                  <Td>{money(b.inApproval, b.currency)}</Td>
                  <Td className={Number(b.remaining) < 0 ? 'font-semibold text-red-600' : ''}>{money(b.remaining, b.currency)}</Td>
                  <Td><div className="flex items-center gap-2"><Bar b={b} /><span className="text-xs">{b.usedPercent ?? '–'}%</span></div></Td>
                  <Td className="text-right">{manage && <>
                    <Button variant="ghost" onClick={() => { setDept(b.department); setAmount(b.amount) }}>Edit</Button>
                    <Button variant="ghost" aria-label={`Delete budget ${b.department}`} onClick={() => window.confirm(`Delete the ${year} budget of ${b.department}?`) && remove.mutate(b.id)}>Delete</Button>
                  </>}</Td>
                </tr>
              ))}
            </Table>
          )}
        </QueryState>
        {q.data?.some((b) => b.unconverted > 0) && <p className="mt-2 text-xs text-amber-700">Some orders or invoices are in a currency without an exchange rate and are not included. Add the rates in Settings → Organization.</p>}
        <ErrorLine message={remove.message} />
      </Card>
      {manage && (
        <Card title={`Set a ${year} budget`}>
          <form className="flex flex-wrap items-end gap-3" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
            <Field label="Department">{(id) => <Input id={id} value={dept} maxLength={100} onChange={(e) => setDept(e.target.value)} />}</Field>
            <Field label="Amount">{(id) => <Input id={id} inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} />}</Field>
            <Button type="submit" disabled={!dept.trim() || !/^\d{1,17}(\.\d{1,2})?$/.test(amount) || save.isPending}>Save budget</Button>
          </form>
          <ErrorLine message={save.message} />
        </Card>
      )}
    </>
  )
}
