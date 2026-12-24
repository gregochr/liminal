import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { pwaOptions } from '../../pwa.config.js'

let listeners
let worker

async function load(windows = []) {
  listeners = {}
  worker = {
    registration: { showNotification: vi.fn().mockResolvedValue(undefined) },
    clients: {
      matchAll: vi.fn().mockResolvedValue(windows),
      openWindow: vi.fn().mockResolvedValue(undefined),
    },
  }
  vi.stubGlobal('addEventListener', (name, fn) => { listeners[name] = fn })
  vi.stubGlobal('registration', worker.registration)
  vi.stubGlobal('clients', worker.clients)
  vi.resetModules()
  await import('../../public/push-sw.js')
}

async function dispatch(name, event) {
  const waited = []
  listeners[name]({ ...event, waitUntil: p => waited.push(p) })
  await Promise.all(waited)
  return waited.length
}

const message = (text) => ({ json: () => JSON.parse(text) })
const FALLBACK = ['Liminal', { body: 'Something needs your attention. Open Liminal to check.', icon: '/icon-192.png' }]

beforeEach(() => vi.spyOn(console, 'error').mockImplementation(() => {}))
afterEach(() => vi.unstubAllGlobals())

describe('push-sw: push', () => {
  it("shows the server's title and body, and keeps the worker alive until shown", async () => {
    await load()

    const waited = await dispatch('push', { data: message('{"title":"Alarm Failed","body":"No music"}') })

    expect(waited).toBe(1)
    expect(worker.registration.showNotification)
      .toHaveBeenCalledExactlyOnceWith('Alarm Failed', { body: 'No music', icon: '/icon-192.png' })
  })

  it.each([
    ['text that is not JSON', message('nonsense')],
    ['no data', null],
    ['no title', message('{"body":"x"}')],
    ['an empty title', message('{"title":"","body":"x"}')],
    ['no body', message('{"title":"x"}')],
    ['a JSON null', message('null')],
  ])('still shows an alert for %s', async (_, data) => {
    await load()

    await dispatch('push', { data })

    expect(worker.registration.showNotification).toHaveBeenCalledExactlyOnceWith(...FALLBACK)
  })
})

describe('push-sw: notificationclick', () => {
  it('focuses the app when it is open', async () => {
    const window = { focus: vi.fn().mockResolvedValue(undefined) }
    await load([window])
    const close = vi.fn()

    await dispatch('notificationclick', { notification: { close } })

    expect(close).toHaveBeenCalledTimes(1)
    expect(window.focus).toHaveBeenCalledTimes(1)
    expect(worker.clients.openWindow).not.toHaveBeenCalled()
    expect(worker.clients.matchAll).toHaveBeenCalledExactlyOnceWith({ type: 'window', includeUncontrolled: true })
  })

  it('opens the app when it is not', async () => {
    await load()

    await dispatch('notificationclick', { notification: { close: vi.fn() } })

    expect(worker.clients.openWindow).toHaveBeenCalledExactlyOnceWith('/')
  })
})

describe('service worker build options', () => {
  it('imports the alert handlers into the generated worker, keeping the rest', () => {
    expect(pwaOptions.workbox.importScripts).toEqual(['push-sw.js'])
    expect(pwaOptions.registerType).toBe('autoUpdate')
    expect(pwaOptions.workbox.navigateFallbackDenylist).toEqual([/^\/api/, /^\/actuator/])
  })
})
