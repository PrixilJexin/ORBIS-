/** Money arrives from the API as decimal strings; it is formatted for display only and never summed with floats. */
export function money(value: string | number | null | undefined, currency = 'EUR'): string {
  if (value === null || value === undefined || value === '') return '–'
  const n = Number(value)
  if (!Number.isFinite(n)) return String(value)
  return new Intl.NumberFormat('en-IE', { style: 'currency', currency }).format(n)
}

export function qty(value: string | number | null | undefined): string {
  if (value === null || value === undefined || value === '') return '–'
  const n = Number(value)
  return Number.isFinite(n) ? new Intl.NumberFormat('en-IE', { maximumFractionDigits: 4 }).format(n) : String(value)
}

export function date(value: string | null | undefined): string {
  if (!value) return '–'
  const d = new Date(value.length === 10 ? `${value}T00:00:00` : value)
  return Number.isNaN(d.getTime()) ? value : d.toLocaleDateString('en-GB', { day: '2-digit', month: 'short', year: 'numeric' })
}

export function dateTime(value: string | null | undefined): string {
  if (!value) return '–'
  const d = new Date(value)
  return Number.isNaN(d.getTime()) ? value : d.toLocaleString('en-GB', { dateStyle: 'medium', timeStyle: 'short' })
}

export const label = (s: string | null | undefined) => (s ? s.replace(/_/g, ' ').toLowerCase().replace(/^\w/, (c) => c.toUpperCase()) : '–')

export function isoDay(offsetDays = 0): string {
  const d = new Date()
  d.setDate(d.getDate() + offsetDays)
  return d.toISOString().slice(0, 10)
}
