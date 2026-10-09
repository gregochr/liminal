import { describe, it, expect } from 'vitest'
import { describeError, isAuthError } from './describeError.js'
import { httpError } from '../test/renderWithNotify.jsx'

describe('describeError', () => {
  it('says the server is unreachable when fetch itself rejects', () => {
    expect(describeError(new TypeError('Failed to fetch'))).toMatch(/can't reach the liminal server/i)
  })

  it.each([502, 503, 504])('reads HTTP %i as the server not responding (Cloudflare tunnel / restart)', (status) => {
    expect(describeError(httpError(status))).toBe(`The Liminal server isn't responding (HTTP ${status}).`)
  })

  it("shows the app's own message on a 503 instead of guessing from the status", () => {
    expect(describeError(httpError(503, 'Sonos did not respond'))).toBe('Sonos did not respond (HTTP 503)')
  })

  it('turns a bare 500 into words, but keeps a message the server actually wrote', () => {
    expect(describeError(httpError(500))).toBe('The server hit an error (HTTP 500).')
    expect(describeError(httpError(500, 'Sonos did not respond'))).toBe('Sonos did not respond (HTTP 500)')
  })

  it("passes through the server's own explanation for a 409", () => {
    expect(describeError(httpError(409, 'Sleep session already active'))).toBe('Sleep session already active')
  })

  it('names the rejected fields on a validation failure', () => {
    const error = httpError(400, 'Validation failed', { fields: { wakeTime: 'must not be null', days: 'invalid' } })
    expect(describeError(error)).toBe('Validation failed: wakeTime must not be null; days invalid')
  })

  it('explains a 401 as an expired session', () => {
    expect(describeError(httpError(401, 'Unauthorized'))).toMatch(/session has expired/i)
    expect(isAuthError(new Error('Unauthorized'))).toBe(true)
    expect(isAuthError(httpError(500))).toBe(false)
  })

  it('never returns an empty string for something that failed', () => {
    expect(describeError(new Error(''))).toBe('Something went wrong.')
    expect(describeError(undefined)).toBe('')
  })
})
