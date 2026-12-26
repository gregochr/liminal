import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { act, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import NotifyProvider from './NotifyProvider.jsx'
import { useNotify } from './useNotify.js'
import { httpError } from '../test/renderWithNotify.jsx'
import { logText } from './describeError.js'

// A stand-in screen: one button per kind of report.
function Probe({ onReady }) {
  const notify = useNotify()
  onReady(notify)
  return null
}

function mount() {
  let notify
  render(
    <NotifyProvider>
      <Probe onReady={(n) => { notify = n }} />
    </NotifyProvider>,
  )
  return () => notify
}

// Background failures share one card.
const cards = () => [...document.querySelectorAll('[aria-live="polite"] .toast-background')]

beforeEach(() => {
  vi.spyOn(console, 'error').mockImplementation(() => {})
})

afterEach(() => {
  vi.useRealTimers()
})

describe('NotifyProvider', () => {
  it('shows a failed action as an alert and still logs the original error', () => {
    const notify = mount()
    const error = httpError(503)

    act(() => notify().actionFailed("Couldn't start Sleep", error, { consequence: 'The volume will not fade.' }))

    const alert = screen.getByRole('alert')
    expect(within(alert).getByText("Couldn't start Sleep")).toBeInTheDocument()
    expect(within(alert).getByText(/isn't responding/i)).toBeInTheDocument()
    expect(within(alert).getByText('The volume will not fade.')).toBeInTheDocument()
    expect(console.error).toHaveBeenCalledWith("Couldn't start Sleep:", logText(error))
  })

  it('keeps a failed action on screen until it is dismissed', async () => {
    vi.useFakeTimers()
    const notify = mount()
    act(() => notify().actionFailed("Couldn't save", new Error('boom')))

    act(() => { vi.advanceTimersByTime(10 * 60 * 1000) })
    expect(screen.getByRole('alert')).toBeInTheDocument()

    vi.useRealTimers()
    await userEvent.click(screen.getByRole('button', { name: /dismiss: couldn't save/i }))
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('shows a background failure as a quiet status, not an alert, and clears it by itself', () => {
    vi.useFakeTimers()
    const notify = mount()

    act(() => notify().backgroundFailed("Couldn't load your speakers", httpError(500)))

    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(cards()[0]).toHaveTextContent("Couldn't load your speakers")

    act(() => { vi.advanceTimersByTime(11000) })
    expect(cards()).toHaveLength(0)
  })

  it('puts several background failures in one card rather than one each', () => {
    const notify = mount()
    act(() => {
      notify().backgroundFailed("Couldn't load your speakers", httpError(502))
      notify().backgroundFailed("Couldn't load your Sonos households", httpError(502))
      notify().backgroundFailed("Couldn't load your Hue rooms", httpError(502))
    })

    expect(cards()).toHaveLength(1)
    expect(cards()[0]).toHaveTextContent("Couldn't load your speakers")
    expect(cards()[0]).toHaveTextContent("Couldn't load your Sonos households")
    expect(cards()[0]).toHaveTextContent("Couldn't load your Hue rooms")
  })

  it('takes a quiet notice down when it is dismissed', async () => {
    const notify = mount()
    act(() => notify().backgroundFailed("Couldn't load your speakers", httpError(502)))

    await userEvent.click(screen.getByRole('button', { name: "Dismiss: Couldn't load your speakers" }))

    expect(cards()).toHaveLength(0)
  })

  it('replaces a repeat of the same failure instead of stacking copies', () => {
    const notify = mount()
    act(() => notify().actionFailed("Couldn't save the alarm", new Error('one')))
    act(() => notify().actionFailed("Couldn't save the alarm", new Error('two')))

    const alerts = screen.getAllByRole('alert')
    expect(alerts).toHaveLength(1)
    expect(alerts[0]).toHaveTextContent('two')
  })

  it('collapses a burst of 401s into a single "Signed out"', () => {
    const notify = mount()
    act(() => {
      notify().actionFailed("Couldn't load your alarms", httpError(401, 'Unauthorized'))
      notify().backgroundFailed("Couldn't load your speakers", httpError(401, 'Unauthorized'))
      notify().actionFailed("Couldn't save", httpError(401, 'Unauthorized'))
    })

    const alerts = screen.getAllByRole('alert')
    expect(alerts).toHaveLength(1)
    expect(alerts[0]).toHaveTextContent('Signed out')
  })

  it('logs a refusal of a replaced token, and shows nothing', () => {
    const notify = mount()
    const error = Object.assign(new Error('Unauthorized'), { superseded: true })

    act(() => notify().actionFailed("Couldn't save", error))

    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
    expect(console.error).toHaveBeenCalledWith("Couldn't save:", logText(error))
  })

  it('lets a background notice give way before an action failure when the screen fills up', () => {
    const notify = mount()
    act(() => {
      notify().backgroundFailed('background one', new Error('x'))
      notify().actionFailed('action one', new Error('x'))
      notify().actionFailed('action two', new Error('x'))
      notify().actionFailed('action three', new Error('x'))
      notify().actionFailed('action four', new Error('x'))
    })

    expect(screen.getAllByRole('alert')).toHaveLength(4)
    expect(cards()).toHaveLength(0)
  })

  it('offers "Try again" for a load and runs it', async () => {
    const notify = mount()
    const retry = vi.fn()
    act(() => notify().actionFailed("Couldn't load", new Error('x'), { onRetry: retry }))

    await userEvent.click(screen.getByRole('button', { name: /try again/i }))

    expect(retry).toHaveBeenCalledTimes(1)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  // A live region added together with its text is often not announced.
  it('has its polite region in place before any notice, and puts notices inside it', () => {
    const notify = mount()
    const region = screen.getByRole('region', { name: 'Notifications' })
    const polite = region.querySelector('[aria-live="polite"]')
    expect(polite).toBeEmptyDOMElement()

    act(() => notify().backgroundFailed("Couldn't load your speakers", httpError(500)))

    expect(polite).toHaveTextContent("Couldn't load your speakers")
  })

  it('refuses to be used without a provider, rather than silently dropping errors', () => {
    function Bare() { useNotify(); return null }
    expect(() => render(<Bare />)).toThrow(/NotifyProvider/)
  })
})
