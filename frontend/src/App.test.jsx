import { describe, it, expect, vi, beforeEach } from 'vitest'
import { act, render, screen, waitFor, fireEvent } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import App from './App.jsx'
import NotifyProvider from './notify/NotifyProvider.jsx'
import { alarms, config, catalogue, users, events, health, notifications, getToken, setToken, setAuthErrorHandler, auth } from './api.js'
import { refreshAlerts } from './push/alerts.js'
import { FakeEventSource } from './test/fakeEventSource.js'
import { httpError } from './test/renderWithNotify.jsx'
import * as fixtures from './test/fixtures.js'

vi.mock('./api.js', () => ({
  getToken: vi.fn(),
  setToken: vi.fn(),
  setAuthErrorHandler: vi.fn(),
  auth: { login: vi.fn() },
  users: { me: vi.fn() },
  alarms: { list: vi.fn(), create: vi.fn(), stop: vi.fn(), snooze: vi.fn() },
  config: { get: vi.fn(), update: vi.fn() },
  catalogue: { get: vi.fn() },
  sleep: { start: vi.fn(), stop: vi.fn() },
  notifications: { key: vi.fn(), test: vi.fn() },
  events: { ticket: vi.fn() },
  health: { check: vi.fn() },
}))
vi.mock('./push/alerts.js', () => ({
  alertSupport: () => 'unsupported',
  isSubscribed: async () => false,
  turnOnAlerts: vi.fn(),
  refreshAlerts: vi.fn(),
}))

function renderApp() {
  return render(
    <NotifyProvider>
      <App />
    </NotifyProvider>,
  )
}

const stream = () => FakeEventSource.latest
const emit = (name, data) => act(() => stream().emit(name, data))
const nav = (name) => userEvent.click(screen.getByRole('button', { name }))

async function connected(state = fixtures.liveState()) {
  renderApp()
  await screen.findByText('Sleep?', { selector: '.sleep-label' })
  await waitFor(() => expect(stream()).toBeDefined())
  emit('state', state)
}

beforeEach(() => {
  vi.spyOn(console, 'error').mockImplementation(() => {})
  FakeEventSource.instances = []
  vi.stubGlobal('EventSource', FakeEventSource)
  getToken.mockReturnValue('a-jwt')
  events.ticket.mockResolvedValue({ ticket: 't' })
  alarms.list.mockResolvedValue([fixtures.alarm()])
  users.me.mockResolvedValue({ username: 'chris' })
  config.get.mockResolvedValue(fixtures.config())
  catalogue.get.mockResolvedValue(fixtures.catalogue())
  refreshAlerts.mockResolvedValue(undefined)
  health.check.mockResolvedValue('ok')
  notifications.key.mockResolvedValue({ key: null })
})

describe('App: initial load', () => {
  // Without this, a failed load renders an empty app that reads "No alarms yet" - a
  // confident lie about a user's wake-up schedule.
  it('says so when alarms and settings could not be loaded, and lets the user retry', async () => {
    config.get.mockRejectedValueOnce(httpError(503)).mockResolvedValue(fixtures.config())
    renderApp()

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent("Couldn't load your alarms and settings")
    expect(alert).toHaveTextContent('What you see may be empty or out of date.')

    await userEvent.click(screen.getByRole('button', { name: /try again/i }))

    await waitFor(() => expect(screen.queryByRole('alert')).not.toBeInTheDocument())
    expect(config.get).toHaveBeenCalledTimes(2)
  })

  it('explains an expired session instead of a generic load failure', async () => {
    config.get.mockRejectedValue(httpError(401, 'Unauthorized'))
    renderApp()

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Signed out')
    expect(alert).toHaveTextContent(/session has expired/i)
  })

  it('gives this device\'s push subscription back to the server, and carries on if it cannot', async () => {
    refreshAlerts.mockRejectedValue(new Error('no'))
    await connected()

    expect(refreshAlerts).toHaveBeenCalledTimes(1)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})

describe('App: live updates', () => {
  it('shows banners on every screen', async () => {
    await connected(fixtures.liveState({ banners: [{ kind: 'NO_ALERTS', name: null }] }))
    const banner = () => screen.getByText(/No device has alerts on/)
    expect(banner()).toBeInTheDocument()

    await nav(/Alarms/)
    expect(banner()).toBeInTheDocument()
    await nav(/Settings|Config/)
    expect(banner()).toBeInTheDocument()
  })

  it('says that live updates are off until a state arrives again', async () => {
    await connected()

    vi.useFakeTimers()
    act(() => stream().fail())
    expect(screen.getByText(/Live updates are off/)).toBeInTheDocument()
    await act(() => vi.advanceTimersByTimeAsync(1000))
    vi.useRealTimers()

    expect(FakeEventSource.instances).toHaveLength(2)
    emit('state', fixtures.liveState())
    expect(screen.queryByText(/Live updates are off/)).not.toBeInTheDocument()
  })

  it('logs why when a ticket is refused', async () => {
    events.ticket.mockRejectedValue(httpError(503))
    renderApp()

    expect(await screen.findByText(/Live updates are off/)).toBeInTheDocument()
    expect(console.error).toHaveBeenCalledWith('Live updates failed:', expect.objectContaining({ status: 503 }))
  })

  it.each([
    ['sleep:failed', { reason: 'The bedroom speaker did not answer' }, "Sleep couldn't play", 'lights may still be fading'],
    ['wake:failed', { alarmId: 7, reason: 'The favourite is gone' }, 'A wake alarm has a problem', 'may not be playing'],
  ])('shows the reason of %s', async (name, data, title, consequence) => {
    await connected()

    emit(name, data)

    const alert = screen.getByRole('alert')
    expect(alert).toHaveTextContent(title)
    expect(alert).toHaveTextContent(data.reason)
    expect(alert).toHaveTextContent(consequence)
  })

  it('notes an unreadable update', async () => {
    await connected()

    emit('state', 'nonsense')

    expect(screen.getByText('The state update was ignored.')).toBeInTheDocument()
  })

  it('closes the stream and forgets everything on sign out', async () => {
    await connected()
    const opened = stream()
    await nav(/Settings|Config/)

    await userEvent.click(screen.getByRole('button', { name: 'Sign Out' }))

    expect(opened.closed).toBe(true)
    expect(setToken).toHaveBeenCalledExactlyOnceWith(null)
    expect(screen.getByRole('button', { name: 'Sign In' })).toBeInTheDocument()
  })

  it('closes the stream when the server signs the user out', async () => {
    await connected()

    act(() => setAuthErrorHandler.mock.calls[0][0]())

    expect(stream().closed).toBe(true)
    expect(screen.getByRole('button', { name: 'Sign In' })).toBeInTheDocument()
  })

  it('loads after signing in', async () => {
    getToken.mockReturnValue(null)
    auth.login.mockResolvedValue({ token: 'new' })
    renderApp()
    expect(alarms.list).not.toHaveBeenCalled()

    fireEvent.change(document.querySelector('input[autocomplete="username"]'), { target: { value: 'chris' } })
    fireEvent.change(document.querySelector('input[type="password"]'), { target: { value: 'test-password' } })
    await userEvent.click(screen.getByRole('button', { name: 'Sign In' }))

    await waitFor(() => expect(alarms.list).toHaveBeenCalledTimes(1))
  })
})

describe('App: settings and alarms', () => {
  const changeFade = () => fireEvent.change(screen.getByLabelText(/Fade Duration/), { target: { value: '20' } })

  it('keeps unsaved settings across screens and says they are unsaved', async () => {
    await connected()
    await nav(/Settings|Config/)
    changeFade()

    await nav(/Alarms/)
    expect(screen.getByText('Your settings have changes that are not saved.')).toBeInTheDocument()
    await nav(/Settings|Config/)

    expect(screen.getByLabelText(/Fade Duration/)).toHaveValue('20')
  })

  it('reads the settings again after a save', async () => {
    config.update.mockResolvedValue(null)
    await connected()
    await nav(/Settings|Config/)
    changeFade()
    config.get.mockResolvedValue(fixtures.config({ sleepMinutes: 21 }))

    await userEvent.click(screen.getByRole('button', { name: 'Save settings' }))

    await waitFor(() => expect(screen.getByLabelText(/Fade Duration/)).toHaveValue('21'))
    expect(screen.queryByText('Your settings have changes that are not saved.')).not.toBeInTheDocument()
  })

  it('shows what was saved when it cannot be read back', async () => {
    config.update.mockResolvedValue(null)
    await connected()
    await nav(/Settings|Config/)
    changeFade()
    config.get.mockRejectedValue(httpError(503))

    await userEvent.click(screen.getByRole('button', { name: 'Save settings' }))

    await screen.findByText("Couldn't refresh your settings")
    expect(screen.getByLabelText(/Fade Duration/)).toHaveValue('20')
  })

  it('reports a stale alarm list quietly after a change that did succeed', async () => {
    alarms.create.mockResolvedValue({ id: 1 })
    await connected()
    alarms.list.mockRejectedValue(httpError(503))
    await nav(/Alarms/)
    await userEvent.click(screen.getByRole('button', { name: 'Add alarm' }))
    await userEvent.click(screen.getByRole('button', { name: 'Mon' }))
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    expect(await screen.findByText("Couldn't refresh your alarms")).toBeInTheDocument()
  })
})

describe('App: odd answers', () => {
  it('shows an empty list for no alarms at all, on load and on refresh', async () => {
    alarms.list.mockResolvedValue(null)
    alarms.create.mockResolvedValue({ id: 1 })
    await connected()
    await nav(/Alarms/)
    await userEvent.click(screen.getByRole('button', { name: 'Add alarm' }))
    await userEvent.click(screen.getByRole('button', { name: 'Mon' }))
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    await waitFor(() => expect(alarms.list).toHaveBeenCalledTimes(2))
    expect(screen.getByText('No alarms yet. Tap + to add one.')).toBeInTheDocument()
  })

  it('does not load over a screen that has signed out', async () => {
    let answer
    users.me.mockReturnValue(new Promise(resolve => { answer = resolve }))
    renderApp()
    act(() => setAuthErrorHandler.mock.calls[0][0]())

    await act(async () => answer({ username: 'late' }))

    expect(screen.getByRole('button', { name: 'Sign In' })).toBeInTheDocument()
  })
})
