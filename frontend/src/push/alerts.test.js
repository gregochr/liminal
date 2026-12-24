import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { alertSupport, turnOnAlerts, isSubscribed, refreshAlerts } from './alerts.js'
import { notifications } from '../api.js'

vi.mock('../api.js', () => ({ notifications: { key: vi.fn(), subscribe: vi.fn() } }))

// "AQID" is the bytes 1, 2, 3; "-_8" uses the URL alphabet and needs padding.
const KEY = 'AQID'
const bytes = (...values) => new Uint8Array(values).buffer

let subscription
let pushManager
let registration

const sub = (serverKey) => ({
  options: { applicationServerKey: serverKey },
  unsubscribe: vi.fn().mockResolvedValue(true),
  toJSON: () => ({ endpoint: 'https://push/1' }),
})

function browser({ permission = 'granted', asked = 'granted', userAgent = 'Firefox', standalone, display = false, touch = 0, missing = [], worker = true } = {}) {
  if (!missing.includes('Notification')) {
    vi.stubGlobal('Notification', { permission, requestPermission: vi.fn().mockResolvedValue(asked) })
  }
  if (!missing.includes('PushManager')) vi.stubGlobal('PushManager', function PushManager() {})
  vi.stubGlobal('navigator', {
    userAgent,
    standalone,
    maxTouchPoints: touch,
    serviceWorker: {
      getRegistration: vi.fn().mockResolvedValue(worker ? registration : undefined),
      ready: Promise.resolve(registration),
    },
  })
  vi.stubGlobal('matchMedia', () => ({ matches: display }))
  if (missing.includes('serviceWorker')) delete navigator.serviceWorker
}

beforeEach(() => {
  subscription = null
  pushManager = {
    getSubscription: vi.fn(async () => subscription),
    subscribe: vi.fn(async () => sub(bytes(1, 2, 3))),
  }
  registration = { pushManager }
  notifications.key.mockResolvedValue({ key: KEY })
})

afterEach(() => vi.unstubAllGlobals())

describe('alertSupport', () => {
  it.each([
    [{}, 'ok'],
    [{ permission: 'denied' }, 'blocked'],
    [{ missing: ['Notification'] }, 'unsupported'],
    [{ missing: ['PushManager'] }, 'unsupported'],
    [{ missing: ['serviceWorker'] }, 'unsupported'],
    [{ userAgent: 'iPhone', missing: ['PushManager'] }, 'install'],
    [{ userAgent: 'Macintosh', touch: 5 }, 'install'],
    [{ userAgent: 'Macintosh' }, 'ok'],
    [{ userAgent: 'iPhone', standalone: true }, 'ok'],
    [{ userAgent: 'iPad', display: true }, 'ok'],
  ])('%o is %s', (setup, expected) => {
    browser(setup)

    expect(alertSupport()).toBe(expected)
  })
})

describe('turnOnAlerts', () => {
  it('subscribes with the server key and tells the server', async () => {
    browser({ permission: 'default' })

    await expect(turnOnAlerts(KEY)).resolves.toBe(true)

    expect(pushManager.subscribe).toHaveBeenCalledExactlyOnceWith({
      userVisibleOnly: true, applicationServerKey: new Uint8Array([1, 2, 3]),
    })
    expect(notifications.subscribe).toHaveBeenCalledExactlyOnceWith({ endpoint: 'https://push/1' })
  })

  it('decodes a URL-safe key that needs padding', async () => {
    browser()

    await turnOnAlerts('-_8')

    expect(pushManager.subscribe.mock.calls[0][0].applicationServerKey).toEqual(new Uint8Array([251, 255]))
  })

  it.each(['denied', 'default'])('does nothing when permission is %s', async (asked) => {
    browser({ asked })

    await expect(turnOnAlerts(KEY)).resolves.toBe(false)
    expect(notifications.subscribe).not.toHaveBeenCalled()
  })

  it.each([
    ['the same key', bytes(1, 2, 3)],
    ['no readable key', undefined],
  ])('sends again a subscription with %s', async (_, serverKey) => {
    browser()
    subscription = sub(serverKey)

    await turnOnAlerts(KEY)

    expect(subscription.unsubscribe).not.toHaveBeenCalled()
    expect(pushManager.subscribe).not.toHaveBeenCalled()
    expect(notifications.subscribe).toHaveBeenCalledTimes(1)
  })

  it.each([
    ['a different key', bytes(1, 2, 4)],
    ['a shorter key', bytes(1, 2)],
  ])('replaces a subscription made with %s', async (_, serverKey) => {
    browser()
    subscription = sub(serverKey)

    await turnOnAlerts(KEY)

    expect(subscription.unsubscribe).toHaveBeenCalledTimes(1)
    expect(pushManager.subscribe).toHaveBeenCalledTimes(1)
  })

  it('fails, rather than waiting for ever, without a service worker', async () => {
    browser({ worker: false })

    await expect(turnOnAlerts(KEY)).rejects.toThrow('background worker is not installed')
  })
})

describe('isSubscribed', () => {
  it.each([
    [{}, true, true],
    [{}, false, false],
    [{ permission: 'default' }, true, false],
    [{ permission: 'denied' }, true, false],
    [{ worker: false }, true, false],
  ])('%o with a subscription %s is %s', async (setup, has, expected) => {
    browser(setup)
    subscription = has ? sub(bytes(1, 2, 3)) : null

    await expect(isSubscribed()).resolves.toBe(expected)
  })
})

describe('refreshAlerts', () => {
  it('tells the server again, asking nothing', async () => {
    browser()
    subscription = sub(bytes(1, 2, 3))

    await refreshAlerts()

    expect(notifications.subscribe).toHaveBeenCalledTimes(1)
    expect(Notification.requestPermission).not.toHaveBeenCalled()
  })

  it.each([
    [{ permission: 'default' }],
    [{ permission: 'denied' }],
    [{ missing: ['PushManager'] }],
  ])('does nothing for %o', async (setup) => {
    browser(setup)

    await refreshAlerts()

    expect(notifications.key).not.toHaveBeenCalled()
    expect(notifications.subscribe).not.toHaveBeenCalled()
  })

  it('does nothing when the server has no key', async () => {
    browser()
    notifications.key.mockResolvedValue({ key: null })

    await refreshAlerts()

    expect(notifications.subscribe).not.toHaveBeenCalled()
  })
})
