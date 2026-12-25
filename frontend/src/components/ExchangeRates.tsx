import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { api, del, post, put } from '../lib/api'
import { useAction } from '../lib/hooks'
import { date, isoDay } from '../lib/format'
import type { ExchangeRate } from '../lib/types'
import { Alert, Button, Card, Empty, Field, Input, Table, Td } from './ui'
import { ErrorLine, QueryState } from './Shared'

/** Rates to the base currency; reports and budgets convert foreign documents at the rate valid on the document date. */
export function ExchangeRatesCard({ base, canEdit }: { base: string; canEdit: boolean }) {
  const q = useQuery({ queryKey: ['exchange-rates'], queryFn: () => api<ExchangeRate[]>('/api/v1/exchange-rates') })
  const [currency, setCurrency] = useState('')
  const [rateDate, setRateDate] = useState(isoDay())
  const [rate, setRate] = useState('')
  const save = useAction(() => put<ExchangeRate>('/api/v1/exchange-rates', { currency: currency.toUpperCase(), rateDate, rate }), [['exchange-rates'], ['budgets'], ['analytics']], () => { setCurrency(''); setRate('') })
  const ecb = useAction(() => post<{ rateDate: string; imported: number }>('/api/v1/exchange-rates/import-ecb'), [['exchange-rates'], ['budgets'], ['analytics']])
  const remove = useAction((id: string) => del(`/api/v1/exchange-rates/${id}`), [['exchange-rates'], ['budgets'], ['analytics']])
  return (
    <Card title="Exchange rates" actions={canEdit && base === 'EUR' && <Button variant="secondary" disabled={ecb.isPending} onClick={() => ecb.mutate(undefined)}>{ecb.isPending ? 'Fetching…' : 'Import ECB reference rates'}</Button>}>
      <p className="mb-3 text-sm text-slate-600">Orders and invoices keep their own currency. Reports, budgets and approval limits convert them to {base} at the latest rate on or before the document date. Documents without a rate are listed as unconverted.</p>
      {ecb.data && <Alert tone="success">{ecb.data.imported} ECB reference rates of {date(ecb.data.rateDate)} imported.</Alert>}
      <ErrorLine message={ecb.message ?? remove.message} />
      <QueryState q={q}>
        {!q.data?.length ? <Empty>No exchange rates yet.</Empty> : (
          <Table head={['Currency', 'Valid from', `1 unit in ${base}`, 'Source', '']}>
            {q.data.map((r) => <tr key={r.id}><Td>{r.currency}</Td><Td>{date(r.rateDate)}</Td><Td className="font-mono">{Number(r.rate).toFixed(6)}</Td><Td>{r.source === 'ECB' ? 'ECB' : 'Manual'}</Td>
              <Td className="text-right">{canEdit && <Button variant="ghost" aria-label={`Delete rate ${r.currency} ${r.rateDate}`} onClick={() => remove.mutate(r.id)}>Delete</Button>}</Td></tr>)}
          </Table>
        )}
      </QueryState>
      {canEdit && (
        <form className="mt-3 flex flex-wrap items-end gap-3" onSubmit={(e) => { e.preventDefault(); save.mutate(undefined) }}>
          <Field label="Currency">{(id) => <Input id={id} value={currency} maxLength={3} placeholder="USD" onChange={(e) => setCurrency(e.target.value.toUpperCase())} />}</Field>
          <Field label="Valid from">{(id) => <Input id={id} type="date" max={isoDay()} value={rateDate} onChange={(e) => setRateDate(e.target.value)} />}</Field>
          <Field label={`1 unit in ${base}`}>{(id) => <Input id={id} inputMode="decimal" value={rate} onChange={(e) => setRate(e.target.value)} />}</Field>
          <Button type="submit" disabled={!/^[A-Z]{3}$/.test(currency) || !/^\d{1,11}(\.\d{1,8})?$/.test(rate) || Number(rate) <= 0 || save.isPending}>Save rate</Button>
        </form>
      )}
      <ErrorLine message={save.message} />
    </Card>
  )
}
