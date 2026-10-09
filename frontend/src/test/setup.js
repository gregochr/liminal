import { afterEach } from 'vitest'
import { cleanup } from '@testing-library/react'
import '@testing-library/jest-dom/vitest'

// Vitest runs without globals, so Testing Library cannot register its own
// afterEach cleanup. Without this, rendered trees leak between tests.
afterEach(() => {
  cleanup()
})
