import { describe, it, expect } from 'vitest'
import { outcomeText, stopFailed, sessionDetail, sleepTitle, wakeTitle, canSnooze, failureText } from './text.js'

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

// Seen with the real backend: a wake whose stop failed was ENDED, keeping the end its ramp had planned.
describe('a fade that was cut short', () => {
  const ended = { phase: 'ENDED', volume: 10, targetVolume: 60, endAt: '2026-12-25T04:29:00Z' }

  it('does not claim to have finished at a time still to come', () => {
    expect(sessionDetail(ended, new Date('2026-12-25T04:10:00Z')))
      .toBe('Volume 10% to 60% \u00b7 Stop is here if music is still playing')
    expect(sessionDetail(ended, new Date('2026-12-25T04:30:00Z'))).toContain('Fade finished at')
  })
})

describe('failureText', () => {
  it.each([
    // The reason the backend sent with sonos-service away.
    ['connection-refused', 'The speakers or lights could not be used (connection-refused).'],
    ['no room is online', 'No room is online.'],
    ['Your alarm could not be played.', 'Your alarm could not be played.'],
  ])('says %s as a sentence', (reason, sentence) => {
    expect(failureText(reason)).toBe(sentence)
  })
})
