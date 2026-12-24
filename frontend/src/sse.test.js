import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { connectLiveUpdates } from './sse.js'
import { getToken, events } from './api.js'
import { FakeEventSource } from './test/fakeEventSource.js'

vi.mock('./api.js', () => ({ getToken: vi.fn(), events: { ticket: vi.fn() } }))

let handlers
let close
const stream = () => FakeEventSource.latest
const tick = (ms = 0) => vi.advanceTimersByTimeAsync(ms)

function setVisibility(value) {
  Object.defineProperty(document, 'visibilityState', { value, configurable: true })
  document.dispatchEvent(new Event('visibilitychange'))
}

beforeEach(() => {
  vi.useFakeTimers()
  FakeEventSource.instances = []
  vi.stubGlobal('EventSource', FakeEventSource)
  getToken.mockReturnValue('a-jwt')
  let n = 0
  events.ticket.mockImplementation(async () => ({ ticket: `t-${++n}` }))
  handlers = {
    onState: vi.fn(), onSleepFailed: vi.fn(), onWakeFailed: vi.fn(), onDown: vi.fn(), onBadEvent: vi.fn(),
  }
})

afterEach(() => {
  close?.()
  close = undefined
  setVisibility('visible')
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

async function connect() {
  close = connectLiveUpdates(handlers)
  await tick()
}

describe('connectLiveUpdates: events', () => {
  it('opens the stream with a ticket, never the token', async () => {
    await connect()
    expect(stream().url).toBe('/api/events?ticket=t-1')
  })

  it('listens for exactly the three events', async () => {
    await connect()
    expect(Object.keys(stream().listeners).sort()).toEqual(['sleep:failed', 'state', 'wake:failed'])

    stream().emit('state', { sleep: null })
    stream().emit('sleep:failed', { reason: 'no room' })
    stream().emit('wake:failed', { alarmId: 3, reason: 'no music' })

    expect(handlers.onState).toHaveBeenCalledExactlyOnceWith({ sleep: null })
    expect(handlers.onSleepFailed).toHaveBeenCalledExactlyOnceWith({ reason: 'no room' })
    expect(handlers.onWakeFailed).toHaveBeenCalledExactlyOnceWith({ alarmId: 3, reason: 'no music' })
  })

  it('reports an unreadable event and carries on', async () => {
    await connect()
    stream().emit('state', 'not json')

    expect(handlers.onBadEvent).toHaveBeenCalledExactlyOnceWith('state', expect.objectContaining({ name: 'SyntaxError' }))
    expect(stream().closed).toBe(false)
  })

  it('does nothing without a token', async () => {
    getToken.mockReturnValue(null)
    await connect()
    expect(events.ticket).not.toHaveBeenCalled()
  })
})

describe('connectLiveUpdates: reconnecting', () => {
  it.each(['a b', 'x&y=1', '', '../evil'])('opens nothing for the ticket %o, and tries again', async (ticket) => {
    events.ticket.mockResolvedValueOnce({ ticket })
    await connect()

    expect(FakeEventSource.instances).toHaveLength(0)
    expect(handlers.onDown).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({ message: 'The server sent an unusable ticket' }))
    await tick(1000)
    expect(stream().url).toBe('/api/events?ticket=t-1')
  })

  it('tries again when the stream cannot even be created', async () => {
    vi.stubGlobal('EventSource', class { constructor() { throw new Error('refused') } })
    await connect()

    expect(handlers.onDown).toHaveBeenCalledExactlyOnceWith(expect.objectContaining({ message: 'refused' }))
    vi.stubGlobal('EventSource', FakeEventSource)
    await tick(1000)
    expect(FakeEventSource.instances).toHaveLength(1)
  })

  it('closes the stream on error and opens a new one with a new ticket after 1 s', async () => {
    await connect()
    const first = stream()
    first.fail()

    expect(first.closed).toBe(true)
    expect(handlers.onDown).toHaveBeenCalledTimes(1)
    await tick(999)
    expect(FakeEventSource.instances).toHaveLength(1)
    await tick(1)
    expect(stream().url).toBe('/api/events?ticket=t-2')
  })

  it('waits 1, 2, 4, 8, 16 and then 30 s, however long it stays down', async () => {
    await connect()
    events.ticket.mockRejectedValue(new Error('down'))
    stream().fail()

    let calls = 1
    for (const wait of [1000, 2000, 4000, 8000, 16000, 30000, 30000]) {
      await tick(wait - 1)
      expect(events.ticket).toHaveBeenCalledTimes(calls)
      await tick(1)
      calls += 1
      expect(events.ticket).toHaveBeenCalledTimes(calls)
    }
    expect(handlers.onDown).toHaveBeenLastCalledWith(expect.objectContaining({ message: 'down' }))
  })

  it('starts the waits over once a state has arrived', async () => {
    await connect()
    stream().fail()
    await tick(1000)
    stream().fail()
    await tick(2000)
    stream().emit('state', {})
    stream().fail()

    await tick(1000)
    expect(FakeEventSource.instances).toHaveLength(4)
  })

  it('keeps growing the wait when a stream opens but says nothing', async () => {
    await connect()
    stream().fail()
    await tick(1000)
    stream().fail()

    await tick(1999)
    expect(FakeEventSource.instances).toHaveLength(2)
  })

  it('stops for good when closed while waiting', async () => {
    await connect()
    stream().fail()
    close()

    await tick(60000)
    expect(events.ticket).toHaveBeenCalledTimes(1)
  })

  it('opens nothing when closed while the ticket is on its way', async () => {
    let answer
    events.ticket.mockReturnValue(new Promise(resolve => { answer = resolve }))
    close = connectLiveUpdates(handlers)
    close()
    answer({ ticket: 't' })
    await tick()

    expect(FakeEventSource.instances).toHaveLength(0)
  })

  it('does not retry when closed while a ticket request is failing', async () => {
    let fail
    events.ticket.mockReturnValue(new Promise((_, reject) => { fail = reject }))
    close = connectLiveUpdates(handlers)
    close()
    fail(new Error('late'))
    await tick(60000)

    expect(handlers.onDown).not.toHaveBeenCalled()
    expect(events.ticket).toHaveBeenCalledTimes(1)
  })

  it('closes the open stream when closed', async () => {
    await connect()
    close()
    expect(stream().closed).toBe(true)
  })

  it('connects afresh when the page comes back into view, leaving one stream', async () => {
    await connect()
    const first = stream()
    setVisibility('visible')
    await tick()

    expect(first.closed).toBe(true)
    expect(FakeEventSource.instances).toHaveLength(2)
    expect(stream().closed).toBe(false)
  })

  it('does nothing when the page goes out of view, or once closed', async () => {
    await connect()
    setVisibility('hidden')
    await tick()
    close()
    setVisibility('visible')
    await tick()

    expect(events.ticket).toHaveBeenCalledTimes(1)
  })
})
