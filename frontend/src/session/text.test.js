import { describe, it, expect, vi } from 'vitest'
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

describe('a session that has ended', () => {
  const ended = { phase: 'ENDED', volume: 10, targetVolume: 60, endAt: '2026-12-25T04:29:00Z' }

  // The server now sends when it really ended, so the time is shown whatever the phone's clock says.
  it('says when, even if the phone is behind', () => {
    vi.useFakeTimers({ now: new Date('2026-12-25T04:00:00Z') })

    expect(sessionDetail(ended)).toContain('Fade ended at')

    vi.useRealTimers()
  })

  it('leaves the time out when the server does not know it', () => {
    expect(sessionDetail({ ...ended, endAt: null })).not.toContain('ended at')
  })
})
