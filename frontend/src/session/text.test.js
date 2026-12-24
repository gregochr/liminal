import { describe, it, expect } from 'vitest'
import { outcomeText, stopFailed, sessionDetail, sleepTitle, wakeTitle, canSnooze } from './text.js'

describe('session text', () => {
  it.each([
    [{ volume: null, targetVolume: null }, ''],
    [{ targetVolume: undefined }, ''],
    [{ volume: 5 }, 'Volume 5%'],
    [{ volume: undefined, targetVolume: 50 }, 'Volume to 50%'],
  ])('gives the volume it knows: %o', (session, text) => {
    expect(sessionDetail({ phase: 'RUNNING', ...session })).toBe(text)
  })

  it('has a plain title for a phase it does not know', () => {
    expect(sleepTitle('NEW')).toBe('Sleep')
    expect(wakeTitle('NEW')).toBe('Alarm')
    expect(canSnooze('NEW')).toBe(false)
  })

  it('says nothing for STOPPING and counts an unknown outcome as not stopped', () => {
    expect(outcomeText('STOPPING')).toBeNull()
    expect(stopFailed('STOPPING')).toBe(false)
    expect(stopFailed('NEW')).toBe(true)
  })
})
