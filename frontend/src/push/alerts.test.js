import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { alertSupport, turnOnAlerts, turnOffAlerts, signOutAlerts, refreshAlerts } from './alerts.js'
import { notifications } from '../api.js'

vi.mock('../api.js', () => ({ notifications: { key: vi.fn(), subscribe: vi.fn(), unsubscribe: vi.fn() } }))

// "AQID" is the bytes 1, 2, 3; "-_8" uses the URL alphabet and needs padding.
const KEY = 'AQID'
const readKey = async () => (await notifications.key()).key
const bytes = (...values) => new Uint8Array(values).buffer

let subscription
let pushManager
let registration

const sub = (serverKey) => ({
  endpoint: 'https://push/1',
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
  localStorage.clear()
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

    await expect(turnOnAlerts(KEY)).resolves.toBe('https://push/1')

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

describe('refreshAlerts', () => {
  it('tells the server again, asking nothing, and gives the endpoint it confirmed', async () => {
    browser()
    subscription = sub(bytes(1, 2, 3))

    await expect(refreshAlerts(readKey)).resolves.toBe('https://push/1')

    expect(notifications.subscribe).toHaveBeenCalledTimes(1)
    expect(Notification.requestPermission).not.toHaveBeenCalled()
  })

  it.each([
    [{ permission: 'default' }],
    [{ permission: 'denied' }],
    [{ missing: ['PushManager'] }],
  ])('confirms nothing for %o', async (setup) => {
    browser(setup)

    await expect(refreshAlerts(readKey)).resolves.toBeNull()

    expect(notifications.key).not.toHaveBeenCalled()
    expect(notifications.subscribe).not.toHaveBeenCalled()
  })

  it('confirms nothing when the server has no key', async () => {
    browser()
    notifications.key.mockResolvedValue({ key: null })

    await expect(refreshAlerts(readKey)).resolves.toBeNull()

    expect(notifications.subscribe).not.toHaveBeenCalled()
  })

  it('fails when the server does not take the subscription', async () => {
    browser()
    notifications.subscribe.mockRejectedValue(new Error('down'))

    await expect(refreshAlerts(readKey)).rejects.toThrow('down')
    await expect(turnOnAlerts(KEY)).rejects.toThrow('down')
  })

  it('confirms nothing if alerts are turned off while the server is being told', async () => {
    browser()
    let answer
    notifications.subscribe.mockReturnValue(new Promise(resolve => { answer = resolve }))
    const refreshing = refreshAlerts(readKey)
    await vi.waitFor(() => expect(notifications.subscribe).toHaveBeenCalledTimes(1))

    await turnOffAlerts()
    answer()

    await expect(refreshing).resolves.toBeNull()
  })
})

describe.each([
  ['turnOffAlerts', turnOffAlerts],
  ['signOutAlerts', signOutAlerts],
])('%s', (_, drop) => {
  it('tells the server which subscription, and unsubscribes the browser', async () => {
    browser()
    subscription = sub(bytes(1, 2, 3))

    await drop()

    expect(notifications.unsubscribe).toHaveBeenCalledExactlyOnceWith('https://push/1')
    expect(subscription.unsubscribe).toHaveBeenCalledTimes(1)
  })

  it('unsubscribes the browser without waiting for the server', async () => {
    browser()
    subscription = sub(bytes(1, 2, 3))
    notifications.unsubscribe.mockReturnValue(new Promise(() => {}))

    drop()

    await vi.waitFor(() => expect(subscription.unsubscribe).toHaveBeenCalledTimes(1))
  })

  it('unsubscribes the browser though the server refuses, and says so', async () => {
    browser()
    subscription = sub(bytes(1, 2, 3))
    notifications.unsubscribe.mockRejectedValue(new Error('down'))

    await expect(drop()).rejects.toMatchObject({ message: 'down', stillOn: false })
    expect(subscription.unsubscribe).toHaveBeenCalledTimes(1)
  })

  it('says alerts can still arrive when neither let go', async () => {
    browser()
    subscription = sub(bytes(1, 2, 3))
    subscription.unsubscribe.mockRejectedValue(new Error('stuck'))
    notifications.unsubscribe.mockRejectedValue(new Error('down'))

    await expect(drop()).rejects.toMatchObject({ stillOn: true })
  })

  it.each([
    ['no subscription', {}],
    ['no worker', { worker: false }],
    ['no service workers', { missing: ['serviceWorker'] }],
  ])('has nothing to do with %s', async (__, setup) => {
    browser(setup)

    await drop()

    expect(notifications.unsubscribe).not.toHaveBeenCalled()
  })
})

describe('after alerts are turned off', () => {
  it('stays off until somebody turns them on again', async () => {
    browser()
    await turnOffAlerts()

    await refreshAlerts(readKey)
    expect(notifications.subscribe).not.toHaveBeenCalled()

    await turnOnAlerts(KEY)
    await refreshAlerts(readKey)
    expect(notifications.subscribe).toHaveBeenCalledTimes(2)
  })

  it('comes back at the next sign-in after a sign-out', async () => {
    browser()
    await signOutAlerts()

    await expect(refreshAlerts(readKey)).resolves.toBe('https://push/1')

    expect(notifications.subscribe).toHaveBeenCalledTimes(1)
  })
})

describe('a registration on its way when the user signs out', () => {
  const held = () => {
    let release
    const promise = new Promise(resolve => { release = resolve })
    return { promise, release }
  }

  it('stops while the key is being read', async () => {
    browser()
    const key = held()
    notifications.key.mockReturnValue(key.promise)
    const refreshing = refreshAlerts(readKey)

    await signOutAlerts()
    key.release({ key: KEY })
    await refreshing

    expect(pushManager.subscribe).not.toHaveBeenCalled()
    expect(notifications.subscribe).not.toHaveBeenCalled()
  })

  it('stops before subscribing the browser', async () => {
    browser()
    const existing = held()
    pushManager.getSubscription.mockReturnValueOnce(existing.promise)
    const refreshing = refreshAlerts(readKey)
    await vi.waitFor(() => expect(pushManager.getSubscription).toHaveBeenCalledTimes(1))

    await signOutAlerts()
    existing.release(null)
    await refreshing

    expect(pushManager.subscribe).not.toHaveBeenCalled()
    expect(notifications.subscribe).not.toHaveBeenCalled()
  })

  it('undoes a browser subscription that arrives late, and tells the server nothing', async () => {
    browser()
    const made = held()
    pushManager.subscribe.mockReturnValue(made.promise)
    const refreshing = refreshAlerts(readKey)
    await vi.waitFor(() => expect(pushManager.subscribe).toHaveBeenCalledTimes(1))
    const late = sub(bytes(1, 2, 3))

    await signOutAlerts()
    made.release(late)
    await refreshing

    expect(late.unsubscribe).toHaveBeenCalledTimes(1)
    expect(notifications.subscribe).not.toHaveBeenCalled()
  })
})
