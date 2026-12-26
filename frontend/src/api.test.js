import { describe, it, expect, vi, afterEach } from 'vitest'
import { alarms, sleep, config, catalogue, notifications, events, auth, users, health, getToken, setToken, setAuthErrorHandler } from './api.js'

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

describe('api calls of STEP-9G 3.9', () => {
  it.each([
    ['config.get', () => config.get(), 'GET', '/api/config'],
    ['config.update', () => config.update({ sleepMinutes: 5 }), 'PUT', '/api/config'],
    ['catalogue.get', () => catalogue.get(), 'GET', '/api/catalogue'],
    ['sleep.start', () => sleep.start(), 'POST', '/api/sleep/start'],
    ['sleep.stop', () => sleep.stop(), 'POST', '/api/sleep/stop'],
    ['alarms.stop', () => alarms.stop(4), 'POST', '/api/alarms/4/stop'],
    ['alarms.snooze', () => alarms.snooze(4), 'POST', '/api/alarms/4/snooze'],
    ['alarms.cancelSnooze', () => alarms.cancelSnooze(4), 'DELETE', '/api/alarms/4/snooze'],
    ['notifications.key', () => notifications.key(), 'GET', '/api/notifications/key'],
    ['notifications.test', () => notifications.test(), 'POST', '/api/notifications/test'],
    ['notifications.subscribe', () => notifications.subscribe({}), 'POST', '/api/notifications/subscribe'],
    ['notifications.unsubscribe', () => notifications.unsubscribe('https://push/1'), 'DELETE', '/api/notifications/subscribe'],
    ['events.ticket', () => events.ticket(), 'POST', '/api/events/ticket'],
    ['auth.login', () => auth.login('u', 'p'), 'POST', '/api/auth/login'],
    ['auth.register', () => auth.register('u', 'n', 'p'), 'POST', '/api/auth/register'],
    ['users.me', () => users.me(), 'GET', '/api/users/me'],
    ['alarms.list', () => alarms.list(), 'GET', '/api/alarms'],
    ['alarms.create', () => alarms.create({}), 'POST', '/api/alarms'],
    ['alarms.update', () => alarms.update(4, {}), 'PUT', '/api/alarms/4'],
    ['alarms.delete', () => alarms.delete(4), 'DELETE', '/api/alarms/4'],
    ['alarms.toggleEnabled', () => alarms.toggleEnabled(4, true), 'PATCH', '/api/alarms/4/enabled'],
  ])('%s', async (_, call, method, path) => {
    respond(200, {})

    await call()

    expect(fetch).toHaveBeenCalledExactlyOnceWith(path, expect.objectContaining({ method }))
  })

  it('signs out on a 401', async () => {
    const onAuth = vi.fn()
    setAuthErrorHandler(onAuth)
    setToken('jwt')
    respond(401, '')

    await expect(config.get()).rejects.toThrow('Unauthorized')

    expect(onAuth).toHaveBeenCalledTimes(1)
    expect(getToken()).toBeNull()
  })

  it('leaves a newer sign-in alone when an earlier request is refused late', async () => {
    const onAuth = vi.fn()
    setAuthErrorHandler(onAuth)
    setToken('old')
    let answer
    vi.stubGlobal('fetch', vi.fn().mockReturnValue(new Promise(resolve => { answer = resolve })))
    const call = config.get()

    setToken('new')
    answer(new Response('', { status: 401 }))

    await expect(call).rejects.toThrow('Unauthorized')
    expect(onAuth).not.toHaveBeenCalled()
    expect(getToken()).toBe('new')
  })

  it('sends the token and the body', async () => {
    setToken('jwt')
    respond(200, {})

    await config.update({ a: 1 })

    const [, init] = fetch.mock.calls[0]
    expect(init.headers).toEqual({ Authorization: 'Bearer jwt', 'Content-Type': 'application/json' })
    expect(init.body).toBe('{"a":1}')
    setToken(null)
  })
})

describe('api refusals', () => {
  afterEach(() => {
    setToken(null)
    setAuthErrorHandler(null)
  })

  it('keeps a token stored since the refused request was sent', async () => {
    const onAuth = vi.fn()
    setAuthErrorHandler(onAuth)
    setToken('old')
    let answer
    vi.stubGlobal('fetch', vi.fn().mockReturnValue(new Promise(resolve => { answer = resolve })))
    const refused = config.get()

    setToken('new')
    answer(new Response('', { status: 401 }))

    await expect(refused).rejects.toThrow('Unauthorized')
    expect(getToken()).toBe('new')
    expect(onAuth).not.toHaveBeenCalled()
  })

  // The body AuthController answers a wrong password with.
  it("passes on a refused sign-in in the server's words, ending no session", async () => {
    const onAuth = vi.fn()
    setAuthErrorHandler(onAuth)
    respond(401, { error: 'Invalid username or password' })

    const error = await auth.login('u', 'p').catch(e => e)

    expect(error.message).toBe('Invalid username or password')
    expect(error.status).toBe(401)
    expect(error.fromServer).toBe(true)
    expect(onAuth).not.toHaveBeenCalled()
  })

  it("does not take Spring's own error body for a sentence from the app", async () => {
    respond(500, { timestamp: '2026-12-24T07:00:00Z', status: 500, error: 'Internal Server Error', path: '/api/sleep/start' })

    const error = await sleep.start().catch(e => e)

    expect(error.message).toBe('HTTP 500')
    expect(error.fromServer).toBeUndefined()
  })

  it('marks only a refusal of a replaced token as superseded', async () => {
    let answers = []
    vi.stubGlobal('fetch', vi.fn(() => new Promise(resolve => { answers.push(resolve) })))
    const refuse = () => answers.shift()(new Response('', { status: 401 }))
    setToken('old')
    const stale = config.get().catch(e => e)
    setToken('new')
    const first = config.get().catch(e => e)
    const second = config.get().catch(e => e)

    refuse()
    expect((await stale).superseded).toBe(true)
    refuse()
    expect((await first).superseded).toBe(false)
    refuse()
    expect((await second).superseded).toBe(false)
  })

  it('signs out on a 401 before the app has asked to be told', async () => {
    setToken('jwt')
    respond(401, '')

    await expect(config.get()).rejects.toThrow('Unauthorized')

    expect(getToken()).toBeNull()
  })

  it('does not take a page that is not the app\'s for an answer', async () => {
    respond(200, '<html>Sign in to the network</html>', 'text/html')

    const error = await config.update({}).catch(e => e)

    expect(error.message).toBe('The answer was not from the Liminal server.')
    expect(error.status).toBeUndefined()
    expect(error.fromServer).toBeUndefined()
  })

  it.each(['null', '{"code":7}'])('shows no raw JSON to a person: %s', async (body) => {
    respond(500, body)

    await expect(sleep.start()).rejects.toThrow('HTTP 500')
  })
})

describe('api answers', () => {
  it('names the subscription to delete, and reads the 204', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(null, { status: 204 })))

    await expect(notifications.unsubscribe('https://push/1')).resolves.toBeNull()

    expect(fetch.mock.calls[0][1].body).toBe('{"endpoint":"https://push/1"}')
  })

  it.each([
    [200, 'application/json', '{"a":1}', { a: 1 }],
    [200, 'text/plain', '"jwt"', 'jwt'],
    [204, 'text/plain', null, null],
  ])('reads a %i %s', async (status, type, body, expected) => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response(body, { status, headers: { 'content-type': type } })))

    await expect(config.get()).resolves.toEqual(expected)
  })

  it('reads an empty answer as nothing, whether or not its length was sent', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(new Response('', { status: 202 })))

    await expect(sleep.start()).resolves.toBeNull()
  })

  it.each([
    ['{"message":"from message"}', 'from message', true],
    ['{"code":7}', 'HTTP 500', undefined],
    ['<html>no title</html>', 'HTTP 500', undefined],
  ])('takes the reason from %s', async (body, message, fromServer) => {
    respond(500, body)

    const error = await sleep.start().catch(e => e)

    expect(error.message).toBe(message)
    expect(error.fromServer).toBe(fromServer)
  })

  it('copes with a body that cannot be read', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
      ok: false, status: 500, text: () => Promise.reject(new Error('cut off')),
    }))

    await expect(sleep.start()).rejects.toThrow('HTTP 500')
  })

  it.each([
    [() => Promise.resolve({ ok: true }), 'ok'],
    [() => Promise.resolve({ ok: false }), 'error'],
  ])('reports health (%#)', async (answer, expected) => {
    vi.stubGlobal('fetch', vi.fn(answer))

    await expect(health.check()).resolves.toBe(expected)
  })

  it('leaves a server that is not there to the caller', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new TypeError('Failed to fetch')))

    await expect(health.check()).rejects.toThrow('Failed to fetch')
  })
})
