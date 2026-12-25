# Liminal web app

The installable web app for Liminal: sleep and wake transitions, alarms and settings. React, built with Vite.

## Commands

| Command | What it does |
|---|---|
| `npm run dev` | Dev server on port 5173; `/api` and `/actuator` go to the backend on port 8081 |
| `npm run lint` | ESLint |
| `npm test` | Tests (Vitest, Testing Library, jsdom) |
| `npm run test:coverage` | Tests with the coverage gate |
| `npm run build` | Production build into `../src/main/resources/static`, which Spring Boot serves |

Coverage floors, met by every file on its own (`vitest.config.js`): lines 95, branches 90, statements 95,
functions 95. They are never lowered.

## Where things are in `src/`

`screens/` the four screens; `components/` shared parts; `session/`, `alarms/` and `settings/` what belongs to
each screen; `live/` live updates and loading hooks; `notify/` error messages; `push/` alerts; `api.js` and
`sse.js` talk to the server; `test/` test helpers. `public/push-sw.js` shows alerts from the service worker.

## Known gaps

`npm audit` reports four moderate findings in build tools: `glob` and `minimatch`, through `workbox-build` 7.4.1 and
`vite-plugin-pwa`. Nothing of theirs ships: `npm audit --omit=dev` is clean. `workbox-build` 7.4.1 is its latest
release and asks for `glob` ^11, which has no fixed version, and npm's only offer is a forced downgrade to
`vite-plugin-pwa` 1.1.0. Run the audit again when `workbox-build` has a new release (checked 25 December 2026).
