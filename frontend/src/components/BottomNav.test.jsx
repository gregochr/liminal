import { describe, it, expect, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import BottomNav from './BottomNav.jsx'

// Proves the whole harness end to end: JSX transform, jsdom, Testing Library,
// jest-dom matchers, user-event.
describe('BottomNav', () => {
  it('navigates to the tapped screen', async () => {
    const setScreen = vi.fn()
    render(<BottomNav screen="transitions" setScreen={setScreen} isAdmin={false} />)

    await userEvent.click(screen.getByRole('button', { name: /alarms/i }))

    expect(setScreen).toHaveBeenCalledWith('alarms')
  })

  it('marks the current screen active and hides the Test tab from non-admins', () => {
    render(<BottomNav screen="config" setScreen={() => {}} isAdmin={false} />)

    expect(screen.getByRole('button', { name: /settings/i })).toHaveClass('active')
    expect(screen.queryByRole('button', { name: /test/i })).not.toBeInTheDocument()
  })
})

describe('BottomNav: where the other tabs go', () => {
  it.each([[/transitions/i, 'transitions'], [/settings/i, 'config']])('%s', async (name, screenName) => {
    const setScreen = vi.fn()
    render(<BottomNav screen="alarms" setScreen={setScreen} />)

    await userEvent.click(screen.getByRole('button', { name }))

    expect(setScreen).toHaveBeenCalledExactlyOnceWith(screenName)
  })
})

describe('BottomNav: to a screen reader', () => {
  it('is the main navigation, and says which page is current', () => {
    render(<BottomNav screen="alarms" setScreen={() => {}} />)

    expect(screen.getByRole('navigation', { name: 'Main' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Alarms' })).toHaveAttribute('aria-current', 'page')
    expect(screen.getByRole('button', { name: 'Settings' })).not.toHaveAttribute('aria-current')
  })
})
