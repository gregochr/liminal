# Security fix plan

> **Status (2026-10-09): items 1–10 all fixed.** Kept as the record of what was wrong, how
> exploitable each was, and why each fix took the shape it did.
>
> | Item | Fixed in |
> |---|---|
> | 1. Any account could control any other's alarms | #49 |
> | 2. Fault injection live in production | #50 |
> | 3. Committed JWT secret that failed open | #51 |
> | 4. Long-lived tokens in the query string | #52 |
> | 5. Credentials and hashes on the wire | #81 |
> | 6. OAuth `state` not verified | #82 |
> | 7. No brute-force protection on login | #83 |
> | 8. Sonos callbacks replayable | #83 |
> | 9. No input validation | #81 |
> | 10. H2 console `permitAll` | #50 |
>
> **Two things these fixes did not cover, and a reader should not assume:**
>
> - A distributed login attack across many IPs defeats item 7's throttling, which is
>   throttling rather than a guarantee.
> - The SSE ticket, login counters and Sonos sequence marks are all held in memory, so each
>   resets on restart and is per-node. V1 Quartz clustering will need shared state for all
>   three.
>
> **Remaining known debt, tracked but not security items:** eleven pre-existing
> `java/log-injection` findings in the CodeQL baseline. `LogSafe` (added in #83) is the tool
> to retire them and drop the baseline below 13.

The security items held back from `defect-fix-plan.md`, which deliberately excluded them:
they are a different kind of work needing a different review. Same working rules as that
plan — one item per PR, tests that fail without the fix, no lowering of gates.

Every item below was re-verified against `main` on 2026-08-27, after the seven reliability
defects landed.

## Threat model, stated plainly

This is a multi-user app on the public internet — `liminal.chrisjgregory.dev` via a
Cloudflare Tunnel — with open registration. So the realistic attacker is **anyone who can
reach the hostname and create an account**, not a privileged insider.

That matters for ordering. An account is free, so anything reachable by "any authenticated
user" is effectively public, and the usual "but they'd need a login" mitigation is worth
nothing here.

The consequence to weigh is the same one the reliability work used: **someone's alarm not
going off, or going off wrongly, without anyone being told.** A data leak is bad; an
attacker silently disabling a health-critical wake-up is worse.

---

## 1. Any account can control any other account's alarms — **critical**

`AlarmController` calls `resolveCurrentUserId()` in exactly one place, `GET /api/alarms`
(line 30). Every id-based mutation — `PUT /{id}`, `DELETE /{id}`, `PATCH /{id}/enabled`,
`POST /{id}/snooze`, `DELETE /{id}/snooze`, `POST /{id}/stop` — takes the path id straight
to a repository lookup with no ownership check.

`POST /api/alarms` is the mirror image: it never sets the owner from the principal, and
`Alarm.user` is `nullable=false`, so the caller **must** supply a user in the body — and can
supply anyone's.

Register an account, walk the integer id space, and you can disable, delete, retime or stop
every alarm in the system, or create one on someone else's speakers.

- Resolve ownership in the service layer, not per-controller-method — a helper each
  controller must remember to call is what produced this.
- `createAlarm` takes the owner from the principal and ignores any user in the body.
- A wrong-owner request must 404, not 403: 403 confirms the id exists.
- Tests: for every id-based endpoint, a second user's alarm must be untouchable. This is
  the one place a parameterised test over the endpoint list is worth more than six
  near-identical ones.

## 2. Fault injection is live in production — **critical**

`ChaosController` (`/api/test-bench/chaos/**`) has no `@Profile`, no `@PreAuthorize`, no role
check. It falls under `SecurityConfig`'s `/api/**` → `authenticated()`, and registration is
open.

`kill-token`, `network-blackout`, `drop-playback`, `block-callbacks`, `hue/bridge-unreachable`
— any account can call them and sabotage live alarms. The frontend hides the tab by comparing
the username against two hardcoded strings, which is decoration.

Rated critical rather than high because it is a *deliberate* alarm-breaking switch exposed to
the internet, in the app whose entire purpose is that alarms do not break.

- `@Profile("dev")` on the controller and its chaos config beans, so the endpoints do not
  exist in the production context at all. Preferable to a role check: absent beats guarded.
- Keep the Test Bench working in dev.
- Test: the bean must be absent under the prod profile.

## 3. A committed JWT secret that fails open — **high**

`JwtService` and `application.yml` both default to
`default-dev-secret-that-is-at-least-32-bytes-long`, which is in git. `docker-compose.yml`
passes `JWT_SECRET: ${JWT_SECRET}` with no compose-level default, so a missing `.env` entry
yields an empty value rather than a loud failure.

The principal is just the user id, so anyone who knows the secret can mint a token for any
user. Combined with item 1, that is unauthenticated control of everyone's alarms.

- Fail closed at startup under the prod profile: refuse to boot on the default or a short
  secret. A health-critical app that will not start is far better than one running with a
  published key.
- Keep a dev default so local work needs no setup.

## 4. Long-lived tokens in the query string — **high**

`JwtAuthenticationFilter` falls back to `request.getParameter("token")` for **every**
request, not just the SSE endpoint that motivated it. Tokens live 7 days and land in
Cloudflare and Tomcat access logs, browser history, and `Referer` headers.

- Restrict the fallback to the SSE path at minimum.
- Better: a short-lived single-use ticket exchanged for the stream, so a leaked URL is worth
  seconds rather than a week. Worth the extra work given the logs are outside our control.

## 5. Credentials and hashes on the wire — **medium**

`User.passwordHash` has no `@JsonIgnore`, and `Alarm.user` is serialised whole, so an alarm
response carries the owner's bcrypt hash. Lazy loading and `open-in-view: false` mean this
probably throws rather than leaks today — which is luck, not design, and it becomes a live
leak the moment a fetch type changes.

`PlaybackConfig.hueAppKey` is returned by `GET /api/config` and prefilled into a Settings
input. The OAuth refresh tokens beside it are `@JsonIgnore`d; the Hue key was missed.

- `@JsonIgnore` on `passwordHash` and `hueAppKey`, and keep `Alarm.user` off the wire.
- Same root cause as defect #7: entities used as the wire format.

## 6. OAuth `state` is not verified — **medium**

`AuthController.spotifyLogin` generates a random `state` and discards it; the callback
accepts whatever comes back. The Sonos flow encodes the user id in `state` and trusts it, so
anyone with a valid Sonos auth code can overwrite **another user's** refresh token — after
which their alarms fail, silently until item 7 of the reliability plan notifies them.

- Sign the state (HMAC) or hold it server-side against the session, and verify on callback.

## 7. No brute-force protection on login — **medium**

`POST /api/auth/login` has no rate limit, lockout or backoff. BCrypt slows guessing; it does
not stop sustained credential stuffing against an internet-exposed endpoint.

- Per-username and per-IP throttling with a short lockout.

## 8. Sonos callbacks can be replayed — **medium**

`SonosCallbackController` verifies the signature (good, and the only necessarily-public POST)
but never tracks `X-Sonos-Event-Seq-Id`, so a captured valid event can be replayed to drive
recovery actions repeatedly.

- Track the last-seen sequence id per group and reject non-increasing ones.

## 9. No input validation — **medium**

Zero `jakarta.validation` annotations in the codebase. `startVolume`, `targetVolume` and
`rampDurationMinutes` accept negatives, zero and absurd values. `targetVolume: 10000` on a
speaker beside someone's bed is a safety question, not a data-quality one.

- `@Valid` plus `@Min`/`@Max` on the alarm request, and a bean-validation error handler.

## 10. H2 console is `permitAll` — **low**

`SecurityConfig` permits `/h2-console/**` unconditionally with CSRF disabled and
`frameOptions sameOrigin`. `application-prod.yml` disables the console, so this is mitigated
in practice — but the permit rule stays in the filter chain regardless of profile.

- Remove it, or guard it by profile alongside item 2.

---

## Order

1, 2 and 3 first: they are individually sufficient to take over every account's alarms, and
1 and 3 compound each other. Then 4 and 5 to stop credentials leaking. Then 6–9. 10 rides
along with 2.
