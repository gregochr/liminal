import { render } from '@testing-library/react'
import NotifyProvider from '../notify/NotifyProvider.jsx'

// Screens call useNotify(), which throws outside a provider. Mounting the real provider
// (not a stub) is deliberate: the regression these tests guard is "the user sees nothing",
// so they must assert against what the real provider renders.
export function renderWithNotify(ui) {
  return render(<NotifyProvider>{ui}</NotifyProvider>)
}

// What api.js throws for an HTTP failure. Passing a message means "the server's JSON body
// said this" (api.js marks that with fromServer); omitting it gives the plain "HTTP <n>"
// api.js falls back to when the body had nothing readable in it.
export function httpError(status, message, extra = {}) {
  return Object.assign(
    new Error(message ?? `HTTP ${status}`),
    { status },
    message !== undefined ? { fromServer: true } : {},
    extra,
  )
}
