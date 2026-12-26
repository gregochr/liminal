import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { act, render, screen, waitFor, fireEvent } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import App from './App.jsx'
import NotifyProvider from './notify/NotifyProvider.jsx'
import { alarms, config, catalogue, users, events, health, notifications, getToken, setToken, setAuthErrorHandler, auth, sleep } from './api.js'
import { refreshAlerts, signOutAlerts, turnOnAlerts } from './push/alerts.js'
import { FakeEventSource } from './test/fakeEventSource.js'
import { httpError } from './test/renderWithNotify.jsx'
import * as fixtures from './test/fixtures.js'

vi.mock('./api.js', () => ({
  getToken: vi.fn(),
  setToken: vi.fn(),
  setAuthErrorHandler: vi.fn(),
  auth: { login: vi.fn() },
  users: { me: vi.fn() },
  alarms: { list: vi.fn(), create: vi.fn(), delete: vi.fn(), toggleEnabled: vi.fn(), stop: vi.fn(), snooze: vi.fn() },
  config: { get: vi.fn(), update: vi.fn() },
  catalogue: { get: vi.fn() },
  sleep: { start: vi.fn(), stop: vi.fn() },
  notifications: { key: vi.fn(), test: vi.fn() },
  events: { ticket: vi.fn() },
  health: { check: vi.fn() },
}))
vi.mock('./push/alerts.js', () => ({
  alertSupport: () => 'ok',
  turnOnAlerts: vi.fn(),
  turnOffAlerts: vi.fn(),
  signOutAlerts: vi.fn(),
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
  refreshAlerts.mockResolvedValue(null)
  signOutAlerts.mockResolvedValue(undefined)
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

  it('has words for the spinner', () => {
    alarms.list.mockReturnValue(new Promise(() => {}))
    renderApp()

    expect(screen.getByRole('status')).toHaveTextContent('Loading')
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
    expect(console.error).toHaveBeenCalledWith('Live updates failed:', expect.stringContaining('HTTP 503'))
  })

  it.each([
    ['sleep:failed', { reason: 'The music system could not be reached.' }, "Sleep couldn't play", 'lights may still be fading'],
    ['wake:failed', { alarmId: 7, reason: 'liminal could not play your wake-up music.' }, 'A wake alarm has a problem', 'may not be playing'],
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

    await screen.findByRole('button', { name: 'Sign In' })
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

  it("shows the server's answer after a save, without reading again", async () => {
    config.update.mockResolvedValue(fixtures.config({ sleepMinutes: 21 }))
    await connected()
    await nav(/Settings|Config/)
    changeFade()

    await userEvent.click(screen.getByRole('button', { name: 'Save settings' }))

    await waitFor(() => expect(screen.getByLabelText(/Fade Duration/)).toHaveValue('21'))
    expect(screen.queryByText('Your settings have changes that are not saved.')).not.toBeInTheDocument()
    expect(config.get).toHaveBeenCalledTimes(1)
  })

  it('reports a stale alarm list quietly after a change that did succeed', async () => {
    alarms.create.mockResolvedValue({ id: 1 })
    await connected()
    await waitFor(() => expect(alarms.list).toHaveBeenCalledTimes(2))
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

    await waitFor(() => expect(alarms.list).toHaveBeenCalledTimes(4))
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

describe('App: signing out', () => {
  const signOut = async () => {
    await connected()
    await nav(/Settings|Config/)
    await userEvent.click(screen.getByRole('button', { name: 'Sign Out' }))
  }

  afterEach(() => vi.useRealTimers())

  it('forgets this device while still signed in', async () => {
    let finish
    signOutAlerts.mockReturnValue(new Promise(resolve => { finish = resolve }))
    await signOut()

    expect(signOutAlerts).toHaveBeenCalledTimes(1)
    expect(setToken).not.toHaveBeenCalled()
    expect(screen.getByText('Signing out')).toBeInTheDocument()

    await act(async () => finish())

    expect(setToken).toHaveBeenCalledExactlyOnceWith(null)
    expect(screen.getByRole('button', { name: 'Sign In' })).toBeInTheDocument()
  })

  it('signs out though the server cannot be told', async () => {
    signOutAlerts.mockRejectedValue(new Error('down'))
    await signOut()

    expect(await screen.findByRole('button', { name: 'Sign In' })).toBeInTheDocument()
    expect(setToken).toHaveBeenCalledExactlyOnceWith(null)
  })

  it('waits at most 3 s', async () => {
    signOutAlerts.mockReturnValue(new Promise(() => {}))
    await connected()
    await nav(/Settings|Config/)
    vi.useFakeTimers()
    fireEvent.click(screen.getByRole('button', { name: 'Sign Out' }))

    await act(() => vi.advanceTimersByTimeAsync(2999))
    expect(setToken).not.toHaveBeenCalled()
    await act(() => vi.advanceTimersByTimeAsync(1))

    expect(setToken).toHaveBeenCalledExactlyOnceWith(null)
    expect(screen.getByRole('button', { name: 'Sign In' })).toBeInTheDocument()
  })
})

describe('App: alarm list answers out of order', () => {
  it.each([
    ['an older list', (p) => p.resolve([fixtures.alarm({ wakeTime: '05:00:00' })])],
    ['an older failure', (p) => p.reject(httpError(503))],
  ])('ignores %s', async (_, settle) => {
    const older = {}
    await connected()
    await waitFor(() => expect(alarms.list).toHaveBeenCalledTimes(2))
    alarms.list.mockReturnValueOnce(new Promise((resolve, reject) => Object.assign(older, { resolve, reject })))
    alarms.list.mockResolvedValue([fixtures.alarm({ wakeTime: '06:00:00' })])
    await nav(/Alarms/)
    emit('state', fixtures.liveState({ alarms: 'mark-2' }))
    await screen.findByText('06:00')

    await act(async () => settle(older))

    expect(screen.getByText('06:00')).toBeInTheDocument()
    expect(screen.queryByText("Couldn't refresh your alarms")).not.toBeInTheDocument()
  })
})

const held = () => {
  const pending = {}
  pending.promise = new Promise((resolve, reject) => Object.assign(pending, { resolve, reject }))
  return pending
}

describe('App: what was sent is not forgotten on changing screen', () => {
  const changeFade = (value) => fireEvent.change(screen.getByLabelText(/Fade Duration/), { target: { value } })
  const save = () => screen.getByRole('button', { name: 'Save settings' })

  it('sends one settings save at a time, and keeps what was edited meanwhile', async () => {
    const first = held()
    config.update.mockReturnValueOnce(first.promise).mockImplementation(async sent => sent)
    await connected()
    await nav(/Settings|Config/)
    changeFade('20')
    await userEvent.click(save())

    await nav(/Alarms/)
    await nav(/Settings|Config/)

    expect(save()).toBeDisabled()
    changeFade('50')
    await userEvent.click(save())
    expect(config.update).toHaveBeenCalledTimes(1)

    await act(async () => first.resolve(fixtures.config({ sleepMinutes: 20 })))
    expect(screen.getByLabelText(/Fade Duration/)).toHaveValue('50')
    await userEvent.click(save())
    expect(config.update).toHaveBeenCalledTimes(2)
    expect(screen.queryByRole('button', { name: 'Save settings' })).not.toBeInTheDocument()
  })

  it('shows a failed save\'s field errors after coming back', async () => {
    const first = held()
    config.update.mockReturnValue(first.promise)
    await connected()
    await nav(/Settings|Config/)
    changeFade('20')
    await userEvent.click(save())
    await nav(/Alarms/)

    await act(async () => first.reject(httpError(400, 'Validation failed', { fields: { sleepMinutes: 'no' } })))
    await nav(/Settings|Config/)

    expect(screen.getByText('Sleep fade length: no')).toBeInTheDocument()
  })

  it('never puts a late read of the settings over a newer save', async () => {
    const late = held()
    users.me.mockRejectedValueOnce(httpError(503))
    await act(async () => renderApp())
    const retry = await screen.findByRole('button', { name: /try again/i })
    await nav(/Settings|Config/)
    await userEvent.click(screen.getByRole('button', { name: 'Load settings again' }))
    await screen.findByLabelText(/Fade Duration/)

    // The toast from the first failure is still up, and reads again while a save is on its way.
    const first = held()
    config.update.mockReturnValue(first.promise)
    changeFade('20')
    await userEvent.click(save())
    config.get.mockReturnValueOnce(late.promise)
    await userEvent.click(retry)
    await act(async () => first.resolve(fixtures.config({ sleepMinutes: 20 })))
    await act(async () => late.resolve(fixtures.config({ sleepMinutes: 5 })))

    expect(screen.getByLabelText(/Fade Duration/)).toHaveValue('20')
  })

  it.each([
    ['Stop', () => alarms.stop, /^Stop 07:00/],
    ['Snooze', () => alarms.snooze, /^Snooze 07:00/],
  ])('keeps %s disabled, and sent once, until it is answered', async (_, call, name) => {
    call().mockReturnValue(new Promise(() => {}))
    await connected(fixtures.liveState({ wakes: [{ alarmId: 7, ...fixtures.session() }] }))
    await userEvent.click(screen.getByRole('button', { name }))

    await nav(/Alarms/)
    await nav(/Transitions/)

    expect(screen.getByRole('button', { name })).toBeDisabled()
    expect(call()).toHaveBeenCalledTimes(1)
  })

  it('keeps a switch disabled until the server answers, then shows the answer', async () => {
    const first = held()
    alarms.toggleEnabled.mockReturnValue(first.promise)
    await connected()
    await nav(/Alarms/)
    await userEvent.click(screen.getByRole('checkbox'))

    await nav(/Transitions/)
    await nav(/Alarms/)
    expect(screen.getByRole('checkbox')).toBeDisabled()
    expect(screen.getByRole('checkbox')).toBeChecked()

    alarms.list.mockReturnValue(new Promise(() => {}))
    await act(async () => first.resolve(fixtures.alarm({ enabled: false })))
    expect(screen.getByRole('checkbox')).not.toBeChecked()
    expect(screen.getByRole('checkbox')).toBeEnabled()
  })

  it('takes a deleted alarm off, and adds a created one, on the server\'s word', async () => {
    alarms.delete.mockResolvedValue(null)
    alarms.create.mockResolvedValue(fixtures.alarm({ id: 9, wakeTime: '09:00:00' }))
    await connected()
    await waitFor(() => expect(alarms.list).toHaveBeenCalledTimes(2))
    await nav(/Alarms/)
    alarms.list.mockReturnValue(new Promise(() => {}))

    await userEvent.click(screen.getByRole('button', { name: 'Add alarm' }))
    await userEvent.click(screen.getByRole('button', { name: 'Mon' }))
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))
    expect(screen.getByText('09:00')).toBeInTheDocument()

    await userEvent.click(screen.getAllByRole('button', { name: /^Edit alarm at/ })[0])
    await userEvent.click(screen.getByRole('button', { name: 'Delete' }))
    expect(screen.queryByText('07:00')).not.toBeInTheDocument()
  })

  it('confirms alerts again when Settings opens and when live updates reconnect', async () => {
    notifications.key.mockResolvedValue({ key: 'k' })
    refreshAlerts.mockImplementation(async (readKey) => {
      await readKey()
      return null
    })
    await connected()
    await waitFor(() => expect(refreshAlerts).toHaveBeenCalledTimes(1))

    await nav(/Settings|Config/)
    expect(refreshAlerts).toHaveBeenCalledTimes(2)
    expect(screen.getByText('Alerts are not on for this device.')).toBeInTheDocument()

    refreshAlerts.mockImplementation(async (readKey) => {
      await readKey()
      return 'https://push/1'
    })
    vi.useFakeTimers()
    act(() => stream().fail())
    expect(refreshAlerts).toHaveBeenCalledTimes(2)
    await act(() => vi.advanceTimersByTimeAsync(1000))
    vi.useRealTimers()
    await act(async () => stream().emit('state', fixtures.liveState()))

    expect(refreshAlerts).toHaveBeenCalledTimes(3)
    expect(screen.getByText('Alerts are on for this device.')).toBeInTheDocument()
  })

  it('never puts a late read of the alarms over a change confirmed since', async () => {
    const change = held()
    const late = held()
    users.me.mockRejectedValueOnce(httpError(503))
    alarms.toggleEnabled.mockReturnValue(change.promise)
    await act(async () => renderApp())
    await waitFor(() => expect(stream()).toBeDefined())
    // The first state reads the list again, though the load failed.
    await act(async () => stream().emit('state', fixtures.liveState()))
    await nav(/Alarms/)
    await userEvent.click(screen.getByRole('checkbox'))
    alarms.list.mockReturnValueOnce(late.promise).mockReturnValue(new Promise(() => {}))
    await userEvent.click(screen.getByRole('button', { name: /try again/i }))

    await act(async () => change.resolve(fixtures.alarm({ enabled: false })))
    await act(async () => late.resolve([fixtures.alarm()]))

    expect(screen.getByRole('checkbox')).not.toBeChecked()
  })

  it('keeps the alerts button busy across screens', async () => {
    turnOnAlerts.mockReturnValue(new Promise(() => {}))
    notifications.key.mockResolvedValue({ key: 'k' })
    await connected()
    await nav(/Settings|Config/)
    await userEvent.click(await screen.findByRole('button', { name: /Turn on alerts/ }))

    await nav(/Alarms/)
    await nav(/Settings|Config/)

    expect(screen.getByRole('button', { name: /Turn on alerts/ })).toBeDisabled()
    expect(turnOnAlerts).toHaveBeenCalledTimes(1)
  })
})

describe('App: a change confirmed without an alarm', () => {
  it('leaves the list as it is until it is read again', async () => {
    alarms.toggleEnabled.mockResolvedValue(null)
    await connected()
    await waitFor(() => expect(alarms.list).toHaveBeenCalledTimes(2))
    await nav(/Alarms/)
    alarms.list.mockReturnValue(new Promise(() => {}))

    await userEvent.click(screen.getByRole('checkbox'))

    expect(screen.getByText('07:00')).toBeInTheDocument()
    expect(alarms.list).toHaveBeenCalledTimes(4)
  })
})

describe('App: a load that fails after sign-out', () => {
  it('says so, and stays signed out', async () => {
    let fail
    users.me.mockReturnValue(new Promise((_, reject) => { fail = reject }))
    renderApp()
    act(() => setAuthErrorHandler.mock.calls[0][0]())

    await act(async () => fail(new Error('Unauthorized')))

    expect(screen.getByRole('alert')).toHaveTextContent('Signed out')
    expect(screen.getByRole('button', { name: 'Sign In' })).toBeInTheDocument()
  })
})

describe('App: a change whose answer was lost', () => {
  it('reads the list again, so an alarm that was turned off is not shown as on', async () => {
    alarms.toggleEnabled.mockRejectedValue(new TypeError('Failed to fetch'))
    await connected()
    await waitFor(() => expect(alarms.list).toHaveBeenCalledTimes(2))
    await nav(/Alarms/)
    alarms.list.mockResolvedValue([fixtures.alarm({ enabled: false })])

    await userEvent.click(screen.getByRole('checkbox'))

    await waitFor(() => expect(screen.getByRole('checkbox')).not.toBeChecked())
    expect(alarms.list).toHaveBeenCalledTimes(4)
  })
})

describe('App: a stop that gave up', () => {
  const stuck = fixtures.liveState({
    sleep: fixtures.session({ phase: 'ENDED' }), banners: [{ kind: 'STOP_FAILED', name: 'Lounge' }],
  })
  const again = 'Stop sent. The warning goes away when it works.'

  it.each([['Stop sleep'], ['Stop everything']])('answers a press of %s, though the warning stays', async (name) => {
    sleep.stop.mockResolvedValue({ outcome: 'STOPPING' })
    alarms.stop.mockResolvedValue({ outcome: 'NO_SESSION' })
    await connected(stuck)

    await userEvent.click(screen.getByRole('button', { name }))

    expect(screen.getByText(again)).toBeInTheDocument()
    expect(screen.getByText(/could not stop Lounge/)).toBeInTheDocument()
    emit('state', fixtures.liveState())
    expect(screen.queryByText(again)).not.toBeInTheDocument()
  })

  it('does not break on a kind of banner it has never heard of', async () => {
    await connected(fixtures.liveState({ banners: [{ kind: 'ROOF_ON_FIRE', name: 'Lounge' }] }))

    expect(screen.getByText('Something needs your attention, so check Settings.')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Start sleep' })).toBeInTheDocument()
  })
})

describe('App: the alarm list keeps up with changes made elsewhere', () => {
  const at = (wakeTime, over) => [fixtures.alarm({ wakeTime, ...over })]
  const marked = (alarmsMark, over) => fixtures.liveState({ alarms: alarmsMark, ...over })
  const reads = (n) => waitFor(() => expect(alarms.list).toHaveBeenCalledTimes(n))
  const shown = () => screen.getByRole('checkbox')

  // Signed in with the alarms open: one read to load, one for the first mark, one for opening them.
  async function watching() {
    await connected(marked('a'))
    await reads(2)
    await nav('Alarms')
    await reads(3)
  }

  // A one-off retired late: nothing in the state but the mark says so.
  it('shows a change made elsewhere without a reload', async () => {
    await watching()
    alarms.list.mockResolvedValue(at('07:00:00', { enabled: false }))

    emit('state', marked('b'))

    await waitFor(() => expect(shown()).not.toBeChecked())
  })

  it('reads nothing for progress, the same mark, or a mark the server could not read', async () => {
    await watching()

    emit('state', marked('a', { wakes: [{ alarmId: 7, ...fixtures.session() }] }))
    emit('state', marked(null))
    emit('state', marked('a', { snoozes: [{ alarmId: 7, restartAt: '2026-12-25T07:09:00Z' }] }))

    expect(alarms.list).toHaveBeenCalledTimes(3)
  })

  it('keeps what is being typed, and saves the switch as it now stands', async () => {
    alarms.update = vi.fn().mockResolvedValue({})
    await watching()
    await userEvent.click(screen.getByRole('button', { name: /^Edit alarm at/ }))
    fireEvent.change(screen.getByLabelText('Time'), { target: { value: '06:15' } })
    alarms.list.mockResolvedValue(at('09:00:00', { enabled: false }))

    emit('state', marked('b'))
    await waitFor(() => expect(screen.getByText('09:00')).toBeInTheDocument())

    expect(screen.getByLabelText('Time')).toHaveValue('06:15')
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))
    await waitFor(() => expect(alarms.update).toHaveBeenCalledWith(7,
      expect.objectContaining({ wakeTime: '06:15', enabled: false })))
  })

  it.each([
    ['the alarms are opened again', async () => {
      await nav(/Transitions|Sleep/)
      await nav('Alarms')
    }],
    ['the page comes back into view', async () => {
      act(() => { document.dispatchEvent(new Event('visibilitychange')) })
    }],
  ])('tries a read that failed again when %s', async (_, comeBack) => {
    await watching()
    alarms.list.mockRejectedValueOnce(httpError(503)).mockResolvedValue(at('09:00:00'))
    emit('state', marked('b'))
    await screen.findByText("Couldn't refresh your alarms")

    await comeBack()

    expect(await screen.findByText('09:00')).toBeInTheDocument()
  })

  it('does not read while the page is hidden', async () => {
    await watching()
    vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden')

    act(() => { document.dispatchEvent(new Event('visibilitychange')) })

    expect(alarms.list).toHaveBeenCalledTimes(3)
  })
})

describe('App: a lights-only session that a stop did not reach', () => {
  const lights = fixtures.session({ phase: 'ENDED', volume: null, targetVolume: null })
  const banners = [{ kind: 'STOP_FAILED', name: 'the Bedroom lights' }]

  it.each([
    ['sleep', { sleep: lights }, 'Stop sleep'],
    ['wake', { wakes: [{ alarmId: 7, ...lights }] }, /Stop .*alarm/],
  ])('is still listed with its Stop (%s)', async (_, over, name) => {
    await connected(fixtures.liveState({ ...over, banners }))

    expect(screen.getByRole('button', { name })).toBeEnabled()
    expect(screen.getByRole('alert')).toHaveTextContent('Liminal could not stop the Bedroom lights.')
  })
})
