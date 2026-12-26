# AGENTS.md

Context for an external AI reviewer (OpenAI Codex, or any agent honouring this
convention). `CLAUDE.md` is the project's design document; this file is about
*reviewing* the code. Neither is evidence that a defect is not real: check the
source.

## What this app is, and why severity is not ordinary here

Liminal is a scheduled wake-up and sleep app. It plays music on Sonos and
fades Philips Hue lights, up in the morning and down at night, by asking
home-control's `sonos-service` and `hue-service` to do it. It was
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
pom.xml                     Spring Boot 4.2.x, Java 25
src/main/java/org/gregochr/liminal/
  controller/               REST layer
  service/                  alarms and Quartz, settings, live events, push, the engine's adapter
  session/                  the sleep and wake engine
  homecontrol/              clients and event followers of the home-control services
  model/  repository/       JPA entities and Spring Data interfaces
  config/  properties/      security, JWT filter, wiring; typed configuration
src/main/resources/
  application.yml           default profile (H2, in-memory)
  application-prod.yml      Postgres; selected by the Dockerfile ENTRYPOINT and compose
  static/                   Vite build output, served by Spring Boot (generated)
frontend/                   React 19 + Vite PWA
pacts/external/             what liminal expects of home-control, written by the pact tests
```

The specification is `docs/STEP-9G.md` in the public repository `gregochr/home-control`.

## Threat model

The app is on the public internet with open registration, so an account is free:
anything "any signed-in user" can do is public, and "they would need a login" is no
mitigation. Every id from a request must be looked up together with its owner, and
another user's alarm is a 404, never a 403, which would confirm that it exists.
Somebody silently switching off a wake-up is worse than a data leak.

## What CI already enforces — don't spend findings here

- **Backend**: `./mvnw clean verify` — compile, Surefire unit tests, Failsafe,
  JaCoCo merge and threshold check (95% lines / 90% branches, bundle and per class), Checkstyle, SpotBugs with
  FindSecBugs, ArchUnit rules and dependency analysis.
- **Frontend**: `npm ci` (strict, no `--legacy-peer-deps`), ESLint, Vitest with coverage floors per file,
  `npm audit --omit=dev --audit-level=high`, `vite build`.
- **Docker**: the image is built on every PR (non-root user, HEALTHCHECK, pinned bases).
- **Lint**: actionlint, hadolint, yamllint (strict) and ShellCheck on every PR.
- **CodeQL**: `security-and-quality` for `java-kotlin` and
  `javascript-typescript`, gated on error-severity results.
- **PIT** on every PR and weekly, in parts: `service.alarm`, the rest of `service`, `controller` with `config`,
  `homecontrol`, and `session` in eight parts, each at 85 (STRONGER).
- **SonarCloud**: scan and quality gate, with both coverage reports.
- **Weekly, and on dependency changes**: OWASP Dependency-Check (fails at CVSS ≥ 7), npm audit.

Style, formatting, import order, and lint-rule violations are therefore not
useful findings. Logic, security, concurrency, and reliability are.

## Things that look wrong but are deliberate

- **`-XX:+UseCompactObjectHeaders`** (JEP 519, owner 2026-12-16) is in the Dockerfile's `ENTRYPOINT`, the Surefire and
  Failsafe `argLine` (after JaCoCo's) and PIT's `jvmArgs`, so the tests run as production does. Keep it in the image, not in
  `docker-compose.yml`. There is no AppCDS or AOT cache; one would have to be created with the same flag or the JVM ignores it.
  CI's Docker job checks the flag on the built image.

- **No circuit breaker, and no retry library.** A breaker that opens at alarm time is a
  silent failure. The engine tries again itself, within limits, after settling what
  the last call came to.
- **CSRF disabled** (`SecurityConfig`) — correct for a stateless bearer-token
  API: the token is in localStorage and sent in the `Authorization` header, and there is no cookie or session
  authentication. Two scanners flag it, both with the owner's
  approval of 2026-12-15: CodeQL (`java/spring-disabled-csrf-protection`), accepted in
  `.github/codeql-accepted.json`, and SpotBugs (`SPRING_CSRF_PROTECTION_DISABLED`), excluded in
  `build-config/spotbugs-exclude.xml`. `StatelessAuthIT` guards the premise (no `Set-Cookie`, no `HttpSession`, no
  unauthenticated write); if it fails, turn CSRF back on and remove both entries.
- **`upload: false` on CodeQL** — set up while the repository was private, where code
  scanning needs Advanced Security. The analysis runs in full and the workflow gates
  on the SARIF directly. See the comment in `.github/workflows/codeql.yml`.
- **A stream ticket can be used more than once** within its 60 seconds. It opens the event stream and nothing else.
  The web app asks for a new one whenever it reconnects (`frontend/src/sse.js`).
- **A database that is down or slow lets a signed token through** (`SignedInUsers`), so that Stop still works. Only a
  definite answer, no such user or another username, refuses it. See `CLAUDE.md`, "When the database is down".
- **The login throttle counts per address, never per username alone**, so nobody can
  lock somebody else out of their own alarms. The address is the connection's, or Cloudflare's `CF-Connecting-IP` when
  the tunnel is the connection (`ClientAddresses`); forwarded headers are not used for it.
- **A failed light never stops the music, and the reverse.** They are separate on purpose.
- **An alarm that cannot be read still fires**, with the user id kept in its Quartz job.

## Known gaps

They are listed in `CLAUDE.md`, "Known gaps", with what the move to home-control closed
and why. They are not accepted debt: reporting one again is fine if you add a concrete
failure scenario, and a fix removes its row. The coverage and PIT gates are at home-control's
standard; never suggest lowering them.

## Merge rules and standards

The bar is home-control's (see `CLAUDE.md`, "Engineering standards"). A PR merges only
with CI green, SonarCloud at zero open issues, Codex 👍 on the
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
  silently not running, not broken source. Spring Boot 4.2.x manages a new enough Lombok.
- Third-party GitHub Actions are pinned to a full commit SHA with the version in a trailing
  comment; Dependabot keeps them current. Docker base images are pinned by version and digest.
