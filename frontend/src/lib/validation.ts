import { z } from 'zod'

/** Decimal string with up to 4 fraction digits. Money and quantities stay strings end to end, never floats. */
export const decimal = (what: string) => z.string().regex(/^\d{1,15}(\.\d{1,4})?$/, `${what}: use a number like 12.50`)

/** "19.0000" -> "19", "12.50" -> "12.5". The API returns 4-decimal strings; some request fields accept fewer decimals. */
export const plain = (v: string | number | null | undefined): string => String(v ?? '').replace(/(\.\d*?)0+$/, '$1').replace(/\.$/, '')
