import { describe, it, expect, vi } from 'vitest'
import { createRoot } from 'react-dom/client'
import { StrictMode } from 'react'
import App from './App.jsx'
import NotifyProvider from './notify/NotifyProvider.jsx'

vi.mock('react-dom/client', () => ({ createRoot: vi.fn() }))

describe('main', () => {
  it('renders the app, inside the notifications, into #root', async () => {
    const render = vi.fn()
    createRoot.mockReturnValue({ render })
    const root = document.createElement('div')
    root.id = 'root'
    document.body.append(root)

    await import('./main.jsx')

    expect(createRoot).toHaveBeenCalledExactlyOnceWith(root)
    expect(render).toHaveBeenCalledExactlyOnceWith(
      <StrictMode>
        <NotifyProvider>
          <App />
        </NotifyProvider>
      </StrictMode>,
    )
  })
})
