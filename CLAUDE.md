# Liminal — CLAUDE.md

## Project Overview

Liminal is a scheduled wake-up and sleep application that plays music on smart speakers, gradually ramping the volume up (wake) or down (sleep). Built initially for a family member with specific health needs — reliability and zero daily interaction are essential requirements.

The name reflects the app's purpose: *liminal* describes the threshold state between sleeping and waking.

**URL:** `liminal.chrisjgregory.dev`  
**Java package:** `org.gregochr.liminal`

---

## Tech Stack

| Layer | Technology |
|-------|-----------|
| Backend | Java 17 / Spring Boot 3 |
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
│   └── PlaybackConfig.java             # Spring bean wiring
├── controller/
│   ├── AlarmController.java            # CRUD + snooze/stop endpoints
│   ├── PlaybackConfigController.java   # Device and stream/playlist config
│   ├── AuthController.java             # JWT login/register + Spotify OAuth
│   └── UserController.java            # /api/users/me
├── model/
│   ├── User.java
│   ├── Role.java                       # ADMIN, USER
│   ├── Alarm.java
│   ├── AlarmType.java                  # RECURRING, ONE_OFF
│   ├── PlaybackDevice.java
│   └── PlaybackConfig.java
├── repository/
│   ├── UserRepository.java
│   ├── AlarmRepository.java
│   └── PlaybackConfigRepository.java
├── service/
│   ├── AlarmService.java               # Alarm CRUD + Quartz job management
│   ├── SchedulerService.java           # Quartz job execution — calls PlaybackService
│   ├── PlaybackService.java            # Interface (sealed PlaybackSource)
│   ├── SonosPlaybackService.java       # Sonos Cloud API — supports multi-room
│   ├── SpotifyPlaybackService.java     # Spotify Connect — single device
│   ├── NotificationService.java        # Web Push via VAPID
│   └── UserService.java
└── LiminalApplication.java
```

---

## REST API

All endpoints require JWT. Alarm and config endpoints are scoped to the authenticated user.

### Auth & Users
- `POST /api/auth/register`
- `POST /api/auth/login` — returns JWT
- `GET  /api/users/me`
- `GET  /api/auth/spotify/login` — initiate Spotify OAuth
- `GET  /api/auth/spotify/callback` — Spotify OAuth callback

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

### Config
- `GET  /api/config`
- `PUT  /api/config`
- `PATCH /api/config/services/sonos` — body: `{ "enabled": true/false }` — toggle Sonos on/off
- `PATCH /api/config/services/spotify` — body: `{ "enabled": true/false }` — toggle Spotify on/off; 409 if enabling but not yet connected
- `GET  /api/config/devices` — returns all available Sonos rooms and Spotify Connect devices

### Health
- `GET /actuator/health` — used by frontend health indicator and watchdog sidecar

---

## Snooze Behaviour

- **Duplicate prevention**: `SchedulerService` tracks pending snooze job keys per alarm. Returns 409 if one already exists.
- **UI state**: Snooze and Stop buttons are disabled while a request is in-flight (re-enabled on response), preventing double-taps.
- **Restart time**: Server returns exact Quartz scheduled fire time. UI displays "Restarting in 9 min (hh:mm am/pm)".

---

## Scheduler Logic

1. On startup and alarm create/update, register Quartz `CronTrigger` jobs
2. At `wakeTime`, Quartz fires the job
3. Job resolves the user's `PlaybackConfig` to determine service, source, and device(s)
4. `PlaybackService.startPlayback()` called with resolved `PlaybackSource` and device list
5. Volume ramp loop: increment volume every N minutes until `targetVolume`
6. `ONE_OFF` alarms: set `enabled = false` after firing (keep for history)
7. `RECURRING` alarms: fire on matching days of week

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

**Spotify retry** — `@Retry(name="spotify")` applied to `startPlayback`, `setVolume`, `pause`, `getVolume`, `getAvailableDevices`. Config: max 3 attempts, 500ms base wait, exponential×2, ±20% jitter. Replaces the hand-rolled `executeWithRetry` method (removed). `IllegalArgumentException` and `IllegalStateException` are not retried (coding errors, not transient failures).

**Hue programmatic CB** (`HueFadeStepJob`) — Quartz jobs run outside Spring AOP proxy, so annotations don't apply. `CircuitBreakerRegistry` is injected via `@Autowired`, and each bridge call is wrapped in `cb.executeRunnable(...)`. `CallNotPermittedException` is caught and logged separately — a skipped step is logged at WARN; the loop continues to the next grouped-light ID.

**`SleepService.executeWithBoundedRetry`** — catches `CallNotPermittedException` before the generic `Exception` handler. When the CB is open, returns `false` immediately (no retry delay wasted, no budget consumed).

**What Resilience4j does NOT replace:**
- `SleepService.executeWithBoundedRetry` — budget-ratio retry (retry time bounded to 75% of step interval) — unique timing constraint, kept hand-rolled
- Consecutive-error counter + push notification threshold — application-level logic, not an R4j concept
- Playback verification polling — intentional health check, not a retry
- Sonos token cache (`ConcurrentHashMap<String, CachedToken>`) — R4j has no token-cache concept
- Dusk fade step error swallowing — Hue steps must never block the sleep flow regardless of CB state

### Retry & Verification
- Retry failed Spotify API calls: Resilience4j `@Retry(name="spotify")` — exponential backoff with jitter, max 3 attempts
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
- **Unit tests** — service layer tested in isolation with Mockito; no Spring context loaded
- **Integration tests** — `@SpringBootTest` slices against a real Postgres instance via Testcontainers
- **Coverage gate** — JaCoCo enforces 80% line and branch coverage; build fails below threshold
- **Mutation testing** — PIT (Pitest) scoped to `org.gregochr.liminal.service` initially; quality signal, not a hard gate

### Maven plugins
| Plugin | Purpose |
|--------|---------|
| `maven-surefire-plugin` | Runs unit tests (`*Test.java`), excludes integration tests |
| `maven-failsafe-plugin` | Runs integration tests (`*IT.java`) in `verify` phase |
| `jacoco-maven-plugin` | Coverage report + 80% line/branch gate on `verify` |
| `pitest-maven` | Mutation testing scoped to service layer |

### Test dependencies
| Dependency | Scope | Purpose |
|---|---|---|
| `spring-boot-starter-test` | test | JUnit 5, Mockito, AssertJ, MockMvc |
| `testcontainers` (BOM) | test | Container lifecycle management |
| `testcontainers:postgresql` | test | Real Postgres for integration tests |
| `testcontainers:junit-jupiter` | test | `@Testcontainers` + `@Container` annotations |

### Coverage thresholds (JaCoCo)
```xml
<limit>
  <counter>LINE</counter>
  <value>COVEREDRATIO</value>
  <minimum>0.80</minimum>
</limit>
<limit>
  <counter>BRANCH</counter>
  <value>COVEREDRATIO</value>
  <minimum>0.80</minimum>
</limit>
```

Excluded from coverage: `LiminalApplication.java`, `model/*`, `repository/*` (JPA boilerplate).

### PIT scope
Initially scoped to service layer only — fast enough for CI:
```xml
<targetClasses>
  <param>org.gregochr.liminal.service.*</param>
</targetClasses>
```

Expand to controllers once service coverage is solid.

### GitHub Actions pipeline
Workflow file: `.github/workflows/ci.yml`

```
push / PR to main
  └── build
        ├── compile
        ├── unit tests (surefire) + JaCoCo
        ├── integration tests (failsafe + Testcontainers)
        ├── JaCoCo coverage gate (80%)
        └── PIT mutation report (artifact, not gate)
```

- JaCoCo HTML report uploaded as build artifact on every run
- PIT HTML report uploaded as build artifact on every run
- Build fails on coverage breach or any test failure
- Testcontainers pulls `postgres:16-alpine` — no external DB needed in CI

### Test naming conventions
- `AlarmServiceTest.java` — unit test, Mockito mocks
- `AlarmControllerIT.java` — integration test, `@SpringBootTest` + Testcontainers
- `PlaybackConfigIT.java` — integration test for config + OAuth flows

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
- 175 unit tests passing

### V0.2 — Sonos Callbacks & Resilience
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

### V2 — Philips Hue
- Lights dim/brighten in sync with volume ramp
- `HueService` running in parallel with `PlaybackService`

### V3 — macOS Menu Bar
- Tauri app wrapping existing React frontend
- Menu bar icon: next alarm, quick toggle, full schedule on expand

### Deferred
- Per-alarm stream/playlist override (currently global config)
- Consul multi-machine leader election
- Apple Music support
- Spotify app registration + first OAuth connection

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
- [x] GitHub Actions CI pipeline (surefire + failsafe + JaCoCo + PIT)
- [x] 175 unit tests passing, JaCoCo 80% coverage gate met

### What's Next (V0.2)
- [ ] Sonos event callbacks (subscribe per group, receive push state changes)
- [ ] Ramp resilience (per-step error handling, restart on playback drop, push alerts)
- [ ] VAPID key generation + push notification testing on iOS
- [ ] Spotify app registration + first OAuth connection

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
