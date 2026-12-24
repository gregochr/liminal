# Liminal — CLAUDE.md

## Project Overview

Liminal is a scheduled wake-up and sleep application that plays music on smart speakers, gradually ramping the volume up (wake) or down (sleep). Built initially for a family member with specific health needs — reliability and zero daily interaction are essential requirements.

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
dependency analysis; JaCoCo per class 95% lines / 90% branches; frontend coverage threshold 85%;
PIT on every PR with a threshold; SonarCloud quality gate on new code; CodeQL, OWASP
Dependency-Check, Dependabot; linting for workflows, Dockerfiles, YAML and shell. `./mvnw clean
verify` runs locally what CI runs.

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
     gate passes (the owner creates the free SonarCloud project; until then the "SonarCloud
     Code Analysis" check fails on every PR and is ignored).
  3. Codex has given 👍 on the **exact head commit**.
  4. No unresolved review threads.
- **Nits don't block, and are not behaviour.** A finding that changes nothing a user can see
  (naming, a log line, a weak test name, an equivalent mutant) goes into `docs/NITS.md` under its
  PR, in the same PR, and is fixed in a sweep. Anything that can lose state, fire or silence an
  alarm wrongly, leak an identifier or flake a build is never a nit.
- **`changelog.d/`**: every PR adds `changelog.d/YYYYMMDD-<slug>.md` (see its README).

### The repo is public (owner, 2026-12-15)

`gregochr/liminal` is public, as home-control is, so branch protection with required checks and
free SonarCloud are available. The owner turns on branch protection once the new checks exist
(the lint, coverage and architecture gates in the uplift PRs) and creates the SonarCloud project.
Until protection is on, nothing in GitHub stops a merge with a red check, so **the merge rules
above are enforced by the person (or agent) who merges**, and never `gh pr merge --auto` (it
merges immediately when no check is required; see "Branch protection").

---

## Tech Stack

| Layer | Technology |
|-------|-----------|
| Backend | Java 25 / Spring Boot 3.5 |
| Scheduling | Quartz Scheduler |
| Frontend | React PWA |
| Database | H2 (dev) / PostgreSQL (prod) |
| Playback — Sonos | Sonos Cloud API |
| Playback — Spotify | Spotify Connect API |
| Containerisation | Docker |
| Public Access | Cloudflare Tunnel |

---

## Architecture

- Spring Boot backend exposes a REST API
- React frontend (static files served by Spring Boot) manages alarms and config
- Quartz Scheduler triggers alarm jobs at runtime — supports dynamic create/update/delete
- `PlaybackService` interface abstracts music service and speaker — implementations swap without touching scheduler logic
- Docker container on Mac Mini (always on)
- Cloudflare Tunnel exposes UI at `liminal.chrisjgregory.dev`

---

## Key Design Decisions

### Per-user, per-context service selection
Wake Up and Sleep use **independent** service configurations. A user can wake to Spotify (Morning Chill playlist) and fall asleep to Classic FM Calm — or any combination. There is no single global "playback service" toggle.

### Multi-device playback
Sonos supports genuine multi-room grouping — multiple Sonos devices can be selected and will play simultaneously. Spotify Connect only supports a single active device at a time. The UI reflects this distinction clearly (checkboxes for Sonos, radio for Spotify).

### PlaybackService abstraction
```java
sealed interface PlaybackSource {
    record Playlist(String id) implements PlaybackSource {}
    record Stream(String url) implements PlaybackSource {}
}

interface PlaybackService {
    void startPlayback(PlaybackSource source, List<String> deviceIds);
    void setVolume(List<String> deviceIds, int volume);
    void pause(List<String> deviceIds);
    List<PlaybackDevice> getAvailableDevices();
}
```

**Implementations:**

| Class | Service | Speaker |
|---|---|---|
| `SonosPlaybackService` | Classic FM streams | Sonos (multi-room) |
| `SpotifyPlaybackService` | Spotify playlists | Amazon Echo (single) |

### Classic FM streams
Classic FM is treated as a streaming radio source rather than a playlist. Three streams available:
- **Classic FM** — main channel (news, talk, music — good for mornings)
- **Classic FM Calm** — peaceful, uninterrupted classical (good for sleep)
- **Classic FM at the Movies** — film music

---

## Data Model

### User
```java
Long id
String username
String displayName
String passwordHash
Role role              // ADMIN, USER
```

### Alarm
```java
Long id
User user                      // ManyToOne
AlarmType alarmType            // RECURRING or ONE_OFF
List<DayOfWeek> days           // Multi-day; Mon–Fri can be a single alarm
LocalDate date                 // ONE_OFF only; null for RECURRING
LocalTime wakeTime
Integer startVolume            // e.g. 10 (percent)
Integer targetVolume           // e.g. 60 (percent)
Integer rampDurationMinutes
Boolean enabled
```

### PlaybackConfig (one row per user)
```java
Long id
User user                      // OneToOne

// Platform enablement
boolean sonosEnabled           // default true
boolean spotifyEnabled         // default false; requires OAuth to activate
boolean spotifyConnected       // true once refreshToken is present; set by OAuth callback

// Wake Up
String wakeServiceType         // CLASSIC_FM or SPOTIFY
String wakeStreamId            // Classic FM stream ID (e.g. "classicfm-calm"); null for Spotify
String wakePlaylistId          // Spotify playlist ID; null for Classic FM

// Sleep
String sleepServiceType        // CLASSIC_FM or SPOTIFY
String sleepStreamId           // Classic FM stream ID; null for Spotify
String sleepPlaylistId         // Spotify playlist ID; null for Classic FM

// Devices — stored as @ElementCollection
List<String> sonosDeviceIds    // Sonos room IDs; supports multi-room
String spotifyDeviceId         // Single Spotify Connect device ID

// Auth
String spotifyRefreshToken     // Spotify only; null otherwise
```

**Platform enablement rules:**
- `sonosEnabled` can be toggled freely — controls whether Sonos appears as selectable in pickers
- `spotifyEnabled` can only be toggled on if `spotifyConnected = true` (OAuth has been completed)
- `spotifyConnected` is set by the OAuth callback; toggling `spotifyEnabled` off does not revoke the token
- Disabled service cards appear greyed out and non-tappable in StreamPicker and DevicePicker
- DevicePicker section headers show "— disabled in Connected Services" or "— not connected" hints

### PlaybackDevice
```java
String id          // Sonos room ID or Spotify Connect device ID
String name        // e.g. "Sonos Era 100"
String room        // e.g. "Kitchen"
String type        // SONOS or SPOTIFY
boolean active     // Currently playing
```

---

## Package Structure

```
org.gregochr.liminal
├── config/
│   ├── SecurityConfig.java             # filter chain, permitAll paths, BCrypt
│   ├── JwtAuthenticationFilter.java    # bearer header + ?token= fallback
│   ├── RestTemplateConfig.java         # timeouts — Spotify only, see Known gaps
│   └── SseAsyncErrorHandler.java
├── properties/                         # typed @ConfigurationProperties, below the services
│   ├── SchedulingProperties.java
│   ├── SpotifyProperties.java
│   ├── VapidProperties.java
│   └── HomeControlProperties.java      # where sonos-service and hue-service are
├── homecontrol/                        # clients of the home-control services; used by service and config only,
│                                       # depends on no other layer. Nothing uses it yet
├── controller/
│   ├── AlarmController.java            # CRUD + snooze/stop
│   ├── SleepController.java            # /api/sleep/**
│   ├── PlaybackConfigController.java   # devices, streams, service toggles, Hue
│   ├── AuthController.java             # JWT login/register + Sonos & Spotify OAuth
│   ├── UserController.java             # /api/users/me
│   ├── NotificationController.java     # push subscription registration
│   ├── SseController.java              # /api/events live stream
│   ├── SonosCallbackController.java    # Sonos push events (unauthenticated, signed)
│   └── ChaosController.java            # fault injection — @Profile("!prod")
├── model/
│   ├── User.java  Role.java
│   ├── Alarm.java  AlarmType.java
│   ├── PlaybackConfig.java  PlaybackDevice.java
│   ├── HueDevice.java
│   └── PushSubscription.java
├── repository/
│   ├── UserRepository.java  AlarmRepository.java
│   ├── PlaybackConfigRepository.java
│   └── PushSubscriptionRepository.java
├── service/
│   ├── AlarmService.java               # Alarm CRUD + scheduler integration
│   ├── SchedulerService.java           # Quartz triggers, ramp registry, snooze/stop
│   ├── AlarmJob.java                   # the wake ramp (Quartz job)
│   ├── WakeRampState.java
│   ├── SleepService.java               # the sleep ramp — own executor, retry, verify
│   ├── SleepRampState.java
│   ├── FadeCurve.java  FadeStep.java   # LINEAR / LOGARITHMIC
│   ├── DuskLightFadeScheduler.java     # per-step Quartz jobs for Hue
│   ├── DuskLightFadeCalculator.java
│   ├── DuskLightFadeStepCalculator.java
│   ├── HueFadeStepJob.java  HueService.java
│   ├── PlaybackService.java            # interface (sealed PlaybackSource)
│   ├── PlaybackSource.java
│   ├── SonosPlaybackService.java       # multi-room
│   ├── SpotifyPlaybackService.java     # single device
│   ├── SonosOAuthService.java  SpotifyOAuthService.java
│   ├── SonosEventService.java          # processes Sonos push events
│   ├── SseEmitterService.java          # per-user SSE emitters
│   ├── PlaybackConfigService.java
│   ├── NotificationService.java        # Web Push / VAPID
│   ├── JwtService.java  UserService.java
│   └── ChaosConfig.java  HueChaosConfig.java
└── LiminalApplication.java
```

Frontend (`frontend/src/`): `App.jsx`, `api.js`, `sse.js`, `constants.js`;
screens `Transitions`, `Alarms`, `Settings`, `Login`, `TestBench`;
components `BottomNav`, `StreamPicker`, `DevicePicker`, `HueLightPicker`, `DuskCurveGraph`.

---

## REST API

All endpoints require JWT except `/api/auth/**` and the Sonos callback.

**Alarm endpoints are scoped to the authenticated user.** Ownership is enforced in
`AlarmService` (every id-based mutation loads the alarm through the principal, and `POST`
takes the owner from the principal, not the body); the security-fix-plan items 1-10 were
fixed in #49-#83. Config and sleep endpoints are principal-scoped too.

### Auth & Users
- `POST /api/auth/register`
- `POST /api/auth/login` — returns JWT
- `GET  /api/users/me`
- `GET  /api/auth/spotify/login` — initiate Spotify OAuth
- `GET  /api/auth/spotify/callback` — Spotify OAuth callback ⚠️ *always 500s — it calls
  `resolveCurrentUserId()`, but a browser redirect from Spotify carries no JWT. The Sonos
  flow works because it smuggles the user id through `state`.*
- `GET  /api/auth/sonos/login` — initiate Sonos OAuth
- `GET  /api/auth/sonos/callback` — Sonos OAuth callback

### Alarms
- `GET    /api/alarms`
- `POST   /api/alarms`
- `PUT    /api/alarms/{id}`
- `DELETE /api/alarms/{id}`
- `PATCH  /api/alarms/{id}/enabled`
- `GET    /api/alarms/active` — currently firing alarm (if any)
- `POST   /api/alarms/{id}/snooze` — schedules one-shot Quartz job for now + 9 min. Returns ISO 8601 restart time. 409 if snooze already pending.
- `DELETE /api/alarms/{id}/snooze` — cancel pending snooze
- `POST   /api/alarms/{id}/stop` — stop playback + cancel snooze

### Sleep
- `POST /api/sleep/start` — begin the wind-down ramp (and Dusk light fade, if Hue enabled)
- `POST /api/sleep/stop` — stop the ramp and pause playback
- `GET  /api/sleep/active` — current sleep session, if any

### Config
- `GET  /api/config`
- `PUT  /api/config`
- `PATCH /api/config/services/sonos` — body: `{ "enabled": true/false }` — toggle Sonos on/off
- `PATCH /api/config/services/spotify` — body: `{ "enabled": true/false }` — toggle Spotify on/off; 409 if enabling but not yet connected
- `PATCH /api/config/services/hue` — toggle Philips Hue on/off
- `GET  /api/config/devices` — returns all available Sonos rooms and Spotify Connect devices
- `GET  /api/config/devices/hue` — Hue rooms / grouped lights
- `GET  /api/config/households` — Sonos households
- `PATCH /api/config/household` — select the active Sonos household
- `POST /api/config/test-playback` · `test-volume` · `test-pause` — Test Bench helpers

### Live updates (SSE)
- `GET /api/events` — server-sent events stream.

  Events: `wake:started`, `wake:progress`, `wake:snoozed`, `wake:stopped`,
  `sleep:started`, `sleep:progress`, `sleep:stopped`, `sleep:failed`.

  ⚠️ `EventSource` cannot send an `Authorization` header, so the token goes in the query
  string (`/api/events?token=…`) and `JwtAuthenticationFilter` accepts it there **for
  every endpoint**, not just this one. 7-day tokens therefore land in proxy and access
  logs. A short-lived single-use ticket would close it.

### Sonos event callbacks
- `POST /api/sonos/events/**` — Sonos pushes playback and group-volume state changes here.
  Unauthenticated by necessity; the signature *is* verified. No replay protection.

### Test Bench / chaos (dev tooling)
- `POST /api/test-bench/chaos/**` — fault injection: `failure-rate`, `fail-next`,
  `drop-playback`, `kill-token`, `network-blackout`, `block-callbacks`, plus a `hue/*`
  set (`step-failure-rate`, `bridge-unreachable`, `kill-auth`, `reject-ct`,
  `external-override`).

  `ChaosController` is `@Profile("!prod")`, and production runs with
  `--spring.profiles.active=prod`, so these endpoints do not exist in production. The
  frontend hiding the tab by username is decoration; the profile is the control.

### Health
- `GET /actuator/health` — used by frontend health indicator and watchdog sidecar

---

## Snooze Behaviour

- **Duplicate prevention**: `SchedulerService` tracks pending snooze job keys per alarm. Returns 409 if one already exists.
- **UI state**: Snooze and Stop buttons are disabled while a request is in-flight (re-enabled on response), preventing double-taps.
- **Restart time**: Server returns exact Quartz scheduled fire time. UI displays "Restarting in 9 min (hh:mm am/pm)".

---

## Scheduler Logic

1. On alarm create/update, register Quartz `CronTrigger` jobs
2. At `wakeTime`, Quartz fires the job
3. Job resolves the user's `PlaybackConfig` to determine service, source, and device(s)
4. `PlaybackService.startPlayback()` called with resolved `PlaybackSource` and device list
5. Volume ramp loop: increment volume every N minutes until `targetVolume`
6. `ONE_OFF` alarms: set `enabled = false` after firing (keep for history)
7. `RECURRING` alarms: fire on matching days of week

### ⚠️ Alarms do not survive a restart

**No Quartz job store is configured, so Quartz uses the in-memory RAMJobStore,
and nothing re-registers alarms on startup.** Step 1 above happens only on
create/update — there is no `ApplicationRunner`, `CommandLineRunner` or
`@PostConstruct` anywhere that rebuilds triggers from the database.

A container restart therefore cancels every alarm silently: Postgres still holds
the rows, the UI still lists them as enabled, and Quartz holds no triggers. The
same applies to in-flight state (`activeAlarms`, `pendingSnoozes`,
`activeSleepSessions`) — all `ConcurrentHashMap`s, all lost.

Fixing this means `spring.quartz.job-store-type=jdbc` plus a startup
reconciliation pass over `AlarmRepository`. V1 clustering needs the JDBC store
anyway, so the work is owed twice.

---

## Spotify OAuth

### One-Time Setup
1. User opens `/api/auth/spotify/login`
2. Redirects to Spotify with `clientId`, `redirectUri`, scopes
3. Spotify redirects to `/api/auth/spotify/callback` with auth code
4. Backend exchanges code for `accessToken` + `refreshToken`
5. `refreshToken` persisted — never needs repeating

### Required Scopes
- `user-modify-playback-state`
- `user-read-playback-state`
- `user-read-currently-playing`

### Token Refresh
- Access tokens expire after 1 hour
- `SpotifyPlaybackService` checks validity before each call and auto-refreshes via stored `refreshToken`

---

## Error Handling & Resilience

Silent failures at alarm time are unacceptable given the health context.

### Resilience4j

Resilience4j (`resilience4j-spring-boot3` 2.2.0) provides circuit breakers and retry with jitter across all external service calls.

**Dependency:**
```xml
<dependency>
    <groupId>io.github.resilience4j</groupId>
    <artifactId>resilience4j-spring-boot3</artifactId>
    <version>2.2.0</version>
</dependency>
<dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-aop</artifactId>
</dependency>
```

**Aspect ordering** — Circuit breaker wraps retry (CB order=1, Retry order=2). This means:
- Retries happen _inside_ the circuit breaker — each user-level call is one CB record
- If the CB is open, the call never reaches the retry loop — fail fast

**Circuit breakers:**

| Name | Annotated on | Window | Failure threshold | Open wait |
|------|-------------|--------|-------------------|-----------|
| `sonos` | All `SonosPlaybackService` public methods | 10 calls | 50% | 30s |
| `spotify` | All `SpotifyPlaybackService` public methods | 10 calls | 50% | 30s |
| `hue` | All `HueService` public methods | 10 calls | 60% | 60s |

`SonosPlaybackService` and `SpotifyPlaybackService` are annotated with `@CircuitBreaker(name="...")` on every public method. `HueService` likewise.

**Spotify retry** — `@Retry(name="spotify")` applied to `startPlayback`, `setVolume`, `pause`, `getVolume`, `getAvailableDevices`. Config: max 3 attempts, 500ms base wait. Replaces the hand-rolled `executeWithRetry` method (removed).

⚠️ **The backoff and jitter are not actually active.** `application.yml` sets
`exponential-backoff-multiplier: 2` and `randomized-wait-factor: 0.2`, but Resilience4j
ignores both unless `enable-exponential-backoff: true` and `enable-randomized-wait: true`
are also set — and they are not. Retries currently fire at a flat 500ms. Add the two
flags to get the documented behaviour. `IllegalArgumentException` and `IllegalStateException` are not retried (coding errors, not transient failures).

**Hue programmatic CB** (`HueFadeStepJob`) — Quartz jobs run outside Spring AOP proxy, so annotations don't apply. `CircuitBreakerRegistry` is injected through the constructor, and each bridge call is wrapped in `cb.executeRunnable(...)`. `CallNotPermittedException` is caught and logged separately — a skipped step is logged at WARN; the loop continues to the next grouped-light ID.

**`SleepService.executeWithBoundedRetry`** — catches `CallNotPermittedException` before the generic `Exception` handler. When the CB is open, returns `false` immediately (no retry delay wasted, no budget consumed).

**What Resilience4j does NOT replace:**
- `SleepService.executeWithBoundedRetry` — budget-ratio retry (retry time bounded to 75% of step interval) — unique timing constraint, kept hand-rolled
- Consecutive-error counter + push notification threshold — application-level logic, not an R4j concept
- Playback verification polling — intentional health check, not a retry
- Sonos token cache (`ConcurrentHashMap<String, CachedToken>`) — R4j has no token-cache concept
- Dusk fade step error swallowing — Hue steps must never block the sleep flow regardless of CB state

### Retry & Verification
- Retry failed Spotify API calls: Resilience4j `@Retry(name="spotify")` — max 3 attempts, flat 500ms (see the caveat above about backoff/jitter being inactive)
- Retry failed Sonos/Hue ramp steps: `SleepService.executeWithBoundedRetry` — budget-capped at 75% of step interval
- After starting playback, poll to confirm active
- If confirmation fails, retry starting playback once
- During ramp, poll every 30 seconds to verify playback is still active
- If playback drops mid-ramp, attempt restart before failing

### Push Notifications (failure alerts)
If an alarm fails to start or playback cannot be confirmed, send a Web Push notification immediately.

- Spring Boot sends push via VAPID → APNs
- PWA must be added to iOS home screen; notification permission granted on first load
- iOS 16.4+ required

**Notification scenarios:**
- Alarm failed to start (device unreachable or API error)
- Playback stopped unexpectedly during ramp
- Spotify token refresh failed

**Components:**
- `NotificationService` — Web Push / VAPID
- Push subscription stored per user
- `POST /api/notifications/subscribe` — registers device push subscription

---

## Reliability & HA

### Quartz Clustering (V1.5)
Two Spring Boot instances share a Postgres DB. Quartz uses optimistic locking to ensure only one node fires each job. If primary goes down, secondary picks up the next job automatically.

Config: `org.quartz.jobStore.isClustered=true`

### Watchdog Sidecar
Lightweight container polling `GET /actuator/health` every 60 seconds. Sends push notification if backend is unreachable.

---

## UI Structure

Three-tab PWA:

### Transitions (moon+sun icon)
- **Sleep section** — dark slate card, moon button, stream/playlist label, ramp info
- **Wake Up section** — status card (active alarm or idle), Stop button (red, circular), Snooze card with restart time

### Alarms (clock icon)
- Alarms grouped by day of week
- Each alarm card shows: time, wake stream/playlist name (in amber), volume bar, ramp duration, recurrence days
- + button to add alarm
- Edit modal includes read-only "Wake Up Stream" info row with "Change in Settings →" link (global config, not per-alarm)

### Settings (cog icon)
- Health check indicator (top right) — pulses amber while checking, green/red result
- **Connected Services** section — above Playback:
  - **Sonos** row — toggle on/off; controls availability in all pickers
  - **Spotify** row — shows "Connect" button if OAuth not done; once connected, shows toggle to enable/disable. "Connect" button triggers Spotify OAuth flow.
- **Playback** section — single config card with three rows:
  - **Playback Device** → opens DevicePicker
  - **Wake Up Stream** → opens StreamPicker
  - **Sleep Stream** → opens StreamPicker
- **Sleep Defaults** — fade duration
- **Notifications** — failure alerts toggle

### Picker Modals
All pickers use **pending state** — selections highlight immediately but nothing commits until Save. Cancel discards all changes.

**StreamPicker**: Service toggle (Classic FM | Spotify) at top, then stream list or playlist list below.

**DevicePicker**: Two labelled sections:
- **Sonos · Multi-Room** — checkboxes, multiple selection
- **Spotify Connect · Single Device** — radio buttons, one at a time (tap to deselect)

---

## Testing & CI

### Strategy
- **Unit tests** — service layer tested in isolation with Mockito; no Spring context loaded.
  **573 unit tests** (Surefire) and **34 integration tests** (Failsafe, `*IT.java`, H2), plus
  **62 frontend tests** (Vitest), all currently passing (measured 2026-12-15).
- **Coverage gate** — JaCoCo enforces 80% line and branch coverage as a **bundle** rule plus a
  **per-class floor** frozen at the lowest class today (0.21 lines / 0.00 branches; see "Coverage
  thresholds" below), with all controllers and more excluded. Measured 2026-12-15: bundle 83.7% lines
  / 80.1% branches, and **30 of 71 classes are below the target of 95% lines / 90% branches per
  class**. That target is the standard (see "Engineering standards"); the gates are being ratcheted
  up to it. **Raise them, never lower them.**
- **Mutation testing** — PIT runs on every PR and weekly, in two scopes: `org.gregochr.liminal.service`
  with the default mutators and a **mutation threshold of 70** (829 mutations, 70% measured 2026-12-15), and
  `org.gregochr.liminal.homecontrol` with the STRONGER mutators and a threshold of 85.
- **Frontend tests** — Vitest + Testing Library under jsdom: `cd frontend && npm test`, gated
  in the CI frontend job next to lint. `passWithNoTests` is off, so an empty run fails. The
  screen tests drive a rejecting API call through the real `NotifyProvider` and assert the
  user sees a message — the regression that hid the five-month recurring-alarm outage.
- **Integration tests** — `*IT.java` tests under Failsafe run against H2, not Postgres. Frontend
  coverage was about 41% and is now measured and gated in CI (see "Frontend coverage").

**The gap that matters most:** every test builds its objects in Java, so nothing crosses
the JSON boundary the browser actually posts across. That blind spot hid a total outage
of recurring alarms — the UI sent `["Mon"]` into a `List<DayOfWeek>`, every save 400'd,
and the frontend swallowed the error. `AlarmJsonContractTest` now covers that specific
contract; the wider lesson is that a controller test calling the method directly is not
an API test.

### Maven plugins
| Plugin | Purpose |
|--------|---------|
| `maven-surefire-plugin` | Runs unit tests (`*Test.java`), excludes integration tests |
| `maven-failsafe-plugin` | Runs integration tests (`*IT.java`) in `verify` phase |
| `jacoco-maven-plugin` | Coverage report + 80% line/branch gate on `verify` |
| `pitest-maven` | Mutation testing: the service layer, and `homecontrol` under `-Ppit-homecontrol` |

### Test dependencies
| Dependency | Scope | Purpose |
|---|---|---|
| `spring-boot-starter-test` | test | JUnit 5, Mockito, AssertJ, MockMvc |
| `archunit` | test | `ArchitectureTest`: layering, package cycles, standard streams |

Testcontainers was declared but unused (no test referenced it; the integration tests run on H2) and
was removed when dependency analysis began failing the build. Add it back with the first Postgres IT.

### Architecture and dependency rules

- `ArchitectureTest` (ArchUnit) runs with the unit tests: controller → service → repository → model
  only (`config` sits above services, `properties` below them; `homecontrol` is used by `service` and `config` only
  and depends on no other layer); controllers never touch repositories;
  `model` depends on nothing else; no package cycles; every class lives in a known package; no
  `System.out`/`System.err`. Fix a violation by moving code, never by loosening the rule.
- `maven-dependency-plugin:analyze-only` runs in `verify` with `failOnWarning`: every artifact the code
  imports is declared, every declared one is used, test-only ones are test-scoped. The only ignores are
  starters, JDBC drivers and runtime halves of an API (bytecode analysis cannot see them), each an exact
  artifact with its reason in `pom.xml`.
- No field injection anywhere in `src/main` (ArchUnit's `NO_CLASSES_SHOULD_USE_FIELD_INJECTION`, no exclusions).
  `AlarmJob` and `HueFadeStepJob` take their collaborators through constructors; `AlarmJobFiringIT` and
  `HueFadeStepJobFiringIT` fire each through the real Quartz scheduler and Spring context to prove it.

- Checkstyle runs in `validate` with home-control's style rules (`build-config/checkstyle.xml`) and fails the build.
  The size and complexity limits are not enabled yet. A new public type or method in `src/main` needs Javadoc.

- SpotBugs with FindSecBugs runs in `verify` at effort Max, threshold High, `failOnError`, the same settings as
  home-control. `build-config/spotbugs-exclude.xml` is empty; every entry needs a written reason and the owner's say-so.

### Coverage thresholds (JaCoCo)

Two rules run in `verify` (`pom.xml`, the `check` execution):

| Rule | Lines | Branches | Properties |
|---|---|---|---|
| `BUNDLE` (the whole project) | 0.80 | 0.80 | `jacoco.line.coverage`, `jacoco.branch.coverage` |
| `CLASS` (every class on its own) | 0.21 | 0.00 | `jacoco.class.line.coverage`, `jacoco.class.branch.coverage` |

The per-class rule was added on 2026-12-15 and **frozen at the lowest class measured** (today
`SonosPlaybackService`: 21.4% lines, 0% branches), so no class can get worse. The standard is **95%
lines / 90% branches per class**; the floor is ratcheted up towards it in later PRs and is never
lowered. Re-measure with `target/site/jacoco/jacoco.csv` after `./mvnw verify`.

Excluded from coverage: `LiminalApplication.java`, `model/*`, `repository/*` (JPA
boilerplate) — **and also every `controller/*`, `SecurityConfig`, `RestTemplateConfig`,
`VapidProperties`, `SpotifyProperties`, `PlaybackService` and `PlaybackSource`.**

That second group is worth knowing about: the REST and auth surface is not measured at
all, so the real figure for shipped code is below the headline number. Check `pom.xml`
for the authoritative list rather than trusting this paragraph. These exclusions predate the
uplift and are to be removed (with tests) rather than added to.

### Frontend coverage

`npm run test:coverage` (Vitest, v8 provider, every file under `frontend/src`) runs in CI's frontend
job and fails below the thresholds in `frontend/vitest.config.js`: statements 41, branches 40,
functions 30, lines 44 (measured 2026-12-15: 41.26 / 40.23 / 30.96 / 44.86). The target is 85%;
the floor only goes up. The HTML report is uploaded as the `frontend-coverage` artifact.

### PIT scope
Two scopes, one run each, so that neither score can hide the other's. Thresholds are in `pom.xml` and are ratcheted
up, never down.

| Scope | Mutators | Threshold | Command |
|---|---|---|---|
| `service.*` | DEFAULTS | 70 | `./mvnw test-compile org.pitest:pitest-maven:mutationCoverage` |
| `homecontrol.*` | STRONGER | 85 | the same with `-Ppit-homecontrol` |

Both run on every pull request (`ci.yml`, job `mutation`) and weekly (`pitest.yml`). Pact consumer tests are tagged
`pact` and left out of PIT, which must never rewrite the committed pact files.

Expand to controllers once service coverage is solid.

### GitHub Actions pipeline

| Workflow | When | What it gates |
|---|---|---|
| `ci.yml` | PR + push | Backend `mvn verify` (JDK 25); frontend `npm ci` → lint → runtime audit → build; Docker image build; Lint (actionlint, hadolint, yamllint, ShellCheck); PIT on PRs, both scopes |
| `codeql.yml` | PR + push + weekly | Java and JavaScript, `security-and-quality` suite |
| `security-scan.yml` | weekly | OWASP Dependency-Check (CVSS ≥ 7) + npm audit |
| `pitest.yml` | weekly | Mutation testing |
| `dependabot.yml` | weekly | maven, npm, github-actions, docker |
| `dependabot-auto-merge.yml` | on PR | minor/patch only, and only when branch protection exists |
| `ci-failure-issue.yml` | on failure | Files one issue per failing scheduled workflow |

Docs-only diffs (`*.md`, `docs/**`) skip the expensive steps but still report green, via
step-level guards. Do **not** convert these to `paths-ignore`: a filtered-out workflow
never reports, and a required check that never reports blocks a PR permanently.

**Three constraints worth knowing before touching any of this:**

- **CodeQL does not upload to code scanning.** That needs Advanced Security on a private
  repo, which this account does not have (the alerts API returns 403). The analysis runs
  in full, writes SARIF to a file, and the job gates on it directly. Switching to native
  code scanning is a two-line change, documented in the workflow.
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

The short version, with the numbers measured on the current tree:

| Smell | Current state | Why it matters here |
|---|---|---|
| `any()` in `verify()` | 97 of 164 verify calls | How `stop()` shipped resolving config by alarm id — the test saw a pause happen, not who for |
| Coinciding ids in fixtures | `alarmId == userId == 1` | The other half of the same bug: passing the wrong id still worked |
| Class-wide `Strictness.LENIENT` | 3 classes, hiding 17 unused stubs | Switching them to `STRICT_STUBS` fails 17 of 26 tests |
| Not crossing the wire format | every alarm test builds objects in Java | Hid a five-month total outage of recurring alarms |

None of this is enforced by tooling yet, and the suite does not meet it everywhere —
saying so plainly is the point. Priority order for improvement work is in the standards
doc; the wake path leads, because it is what the app exists for and is currently the least
defended.

### Test naming conventions
- `AlarmServiceTest.java` — unit test, Mockito mocks
- `AlarmJsonContractTest.java` — request/response contract, real JSON through Jackson
- `*IT.java` — integration test, `@SpringBootTest`, run by Failsafe (34 today, on H2).

---

## Environment Variables

```
# Database
SPRING_DATASOURCE_URL=jdbc:postgresql://db:5432/liminal
SPRING_DATASOURCE_USERNAME=
SPRING_DATASOURCE_PASSWORD=

# JWT
JWT_SECRET=

# Sonos
SONOS_CLIENT_ID=
SONOS_CLIENT_SECRET=
SONOS_REDIRECT_URI=https://liminal.chrisjgregory.dev/api/auth/spotify/callback

# Spotify
SPOTIFY_CLIENT_ID=
SPOTIFY_CLIENT_SECRET=
SPOTIFY_REDIRECT_URI=https://liminal.chrisjgregory.dev/api/auth/spotify/callback

# Web Push
VAPID_PUBLIC_KEY=
VAPID_PRIVATE_KEY=
```

---

## Deployment

```bash
./mvnw clean package -DskipTests
docker-compose up -d
```

**docker-compose.yml:**
- `liminal-app` — Spring Boot (port 8080, bound to 127.0.0.1)
- `postgres` — PostgreSQL
- `cloudflare-tunnel` — routes `liminal.chrisjgregory.dev` → `liminal-app:8080`

---

## PWA

- `vite-plugin-pwa` — home screen icon, full screen, offline caching
- Must be installed via **Safari** on iOS
- Push notifications require iOS 16.4+ and home screen installation

---

## Roadmap

### V0.1 — Initial Release (current)
- Spring Boot + React PWA
- Multi-user with JWT auth
- Alarm scheduling — RECURRING (multi-day) + ONE_OFF
- Wake alarms — gradual volume ramp up
- Sleep button — gradual volume ramp down
- Independent wake/sleep service config (Classic FM or Spotify per context)
- Sonos multi-room device selection + group creation (speakers play in sync)
- Spotify Connect single device selection
- Classic FM streams (main, calm, movies)
- Stop + Snooze (9 min) with restart time display
- Push failure notifications (VAPID)
- Health check indicator
- Dockerised deployment with Cloudflare Tunnel
- Sonos OAuth flow working end-to-end with real hardware
- Session-based Sonos playback (create session → loadStreamUrl)
- Test Bench: multi-device select, volume control, ramp testing, pause
- 573 unit tests passing (at 2026-12-15; this line was 388 when V0.1 was written)

### V0.2 — Sonos Callbacks & Resilience — ⚠️ PARTIALLY BUILT

Callbacks are built. Ramp resilience landed on the **sleep** path only — the wake path
still has a bare loop with no per-step error handling and no push alert.

- **Sonos event callbacks** — subscribe to `playback` and `groupVolume` namespaces; Sonos pushes state changes to `POST /api/sonos/events/**`
  - `SonosCallbackController` — receives and verifies Sonos events (HTTPS, cryptographic secret)
  - `SonosEventService` — processes events, triggers recovery actions
  - Subscription management — subscribe per group on alarm fire, auto-renew (3-day expiry)
  - Register callback base URL in Sonos Developer Dashboard (one-time)
- **Ramp resilience** — individual volume steps catch errors and continue; ramp never silently dies
  - Failed step: log, skip, continue to next step
  - Playback dropped mid-ramp (detected via callback): attempt restart before continuing
  - 5+ consecutive step failures: fire push notification ("Alarm ramp struggling") but keep trying
  - Ramp continues until duration expires or alarm explicitly stopped
- **Test Bench ramp resilience** — abort after 10 consecutive errors (not critical path)

### V1 — Quartz Clustering
- Two Spring Boot instances, shared Postgres, `isClustered=true`
- Watchdog sidecar

### V2 — Philips Hue — ✅ BUILT
- Lights dim/brighten in sync with volume ramp
- `HueService` running in parallel with `PlaybackService`
- Delivered ahead of V1: `DuskLightFadeScheduler` pre-computes per-step Quartz jobs, and
  the light fade deliberately runs ~10 minutes past the music

### V3 — macOS Menu Bar
- Tauri app wrapping existing React frontend
- Menu bar icon: next alarm, quick toggle, full schedule on expand

### Deferred
- Per-alarm stream/playlist override (currently global config)
- Consul multi-machine leader election
- Apple Music support
- Spotify app registration + first OAuth connection

---

## What actually works end-to-end

"Built" and "working" have drifted apart in this repo, so they are tracked separately.
The list below is evidence-based — git history, config requirements, and code paths —
not a reading of the feature list.

### Verified working
- **Sonos** — OAuth, multi-room group creation, session-based Classic FM playback, volume
  control. 14 commits of iteration and the v0.1 notes claim real-hardware testing.
- **ONE_OFF alarms** — `date` and `wakeTime` deserialise cleanly, so this path was never
  affected by the bug below.
- **Sleep flow** — no day-of-week involvement; ramp, curves and Dusk fade are independent.
- **Auth, Test Bench, SSE** — exercised routinely in normal use.

### Never worked until 2026-08-27: recurring alarms
`frontend/src/constants.js` shipped `DAYS = ['Mon','Tue',…]` in the **initial release on
15 March 2026** and was not touched again until the fix. `Alarm.days` is a
`List<DayOfWeek>`, so Jackson rejected every one of those saves with a 400 that
`saveAlarm`'s `catch { console.error }` discarded. For five months the modal simply sat
there and no alarm was created.

**The exception is the important part.** Selecting *no* days sent `days: []`, which
deserialises fine — and `toCronDays([])` returns cron `"*"`. So the only recurring alarm
the UI could ever create was one that **fires every single day**, whatever days were
intended. If a recurring wake-up has seemed to work, that is why.

Both are now fixed (enum names on the wire; Save disabled with no days selected), but
**neither fix has been exercised against real hardware yet.**

### Never worked: Spotify
`/api/auth/spotify/callback` calls `resolveCurrentUserId()`, and a top-level browser
redirect from Spotify carries no JWT — so it always 500s. The Sonos flow works only
because it smuggles the user id through `state`. There are zero Spotify commits in the
history, consistent with it never having been connected.

### Never fired: push failure alerts
`notifyAlarmFailure`, `notifyPlaybackStopped` and `notifyTokenRefreshFailed` exist and
have **no callers anywhere in `src/main`**. `AlarmJob` still carries the `// TODO` where
the call belongs. Separately, `VAPID_PUBLIC_KEY` / `VAPID_PRIVATE_KEY` default to empty,
and `NotificationService.init()` logs *"VAPID keys not configured — push notifications
disabled"* and no-ops when they are.

So the safety net the design leans on has never operated. Worth knowing before trusting
silence as good news.

### Unverified: Philips Hue
Three commits, and it needs a bridge IP and app key entered through Settings. Nothing in
the repo shows whether it has run against a real bridge.

### And it all resets on restart
Whatever was working stopped at the next container restart until each alarm was re-saved
— see the warning under "Scheduler Logic".

---

## Known gaps (work to fix, not accepted debt)

Found by an architecture review on 2026-08-27 and verified against the source. Listed so
this file stops reading as more finished than the code is. Under the owner's rule that
behaviour is never a nit, **every row is a defect to fix, not debt to accept**; a row leaves
this table only when a PR fixes it with a test that fails without the fix. Severity is weighted by the
project's own bar: *could this make the alarm not play, with nobody told?*

| Gap | Where | Why it matters |
|---|---|---|
| **Alarms do not survive a restart** | no Quartz job store + no startup re-registration | A reboot cancels every alarm while the UI still shows them enabled |
| **Wake failures are silent** | `AlarmJob` — still a `// TODO` | `NotificationService`'s notify methods have no callers; the sleep path got the implementation, the wake path did not |
| **No HTTP timeouts on Sonos or Hue** | only `RestTemplateConfig` → Spotify has them | A hung call at wake time blocks the Quartz thread forever; the CB's slow-call threshold cannot help, as it only records calls that return |
| **Snooze does not silence the ramp** | `SchedulerService.snooze()` | The current ramp keeps playing and a second `AlarmJob` fires 9 min later on the same alarm |
| **JWT secret has a committed default** | `JwtService` / `application.yml` | No startup assertion that it differs from the default |
| **Retry backoff and jitter are inactive** | `application.yml` | `enable-exponential-backoff` / `enable-randomized-wait` are absent, so Resilience4j retries at a flat 500ms despite the config below suggesting otherwise |
| **Circuit breakers sit above libraries that swallow errors** | `hue-java-client`, `sonos-java-client` | They return `false`/`0` rather than throwing, so the CBs record success on failure and never open |
| **Login reports every failure as bad credentials** | `LoginScreen.jsx` | Server down, throttled (429) and wrong password all read "Invalid username or password". Every other screen now reports failures through `useNotify` (`frontend/src/notify`) — a failed action is a persistent red card, a failed background refresh a quiet amber one. The Test Bench keeps its own on-screen log. |

Two structural causes behind several of the above, worth fixing at the root:

- **JPA entities are used as the wire format.** `@RequestBody Alarm` and the whole-object
  config PUT caused the day-of-week break, the cross-user alarm creation, the Hue app key
  round-tripping through the browser, and lost-update races between settings saves.
- **Wake and sleep are two divergent ramp implementations**, and the safety-critical one is
  the weaker. `SleepService` has retry, verification and alerting; `AlarmJob` has a bare
  loop on a blocked Quartz thread.

---

## Current State

### External Services
- **Sonos**: App registered on Sonos Developer Dashboard. OAuth flow implemented and working.
- **Spotify**: OAuth flow implemented. Not yet connected (requires app registration + first OAuth handshake).

### What's Built (V0.1)
- [x] Spring Initializr project setup
- [x] Data model and JPA repositories (User, Alarm, PlaybackConfig, PushSubscription)
- [x] `PlaybackService` interface + `PlaybackSource` sealed interface
- [x] `SonosPlaybackService` (multi-room, Classic FM streams, retry, token refresh)
- [x] Sonos multi-room group creation (`ensureGrouped()` → `POST /households/{hhId}/groups/createGroup`)
- [x] Session-based Sonos playback (create session → `loadStreamUrl`)
- [x] `SpotifyPlaybackService` (single device, playlists, retry, token refresh)
- [x] Sonos OAuth flow + token management (`SonosOAuthService`)
- [x] Spotify OAuth flow + token management (`SpotifyOAuthService`)
- [x] `SchedulerService` with Quartz (cron + simple triggers, snooze, stop)
- [x] `AlarmService` — CRUD + scheduler integration
- [x] `PlaybackConfigService` — config CRUD, service toggles, device listing
- [x] `JwtService` + `JwtAuthenticationFilter` — stateless JWT auth
- [x] `UserService` — register, authenticate, auto-create default PlaybackConfig
- [x] `NotificationService` — Web Push / VAPID
- [x] All controllers (Auth, Alarm, PlaybackConfig, User, Notification)
- [x] React PWA frontend (Vite + vite-plugin-pwa)
- [x] All three main screens (Transitions, Alarms, Settings) + Login
- [x] Test Bench screen (dev-only: multi-device select, volume control, ramp testing, pause)
- [x] UI info/helper text on all buttons across all screens
- [x] Graceful error handling (JSON + HTML error parsing, per-endpoint try/catch)
- [x] Dockerised deployment with Cloudflare Tunnel
- [x] End-to-end tested with real Sonos hardware
- [x] GitHub Actions CI pipeline — see "Testing & CI" for the current, much larger set
- [x] unit tests passing (573 at 2026-12-15), JaCoCo 80% line/branch bundle gate met

### Also built since (was V0.2 / V2 on the roadmap)
- [x] **Sleep flow** — `SleepService`, `/api/sleep/**`, curve-based wind-down with bounded
      retry, playback verification polling and push alerts on failure
- [x] **Fade curves** — `LINEAR` and `LOGARITHMIC` (exponential decay), with a
      `DuskCurveGraph` preview in the UI
- [x] **Philips Hue** — `HueService`, `DuskLightFadeScheduler`, per-step Quartz jobs,
      `HueLightPicker`; lights fade with the sleep ramp and run ~10 min past the music
- [x] **Sonos event callbacks** — `SonosCallbackController` + `SonosEventService`,
      signature-verified, drives restart-on-drop
- [x] **SSE live updates** — `SseEmitterService`, `/api/events`, wake/sleep progress
- [x] **Chaos / fault injection** — `ChaosConfig`, `HueChaosConfig`, Test Bench controls
- [x] **Resilience4j** — circuit breakers on Sonos, Spotify and Hue; `@Retry` on Spotify

### What's Next
- [ ] **Quartz JDBC job store + startup reconciliation** — see the warning under
      "Scheduler Logic". Highest-value work outstanding.
- [ ] Wire up the wake-failure push notification (`AlarmJob` still has the `// TODO`)
- [ ] HTTP timeouts on the Sonos and Hue clients
- [x] Ownership checks on alarm mutations (`AlarmService`); `ChaosController` is `@Profile("!prod")`
- [ ] VAPID key generation + push notification testing on iOS
- [ ] Spotify app registration + first OAuth connection (blocked on the callback bug)

---

## Development

### Running locally
Port 8080 may be occupied by other Docker services. Use 8081 for local dev:

```bash
# Terminal 1 — Backend (port 8081)
./mvnw spring-boot:run -Dspring-boot.run.arguments=--server.port=8081

# Terminal 2 — Frontend (port 5173, proxies to 8081)
cd frontend && npm run dev
```

Open `http://localhost:5173`. Register a new user on first run (H2 is in-memory, resets on restart).

### Building frontend for production
```bash
cd frontend && npm run build
```
Outputs to `src/main/resources/static/` — served by Spring Boot directly.

### Environment
- Env vars loaded from `.env` (not committed)
- Vite proxy target configured in `frontend/vite.config.js`
- Test Bench tab only visible in dev mode (`npm run dev`)
