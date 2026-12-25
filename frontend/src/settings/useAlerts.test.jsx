import { describe, it, expect, vi, beforeEach } from 'vitest'
import { act, renderHook } from '@testing-library/react'
import { notifications } from '../api.js'
import { refreshAlerts, turnOffAlerts, turnOnAlerts } from '../push/alerts.js'
import { useAlerts } from './useAlerts.js'
import NotifyProvider from '../notify/NotifyProvider.jsx'
import { httpError } from '../test/renderWithNotify.jsx'

vi.mock('../api.js', () => ({ notifications: { key: vi.fn(), test: vi.fn() } }))
vi.mock('../push/alerts.js', () => ({
  alertSupport: () => 'ok', refreshAlerts: vi.fn(), turnOnAlerts: vi.fn(), turnOffAlerts: vi.fn(),
}))

const render = (open = false, down = false) => renderHook(
  (props) => useAlerts(props.open, props.down),
  { wrapper: NotifyProvider, initialProps: { open, down } },
)
const ui = (open = false, down = false) => ({ open, down })
const flush = () => act(async () => {})
const held = () => {
  const pending = {}
  pending.promise = new Promise((resolve, reject) => Object.assign(pending, { resolve, reject }))
  return pending
}

beforeEach(() => {
  vi.spyOn(console, 'error').mockImplementation(() => {})
  notifications.key.mockResolvedValue({ key: 'k' })
  refreshAlerts.mockResolvedValue(null)
})

describe('useAlerts: trying again', () => {
  it('tries again when Settings opens and when live updates come back', async () => {
    const view = render()
    await flush()
    expect(refreshAlerts).toHaveBeenCalledTimes(1)

    view.rerender(ui(true))
    await flush()
    expect(refreshAlerts).toHaveBeenCalledTimes(2)

    view.rerender(ui(false, true))
    await flush()
    expect(refreshAlerts).toHaveBeenCalledTimes(2)

    refreshAlerts.mockResolvedValue('https://push/1')
    view.rerender(ui(false, false))
    await flush()
    expect(refreshAlerts).toHaveBeenCalledTimes(3)
    expect(view.result.current.on).toBe(true)
  })

  it.each([
    ['answer', (p) => p.resolve('https://push/old')],
    ['failure', (p) => p.reject(httpError(500))],
  ])('ignores the late %s of an older attempt', async (_, settle) => {
    const older = held()
    refreshAlerts.mockReturnValueOnce(older.promise)
    const view = render()
    view.rerender(ui(true))
    await flush()

    await act(async () => settle(older))

    expect(view.result.current.on).toBe(false)
    expect(console.error).not.toHaveBeenCalled()
  })

  it('leaves the answer to a tap that is on its way', async () => {
    const tap = held()
    turnOnAlerts.mockReturnValue(tap.promise)
    const view = render()
    await flush()
    act(() => { view.result.current.turnOn() })

    view.rerender(ui(true))
    act(() => { view.result.current.turnOff() })
    await act(async () => tap.resolve('https://push/1'))

    expect(view.result.current.on).toBe(true)
    expect(refreshAlerts).toHaveBeenCalledTimes(1)
    expect(turnOffAlerts).not.toHaveBeenCalled()
  })

  it('says nothing after sign-out', async () => {
    const pending = held()
    refreshAlerts.mockReturnValue(pending.promise)
    render().unmount()

    await act(async () => pending.reject(httpError(500)))

    expect(console.error).not.toHaveBeenCalled()
  })
})
