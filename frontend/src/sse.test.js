import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { createEventSource } from './sse.js'
import { events, getToken } from './api.js'
import { httpError } from './test/renderWithNotify.jsx'

vi.mock('./api.js', () => ({
  getToken: vi.fn(),
  events: { ticket: vi.fn() },
}))

// Just enough EventSource to dispatch named events to the listeners sse.js registers.
class FakeEventSource {
  static last = null
  constructor(url) {
    this.url = url
    this.listeners = {}
    FakeEventSource.last = this
  }
  addEventListener(name, fn) { this.listeners[name] = fn }
  emit(name, data) { this.listeners[name]({ data }) }
}

beforeEach(() => {
  vi.stubGlobal('EventSource', FakeEventSource)
  vi.spyOn(console, 'error').mockImplementation(() => {})
  getToken.mockReturnValue('a-jwt')
})

afterEach(() => {
  vi.unstubAllGlobals()
})

describe('createEventSource failures', () => {
  it('hands a failed ticket request to onError instead of only logging it', async () => {
    const error = httpError(503)
    events.ticket.mockRejectedValue(error)
    const onError = vi.fn()

    const es = await createEventSource({ onError })

    expect(es).toBeNull()
    expect(onError).toHaveBeenCalledWith({ kind: 'ticket', error })
    expect(console.error).not.toHaveBeenCalled()
  })

  it('falls back to console.error when the caller supplies no onError', async () => {
    events.ticket.mockRejectedValue(httpError(503))

    await createEventSource({})

    expect(console.error).toHaveBeenCalledTimes(1)
  })

  it('reports an unreadable event by name, and keeps listening', async () => {
    events.ticket.mockResolvedValue({ ticket: 't' })
    const onError = vi.fn()
    const onSleepProgress = vi.fn()
    const es = await createEventSource({ onError, onSleepProgress })

    es.emit('sleep:progress', '{not json')
    expect(onError).toHaveBeenCalledTimes(1)
    expect(onError.mock.calls[0][0]).toMatchObject({ kind: 'event', event: 'sleep:progress' })
    expect(onSleepProgress).not.toHaveBeenCalled()

    es.emit('sleep:progress', '{"volume":30,"step":2,"totalSteps":10}')
    expect(onSleepProgress).toHaveBeenCalledWith({ volume: 30, step: 2, totalSteps: 10 })
  })

  it('reports a handler that throws, rather than letting the stream die quietly', async () => {
    events.ticket.mockResolvedValue({ ticket: 't' })
    const onError = vi.fn()
    const es = await createEventSource({
      onError,
      onWakeStopped: () => { throw new Error('render blew up') },
    })

    es.emit('wake:stopped', '{}')

    expect(onError.mock.calls[0][0]).toMatchObject({ kind: 'event', event: 'wake:stopped' })
  })

  it('wires every server event to its handler', async () => {
    events.ticket.mockResolvedValue({ ticket: 't' })
    const handlers = {
      onState: vi.fn(), onSleepStarted: vi.fn(), onSleepProgress: vi.fn(), onSleepStopped: vi.fn(),
      onSleepFailed: vi.fn(), onWakeStarted: vi.fn(), onWakeProgress: vi.fn(), onWakeSnoozed: vi.fn(),
      onWakeStopped: vi.fn(),
    }
    const es = await createEventSource(handlers)

    const names = {
      'state': 'onState', 'sleep:started': 'onSleepStarted', 'sleep:progress': 'onSleepProgress',
      'sleep:stopped': 'onSleepStopped', 'sleep:failed': 'onSleepFailed', 'wake:started': 'onWakeStarted',
      'wake:progress': 'onWakeProgress', 'wake:snoozed': 'onWakeSnoozed', 'wake:stopped': 'onWakeStopped',
    }
    for (const [event, handler] of Object.entries(names)) {
      es.emit(event, '{"n":1}')
      expect(handlers[handler], handler).toHaveBeenCalledWith({ n: 1 })
    }
  })
})
