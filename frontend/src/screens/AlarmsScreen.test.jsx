import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { act, screen, fireEvent, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import AlarmsScreen from './AlarmsScreen.jsx'
import { useAlarmActions } from '../alarms/useAlarmActions.js'
import { cappedRooms } from '../alarms/rules.js'
import { alarms as alarmsApi, catalogue as catalogueApi } from '../api.js'
import { renderWithNotify, httpError } from '../test/renderWithNotify.jsx'
import NotifyProvider from '../notify/NotifyProvider.jsx'
import { alarm, catalogue, config } from '../test/fixtures.js'

vi.mock('../api.js', () => ({
  alarms: { create: vi.fn(), update: vi.fn(), delete: vi.fn(), toggleEnabled: vi.fn() },
  catalogue: { get: vi.fn() },
}))

const onRefresh = vi.fn()
const onStale = vi.fn()
const setScreen = vi.fn()

function Screen(props) {
  return <AlarmsScreen {...props} actions={useAlarmActions(onRefresh, onStale)} />
}

function show(alarmList = [], cfg = config()) {
  renderWithNotify(<Screen alarmList={alarmList} config={cfg} setScreen={setScreen} />)
}

const press = (name) => userEvent.click(screen.getByRole('button', { name }))
const set = (label, value) => fireEvent.change(screen.getByLabelText(label), { target: { value } })
const CLOCK_NOTE = /does not ring on the Sunday the clocks go forward/

beforeEach(() => {
  vi.spyOn(console, 'error').mockImplementation(() => {})
  catalogueApi.get.mockResolvedValue(catalogue())
})

afterEach(() => {
  vi.useRealTimers()
})

describe('AlarmsScreen: saving an alarm', () => {
  const newAlarm = async () => {
    await press('Add alarm')
    await press('Mon')
  }

  it('sends the whole alarm and refreshes the list', async () => {
    alarmsApi.create.mockResolvedValue({ id: 99 })
    show()

    await newAlarm()
    await press('Save')

    await waitFor(() => expect(onRefresh).toHaveBeenCalledTimes(1))
    expect(alarmsApi.create).toHaveBeenCalledExactlyOnceWith({
      alarmType: 'RECURRING', days: ['MONDAY'], date: null, wakeTime: '07:30',
      startVolume: 10, targetVolume: 60, rampDurationMinutes: 20, enabled: true,
    })
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it("shows the server's field errors in the form and keeps what was typed", async () => {
    alarmsApi.create.mockRejectedValue(
      httpError(400, 'Validation failed', { fields: { days: 'must not be empty', other: 'bad' } }),
    )
    show()

    await newAlarm()
    await press('Save')

    const dialog = screen.getByRole('dialog', { name: 'New Alarm' })
    const errors = (await within(dialog).findByText('other: bad')).closest('[role="alert"]')
    expect(errors).toHaveTextContent('Days: must not be empty')
    expect(errors).toHaveTextContent('other: bad')
    expect(screen.getByRole('button', { name: 'Mon' })).toHaveAttribute('aria-pressed', 'true')
    expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled()
    expect(screen.getByText("Couldn't save the alarm")).toBeInTheDocument()
    expect(onRefresh).not.toHaveBeenCalled()
  })

  it('edits an alarm and reports a failure as unsaved changes', async () => {
    alarmsApi.update.mockRejectedValue(httpError(409))
    show([alarm()])

    await press(/^Edit alarm at/)
    set('Time', '06:45')
    set(/Ramp Duration/, '30')
    set('Start Volume', '5')
    set('Target Volume', '35')
    await press('Save')

    expect(await screen.findByRole('alert')).toHaveTextContent('Your changes were not saved.')
    expect(alarmsApi.update).toHaveBeenCalledExactlyOnceWith(7, {
      alarmType: 'RECURRING', days: ['MONDAY'], date: null, wakeTime: '06:45',
      startVolume: 5, targetVolume: 35, rampDurationMinutes: 30, enabled: true,
    })
  })

  it('refuses a repeating alarm without days before sending', async () => {
    show()

    await press('Add alarm')
    await press('Save')

    expect(screen.getByRole('alert')).toHaveTextContent('Days: Choose at least one day.')
    expect(alarmsApi.create).not.toHaveBeenCalled()
  })

  it('clears the message once the form is changed', async () => {
    show()

    await press('Add alarm')
    await press('Save')
    await press('Mon')

    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('can unchoose a day', async () => {
    show()

    await newAlarm()
    await press('Mon')

    expect(screen.getByRole('button', { name: 'Mon' })).toHaveAttribute('aria-pressed', 'false')
  })

  it.each([
    ['', '07:00', 'Date: Choose a date.'],
    ['2026-12-23', '07:00', 'Date: That time has already passed.'],
    ['2026-12-24', '11:59', 'Date: That time has already passed.'],
    ['2026-12-24', '12:00', 'Date: That time has already passed.'],
  ])('refuses a one-off on "%s" at %s before sending', async (date, time, message) => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date('2026-12-24T12:00:00'))
    show()

    await press('Add alarm')
    await press('One-off')
    set('Date', date)
    set('Time', time)
    await press('Save')

    expect(screen.getByRole('alert')).toHaveTextContent(message)
    expect(alarmsApi.create).not.toHaveBeenCalled()
  })

  it('sends a one-off that is still to come', async () => {
    vi.useFakeTimers({ toFake: ['Date'] })
    vi.setSystemTime(new Date('2026-12-24T12:00:00'))
    alarmsApi.create.mockResolvedValue({})
    show()

    await press('Add alarm')
    await press('One-off')
    set('Date', '2026-12-24')
    set('Time', '12:01')
    await press('Save')

    await waitFor(() => expect(alarmsApi.create).toHaveBeenCalledTimes(1))
    expect(alarmsApi.create.mock.calls[0][0]).toMatchObject({ alarmType: 'ONE_OFF', days: [], date: '2026-12-24' })
  })

  it('refuses an empty time', async () => {
    show()

    await newAlarm()
    set('Time', '')
    await press('Save')

    expect(screen.getByRole('alert')).toHaveTextContent('Time: Choose a time.')
    expect(alarmsApi.create).not.toHaveBeenCalled()
  })

  it('tells the user when a delete failed', async () => {
    alarmsApi.delete.mockRejectedValue(httpError(409))
    show([alarm()])

    await press(/^Edit alarm at/)
    await press('Delete')

    expect(await screen.findByRole('alert')).toHaveTextContent('The alarm is still scheduled.')
    expect(alarmsApi.delete).toHaveBeenCalledExactlyOnceWith(7)
  })

  it('closes on Cancel and on Escape, and goes to Settings from the form', async () => {
    show()

    await press('Add alarm')
    await press('Cancel')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()

    await press('Add alarm')
    await userEvent.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()

    await press('Add alarm')
    await press(/Change in Settings/)
    expect(setScreen).toHaveBeenCalledExactlyOnceWith('config')
  })
})

describe('AlarmsScreen: the volume cap', () => {
  const note = 'Bedroom is capped at 40%, so it will not get louder than that.'

  it('shows the cap on a card whose target is above it', async () => {
    show([alarm({ targetVolume: 41 })])

    expect(await screen.findByText(note)).toBeInTheDocument()
  })

  it('follows the target in the form', async () => {
    show([alarm({ targetVolume: 40 })])
    await press(/^Edit alarm at/)
    await waitFor(() => expect(catalogueApi.get).toHaveBeenCalledTimes(1))
    expect(screen.queryByText(note)).not.toBeInTheDocument()

    set('Target Volume', '55')

    expect(await screen.findByText(note)).toBeInTheDocument()
  })

  it.each([
    ['the room is not chosen', config({ sonosRooms: [{ key: 'kitchen', name: 'Kitchen' }] }), catalogue()],
    ['Sonos is off', config({ sonosEnabled: false }), catalogue()],
    ['Sonos cannot be read', config(), catalogue({ sonos: { available: false, rooms: [], favourites: [] } })],
  ])('says nothing when %s', async (_, cfg, offered) => {
    catalogueApi.get.mockResolvedValue(offered)
    show([alarm({ targetVolume: 90 })], cfg)

    await act(async () => {})

    expect(catalogueApi.get).toHaveBeenCalledTimes(1)
    expect(screen.queryByText(note)).not.toBeInTheDocument()
  })

  it('carries on when the catalogue cannot be read', async () => {
    catalogueApi.get.mockRejectedValue(httpError(503))
    show([alarm({ targetVolume: 90 })])

    expect(await screen.findByText("Couldn't load your speakers and lights")).toBeInTheDocument()
    expect(screen.queryByText(note)).not.toBeInTheDocument()
  })
})

describe('AlarmsScreen: the clock change limit', () => {
  it.each([
    [['SUNDAY'], '01:00:00', true],
    [['SUNDAY'], '01:59:00', true],
    [['SUNDAY'], '02:00:00', false],
    [['SUNDAY'], '00:59:00', false],
    [['MONDAY'], '01:30:00', false],
  ])('for %s at %s', (days, wakeTime, shown) => {
    show([alarm({ days, wakeTime })])

    expect(Boolean(screen.queryByText(CLOCK_NOTE))).toBe(shown)
  })

  it('is said in the form while a time is chosen, but not for a one-off', async () => {
    show()
    await press('Add alarm')
    await press('Sun')
    set('Time', '01:30')
    expect(screen.getByText(CLOCK_NOTE)).toBeInTheDocument()

    await press('One-off')

    expect(screen.queryByText(CLOCK_NOTE)).not.toBeInTheDocument()
  })
})

describe('AlarmsScreen: the list', () => {
  it('says there are none', () => {
    show()

    expect(screen.getByText('No alarms yet. Tap + to add one.')).toBeInTheDocument()
  })

  it('groups by weekday in week order, then one-off dates', () => {
    show([
      alarm({ id: 1, alarmType: 'ONE_OFF', days: [], date: '2026-12-30' }),
      alarm({ id: 2, days: ['FRIDAY', 'MONDAY'] }),
      alarm({ id: 3, enabled: false, days: ['MONDAY'] }),
    ])

    const labels = [...document.querySelectorAll('.day-label')].map(e => e.textContent)
    expect(labels).toEqual(['Monday', 'Friday', '2026-12-30'])
    expect(screen.getByText('One-off')).toBeInTheDocument()
    expect(screen.getAllByText('07:00')).toHaveLength(4)
  })

  it.each([
    [config(), 'Classic FM'],
    [config({ wakeFavourite: null }), 'No favourite chosen'],
    [config({ sonosEnabled: false }), 'Lights only'],
    [config({ sonosEnabled: false, hueEnabled: false }), 'Nothing switched on'],
    [null, 'Settings not loaded'],
  ])('says what will play (%#)', (cfg, label) => {
    show([alarm()], cfg)

    expect(screen.getByText(label)).toBeInTheDocument()
  })

  it('turns an alarm off', async () => {
    alarmsApi.toggleEnabled.mockResolvedValue({})
    show([alarm()])

    await userEvent.click(screen.getByRole('checkbox', { name: 'Alarm at 07:00, Mon' }))

    await waitFor(() => expect(onRefresh).toHaveBeenCalledTimes(1))
    expect(alarmsApi.toggleEnabled).toHaveBeenCalledExactlyOnceWith(7, false)
  })

  it.each([
    [true, "Couldn't turn the alarm off", 'The alarm is still on.'],
    [false, "Couldn't turn the alarm on", 'The alarm is still off.'],
  ])('tells the user when turning it failed (enabled %s)', async (enabled, title, consequence) => {
    alarmsApi.toggleEnabled.mockRejectedValue(httpError(409))
    show([alarm({ enabled })])

    await userEvent.click(screen.getByRole('checkbox'))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent(title)
    expect(alert).toHaveTextContent(consequence)
  })
})

describe('AlarmsScreen: what a failed change leaves true', () => {
  const UNKNOWN = 'It is not known whether the alarm changed. Check the list.'
  const changes = {
    create: async () => {
      await press('Add alarm')
      await press('Mon')
      await press('Save')
    },
    update: async () => {
      await press(/^Edit alarm at/)
      await press('Save')
    },
    delete: async () => {
      await press(/^Edit alarm at/)
      await press('Delete')
    },
    toggleEnabled: () => userEvent.click(screen.getByRole('checkbox')),
  }

  it.each(Object.keys(changes).flatMap(change => [
    [change, 'a lost answer', new TypeError('Failed to fetch')],
    [change, 'an answer from a proxy', httpError(502)],
  ]))('claims nothing after %s meets %s, and asks for the list', async (change, _, problem) => {
    alarmsApi[change].mockRejectedValue(problem)
    show([alarm()])

    await changes[change]()

    expect(await screen.findByText(UNKNOWN)).toBeInTheDocument()
    expect(onStale).toHaveBeenCalledTimes(1)
  })

  it.each(['update', 'delete', 'toggleEnabled'])('says the alarm is gone when %s answers 404', async (change) => {
    alarmsApi[change].mockRejectedValue(httpError(404))
    show([alarm()])

    await changes[change]()

    expect(await screen.findByText('That alarm is no longer there.')).toBeInTheDocument()
    expect(onStale).toHaveBeenCalledTimes(1)
  })

  it.each([
    ['create', httpError(404), 'The alarm was not created.'],
    ['update', httpError(503, 'Sonos cannot be checked'), 'Your changes were not saved.'],
  ])('keeps to what a refused %s leaves', async (change, problem, consequence) => {
    alarmsApi[change].mockRejectedValue(problem)
    show([alarm()])

    await changes[change]()

    expect(await screen.findByText(consequence)).toBeInTheDocument()
    expect(onStale).not.toHaveBeenCalled()
  })
})

describe('cappedRooms', () => {
  it('names none when no rooms are stored', () => {
    expect(cappedRooms(config({ sonosRooms: undefined }), catalogue(), 90)).toEqual([])
  })
})

describe('AlarmsScreen: controls told apart', () => {
  it('names each by its time and its days or date', () => {
    show([
      alarm({ days: ['MONDAY', 'TUESDAY'], wakeTime: '07:30:00' }),
      alarm({ id: 8, alarmType: 'ONE_OFF', days: [], date: '2026-12-30', wakeTime: '07:30:00' }),
    ])

    for (const when of ['07:30, Mon, Tue', '07:30, 2026-12-30']) {
      expect(screen.getAllByRole('button', { name: `Edit alarm at ${when}` })[0]).toBeInTheDocument()
      expect(screen.getAllByRole('checkbox', { name: `Alarm at ${when}` })[0]).toBeInTheDocument()
    }
  })
})

describe('AlarmsScreen: alarms with parts missing', () => {
  it('lists and edits a one-off without days', async () => {
    show([alarm({ alarmType: 'ONE_OFF', days: null, date: '2026-12-30' })])

    await press(/^Edit alarm at/)

    expect(screen.getByLabelText('Date')).toHaveValue('2026-12-30')
    expect(screen.getByRole('button', { name: 'One-off' })).toHaveAttribute('aria-pressed', 'true')
  })

  it('files a one-off without a date under its own heading', () => {
    show([alarm({ alarmType: 'ONE_OFF', days: null, date: null })])

    expect(document.querySelector('.day-label')).toHaveTextContent('One-off')
  })

  it('leaves out a repeating alarm that has no days', () => {
    show([alarm({ days: null, wakeTime: '01:30:00' })])

    expect(document.querySelector('.day-label')).not.toBeInTheDocument()
  })

  it('edits a repeating alarm with no date or days stored', async () => {
    alarmsApi.update.mockResolvedValue({})
    show([alarm({ alarmType: 'RECURRING', days: ['SUNDAY'], date: undefined })])

    await press(/^Edit alarm at/)
    await press('Save')

    await waitFor(() => expect(alarmsApi.update).toHaveBeenCalledTimes(1))
    expect(alarmsApi.update.mock.calls[0][1]).toMatchObject({ date: null, days: ['SUNDAY'] })
  })
})

describe('AlarmsScreen: one change to an alarm at a time', () => {
  const held = () => {
    let release
    const promise = new Promise(resolve => { release = resolve })
    return { promise, release }
  }

  it('will not send a second save for an alarm whose form was closed mid-save', async () => {
    const answer = held()
    alarmsApi.update.mockReturnValue(answer.promise)
    show([alarm()])
    await press(/^Edit alarm at/)
    await press('Save')
    await press('Cancel')

    await press(/^Edit alarm at/)

    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Delete' })).toBeDisabled()
    expect(screen.getByRole('checkbox', { hidden: true })).toBeDisabled()
    await act(async () => answer.release({}))
    expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled()
    expect(alarmsApi.update).toHaveBeenCalledTimes(1)
  })

  it('does not close a form opened since when a late answer arrives', async () => {
    const answer = held()
    alarmsApi.create.mockReturnValue(answer.promise)
    show([alarm()])
    await press('Add alarm')
    await press('Mon')
    await press('Save')
    await press('Cancel')
    await press(/^Edit alarm at/)

    await act(async () => answer.release({ id: 9 }))

    expect(screen.getByRole('dialog', { name: 'Edit Alarm' })).toBeInTheDocument()
    expect(onRefresh).toHaveBeenCalledTimes(1)
  })

  it('refuses a second tap on a switch before the first is answered', async () => {
    alarmsApi.toggleEnabled.mockReturnValue(new Promise(() => {}))
    show([alarm()])
    const box = screen.getByRole('checkbox')

    await userEvent.click(box)
    await userEvent.click(box)

    expect(box).toBeChecked()
    expect(box).toBeDisabled()
    expect(alarmsApi.toggleEnabled).toHaveBeenCalledTimes(1)
  })

  it('closes a form whose alarm has gone', async () => {
    const view = renderWithNotify(<Screen alarmList={[alarm()]} config={config()} setScreen={setScreen} />)
    await press(/^Edit alarm at/)

    view.rerender(<NotifyProvider><Screen alarmList={[]} config={config()} setScreen={setScreen} /></NotifyProvider>)

    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })
})

describe('AlarmsScreen: the form belongs to one alarm', () => {
  it('starts again for another alarm, so one is never saved over another', async () => {
    alarmsApi.update.mockResolvedValue({})
    show([alarm(), alarm({ id: 8, wakeTime: '09:15:00' })])
    const [first, second] = screen.getAllByRole('button', { name: /^Edit alarm at/ })
    await userEvent.click(first)

    // Behind a modal dialog in a browser; jsdom still lets it be clicked.
    await userEvent.click(second)
    expect(screen.getByLabelText('Time')).toHaveValue('09:15')
    await press('Save')

    expect(alarmsApi.update).toHaveBeenCalledExactlyOnceWith(8, expect.objectContaining({ wakeTime: '09:15' }))
  })
})
