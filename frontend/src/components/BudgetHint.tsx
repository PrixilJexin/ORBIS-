import { useEffect, useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { api, qs } from '../lib/api'
import { money } from '../lib/format'
import type { BudgetCheck } from '../lib/types'

/** Shows what is left of the department's budget for the year, and whether this document would exceed it. Silent without a budget. */
export function BudgetHint({ department, amount, date }: { department?: string | null; amount: number; date?: string | null }) {
  const [dept, setDept] = useState(department?.trim() ?? '')
  useEffect(() => { const t = setTimeout(() => setDept(department?.trim() ?? ''), 400); return () => clearTimeout(t) }, [department])
  const q = useQuery({
    queryKey: ['budgets', 'check', dept, date ?? ''],
    queryFn: () => api<BudgetCheck>(`/api/v1/budgets/check${qs({ department: dept, date: date ?? '' })}`),
    enabled: dept.length > 0,
    retry: false,
  })
  const c = q.data
  if (!dept || !c || c.budget == null || c.remaining == null) return null
  const over = amount > Number(c.remaining)
  return (
    <p role="status" className={over ? 'rounded-md bg-amber-50 px-3 py-2 text-sm text-amber-800' : 'text-xs text-slate-600'}>
      Budget {c.department} {c.year}: {money(c.remaining, c.currency)} left of {money(c.budget, c.currency)}.
      {over && (c.blocking ? ' This exceeds the budget and will be refused.' : ' This exceeds the budget; finance will be notified when you submit.')}
    </p>
  )
}
