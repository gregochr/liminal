import { describe, it, expect, vi, beforeEach } from 'vitest'
import { screen, within, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import TransitionsScreen from './TransitionsScreen.jsx'
import { sleep as sleepApi, alarms as alarmsApi } from '../api.js'
import { renderWithNotify, httpError } from '../test/renderWithNotify.jsx'
import { config, liveState, session, alarm } from '../test/fixtures.js'
import { clockTime } from '../session/text.js'
import { useSessionActions } from '../session/useSessionActions.js'

vi.mock('../api.js', () => ({
  sleep: { start: vi.fn(), stop: vi.fn() },
  alarms: { stop: vi.fn(), snooze: vi.fn(), cancelSnooze: vi.fn() },
}))

const alarmList = [alarm({ id: 7 }), alarm({ id: 8, wakeTime: '08:15:00' })]
const wake = (id, over) => ({ alarmId: id, ...session({ targetVolume: 60, ...over }) })

function Screen(props) {
  return <TransitionsScreen {...props} actions={useSessionActions()} />
}

function show(state, { down = false, cfg = config(), list = alarmList } = {}) {
  return renderWithNotify(<Screen live={{ state, down }} config={cfg} alarmList={list} />)
}

const press = (name) => userEvent.click(screen.getByRole('button', { name }))

beforeEach(() => {
  vi.spyOn(console, 'error').mockImplementation(() => {})
})

describe('TransitionsScreen: what is playing comes from state', () => {
  it('claims nothing before the first state', () => {
    show(null)

    expect(screen.getByText('Checking what is playing\u2026')).toBeInTheDocument()
    expect(screen.getByText('Not known whether an alarm is ringing')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /^Stop/ })).not.toBeInTheDocument()
  })

  it('shows an idle house with what Sleep would do', () => {
    show(liveState())

    expect(screen.getByText('Calm \u00b7 35 min fade')).toBeInTheDocument()
    expect(screen.getByText('No active alarm')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Start sleep' })).toBeEnabled()
    expect(screen.queryByRole('button', { name: 'Stop sleep' })).not.toBeInTheDocument()
  })

  it('shows sleep with its phase, volume and end of the fade', () => {
    show(liveState({ sleep: session({ volume: 12 }) }))

    expect(screen.getByText('Sleeping\u2026', { selector: '.sleep-label' })).toBeInTheDocument()
    expect(screen.getByText(`Volume 12% \u00b7 Fade ends at ${clockTime('2026-12-24T07:30:00Z')}`)).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Start sleep' })).not.toBeInTheDocument()
  })

  it('leaves out what is not known yet', () => {
    show(liveState({ sleep: session({ phase: 'STARTING', volume: null, endAt: null }) }))

    expect(screen.getByText('Starting sleep\u2026', { selector: '.sleep-label' })).toBeInTheDocument()
    expect(document.querySelector('.sleep-sub')).not.toHaveTextContent(/Volume|Fade/)
  })

  it('shows every wake and every snooze, with the volume to target', () => {
    show(liveState({
      wakes: [wake(7), wake(8, { volume: null, phase: 'STARTING' })],
      snoozes: [{ alarmId: 9, restartAt: '2026-12-24T07:09:00Z' }],
    }))

    const first = screen.getByRole('region', { name: '07:00 alarm' })
    expect(first).toHaveTextContent('Alarm playing')
    expect(first).toHaveTextContent('Volume 30% to 60%')
    const second = screen.getByRole('region', { name: '08:15 alarm' })
    expect(second).toHaveTextContent('Alarm starting')
    expect(second).toHaveTextContent('Volume to 60%')
    expect(screen.getByRole('region', { name: 'Snoozed Alarm' }))
      .toHaveTextContent(`Alarm rings again at ${clockTime('2026-12-24T07:09:00Z')}`)
  })

  it.each([
    ['STARTING', true],
    ['RUNNING', true],
    ['STOPPING', false],
    ['ENDED', false],
  ])('a wake in %s offers Stop, and Snooze: %s', (phase, snooze) => {
    show(liveState({ wakes: [wake(7, { phase })] }))

    expect(screen.getByRole('button', { name: 'Stop 07:00 alarm' })).toBeEnabled()
    expect(Boolean(screen.queryByRole('button', { name: /^Snooze/ }))).toBe(snooze)
  })

  it.each(['STARTING', 'RUNNING', 'STOPPING', 'ENDED'])('sleep in %s offers Stop', (phase) => {
    show(liveState({ sleep: session({ phase }) }))

    expect(screen.getByRole('button', { name: 'Stop sleep' })).toBeEnabled()
  })

  it('says that an ended fade has finished, and still stops it', () => {
    show(liveState({ sleep: session({ phase: 'ENDED' }), wakes: [wake(7, { phase: 'ENDED' })] }))

    expect(screen.getByText('Sleep fade has finished', { selector: '.sleep-label' })).toBeInTheDocument()
    expect(screen.getByRole('region', { name: '07:00 alarm' })).toHaveTextContent('Alarm fade has finished')
    expect(screen.getByRole('region', { name: '07:00 alarm' }))
      .toHaveTextContent(`Fade ended at ${clockTime('2026-12-24T07:30:00Z')} \u00b7 Stop is here if anything is still on`)
    expect(screen.getByRole('button', { name: 'Start sleep' })).toBeEnabled()
  })

  it('announces what is playing to a screen reader', () => {
    show(liveState({
      sleep: session(), wakes: [wake(7)], snoozes: [{ alarmId: 8, restartAt: '2026-12-24T07:09:00Z' }],
    }))

    expect(document.querySelector('.sr-only[aria-live="polite"]'))
      .toHaveTextContent('Sleeping\u2026. Alarm playing. Alarm snoozed')
  })

  it.each([
    [{ sleepFavourite: null }, 'Choose a sleep favourite in Settings'],
    [{ sonosRooms: [], hueGroups: [] }, 'Choose speaker rooms and Hue lights in Settings'],
    [{ sonosEnabled: false, hueEnabled: false }, 'Choose Sonos or Philips Hue in Settings'],
  ])('will not start Sleep while a choice is missing: %o', (over, text) => {
    show(liveState(), { cfg: config(over) })

    expect(screen.getByText(text)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Start sleep' })).toBeDisabled()
  })

  it('leaves it to the server when the settings could not be loaded', () => {
    show(liveState(), { cfg: null })

    expect(screen.getByRole('button', { name: 'Start sleep' })).toBeEnabled()
  })

  it('describes a lights-only sleep', () => {
    show(liveState(), { cfg: config({ sonosEnabled: false }) })

    expect(screen.getByText('Lights only \u00b7 35 min fade')).toBeInTheDocument()
  })
})

describe('TransitionsScreen: stopping', () => {
  const stopAlarm = async (outcome) => {
    alarmsApi.stop.mockResolvedValue({ outcome })
    show(liveState({ wakes: [wake(7)] }))
    await press('Stop 07:00 alarm')
    await waitFor(() => expect(alarmsApi.stop).toHaveBeenCalledExactlyOnceWith(7))
  }

  it('says nothing for STOPPING: the state shows it', async () => {
    await stopAlarm('STOPPING')

    expect(screen.getByRole('status')).toBeEmptyDOMElement()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Stop 07:00 alarm' })).toBeInTheDocument()
  })

  it.each([
    ['NO_SESSION', 'There was nothing to stop.'],
    ['QUIET', 'already quiet'],
    ['OTHER_MUSIC', 'Something else is playing now'],
  ])('explains %s without an alarm', async (outcome, words) => {
    await stopAlarm(outcome)

    expect(await screen.findByText(new RegExp(words))).toHaveProperty('tagName', 'OUTPUT')
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it.each([
    ['REGROUPED', 'speaker group has been changed'],
    ['COULD_NOT_STOP', "couldn't be stopped"],
    ['SOMETHING_NEW', "isn't known whether the music stopped"],
  ])('raises an alert that stays for %s', async (outcome, words) => {
    await stopAlarm(outcome)

    expect(await screen.findByRole('alert')).toHaveTextContent(words)
  })

  it('stops sleep and says what happened', async () => {
    sleepApi.stop.mockResolvedValue({ outcome: 'QUIET' })
    show(liveState({ sleep: session() }))

    await press('Stop sleep')

    expect(await screen.findByText(/already quiet/)).toBeInTheDocument()
    expect(sleepApi.stop).toHaveBeenCalledTimes(1)
  })

  it('disables only the button whose request is on its way', async () => {
    let answer
    alarmsApi.snooze.mockReturnValue(new Promise(resolve => { answer = resolve }))
    show(liveState({ wakes: [wake(7)] }))

    await press(/^Snooze/)

    expect(screen.getByRole('button', { name: /^Snooze/ })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Stop 07:00 alarm' })).toBeEnabled()
    answer({})
    await waitFor(() => expect(screen.getByRole('button', { name: /^Snooze/ })).toBeEnabled())
  })
})

describe('TransitionsScreen: other actions', () => {
  it('starts Sleep, and does not show it as running until the state says so', async () => {
    sleepApi.start.mockResolvedValue(null)
    show(liveState())

    await press('Start sleep')

    await waitFor(() => expect(sleepApi.start).toHaveBeenCalledTimes(1))
    expect(screen.getByText('Sleep?')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it.each([
    ['start', () => sleepApi.start, liveState(), 'Start sleep', "Couldn't start Sleep", 'The Sleep card shows whether one is running.'],
    ['stop sleep', () => sleepApi.stop, liveState({ sleep: session() }), 'Stop sleep', "Couldn't stop Sleep", 'may still be running'],
    ['stop alarm', () => alarmsApi.stop, liveState({ wakes: [wake(7)] }), 'Stop 07:00 alarm', "Couldn't stop the alarm", 'may still be playing'],
    ['snooze', () => alarmsApi.snooze, liveState({ wakes: [wake(7)] }), /^Snooze/, "Couldn't snooze the alarm", 'may still be playing'],
  ])('says so when %s fails', async (_, call, state, button, title, consequence) => {
    call().mockRejectedValue(httpError(503))
    show(state)

    await press(button)

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent(title)
    expect(alert).toHaveTextContent(consequence)
    expect(screen.getByRole('button', { name: button })).toBeEnabled()
  })

  // AlarmController's 409: a sleep is running, so "has not started" would be false.
  it('does not say that Sleep is not running when one already is', async () => {
    sleepApi.start.mockRejectedValue(httpError(409, 'A sleep is already running.'))
    show(liveState())

    await press('Start sleep')

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('A sleep is already running.')
    expect(alert).not.toHaveTextContent('has not started')
  })

  it("shows the server's reason for refusing a snooze", async () => {
    alarmsApi.snooze.mockRejectedValue(httpError(409, 'A snooze is already pending'))
    show(liveState({ wakes: [wake(7)] }))

    await press(/^Snooze/)

    expect(await screen.findByRole('alert')).toHaveTextContent('A snooze is already pending')
  })

  it('cancels a pending snooze', async () => {
    alarmsApi.cancelSnooze.mockResolvedValue(null)
    show(liveState({ snoozes: [{ alarmId: 7, restartAt: '2026-12-24T07:09:00Z' }] }))

    await press('Cancel snooze of 07:00 alarm')

    await waitFor(() => expect(alarmsApi.cancelSnooze).toHaveBeenCalledExactlyOnceWith(7))
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('says so when a snooze could not be cancelled', async () => {
    alarmsApi.cancelSnooze.mockRejectedValue(httpError(500))
    show(liveState({ snoozes: [{ alarmId: 7, restartAt: '2026-12-24T07:09:00Z' }] }))

    await press('Cancel snooze of 07:00 alarm')

    expect(await screen.findByRole('alert')).toHaveTextContent('The alarm may still ring again.')
  })
})

describe('TransitionsScreen: stop everything while live updates are off', () => {
  const stopEverything = async (sleepOutcome, ...alarmOutcomes) => {
    sleepApi.stop.mockResolvedValue({ outcome: sleepOutcome })
    alarmOutcomes.forEach(outcome => alarmsApi.stop.mockResolvedValueOnce({ outcome }))
    show(null, { down: true })
    await press('Stop everything')
  }

  it('is not offered while live updates work', () => {
    show(liveState())

    expect(screen.queryByRole('button', { name: 'Stop everything' })).not.toBeInTheDocument()
  })

  it('stops sleep and every alarm', async () => {
    await stopEverything('NO_SESSION', 'STOPPING', 'NO_SESSION')

    expect(await screen.findByText('Stop sent.')).toBeInTheDocument()
    expect(sleepApi.stop).toHaveBeenCalledTimes(1)
    expect(alarmsApi.stop.mock.calls).toEqual([[7], [8]])
  })

  // Deleted while ringing, so it is no longer in the list; its wake is still in the state.
  it('also stops a wake whose alarm is no longer listed, asking once for each', async () => {
    sleepApi.stop.mockResolvedValue({ outcome: 'NO_SESSION' })
    alarmsApi.stop.mockResolvedValue({ outcome: 'STOPPING' })
    show(liveState({ wakes: [wake(7), wake(9)] }), { down: true })

    await press('Stop everything')

    expect(alarmsApi.stop.mock.calls).toEqual([[7], [8], [9]])
  })

  it('says when there was nothing', async () => {
    await stopEverything('NO_SESSION', 'NO_SESSION', 'NO_SESSION')

    expect(await screen.findByText('There was nothing to stop.')).toBeInTheDocument()
  })

  it('says what else was found', async () => {
    await stopEverything('NO_SESSION', 'OTHER_MUSIC', 'NO_SESSION')

    expect(await screen.findByText(/Something else is playing/)).toBeInTheDocument()
  })

  it('raises an alert if anything could not be stopped', async () => {
    await stopEverything('STOPPING', 'COULD_NOT_STOP', 'NO_SESSION')

    expect(await screen.findByRole('alert')).toHaveTextContent("couldn't be stopped")
  })

  it('raises an alert if a call failed, after trying them all', async () => {
    sleepApi.stop.mockRejectedValue(httpError(500))
    alarmsApi.stop.mockResolvedValue({ outcome: 'STOPPING' })
    show(null, { down: true })

    await press('Stop everything')

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Something may still be playing.')
    expect(within(alert).getByText("Couldn't stop everything")).toBeInTheDocument()
    expect(alarmsApi.stop).toHaveBeenCalledTimes(2)
  })
})

describe('TransitionsScreen: a stop that gave up', () => {
  const gaveUp = [{ kind: 'STOP_FAILED', name: 'Lounge' }]

  it('keeps Stop on an ended session', () => {
    show(liveState({ sleep: session({ phase: 'ENDED' }), banners: gaveUp }))

    expect(screen.getByRole('button', { name: 'Stop sleep' })).toBeEnabled()
  })

  it('offers to stop everything when no card is left to press Stop on', () => {
    show(liveState({ banners: gaveUp }))

    expect(screen.getByRole('button', { name: 'Stop everything' })).toBeEnabled()
  })
})
