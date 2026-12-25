import { useMutation, useQueryClient, type QueryKey } from '@tanstack/react-query'
import { errorMessage } from './api'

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
