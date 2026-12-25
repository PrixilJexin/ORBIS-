/** Client-side IBAN check (ISO 13616 mod 97) for immediate feedback; the server validates again. */
export function normalizeIban(s: string): string {
  return s.replace(/[\s-]/g, '').toUpperCase()
}

export function isValidIban(raw: string): boolean {
  const iban = normalizeIban(raw)
  if (!/^[A-Z]{2}\d{2}[A-Z0-9]{11,30}$/.test(iban)) return false
  const moved = iban.slice(4) + iban.slice(0, 4)
  let rest = 0
  for (const ch of moved) {
    const digits = /\d/.test(ch) ? ch : String(ch.charCodeAt(0) - 55)
    for (const d of digits) rest = (rest * 10 + Number(d)) % 97
  }
  return rest === 1
}

export const isValidBic = (s: string) => /^[A-Z]{4}[A-Z]{2}[A-Z0-9]{2}([A-Z0-9]{3})?$/.test(s.replace(/\s/g, '').toUpperCase())

/** IBAN in groups of four, as printed on statements. */
export const formatIban = (s?: string | null) => (s ? normalizeIban(s).replace(/(.{4})(?!$)/g, '$1 ') : '')
