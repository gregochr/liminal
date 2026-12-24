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
    coverage: {
      provider: 'v8',
      // Everything the app ships, whether or not a test imports it, so an untested file counts as 0%.
      include: ['src/**/*.{js,jsx}'],
      exclude: ['src/**/*.test.{js,jsx}', 'src/test/**'],
      // lcov paths start at the repository root (frontend/src/...), which is the SonarCloud scan's base directory.
      reporter: ['text-summary', 'text', 'html', ['lcov', { projectRoot: '..' }]],
      // Frozen at the floor measured on 2026-12-15 (41.26% statements, 40.23% branches, 30.96% functions,
      // 44.86% lines), rounded down. Ratchet UP towards the standard of 85%; never lower.
      thresholds: {
        statements: 41,
        branches: 40,
        functions: 30,
        lines: 44,
      },
    },
  },
})
