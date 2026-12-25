import { useMutation, useQuery, useQueryClient, type QueryKey } from '@tanstack/react-query'
import { api, errorMessage } from './api'

/** A mutation that refreshes the given query prefixes on success and exposes a readable error. */
export function useAction<V, R = unknown>(fn: (v: V) => Promise<R>, invalidate: QueryKey[] = [], onSuccess?: (r: R, v: V) => void) {
  const qc = useQueryClient()
  const m = useMutation({
    mutationFn: fn,
    onSuccess: async (r, v) => {
      await Promise.all(invalidate.map((queryKey) => qc.invalidateQueries({ queryKey })))
      onSuccess?.(r, v)
    },
  })
  return Object.assign(m, { message: m.error ? errorMessage(m.error) : null })
}

/** The organization's base currency, for amounts that analytics have already converted. */
export function useBaseCurrency(): string {
  const q = useQuery({ queryKey: ['organization'], queryFn: () => api<{ currency: string }>('/api/v1/organization'), staleTime: 300_000 })
  return q.data?.currency ?? 'EUR'
}
