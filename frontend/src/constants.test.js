import { describe, it, expect } from 'vitest'
import { DAYS, dayShort, dayFull } from './constants.js'

// java.time.DayOfWeek constant names, spelled out independently of constants.js.
// Alarm.days is a List<DayOfWeek> bound straight from the request body, so the wire
// values must match exactly. Sending 'Mon' here 400'd every recurring-alarm save
// for five months.
const JAVA_DAY_OF_WEEK = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY']

describe('day constants', () => {
  it('sends java.time.DayOfWeek names on the wire', () => {
    expect(DAYS).toEqual(JAVA_DAY_OF_WEEK)
  })

  it('keeps the display labels index-aligned with the wire values', () => {
    expect(DAYS.map(dayShort)).toEqual(['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'])
    expect(DAYS.map(dayFull)).toEqual(['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'])
  })

  it('falls back to the raw value for a key it does not know (one-off alarm dates)', () => {
    expect(dayShort('2026-12-25')).toBe('2026-12-25')
    expect(dayFull('2026-12-25')).toBe('2026-12-25')
  })
})
