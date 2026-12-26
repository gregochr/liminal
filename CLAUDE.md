# Liminal — CLAUDE.md

## Project Overview

Liminal is a scheduled wake-up and sleep application that plays music on Sonos speakers and fades Philips Hue lights, gradually ramping up (wake) or down (sleep), through the home-control services. Built initially for a family member with specific health needs — reliability and zero daily interaction are essential requirements.

The name reflects the app's purpose: *liminal* describes the threshold state between sleeping and waking.

**URL:** `liminal.chrisjgregory.dev`  
**Java package:** `org.gregochr.liminal`

---

## Engineering standards

The bar is **home-control's** (owner's rule, 2026-12-15: "whatever standards we apply to
home-control should be applied to CineLight and liminal — we're only as good as our weakest
link"). The reference is home-control's `CLAUDE.md` ("Engineering standards"), `AGENTS.md` and
`docs/DEVELOPMENT.md`. Where liminal does not meet a standard yet, this file says so (see
"Testing & CI") and a PR ratchets the gate up; a gate is raised, never lowered.

Target gates: Checkstyle, SpotBugs with FindSecBugs, ArchUnit layering and cycle rules, Maven
dependency analysis; JaCoCo per class 95% lines / 90% branches; frontend coverage per file 95% statements, functions and lines and
90% branches;
PIT on every PR with a threshold; SonarCloud quality gate on new code; CodeQL, OWASP
Dependency-Check, Dependabot; linting for workflows, Dockerfiles, YAML and shell. `./mvnw clean
verify` runs locally what CI's backend job runs.

### Rules for every change

- **Never lower a threshold, or add a suppression or an exclusion, to make a build pass without
  asking the owner.** A new exclusion or suppression needs the owner's say-so and a written reason.
- **Get it right, not fast** (owner, 2026-12-08). This app must wake someone every morning.
  - Every review finding about behaviour is fixed in its own PR, including a speculative race, a
    torn read or an ordering edge. **Behaviour is never a nit.** Only pure style or naming may be.
  - Tests prove their claims deterministically: a test that can pass by luck of the schedule is a
    should-fix. No Mockito `any()`/`anyX()` in `verify()` and no `lenient()` in new tests
    (`docs/engineering/test-standards.md`).
  - A PIT score at the threshold is not enough: kill the survivors that point at untested behaviour.
- **Opus plans, Sonnet implements.** An Opus (or Fable) session plans and reviews and does not
  edit source, tests, build files or workflows itself; docs-only edits (plans, this file) may be
  written by the planning session. A Sonnet session builds, runs the gates until green and writes
  the `changelog.d/` entry. The plan is reviewed adversarially before the build, and the diff is
  reviewed read-only after it.
- **How a change is made:** a feature branch off `main`, `./mvnw clean verify` and the frontend
  checks green, a `changelog.d/` entry, a ready (not draft) PR, then fix what CI and Codex find.
  Comment `@codex review` for another round.
- **Merge rules.** Squash-merge only when **all** of these hold, re-checked just before merging:
  1. CI is green.
  2. SonarCloud shows **zero open issues** on the PR, code smells included, even when the quality
     gate passes. SonarCloud is connected (project `gregochr_liminal`; CI's "SonarCloud — scan &
     quality gate" job), so this is enforced from now on. Issues already on `main` are cleared in
     the standards pass (home-control `docs/STEP-9G.md` section 4.1), not in other PRs.
  3. Codex has given 👍 on the **exact head commit**.
  4. No unresolved review threads.
- **Nits don't block, and are not behaviour.** A finding that changes nothing a user can see
  (naming, a log line, a weak test name, an equivalent mutant) goes into `docs/NITS.md` under its
  PR, in the same PR, and is fixed in a sweep. Anything that can lose state, fire or silence an
  alarm wrongly, leak an identifier or flake a build is never a nit.
- **`changelog.d/`**: every PR adds `changelog.d/YYYYMMDD-<slug>.md` (see its README).

### The repo is public (owner, 2026-12-15)

`gregochr/liminal` is public, as home-control is, so branch protection with required checks and
free SonarCloud are available. SonarCloud is connected, with Automatic Analysis off: CI scans, so
coverage is imported, and zero open issues on the PR is enforced from now on. The owner turns on
branch protection once the new checks exist (the lint, coverage and architecture gates in the
uplift PRs).
Until protection is on, nothing in GitHub stops a merge with a red check, so **the merge rules
above are enforced by the person (or agent) who merges**, and never `gh pr merge --auto` (it
merges immediately when no check is required; see "Branch protection").

---

## Tech Stack

| Layer | Technology |
|-------|-----------|
| Backend | Java 25 / Spring Boot 3.5 (Boot 4 is a change of its own, see `pom.xml`) |
| Scheduling | Quartz, with its jobs in the database |
| Frontend | React 19 PWA (Vite) |
| Database | H2 (dev) / PostgreSQL (prod) |
| Music and lights | home-control's `sonos-service` and `hue-service`, over HTTP on the local network |
| Alerts | Web Push (VAPID) |
| Containerisation | Docker |
| Public access | Cloudflare Tunnel |

---

## Architecture

The specification is `docs/STEP-9G.md` in `gregochr/home-control`; section 3.9 is the contract of the API and of the
event stream. This file summarises it. Where the two disagree on behaviour, find out which is right before changing code.

```
browser ── REST + SSE ──> controller ─> service ─> session (engine) ─> homecontrol ── HTTP + SSE ──> sonos-service, hue-service
                                          │            │
                                        Quartz      sessions table
```

- **liminal has no Sonos, Spotify or Hue client of its own.** It asks the home-control services to play a favourite and
  to run a ramp; the services do the fading. Spotify is not supported.
- **A session** is one sleep or one wake. It is saved whole before its first call, followed over the services' event
  streams, and taken up again after a restart. A sleep that cannot be saved is not started. A wake waits at most 10 s for
  its save and then rings without it; one that was never saved is not taken up again.
- Docker container on the Mac Mini (always on); the Cloudflare Tunnel exposes it at `liminal.chrisjgregory.dev`.

---

## Key Design Decisions

- **A silent failure at alarm time is the worst outcome, and Stop always wins.** Every choice in the engine is ranked by
  these two rules.
- **On the wake path, contain every `Throwable`, not only exceptions** (`Contained`). A linkage error after a dependency
  bump once skipped the only alert there was.
- **No circuit breaker.** One that opens at alarm time is a silent failure. Each call has a time limit (2 s to connect,
  12 s overall) and one of four results: `Done`, `NotApplied`, `Refused`, `Unknown`. An `Unknown` is settled by reading
  the service's state before anything is sent again.
- **The wake's music is a loop towards a goal**, tried until 10 minutes after the alarm was due, and for at least
  3 minutes if it starts late. If the chosen favourite
  cannot play, liminal keeps trying it and alerts; it plays nothing else instead (owner, 2026-12-23).
- **A caller cannot choose the address the login throttle sees** (`ClientAddresses`): `CF-Connecting-IP` is believed
  from the tunnel alone, and `X-Forwarded-For` and `Forwarded` are never used for it.
- **What a person does by hand wins over the session**, for music and each light separately.
- **Lights and music are separate**: a failure of one never stops the other. The sleep's light fade runs 10 minutes past
  the music.
- **Wake and sleep have their own favourite.** Only Sonos favourites of type `radio` are offered, because a playlist can
  end mid-wake. Several rooms play as one group; the first coordinates it.
- **An alarm and its Quartz job change in one transaction**, so an alarm shown as on is always scheduled.
- **The screens show only what the `state` event says**, never what a button press hoped for.

---

## Data Model

Entities are in `model/`; Quartz's own tables are in `src/main/resources/quartz/`.

| Entity | Holds |
|---|---|
| `User` | username, display name, password hash (never on the wire), role |
| `Alarm` | owner (never on the wire), `RECURRING` with days or `ONE_OFF` with a date, wake time to the minute, start and target volume (0 to 100), ramp minutes (1 to 240), enabled, when it was last stopped |
| `PlaybackConfig` | one per user: Sonos and Hue switches, rooms in order, wake and sleep favourite, sleep minutes and curve, Hue rooms and zones. A choice is a home-control key and the name it had |
| `SavedSession` | a sleep or a wake, whole: its plan, how far it got, whether it was stopped and which stops have landed |
| `PushSubscription` | a browser's push address and keys |

`ddl-auto: update` never drops a column, so the move to home-control uses a new database volume
(`liminal-pgdata-home-control`). Users register again.

---

## Package Structure

```
org.gregochr.liminal
├── controller/       REST: alarms, sleep, settings, catalogue, events, notifications, users, auth
├── config/           security filter chain, JWT filter, error handlers, clock, clients and followers
├── service/          users, JWT, login throttle, stream tickets, start-up order, stop answers
│   ├── alarm/        alarms, their Quartz schedule, the job, firing, the schedule check
│   ├── engine/       the adapter between the app and `session`
│   ├── live/         the `state` event, banners, followers, browsers
│   ├── push/         subscriptions and Web Push
│   ├── settings/     settings and home-control's catalogue
│   └── sleep/        starting and stopping a sleep
├── session/          the sleep and wake engine: sessions, stop rules, saving and taking up again
├── homecontrol/      clients and followers of sonos-service and hue-service; depends on no other layer
├── properties/       typed @ConfigurationProperties
├── repository/       Spring Data interfaces
└── model/            JPA entities
```

Frontend (`frontend/src/`): `App.jsx`, `api.js`, `sse.js`, `constants.js`;
screens `Transitions`, `Alarms`, `Settings`, `Login`;
folders `session` (sleep and wake cards), `alarms` (form and rules), `settings` (pickers and alerts), `live` (the
event stream and catalogue), `push` (web push), `components`, `notify`. `frontend/public/push-sw.js` shows the alerts;
the generated service worker imports it (`frontend/pwa.config.js`).

---

## REST API

Everything under `/api` needs a JWT except register and login, and belongs to the signed-in user: another user's alarm
is a 404, because a 403 would say that it exists. Errors are `{"error": "<sentence for a person>"}`, with `fields` for a
bad field. Shapes and answers are in `STEP-9G.md` section 3.9.

| Call | What it does |
|---|---|
| `POST /api/auth/register`, `POST /api/auth/login` | Returns a JWT, valid for 7 days; login answers 429 after too many failures |
| `GET /api/users/me` | Who is signed in |
| `GET`, `POST /api/alarms`; `PUT`, `DELETE /api/alarms/{id}`; `PATCH /api/alarms/{id}/enabled` | Alarms |
| `POST`, `DELETE /api/alarms/{id}/snooze` | Snooze for 9 minutes (409 if not ringing or already snoozed), or cancel it |
| `POST /api/alarms/{id}/stop` | Stop the wake and cancel its snooze |
| `POST /api/sleep/start`, `POST /api/sleep/stop` | Sleep |
| `GET`, `PUT /api/config` | Settings, read and saved whole |
| `GET /api/catalogue` | The rooms, favourites and lights there are to choose |
| `POST /api/events/ticket` | A 60-second ticket for the event stream |
| `GET /api/events` | The event stream: `state` (the whole picture), `sleep:failed`, `wake:failed` |
| `GET /api/notifications/key`; `POST`, `DELETE /api/notifications/subscribe`; `POST /api/notifications/test` | Phone alerts |
| `GET /actuator/health` | Public. A home-control service that is down does not make it fail |

`EventSource` cannot send an `Authorization` header, so the stream takes a ticket in the query string. A ticket opens
the stream and nothing else (`ROLE_STREAM`); a JWT is never accepted from a URL.

---

## Scheduling

- **Quartz keeps its jobs in the database** (JDBC store). Its schema script is ours and idempotent; Quartz's bundled one
  drops its tables first and must never be used here.
- **Start-up order** (`Startup`): saved sessions are taken up, the services are followed, the schedules are checked, then
  Quartz starts. If Quartz cannot start, the app exits so that compose starts it again.
- **The schedule check** runs at start-up and every two minutes: every enabled alarm has a right job and trigger, and
  jobs without an enabled alarm go, except a pending snooze.
- **A firing slept through** keeps the time it was due: under 10 minutes late it rings, older it is told as missed.
- **Alarm times are wall-clock times in `liminal.timezone`** (`LIMINAL_TIMEZONE`, default Europe/London), never the
  JVM's zone. `TZ` in Docker only changes log timestamps. The tests' JVMs are pinned to UTC, as the container would be,
  so that a missing zone shows.
- **Known limit:** a repeating alarm between 01:00 and 01:59 does not ring on the Sunday the clocks go forward, because
  that time does not exist. The alarm screen says so.

---

## When the database is down

The code is `AlarmService`, `AlarmFiring`, `FiringLedger`, `StoreBound` and `SignedInUsers`; the connection and socket
timeouts are in `application-prod.yml`.

- **A phone that is signed in stays signed in.** A token must name a stored user by id and username, but only a definite
  answer refuses it: a database that is down or slow lets a signed token through (`SignedInUsers`), so that Stop works.
  Signing in and registering need the database.
- **No alarm is fired while it is down.** Quartz keeps its triggers there. When it is back, the rule for a firing slept
  through applies.
- **A firing whose alarm cannot be read rings.** The path waits for each read only a bounded time.
- **Stop** reaches the engine before any lock or the database. An alarm's Stop answers with what the speakers and
  lights did if the engine holds the wake, and fails otherwise.
- **A call-off is remembered in memory.** What is stopped, or a snooze that is cancelled, does not ring while liminal
  keeps running, and the cancelling of the snooze is tried again at each schedule check. What could not be saved is
  forgotten if liminal restarts before the database is back.
- **Switching off, deleting or changing an alarm fails**, so it is still set when the database returns. Switching off or
  deleting still stops a wake the engine holds.
- **Snooze fails**, and the wake goes on: press Stop.
- **A sleep does not start.**
- **Alerts** go to the devices last read (`KnownDevices`).

---

## Alerts

Web Push tells the user when a wake is still without music, has failed or was missed, when a stop gave up, and more.
It needs VAPID keys on the server and a subscribed device; without either, a `NO_ALERTS` banner shows while an alarm is
enabled. Alerts go only to the browsers' push services (`liminal.push.allowed-hosts`). A 404 or 410 from one removes the
subscription. On an iPhone it needs iOS 16.4 or later and the app added to the home screen from Safari.

---

## UI Structure

Three-tab PWA against the API of home-control `docs/STEP-9G.md` section 3.9. Banners (from the live `state` event, plus
"live updates are off" and unsaved settings) show above every screen.

### Transitions (moon+sun icon)
- Driven only by the `state` event, never by a button press
- **Sleep** card: phase, volume, end of the fade; Start, and Stop in every phase
- **Wake Up**: a card per wake with volume to target, Stop, and Snooze while starting or running; a card per pending
  snooze with Cancel; "Stop everything" while the live state is not available or a stop gave up

### Alarms (clock icon)
- Alarms grouped by day of week, with the wake favourite, volumes, ramp and recurrence
- Add and edit form; refuses a repeating alarm without days and shows the server's field errors, among them the server's
  refusal of a past one-off (the device's clock is not asked)
- Notes a room's volume cap below the target, and the 01:00 to 01:59 Sunday clock-change limit

### Settings (cog icon)
- Health check indicator (top right)
- **Connected Services**: Sonos and Philips Hue switches
- **Playback**: speaker rooms (ordered, the first leads), wake and sleep radio favourites, Hue rooms and zones
- **Sleep Defaults**: fade length 5 to 90 minutes and curve
- **Notifications**: turn alerts on or off for this device (sign-out turns them off too), send a test alert
- Changes are one draft, saved together by "Save settings"

---

## Testing & CI

### Strategy
- **Unit tests** (`*Test.java`, Surefire): the engine and the clients run against strict fakes with an injected clock and
  real threads held at latches; Mockito is used where a fake would add nothing.
- **Integration tests** (`*IT.java`, Failsafe): the whole API over HTTP (`BackendApiIT`), the engine against fake services
  (`EndToEndIT`), and the Quartz store over a restart, on H2 (`SchedulingRestartIT`) and on the PostgreSQL that compose
  runs (`PostgresSchedulingIT`, which needs Docker: without it a local build skips it, and a build in CI fails).
- **Consumer pacts** (`HueServicePactTest`, `SonosServicePactTest`) write `pacts/external`, which home-control verifies.
- Test counts and coverage are not written here: CI's backend and frontend jobs report them for every change.
- **Coverage gate**: 95% of lines and 90% of branches, as a bundle rule and on every class (see "Coverage thresholds"
  below). **Never lower them.**
- **Mutation testing** — PIT runs on every PR and weekly, in parts, each with the STRONGER mutators and a
  **mutation threshold of 85**. See "PIT scope".
- **Frontend tests** — Vitest + Testing Library under jsdom: `cd frontend && npm test`, gated
  in the CI frontend job next to lint. `passWithNoTests` is off, so an empty run fails. The
  screen tests drive a rejecting API call through the real `NotifyProvider` and assert the
  user sees a message — the regression that hid the five-month recurring-alarm outage.

A controller test that calls the method directly is not an API test: the JSON the browser posts must be crossed.
`AlarmJsonContractTest`, `BackendApiIT` and the frontend's `contract.test.js` do that.

### Maven plugins
| Plugin | Purpose |
|--------|---------|
| `maven-surefire-plugin` | Runs unit tests (`*Test.java`), excludes integration tests |
| `maven-failsafe-plugin` | Runs integration tests (`*IT.java`) in `verify` phase |
| `jacoco-maven-plugin` | Coverage report and the gate of "Coverage thresholds" on `verify` |
| `pitest-maven` | Mutation testing, in parts chosen by the `pit-` profiles |

### Test dependencies
| Dependency | Scope | Purpose |
|---|---|---|
| `spring-boot-starter-test` | test | JUnit 5, Mockito, AssertJ, MockMvc |
| `archunit` | test | `ArchitectureTest`: layering, package cycles, standard streams, field injection |
| `testcontainers`, `postgresql` | test | The scheduling store on real PostgreSQL |
| Pact (`consumer`, `junit5`, `model`) | test | What liminal sends to and reads from home-control |

### Architecture and dependency rules

- `ArchitectureTest` (ArchUnit) runs with the unit tests: controller → service → repository → model
  only (`config` sits above services, `properties` below them; `session` sits above `homecontrol`, the
  repositories and the model; `homecontrol` is used by `session`, `service` and `config` only and depends on no
  other layer); controllers never touch repositories; `model` depends on nothing else; no package cycles; every
  class lives in a known package; no `System.out`/`System.err`. Fix a violation by moving code, never by loosening
  the rule.
- `maven-dependency-plugin:analyze-only` runs in `verify` with `failOnWarning`: every artifact the code
  imports is declared, every declared one is used, test-only ones are test-scoped. The only ignores are
  starters, JDBC drivers, runtime halves of an API and the security provider web-push registers (bytecode
  analysis cannot see them), each an exact artifact with its reason in `pom.xml`.
- No field injection anywhere in `src/main` (ArchUnit's `NO_CLASSES_SHOULD_USE_FIELD_INJECTION`, no exclusions).
  `AlarmJob` takes its collaborator through its constructor; `SchedulingStoreContract` fires it through the real Quartz
  scheduler and Spring context.

- Checkstyle runs in `validate` with home-control's style rules (`build-config/checkstyle.xml`) and fails the build.
  Size and complexity limits are enabled: file 500 lines, method 60, cyclomatic complexity 12, NPath 200, class fan-out
  25, 7 parameters. A new public type or method in `src/main` needs Javadoc.

- SpotBugs with FindSecBugs runs in `verify` at effort Max, threshold High, `failOnError`, the same settings as
  home-control. `build-config/spotbugs-exclude.xml` holds one entry (CSRF, approved 2026-12-15); every entry needs a written
  reason and the owner's say-so.

### Coverage thresholds (JaCoCo)

Two rules run in `verify` (`pom.xml`, the `check` execution):

| Rule | Lines | Branches | Properties |
|---|---|---|---|
| `BUNDLE` (the whole project) | 0.95 | 0.90 | `jacoco.line.coverage`, `jacoco.branch.coverage` |
| `CLASS` (every class on its own) | 0.95 | 0.90 | `jacoco.line.coverage`, `jacoco.branch.coverage` |

This is home-control's standard. It is never lowered. Re-measure with `target/site/jacoco/jacoco.csv` after
`./mvnw verify`.

Excluded from coverage: `LiminalApplication.java` only. Check `pom.xml` rather than trusting this paragraph.

### Frontend coverage

`npm run test:coverage` (Vitest, v8 provider; every file under `frontend/src`, `frontend/public`'s scripts and
`pwa.config.js`) runs in CI's frontend
job and fails below the thresholds in `frontend/vitest.config.js`, which every file must meet on its own: statements 95,
branches 90, functions 95, lines 95. They only go up. The HTML report is uploaded as the `frontend-coverage` artifact.

### PIT scope
One run a part, so that no score can hide another's. The session engine is cut into parts because one run outlasts the
job's 45-minute limit. Every part uses the STRONGER mutators and a threshold of 85; thresholds are in `pom.xml` and are
ratcheted up, never down.

| Part (profile) | Mutates |
|---|---|
| `pit-service-alarm` | `service.alarm` |
| `pit-service-rest` | every other `service` class |
| `pit-web` | `controller`, `config` |
| `pit-homecontrol` | `homecontrol` |
| `pit-session` with `pit-session-`{`stop`, `fade`, `engine`, `seek`, `keep`, `sleep`, `run`, `rest`} | `session`, one job a part; `rest` takes every class the others do not name |

Run one with `./mvnw -Ppit-web test-compile org.pitest:pitest-maven:mutationCoverage`; a session part takes both
profiles (`-Ppit-session,pit-session-fade`). A new `session` class falls into `pit-session-rest`, a new `service` class
outside `service.alarm` into `pit-service-rest`. `PitPartsTest` fails the build if a class in these packages is in no
part or in two, or if a part is not run by one job in each workflow.

All parts run on every pull request (`ci.yml`, job `mutation`) and weekly (`pitest.yml`). Pact consumer tests are
tagged `pact` and left out of PIT, which must never rewrite the committed pact files.

### GitHub Actions pipeline

| Workflow | When | What it gates |
|---|---|---|
| `ci.yml` | PR + push | Backend `mvn verify` (JDK 25); frontend `npm ci` → lint → tests with coverage → runtime audit → build; Docker image build; Lint (actionlint, hadolint, yamllint, ShellCheck); PIT on PRs, one job a part; SonarCloud scan and quality gate, with both coverage reports. A job warms the Maven cache the PIT and SonarCloud jobs restore |
| `codeql.yml` | PR + push + weekly | Java and JavaScript, `security-and-quality` suite |
| `security-scan.yml` | weekly, and on PRs that change it, `pom.xml` or the npm manifests | OWASP Dependency-Check (CVSS ≥ 7) + npm audit |
| `pitest.yml` | weekly | Mutation testing |
| `dependabot.yml` | weekly | maven, npm, github-actions, docker, docker-compose |
| `dependabot-auto-merge.yml` | on PR | minor/patch only, and only when branch protection exists |
| `ci-failure-issue.yml` | on failure | Files one issue per workflow that fails outside a pull request |

Docs-only diffs (`*.md`, `docs/**`) skip the expensive steps but still report green, via
step-level guards. Do **not** convert these to `paths-ignore`: a filtered-out workflow
never reports, and a required check that never reports blocks a PR permanently.

**Three constraints worth knowing before touching any of this:**

- **CodeQL does not upload to code scanning.** It was set up while the repository was private, where that needs Advanced
  Security. The analysis runs in full, writes SARIF to a file, and the job gates on it directly. The repository is
  public now, so native code scanning is open to the owner; the workflow says how to switch.
- **CodeQL gates on zero.** Any error-severity finding, or any finding with security-severity 7.0 or
  more, fails the job, except the reviewed entries in `.github/codeql-accepted.json` (one rule in one file
  each, with a reason, added only with the owner's approval). There is no count baseline.
- **Dependency scanning is skipped, not passing.** It needs an `NVD_API_KEY` repo secret
  ([free key](https://nvd.nist.gov/developers/request-an-api-key)). Without one the job
  warns loudly and exits 0, because the anonymous NVD feed is too rate-limited to be
  dependable. Add the secret and it becomes a real gate with no workflow edit.

### Branch protection

**Not configured yet.** The repo became public on 2026-12-15, so protection and required checks
are now available; the owner enables them once the new checks exist. Until then **the merge rules
in "Engineering standards" are the gate**, enforced by whoever merges, not by GitHub. Two
consequences while it is off:

- No check can be marked required, so nothing actually blocks a merge.
- `gh pr merge --auto` waits only for *required* checks, so with none defined it merges
  **immediately, without waiting for CI**. That is not hypothetical: it landed a
  non-compiling `web-push` bump on `main` in Aug 2026. `dependabot-auto-merge.yml` now
  checks for branch protection first and skips the merge when it is absent.

### Test standards

**Read `docs/engineering/test-standards.md` before writing or modifying any test class.**
Adapted from goldenhour's `test-improvement-standards.md` — same philosophy and same code
smells, with Liminal's own examples and priorities.

The short version:

| Smell | What it once hid |
|---|---|
| `any()` in `verify()` | `stop()` looked settings up by alarm id: the test saw a pause happen, not for whom |
| Ids that coincide in a fixture | The other half of the same bug: passing the wrong id still worked |
| `Strictness.LENIENT` for a whole class | Set-up that most of its tests never used |
| Not crossing the wire format | Five months in which no recurring alarm could be saved |

No tool enforces these, so the review does.

### Test naming conventions
- `AlarmServiceTest.java` — unit test
- `AlarmJsonContractTest.java` — request/response contract, real JSON through Jackson
- `*IT.java` — integration test, run by Failsafe

---

## Environment Variables

Compose reads `.env`, which is never committed. The house's addresses go there, never into the repository.

| Variable | Needed in production | What it is |
|---|---|---|
| `JWT_SECRET` | yes | At least 32 random bytes; the app refuses to start under `prod` without one or on the development default |
| `LIMINAL_SUBNET`, `LIMINAL_GATEWAY` | yes | A free private subnet for the app's Docker network, and its gateway. Compose builds the two addresses below from it |
| `CLOUDFLARE_TUNNEL_TOKEN` | yes | The tunnel |
| `VAPID_PUBLIC_KEY`, `VAPID_PRIVATE_KEY` | for alerts | Web Push keys; without them no alert is sent |
| `HOME_CONTROL_SONOS_URL`, `HOME_CONTROL_HUE_URL` | set by compose | Where the services are. Use an IP address: their Host check refuses unknown names. The app refuses to start under `prod` without them |
| `DB_PASSWORD` | yes | PostgreSQL's password, random. The app refuses to start under `prod` without one or on the old public default |
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME` | set by compose | PostgreSQL |
| `LIMINAL_TUNNEL_HOST` | no | The tunnel's name on the app's network, default `cloudflare-tunnel` |
| `LIMINAL_TIMEZONE` | no | The zone of alarm times, default `Europe/London`. Compose does not pass it on |
| `DEV_DB_PASSWORD` | no | The in-memory development database only |

---

## Deployment

[`README.md`, "Deploy"](README.md#deploy), has the steps, the first start on the new database among them.
`docker-compose.yml` runs `db` (PostgreSQL, not published on the host), `app` (container port 8080, published on the
host's 127.0.0.1:8084 only) and `cloudflare-tunnel`, which reaches the app as `http://app:8080`.
Nothing is deployed on the new database before the standards pass has merged (`STEP-9G.md` section 4, "Going live").

---

## Roadmap

- **Quartz clustering**: two instances on one PostgreSQL. `isClustered` is false today, and the engine, the stream
  tickets and the login counters keep state in one process, so this is more than a setting.
- **Watchdog sidecar**: polls `/actuator/health` and pushes when the app is unreachable. Not built: today nobody is told
  if liminal itself is down.
- **macOS menu bar app** around the existing frontend.
- **A favourite per alarm** (today one wake favourite for all alarms).

---

## Not yet proven on real hardware

The move to home-control is tested against fake services, against the consumer pacts in `pacts/external`, and with
Quartz on PostgreSQL. It has not been deployed. The checks for going live, a phone alert among them, are listed in
`STEP-9G.md` section 4.

Two lessons from what was here before still apply. For five months no recurring alarm could be saved, because the
browser sent `["Mon"]` where the server wanted `["MONDAY"]`, no test crossed the JSON boundary, and the screen hid the
error. And Sonos once stopped working entirely after a dependency bump with every test green, because every test mocked
the client. So: test the wire format, test against something that really answers HTTP, and show every failure.

---

## Known gaps (work to fix, not accepted debt)

Under the owner's rule that behaviour is never a nit, **every row is a defect to fix, not debt to accept**; a row leaves
this table only when a PR fixes it with a test that fails without the fix. Severity is weighted by the project's own bar:
*could this make the alarm not play, with nobody told?*

| Gap | Where | Why it matters |
|---|---|---|
| **An alarm from 01:00 to 01:59 is skipped when the clocks go forward** | `AlarmSchedule` | Once a year, and nobody is pushed. Said on the alarm screen |
| **No alarm fires while the database is down** | Quartz's job store | It is told as missed only once the database is back |
| **A Stop or a cancelled snooze that could not be saved is forgotten on a restart** | `FiringLedger` | While the database is down it is held in memory only. After a restart a stopped wake or snooze can ring again |
| **Nobody is told when liminal itself is down** | no watchdog | The app cannot push its own absence; the alarm is told as missed only once it is back |
| **`Alarm` is both the table and the answer's JSON** | `AlarmController` | Requests are read into `AlarmRequest`, but answers are still the entity: the owner and the last stop are kept off the wire, so no known defect remains, but a new column is sent unless somebody remembers. Settings already have types of their own |
| **Throttling and tickets are per process** | `LoginThrottleService`, `SseTicketService` | They reset on restart; a login attack from many addresses is not stopped |

### Closed by the move to home-control (2026-12)

| Was | Why it is closed |
|---|---|
| Alarms do not survive a restart | Quartz's jobs are in the database, `ScheduleCheck` repairs them at start-up and every two minutes, and `SavedSession` carries a running wake over a restart (`SchedulingRestartIT` and `PostgresSchedulingIT` for the jobs, `EndToEndIT` for the wake) |
| Wake failures are silent | The engine alerts by push while it is still trying, when it gives up and when an alarm was missed. One that is given up or missed as it fires is also sent to open screens as `wake:failed`; one found missed as a saved session is taken up after a restart reaches only the phone |
| No HTTP timeouts on Sonos or Hue | Those clients are gone; every home-control call has a limit (`Timeouts`) |
| Snooze does not silence the ramp | `AlarmService.snooze` stores the snooze, then stops the wake |
| JWT secret has a committed default | `JwtService` refuses to start under `prod` on the default, an empty or a short secret |
| Retry backoff and jitter are inactive; circuit breakers sit above libraries that swallow errors | Resilience4j and both libraries are gone. An answer nobody can be sure of is `Unknown` and is settled, never taken for success |
| Login reports every failure as bad credentials | `LoginScreen` tells a lock-out, an unreachable server and a wrong password apart |
| Wake and sleep are two divergent ramp implementations | One engine (`session`) runs both |
| The Spotify callback always fails | Spotify is gone |
| An `Error` while an alarm is handed to the engine is told to nobody | `AlarmFiring.run` contains every `Throwable`, sends "Alarm failed" once and cleans up (`AlarmFiringFailureTest.anErrorThrownAsTheWakeIsStartedIsToldOnceAndCleanedUp` and `anErrorCarriedByTheEnginesAnswerIsToldOnceAndCleanedUp`) |

---

## Development

### Running locally
Port 8080 may be taken by other Docker services, so use 8081:

```bash
# Terminal 1 — Backend (port 8081)
./mvnw spring-boot:run -Dspring-boot.run.arguments=--server.port=8081

# Terminal 2 — Frontend (port 5173, proxies to 8081)
cd frontend && npm install && npm run dev
```

Open `http://localhost:5173` and register: H2 is in memory and is emptied on restart. The services are looked for at
`127.0.0.1:8781` and `:8782`; without them the app runs and shows them as unreachable.

`./mvnw clean verify` needs Docker for `PostgresSchedulingIT`. Without it that test is skipped on a developer's machine
and fails in CI.

### Building the frontend for production
`cd frontend && npm run build` writes to `src/main/resources/static/`, which Spring Boot serves. The Dockerfile does it.
