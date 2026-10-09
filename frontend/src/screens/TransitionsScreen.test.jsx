import { describe, it, expect, vi, beforeEach } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import TransitionsScreen from './TransitionsScreen.jsx'
import { sleep as sleepApi, alarms as alarmsApi } from '../api.js'
import { createEventSource } from '../sse.js'
import { renderWithNotify, httpError } from '../test/renderWithNotify.jsx'

vi.mock('../api.js', () => ({
  sleep: { start: vi.fn(), stop: vi.fn() },
  alarms: { stop: vi.fn(), snooze: vi.fn() },
}))
vi.mock('../sse.js', () => ({ createEventSource: vi.fn() }))

// A user who has picked a speaker and a sleep stream, so the moon button is live.
const readyConfig = {
  sonosDeviceIds: ['kitchen'],
  sleepServiceType: 'CLASSIC_FM',
  sleepStreamId: 'classicfm-calm',
}

// Hands back the handlers the screen gave the event stream, so a test can play the part of
// the server pushing state.
let streamHandlers
beforeEach(() => {
  vi.spyOn(console, 'error').mockImplementation(() => {})
  streamHandlers = null
  createEventSource.mockImplementation(async (handlers) => {
    streamHandlers = handlers
    return null
  })
})

describe('TransitionsScreen: Sleep start', () => {
  // THE regression. Sonos is down, the user taps the moon and goes to bed. Before this fix
  // the rejection went to console.error and nothing on screen changed, so they slept
  // believing the fade was running.
  it('tells the user when Sleep failed to start', async () => {
    sleepApi.start.mockRejectedValue(httpError(503))
    renderWithNotify(<TransitionsScreen playbackConfig={readyConfig} />)

    await userEvent.click(screen.getByRole('button', { name: 'Start sleep' }))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent("Couldn't start Sleep")
    expect(alert).toHaveTextContent("The Liminal server isn't responding")
    expect(alert).toHaveTextContent('Sleep has not started. The volume will not fade.')
    expect(console.error).toHaveBeenCalled()
  })

  it("shows the server's reason when it gave one", async () => {
    sleepApi.start.mockRejectedValue(httpError(409, 'No sleep stream configured — select one in Settings'))
    renderWithNotify(<TransitionsScreen playbackConfig={readyConfig} />)

    await userEvent.click(screen.getByRole('button', { name: 'Start sleep' }))

    expect(await screen.findByRole('alert')).toHaveTextContent('No sleep stream configured')
  })

  it('says so when the server cannot be reached at all', async () => {
    sleepApi.start.mockRejectedValue(new TypeError('Failed to fetch'))
    renderWithNotify(<TransitionsScreen playbackConfig={readyConfig} />)

    await userEvent.click(screen.getByRole('button', { name: 'Start sleep' }))

    expect(await screen.findByRole('alert')).toHaveTextContent("Can't reach the Liminal server")
  })

  it('leaves the moon button usable so the user can try again', async () => {
    sleepApi.start.mockRejectedValue(httpError(503))
    renderWithNotify(<TransitionsScreen playbackConfig={readyConfig} />)

    await userEvent.click(screen.getByRole('button', { name: 'Start sleep' }))
    await screen.findByRole('alert')

    expect(screen.getByRole('button', { name: 'Start sleep' })).toBeEnabled()
  })

  it('shows no error when Sleep starts fine', async () => {
    sleepApi.start.mockResolvedValue({ status: 'started' })
    renderWithNotify(<TransitionsScreen playbackConfig={readyConfig} />)

    await userEvent.click(screen.getByRole('button', { name: 'Start sleep' }))

    await waitFor(() => expect(sleepApi.start).toHaveBeenCalledTimes(1))
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})

describe('TransitionsScreen: other actions', () => {
  it('tells the user when Sleep could not be stopped', async () => {
    sleepApi.stop.mockRejectedValue(httpError(500))
    renderWithNotify(<TransitionsScreen playbackConfig={readyConfig} />)
    await waitFor(() => expect(streamHandlers).not.toBeNull())
    // The server says Sleep is running, which flips the moon button to "Stop sleep".
    streamHandlers.onSleepStarted({ volume: 40, totalSteps: 10 })

    await userEvent.click(await screen.findByRole('button', { name: 'Stop sleep' }))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent("Couldn't stop Sleep")
    expect(alert).toHaveTextContent('Sleep may still be running.')
  })

  it('tells the user when a ringing alarm could not be stopped', async () => {
    alarmsApi.stop.mockRejectedValue(httpError(502))
    renderWithNotify(<TransitionsScreen playbackConfig={readyConfig} />)
    await waitFor(() => expect(streamHandlers).not.toBeNull())
    streamHandlers.onWakeStarted({ alarmId: 7, startVolume: 10, targetVolume: 60 })

    await userEvent.click(await screen.findByRole('button', { name: 'Stop' }))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent("Couldn't stop the alarm")
    expect(alert).toHaveTextContent('The alarm may still be playing.')
    expect(alarmsApi.stop).toHaveBeenCalledWith(7)
  })

  it('tells the user when snooze failed', async () => {
    alarmsApi.snooze.mockRejectedValue(httpError(500))
    renderWithNotify(<TransitionsScreen playbackConfig={readyConfig} />)
    await waitFor(() => expect(streamHandlers).not.toBeNull())
    streamHandlers.onWakeStarted({ alarmId: 7, startVolume: 10, targetVolume: 60 })

    await userEvent.click(await screen.findByRole('button', { name: /snooze/i }))

    expect(await screen.findByRole('alert')).toHaveTextContent("Couldn't snooze the alarm")
  })

  it('treats "already snoozed" (409) as agreement, not a failure', async () => {
    alarmsApi.snooze.mockRejectedValue(httpError(409, 'Snooze already pending'))
    renderWithNotify(<TransitionsScreen playbackConfig={readyConfig} />)
    await waitFor(() => expect(streamHandlers).not.toBeNull())
    streamHandlers.onWakeStarted({ alarmId: 7, startVolume: 10, targetVolume: 60 })

    await userEvent.click(await screen.findByRole('button', { name: /snooze/i }))

    expect(await screen.findByText('Snoozed')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})

describe('TransitionsScreen: live stream failures', () => {
  it('warns persistently, without blocking the screen, when live updates cannot start', async () => {
    createEventSource.mockImplementation(async (handlers) => {
      handlers.onError({ kind: 'ticket', error: httpError(503) })
      return null
    })
    renderWithNotify(<TransitionsScreen playbackConfig={readyConfig} />)

    const status = await screen.findByRole('status')
    expect(status).toHaveTextContent('Live updates are off')
    expect(status).toHaveTextContent("won't update on this screen")
    // A background failure is not an alert, and the Sleep control is still right there.
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Start sleep' })).toBeEnabled()
  })

  it('notes an unreadable update without raising an alarm', async () => {
    createEventSource.mockImplementation(async (handlers) => {
      handlers.onError({ kind: 'event', event: 'sleep:progress', error: new SyntaxError('bad json') })
      return null
    })
    renderWithNotify(<TransitionsScreen playbackConfig={readyConfig} />)

    const status = await screen.findByRole('status')
    expect(status).toHaveTextContent('could not read')
    expect(status).toHaveTextContent('sleep:progress')
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})
