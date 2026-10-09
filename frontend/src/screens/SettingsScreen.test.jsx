import { describe, it, expect, vi, beforeEach } from 'vitest'
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import SettingsScreen from './SettingsScreen.jsx'
import { config as configApi, health as healthApi } from '../api.js'
import { renderWithNotify, httpError } from '../test/renderWithNotify.jsx'

vi.mock('../api.js', () => ({
  config: {
    devices: vi.fn(),
    households: vi.fn(),
    hueRooms: vi.fn(),
    update: vi.fn(),
    toggleSonos: vi.fn(),
    toggleSpotify: vi.fn(),
    toggleHue: vi.fn(),
    setHousehold: vi.fn(),
  },
  health: { check: vi.fn() },
  notifications: { subscribe: vi.fn() },
}))

const cfg = {
  sonosEnabled: true,
  spotifyConnected: true,
  spotifyEnabled: false,
  wakeServiceType: 'CLASSIC_FM',
  wakeStreamId: 'classicfm-calm',
  sleepServiceType: 'CLASSIC_FM',
  sleepStreamId: 'classicfm-calm',
  sleepFadeCurve: 'LOGARITHMIC',
  sleepRampMinutes: 35,
}

function renderScreen(playbackConfig = cfg) {
  const onConfigUpdate = vi.fn()
  renderWithNotify(
    <SettingsScreen
      playbackConfig={playbackConfig}
      onConfigUpdate={onConfigUpdate}
      currentUser={{ username: 'chris' }}
      onLogout={() => {}}
    />,
  )
  return onConfigUpdate
}

beforeEach(() => {
  vi.spyOn(console, 'error').mockImplementation(() => {})
  vi.spyOn(window, 'alert').mockImplementation(() => {})
  healthApi.check.mockResolvedValue('ok')
  configApi.devices.mockResolvedValue([])
  configApi.households.mockResolvedValue([])
  configApi.hueRooms.mockResolvedValue([])
})

describe('SettingsScreen: background loads', () => {
  it('reports a failed device load quietly and leaves the screen usable', async () => {
    configApi.devices.mockRejectedValue(httpError(503))
    renderScreen()

    const status = await screen.findByRole('status')
    expect(status).toHaveTextContent("Couldn't load your speakers")
    // Not an alert, and nothing is covering or disabling the settings underneath.
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.getByText('Connected Services')).toBeInTheDocument()
    expect(screen.getByText('Wake Up Stream')).toBeInTheDocument()
    expect(console.error).toHaveBeenCalled()
  })
})

describe('SettingsScreen: failed actions', () => {
  it('tells the user when turning Sonos off failed', async () => {
    configApi.toggleSonos.mockRejectedValue(httpError(500))
    const onConfigUpdate = renderScreen()

    // The first checkbox on the screen is the Sonos service toggle.
    await userEvent.click(screen.getAllByRole('checkbox')[0])

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent("Couldn't turn Sonos off")
    expect(alert).toHaveTextContent('Your Sonos setting was not changed.')
    expect(onConfigUpdate).not.toHaveBeenCalled()
  })

  it('explains a Spotify 409 in the page instead of a blocking alert()', async () => {
    configApi.toggleSpotify.mockRejectedValue(httpError(409, 'Spotify not connected'))
    renderScreen()

    await userEvent.click(screen.getAllByRole('checkbox')[1])

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent("Couldn't turn Spotify on")
    expect(alert).toHaveTextContent('Connect Spotify first.')
    expect(window.alert).not.toHaveBeenCalled()
  })

  it('reports a failed stream save and keeps the picker open', async () => {
    configApi.update.mockRejectedValue(httpError(400, 'Validation failed', { fields: { wakeStreamId: 'is not a known stream' } }))
    renderScreen()

    await userEvent.click(screen.getByText('Wake Up Stream'))
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent("Couldn't save the wake-up stream")
    expect(alert).toHaveTextContent('wakeStreamId is not a known stream')
    // Still open, so the user's pick is not thrown away.
    expect(screen.getByRole('button', { name: 'Save' })).toBeInTheDocument()
  })

  it('reports a failed fade-curve change', async () => {
    configApi.update.mockRejectedValue(new TypeError('Failed to fetch'))
    renderScreen()

    await userEvent.click(screen.getByRole('button', { name: 'Simple' }))

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent("Couldn't save the fade curve")
    expect(alert).toHaveTextContent("Can't reach the Liminal server")
  })

  it('shows nothing when a settings save succeeds', async () => {
    configApi.update.mockResolvedValue({})
    const onConfigUpdate = renderScreen()

    await userEvent.click(screen.getByText('Wake Up Stream'))
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    await vi.waitFor(() => expect(onConfigUpdate).toHaveBeenCalledTimes(1))
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})
