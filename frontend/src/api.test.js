import { describe, it, expect, vi, afterEach } from 'vitest'
import { alarms, sleep } from './api.js'

// Real Response objects through the real request(): the point is the shape of the error a
// screen receives, which is what the notification layer is built on.
function respond(status, body, contentType = 'application/json') {
  const text = typeof body === 'string' ? body : JSON.stringify(body)
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(text, { status, headers: { 'content-type': contentType } })))
}

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('api error shape', () => {
  it("keeps the server's message and marks it as the app's own", async () => {
    respond(409, { error: 'Sleep session already active' })

    const error = await sleep.start().catch(e => e)

    expect(error.message).toBe('Sleep session already active')
    expect(error.status).toBe(409)
    expect(error.fromServer).toBe(true)
  })

  it('keeps the field-level detail of a validation failure', async () => {
    respond(400, { error: 'Validation failed', fields: { wakeTime: 'must not be null' } })

    const error = await alarms.create({}).catch(e => e)

    expect(error.fields).toEqual({ wakeTime: 'must not be null' })
  })

  it("does not mistake a proxy's HTML error page for the app speaking", async () => {
    respond(502, '<html><head><title>502 Bad Gateway</title></head></html>', 'text/html')

    const error = await sleep.start().catch(e => e)

    expect(error.status).toBe(502)
    expect(error.fromServer).toBeUndefined()
  })

  it('falls back to HTTP <status> when the body is empty', async () => {
    respond(500, '')

    const error = await sleep.start().catch(e => e)

    expect(error.message).toBe('HTTP 500')
    expect(error.fromServer).toBeUndefined()
  })
})
