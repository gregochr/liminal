import { describe, it, expect, vi } from 'vitest'
import { act } from '@testing-library/react'
import { notifications } from '../api.js'
import { isSubscribed } from '../push/alerts.js'
import { useAlerts } from './useAlerts.js'
import { renderWithNotify, httpError } from '../test/renderWithNotify.jsx'

vi.mock('../api.js', () => ({ notifications: { key: vi.fn() } }))
vi.mock('../push/alerts.js', () => ({ alertSupport: () => 'ok', isSubscribed: vi.fn(), turnOnAlerts: vi.fn(), turnOffAlerts: vi.fn() }))

function Probe() {
  useAlerts()
  return null
}

describe('useAlerts: after the screen has gone', () => {
  it.each([
    ['answers', (p) => p.resolve({ key: 'k' })],
    ['failures', (p) => p.reject(httpError(500))],
  ])('ignores late %s', async (_, settle) => {
    const log = vi.spyOn(console, 'error').mockImplementation(() => {})
    const pending = {}
    notifications.key.mockReturnValue(new Promise((resolve, reject) => Object.assign(pending, { resolve, reject })))
    isSubscribed.mockResolvedValue(true)
    renderWithNotify(<Probe />).unmount()

    await act(async () => settle(pending))

    expect(log).not.toHaveBeenCalled()
  })
})
