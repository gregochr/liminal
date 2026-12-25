import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { act, render, screen } from '@testing-library/react'
import App from './App.jsx'
import NotifyProvider from './notify/NotifyProvider.jsx'
import { getToken, setToken } from './api.js'
import { FakeEventSource } from './test/fakeEventSource.js'
import * as fixtures from './test/fixtures.js'

// A good token whose user no longer exists is refused with a 401. Run through the real api.js.
const json = (body) => new Response(JSON.stringify(body), { status: 200, headers: { 'content-type': 'application/json' } })
const refused = () => new Response('', { status: 401 })
const ANSWERS = {
  '/api/alarms': () => [],
  '/api/config': fixtures.config,
  '/api/users/me': () => ({ username: 'chris' }),
  '/api/notifications/key': () => ({ key: null }),
}

function serve(isRefused) {
  vi.stubGlobal('fetch', vi.fn(async (path) => (isRefused(path) ? refused() : json(ANSWERS[path]?.() ?? {}))))
}

const run = async () => {
  render(<NotifyProvider><App /></NotifyProvider>)
  await act(() => vi.advanceTimersByTimeAsync(0))
}

async function expectSignedOutAndQuiet() {
  expect(screen.getByRole('button', { name: 'Sign In' })).toBeInTheDocument()
  expect(getToken()).toBeNull()
  const calls = fetch.mock.calls.length
  await act(() => vi.advanceTimersByTimeAsync(5 * 60_000))
  expect(fetch.mock.calls).toHaveLength(calls)
}

beforeEach(() => {
  vi.useFakeTimers()
  vi.spyOn(console, 'error').mockImplementation(() => {})
  vi.stubGlobal('EventSource', FakeEventSource)
  FakeEventSource.instances = []
  setToken('a-jwt')
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

describe('a token whose user is gone', () => {
  it('signs out with one message when every call is refused', async () => {
    serve(() => true)

    await run()

    expect(screen.getAllByRole('alert')).toHaveLength(1)
    expect(screen.getByRole('alert')).toHaveTextContent('Signed out')
    await expectSignedOutAndQuiet()
  })

  it('signs out when only the event-stream ticket is refused, and does not ask again', async () => {
    serve((path) => path === '/api/events/ticket')

    await run()

    await expectSignedOutAndQuiet()
    expect(fetch.mock.calls.filter(([path]) => path === '/api/events/ticket')).toHaveLength(1)
    expect(FakeEventSource.instances).toHaveLength(0)
  })
})
