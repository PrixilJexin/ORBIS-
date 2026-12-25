import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { api, post } from '../lib/api'
import { useAction } from '../lib/hooks'
import { date } from '../lib/format'
import type { Organization, Page } from '../lib/types'
import { Button, Card, Empty, PageHeader, Pager, StatusBadge, Table, Td } from '../components/ui'
import { ErrorLine, QueryState } from '../components/Shared'

export default function Platform() {
  const [page, setPage] = useState(0)
  const q = useQuery({ queryKey: ['platform', page], queryFn: () => api<Page<Organization & { createdAt: string }>>(`/api/v1/platform/organizations?page=${page}&size=20`) })
  const set = useAction((v: { id: string; to: 'suspend' | 'activate' | 'restore' }) => post(`/api/v1/platform/organizations/${v.id}/${v.to}`), [['platform']])
  return (
    <>
      <PageHeader title="Organizations" subtitle="Platform administration. You can suspend or reactivate tenants; you cannot see their business data." />
      <ErrorLine message={set.message} />
      <Card>
        <QueryState q={q}>
          {!q.data?.items.length ? <Empty>No organizations.</Empty> : (
            <Table head={['Name', 'Country', 'Currency', 'Created', 'Status', '']}>
              {q.data.items.map((o) => (
                <tr key={o.id}><Td>{o.legalName}</Td><Td>{o.country}</Td><Td>{o.currency}</Td><Td>{date(o.createdAt)}</Td><Td><StatusBadge status={o.status} /></Td>
                  <Td className="text-right">{o.status === 'DELETION_PENDING'
                    ? <Button variant="secondary" onClick={() => window.confirm(`Restore ${o.legalName}? Its users can sign in again.`) && set.mutate({ id: o.id, to: 'restore' })}>Restore</Button>
                    : o.status === 'ACTIVE'
                    ? <Button variant="secondary" onClick={() => window.confirm(`Suspend ${o.legalName}? Their users will be locked out.`) && set.mutate({ id: o.id, to: 'suspend' })}>Suspend</Button>
                    : <Button variant="secondary" onClick={() => set.mutate({ id: o.id, to: 'activate' })}>Activate</Button>}</Td></tr>
              ))}
            </Table>
          )}
          <Pager page={q.data} onPage={setPage} />
        </QueryState>
      </Card>
    </>
  )
}
