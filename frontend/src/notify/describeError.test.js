import { describe, it, expect } from 'vitest'
import { describeError, isAuthError, isDefiniteNo } from './describeError.js'
import { httpError } from '../test/renderWithNotify.jsx'

describe('describeError', () => {
  it('says the server is unreachable when fetch itself rejects', () => {
    expect(describeError(new TypeError('Failed to fetch'))).toMatch(/can't reach the liminal server/i)
  })

  it.each([502, 503, 504])('reads HTTP %i as the server not responding (Cloudflare tunnel / restart)', (status) => {
    expect(describeError(httpError(status))).toBe(`The Liminal server isn't responding (HTTP ${status}).`)
  })

  it("shows the app's own message on a 503 instead of guessing from the status", () => {
    expect(describeError(httpError(503, 'Sonos did not respond'))).toBe('Sonos did not respond')
  })

  it('turns a bare 500 into words, but keeps a message the server actually wrote', () => {
    expect(describeError(httpError(500))).toBe('The server hit an error (HTTP 500).')
    expect(describeError(httpError(500, 'Sonos did not respond'))).toBe('Sonos did not respond')
  })

  it("passes through the server's own explanation for a 409", () => {
    expect(describeError(httpError(409, 'Sleep session already active'))).toBe('Sleep session already active')
  })

  it('names the rejected fields on a validation failure', () => {
    const error = httpError(400, 'Validation failed', { fields: { wakeTime: 'must not be null', days: 'invalid' } })
    expect(describeError(error)).toBe('Validation failed: wakeTime must not be null; days invalid')
  })

  // The body AlarmController really answers with when a passed one-off is switched on again.
  it('reads well with the sentences liminal writes for a field', () => {
    const error = httpError(400, 'Please check what you entered.', { fields: { date: 'That time has already passed.' } })
    expect(describeError(error)).toBe('Please check what you entered: That time has already passed.')
  })

  it('explains a 401 as an expired session', () => {
    expect(describeError(httpError(401, 'Unauthorized'))).toMatch(/session has expired/i)
    expect(isAuthError(new Error('Unauthorized'))).toBe(true)
    expect(isAuthError(httpError(500))).toBe(false)
  })

  it('copes with a validation answer that names nothing', () => {
    expect(describeError(httpError(400, 'Validation failed', { fields: {} }))).toBe('Validation failed')
    expect(describeError(httpError(400, 'Validation failed', { fields: 'days' }))).toBe('Validation failed')
    expect(describeError(Object.assign(new Error(''), { status: 400, fields: { days: 'empty' } }))).toBe('Invalid request: days empty')
  })

  it('asks to wait after too many requests', () => {
    expect(describeError(httpError(429))).toBe('Too many requests. Wait a moment and try again.')
  })

  it('says something went wrong when the message is not text', () => {
    expect(describeError({ status: 418, message: 42 })).toBe('Something went wrong.')
  })

  it('never returns an empty string for something that failed', () => {
    expect(describeError(new Error(''))).toBe('Something went wrong.')
    expect(describeError(undefined)).toBe('')
  })
})

describe('isDefiniteNo', () => {
  it.each([
    [httpError(400), true],
    [httpError(409, 'Already pending'), true],
    [httpError(503, 'Sonos cannot be checked'), true],
    [httpError(500), false],
    [httpError(302), false],
    [new TypeError('Failed to fetch'), false],
    [undefined, false],
  ])('%o: %s', (error, definite) => {
    expect(isDefiniteNo(error)).toBe(definite)
  })
})
