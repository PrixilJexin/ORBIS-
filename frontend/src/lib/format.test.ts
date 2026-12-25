import { describe, expect, it } from 'vitest'
import { date, label, money, qty } from './format'

describe('format', () => {
  it('formats decimal strings as currency without losing cents', () => {
    expect(money('1234.5')).toBe('€1,234.50')
    expect(money('0.10', 'EUR')).toBe('€0.10')
    expect(money(null)).toBe('–')
  })
  it('trims trailing zeros of quantities but keeps up to four decimals', () => {
    expect(qty('10.0000')).toBe('10')
    expect(qty('2.5')).toBe('2.5')
    expect(qty('0.1234')).toBe('0.1234')
  })
  it('turns enum codes into readable labels', () => {
    expect(label('PENDING_APPROVAL')).toBe('Pending approval')
    expect(label(null)).toBe('–')
  })
  it('does not shift date-only values across time zones', () => {
    expect(date('2026-03-01')).toBe('01 Mar 2026')
    expect(date(undefined)).toBe('–')
  })
})
