# AGENTS.md

Context for an external AI reviewer (OpenAI Codex, or any agent honouring this
convention). `CLAUDE.md` is the project's design document; this file is about
*reviewing* the code, and where the two disagree, **this file is the accurate
one** — see "Where CLAUDE.md is aspirational" below.

## What this app is, and why severity is not ordinary here

Liminal is a scheduled wake-up and sleep app. It plays music on Sonos and
Philips Hue lights, ramping volume up in the morning and down at night. It was
built for a family member with specific health needs, runs unattended in a
Docker container on a Mac Mini, and is expected to work every single morning
with zero daily interaction.

That changes how findings should be weighted. **A silent failure at alarm time
is the worst possible outcome** — worse than a crash, because a crash is
visible. When judging severity, ask "could this make the 7am alarm not play,
with nobody told?" If yes, it is critical regardless of how narrow the trigger
looks. Conversely, cosmetic and style issues are low value here: they are
gated by ESLint in CI and are not worth spending findings on.

## Layout

Not a monorepo despite appearances — `pom.xml` is at the root:

```
pom.xml                     Spring Boot 3.5.x, Java 25
src/main/java/org/gregochr/liminal/
  controller/               REST layer
  service/                  business logic, Quartz jobs, external integrations
  model/  repository/       JPA entities and Spring Data interfaces
  config/                   security, JWT filter, RestTemplate, properties
src/main/resources/
  application.yml           default profile (H2, in-memory)
  application-prod.yml      Postgres; selected only by the Dockerfile ENTRYPOINT
  static/                   Vite build output, served by Spring Boot (generated)
frontend/                   React 19 + Vite PWA
local-repo/                 committed JARs for two first-party client libraries
```

`local-repo/` is deliberate: `sonos-java-client` and `hue-java-client` are the
author's own libraries, served from a `file://` Maven repository declared in
`pom.xml` rather than published to Central. They are excluded from Dependabot
(it cannot see versions there) but *are* scanned by OWASP Dependency-Check.

## What CI already enforces — don't spend findings here

- **Backend**: `./mvnw clean verify` — compile, Surefire unit tests, Failsafe,
  JaCoCo merge and threshold check (bundle rule plus a per-class floor), ArchUnit rules and dependency analysis.
- **Frontend**: `npm ci` (strict, no `--legacy-peer-deps`), ESLint,
  `npm audit --omit=dev --audit-level=high`, `vite build`.
- **Docker**: the image is built on every PR (non-root user, HEALTHCHECK, pinned bases).
- **Lint**: actionlint, hadolint, yamllint (strict) and ShellCheck on every PR.
- **CodeQL**: `security-and-quality` for `java-kotlin` and
  `javascript-typescript`, gated on error-severity results.
- **PIT** on every PR and weekly: `service.*` at 70 (DEFAULTS), `homecontrol.*` and `session.*` at 85 (STRONGER).
- **Weekly**: OWASP Dependency-Check (fails at CVSS ≥ 7), npm audit.

Style, formatting, import order, and lint-rule violations are therefore not
useful findings. Logic, security, concurrency, and reliability are.

## Things that look wrong but are deliberate

- **`-XX:+UseCompactObjectHeaders`** (JEP 519, owner 2026-12-16) is in the Dockerfile's `ENTRYPOINT`, the Surefire and
  Failsafe `argLine` (after JaCoCo's) and PIT's `jvmArgs`, so the tests run as production does. Keep it in the image, not in
  `docker-compose.yml`. There is no AppCDS or AOT cache; one would have to be created with the same flag or the JVM ignores it.
  CI's Docker job checks the flag on the built image.

- **`local-repo/` committed JARs** — see above.
- **CSRF disabled** (`SecurityConfig`) — correct for a stateless bearer-token
  API: the token is in localStorage and sent in the `Authorization` header, there is no cookie or session
  authentication, and the OAuth callbacks are protected by `state`. Two scanners flag it, both with the owner's
  approval of 2026-12-15: CodeQL (`java/spring-disabled-csrf-protection`), accepted in
  `.github/codeql-accepted.json`, and SpotBugs (`SPRING_CSRF_PROTECTION_DISABLED`), excluded in
  `build-config/spotbugs-exclude.xml`. `StatelessAuthIT` guards the premise (no `Set-Cookie`, no `HttpSession`, no
  unauthenticated write); if it fails, turn CSRF back on and remove both entries.
- **`upload: false` on CodeQL** — GitHub code scanning needs Advanced Security
  on a private repo, which this repo does not have. The analysis runs in full
  and the workflow gates on the SARIF directly. See the comment in
  `.github/workflows/codeql.yml`.
- **`SleepService.executeWithBoundedRetry` is hand-rolled** rather than
  Resilience4j `@Retry` — it bounds total retry time to a fraction of the step
  interval, which R4j cannot express.
- **Dusk fade steps swallow errors** — a failed Hue step must never block the
  music ramp.

## Where CLAUDE.md is aspirational, not descriptive

Verified against the source as of 2026-08-27. Do **not** treat these as
implemented, and do not accept CLAUDE.md as evidence that a defect is not real:

- **"On startup … register Quartz CronTrigger jobs"** — no such code exists.
  There is no `ApplicationRunner`/`@PostConstruct` that reschedules alarms, and
  Quartz has no JDBC job store configured, so it uses the in-memory RAMJobStore.
  Alarms exist only in the running JVM's scheduler.
- **"Integration tests — `@SpringBootTest` against Postgres via Testcontainers"**
  — there are 34 `*IT.java` tests, and they run against **H2**, not Postgres; Testcontainers
  is not a dependency (it was unused and removed).
  Measured 2026-12-15: 573 unit tests, 34 integration tests, 62 frontend tests.
- **Coverage.** The JaCoCo gate is a bundle rule (80% lines and branches) plus a per-class
  floor (0.21 / 0.00), with all controllers and more excluded; the bundle measures 83.7% / 80.1%,
  and 30 of 71 classes are below the per-class standard (95% lines / 90% branches). PIT scores
  70% on `service.*` (829 mutations) with a threshold of 70; `homecontrol.*` has its own threshold of 85.
  These gates are being ratcheted up to the standard; do not report them as broken, and never suggest lowering them.
- **Alarm ownership** is enforced in `AlarmService` (fixed in #49-#83); an earlier
  version of this file listed it as open.
- **"Push notification on alarm failure"** — `NotificationService`'s failure
  methods have no callers; `AlarmJob` has a `// TODO` where the call belongs.
- **Retry with "exponential backoff and jitter"** — `application.yml` sets the
  multiplier and jitter factor but not `enable-exponential-backoff` /
  `enable-randomized-wait`, so Resilience4j ignores them and retries at a flat
  500ms.

## Known architectural defects (to fix, not accepted)

These are not accepted debt. The owner's rule (2026-12-08) is that behaviour is never a
nit, so each one is work to fix. Reporting one again is fine if you add a concrete failure
scenario; a fix PR is expected to remove its entry:

- **Wake and sleep are two divergent ramp implementations.** `AlarmJob` blocks a
  Quartz worker thread with integer steps, no retry, no verification and no
  failure alerting; `SleepService` has its own executor, curve-based scheduling,
  bounded retry, verification polling and notifications. The safety-critical
  path (wake) is the less resilient of the two.
- **JPA entities are used as the wire format.** `@RequestBody Alarm` and the
  whole-config PUT are the direct cause of several defects, including
  mass-assignment and lost-update races.
- **Runtime state lives in `ConcurrentHashMap`s** (`activeAlarms`,
  `pendingSnoozes`, `activeSleepSessions`) coordinated by `containsKey` checks
  with unguarded `put`s between them, and lost entirely on restart.
- **Client libraries swallow failures.** `hue-java-client` catches everything and
  returns `false`; `sonos-java-client` returns `0`/`false` on read errors. So the
  Resilience4j circuit breakers above them frequently record success on failure.
- **HTTP timeouts are configured for Spotify only.** The Sonos and Hue clients
  build their own HTTP clients with no timeouts.

## Merge rules and standards

The bar is home-control's (see `CLAUDE.md`, "Engineering standards"). A PR merges only
with CI green, SonarCloud at zero open issues (once the project exists), Codex 👍 on the
exact head commit and no unresolved threads. Never lower a threshold or add a suppression
or exclusion without the owner's say-so. Behaviour is never a nit: a finding that could
change what the user sees, or whether an alarm fires, is fixed in its PR. Pure style and
naming nits go into `docs/NITS.md`. Every PR adds a `changelog.d/YYYYMMDD-<slug>.md` entry.
The repo is public (2026-12-15), so branch protection and required checks are available; the
owner enables them once the new checks exist. Until then these rules are enforced by the merger.

## Review output

Prioritised P0/P1/P2 findings with `file:line` references. For each: the claim
in one sentence, then a concrete failure scenario (inputs or state → wrong
behaviour). Prefer five verified findings to twenty speculative ones — verify
against the source before reporting, and say so when you could not.

## Conventions

- Conventional commits (`feat:`, `fix:`, `chore:`, `docs:`).
- Never commit `.env`, or anything under `src/main/resources/static/`
  (generated by `npm run build`).
- Build on JDK 25 (the pom, CI and the Dockerfile all use it). Lombok before 1.18.38
  does not support JDK 23+ — on an unsupported pair the build fails with ~100
  "cannot find symbol: variable log" errors, which are annotation processing
  silently not running, not broken source. Spring Boot 3.5.x manages a new enough Lombok.
- Third-party GitHub Actions are pinned to a full commit SHA with the version in a trailing
  comment; Dependabot keeps them current. Docker base images are pinned by version and digest.
