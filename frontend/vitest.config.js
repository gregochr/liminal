import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'

// Deliberately separate from vite.config.js: that file registers VitePWA, which
// has no business running (and would emit a service worker) under test.
export default defineConfig({
  plugins: [react()],
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.js'],
    include: ['src/**/*.test.{js,jsx}'],
    // A run that finds no test files must fail, not report green. This repo has
    // already shipped a Failsafe/Testcontainers setup that ran against zero tests
    // for months; the same must not be possible here.
    passWithNoTests: false,
    restoreMocks: true,
    // vi.fn() mocks (module mocks for api.js and friends) keep their calls and
    // implementations between tests unless told otherwise, which makes a test pass or
    // fail depending on which ran before it.
    mockReset: true,
  },
})
