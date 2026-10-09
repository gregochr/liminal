import { describe, it, expect, vi, beforeEach } from 'vitest'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import App from './App.jsx'
import NotifyProvider from './notify/NotifyProvider.jsx'
import { alarms, config, users, getToken } from './api.js'
import { createEventSource } from './sse.js'
import { httpError } from './test/renderWithNotify.jsx'

vi.mock('./api.js', () => ({
  getToken: vi.fn(),
  setToken: vi.fn(),
  setAuthErrorHandler: vi.fn(),
  users: { me: vi.fn() },
  alarms: { list: vi.fn(), create: vi.fn(), stop: vi.fn(), snooze: vi.fn() },
  config: { get: vi.fn() },
  sleep: { start: vi.fn(), stop: vi.fn() },
}))
vi.mock('./sse.js', () => ({ createEventSource: vi.fn() }))

const loadedConfig = {
  sonosDeviceIds: ['kitchen'],
  sleepServiceType: 'CLASSIC_FM',
  sleepStreamId: 'classicfm-calm',
}

function renderApp() {
  render(
    <NotifyProvider>
      <App />
    </NotifyProvider>,
  )
}

beforeEach(() => {
  vi.spyOn(console, 'error').mockImplementation(() => {})
  getToken.mockReturnValue('a-jwt')
  createEventSource.mockResolvedValue(null)
  alarms.list.mockResolvedValue([])
  users.me.mockResolvedValue({ username: 'chris' })
})

describe('App: initial load', () => {
  // Without this, a failed load renders an empty app that reads "No alarms yet" - a
  // confident lie about a user's wake-up schedule.
  it('says so when alarms and settings could not be loaded, and lets the user retry', async () => {
    config.get.mockRejectedValueOnce(httpError(503)).mockResolvedValue(loadedConfig)
    renderApp()

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent("Couldn't load your alarms and settings")
    expect(alert).toHaveTextContent('What you see may be empty or out of date.')

    await userEvent.click(screen.getByRole('button', { name: /try again/i }))

    await waitFor(() => expect(screen.queryByRole('alert')).not.toBeInTheDocument())
    expect(config.get).toHaveBeenCalledTimes(2)
    expect(await screen.findByText('Sleep?')).toBeInTheDocument()
  })

  it('explains an expired session instead of a generic load failure', async () => {
    config.get.mockRejectedValue(httpError(401, 'Unauthorized'))
    renderApp()

    const alert = await screen.findByRole('alert')
    expect(alert).toHaveTextContent('Signed out')
    expect(alert).toHaveTextContent(/session has expired/i)
  })

  it('shows no error when everything loads', async () => {
    config.get.mockResolvedValue(loadedConfig)
    renderApp()

    expect(await screen.findByText('Sleep?')).toBeInTheDocument()
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(screen.queryByRole('status')).not.toBeInTheDocument()
  })
})

describe('App: background refresh', () => {
  it('reports a stale alarm list quietly after a change that did succeed', async () => {
    config.get.mockResolvedValue(loadedConfig)
    renderApp()
    await screen.findByText('Sleep?')

    // Go to Alarms and save an alarm that the server accepts, but whose follow-up list
    // refresh fails.
    alarms.create.mockResolvedValue({ id: 1 })
    alarms.list.mockRejectedValue(httpError(503))

    await userEvent.click(screen.getByRole('button', { name: /alarms/i }))
    await userEvent.click(screen.getByRole('button', { name: 'Add alarm' }))
    await userEvent.click(screen.getByRole('button', { name: 'Mon' }))
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))

    const status = await screen.findByRole('status')
    expect(status).toHaveTextContent("Couldn't refresh your alarms")
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })
})
