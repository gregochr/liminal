import { describe, it, expect, vi, afterEach } from 'vitest'
import { act, renderHook, screen } from '@testing-library/react'
import { useSaveSettings } from './useSaveSettings.js'
import NotifyProvider from '../notify/NotifyProvider.jsx'
import { config } from '../test/fixtures.js'

// The real api.js, so that what a proxy answers goes the whole way to the screen.
afterEach(() => {
  vi.unstubAllGlobals()
})

describe('useSaveSettings: a page that is not the app\'s', () => {
  it('keeps the draft, and does not take the page for the settings', async () => {
    vi.spyOn(console, 'error').mockImplementation(() => {})
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue(
      new Response('<html>Sign in to the network</html>', { status: 200, headers: { 'content-type': 'text/html' } }),
    ))
    const onSaved = vi.fn()
    const setDraft = vi.fn()
    const view = renderHook(
      () => useSaveSettings({ config: config(), draft: config(), setDraft, onSaved }),
      { wrapper: NotifyProvider },
    )

    await act(() => view.result.current.save())

    expect(onSaved).not.toHaveBeenCalled()
    expect(setDraft).not.toHaveBeenCalled()
    expect(screen.getByRole('alert')).toHaveTextContent('It is not known whether they were saved.')
  })
})
