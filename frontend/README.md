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
