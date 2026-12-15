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
  JaCoCo merge and threshold check.
- **Frontend**: `npm ci` (strict, no `--legacy-peer-deps`), ESLint,
  `npm audit --omit=dev --audit-level=high`, `vite build`.
- **Docker**: the image is built on every PR (non-root user, HEALTHCHECK, pinned bases).
- **Lint**: actionlint, hadolint, yamllint (strict) and ShellCheck on every PR.
- **CodeQL**: `security-and-quality` for `java-kotlin` and
  `javascript-typescript`, gated on error-severity results.
- **Weekly**: OWASP Dependency-Check (fails at CVSS ≥ 7), npm audit, PIT.

Style, formatting, import order, and lint-rule violations are therefore not
useful findings. Logic, security, concurrency, and reliability are.

## Things that look wrong but are deliberate

- **`local-repo/` committed JARs** — see above.
- **CSRF disabled** (`SecurityConfig`) — correct for a stateless bearer-token
  API with no cookie auth.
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
  — there are zero `*IT.java` files. Failsafe runs and finds nothing. A green
  build does not mean integration tests passed.
- **"175 unit tests passing"** — there are 388. The 80% JaCoCo gate had been
  failing (0.74 line / 0.59 branch) and now genuinely passes; do not re-report
  it as broken, and do not lower it.
- **"Alarm endpoints are scoped to the authenticated user"** — only `GET
  /api/alarms` is. Every id-based mutation resolves by primary key alone, and
  `POST` takes the owner from the request body. Still open.
- **"Push notification on alarm failure"** — `NotificationService`'s failure
  methods have no callers; `AlarmJob` has a `// TODO` where the call belongs.
- **Retry with "exponential backoff and jitter"** — `application.yml` sets the
  multiplier and jitter factor but not `enable-exponential-backoff` /
  `enable-randomized-wait`, so Resilience4j ignores them and retries at a flat
  500ms.

## Known architectural debt

Reporting these again is fine if you can add a concrete failure scenario, but
they are known:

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
- **`ChaosController` ships in the production artifact** with no profile or role
  guard.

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
