# Remaining defects plan

> **Status (2026-10-09): opened.** The four items here are what survived the reliability
> plan (`defect-fix-plan.md`, all 7 fixed) and the security plan (`security-fix-plan.md`,
> all 10 fixed). None of them was in either sequence — they were found by the August
> architecture review, recorded in CLAUDE.md's "Known gaps", and then never scheduled.

Re-verified against `78a6e3c` on 2026-10-09 by executing the build and reading the
source, not carried forward on trust from the August review.

Same working rules as the two plans before it:

1. **One defect, one PR.** Individually reviewable, individually revertable.
2. **A test that fails without the fix.** State in the PR body which test fails on
   unmodified `main`. If none does, the fix is not covered.
3. **Never lower a gate.** JaCoCo is 80% line / 80% branch. Add tests instead.
4. **Read `test-standards.md` first.** It is binding, not advisory.

---

## 1. No timezone is set anywhere — **high, and the only remaining silent-wrong-time failure**

A 07:00 alarm fires at 08:00 local through British Summer Time. Nothing logs or notifies,
because from the JVM's point of view it fired exactly on time, so the logs, the health
check and the new wake-failure notification all stay quiet.

Verified today:

- No `TZ` in `Dockerfile` or `docker-compose.yml`. The runtime image is
  `eclipse-temurin:25-jre-alpine`, which defaults to UTC.
- `SchedulerService.buildCronTrigger()` builds `"0 %d %d ? * %s"` with no
  `.inTimeZone(...)`.
- `SchedulerService.buildOneOffTrigger()` uses `ZoneId.systemDefault()`, which is that
  same UTC.

The fix is an explicit `liminal.timezone` property applied to both trigger builders, with
`TZ` set in Docker as well so log timestamps read local. **The property is the fix and
`TZ` is cosmetic.** Relying on the container environment alone means a later deployment
change silently moves every alarm in the system — the same class of invisible failure as
the bug.

### The trap that makes this fix silently not work in production

Quartz now uses a JDBC job store, so triggers persist. **Every trigger in a deployed
database was built in UTC.** The startup reconciliation pass was deliberately written to
be idempotent, which means that if it skips alarms whose trigger already exists, a
deployed instance keeps its stale UTC triggers forever and this fix does nothing where it
matters.

So reconciliation probably has to *rebuild* rather than skip — decided deliberately, and
without destroying pending snoozes (one-shot jobs in a different trigger group) or
weakening `withMisfireHandlingInstructionDoNothing()`, which exists so a missed 07:00
alarm is never blasted out at 09:00.

### Tests

Assert on the **computed next fire time** via `Trigger.getFireTimeAfter(...)`, not on the
cron expression string. A test that checks the string contains a timezone proves nothing
about when Quartz fires. Cover a RECURRING 07:00 alarm inside BST and inside GMT, and a
ONE_OFF inside BST.

### Fixed in #87 (open, not merged)

`liminal.timezone` (`SchedulingProperties`, env `LIMINAL_TIMEZONE`, default `Europe/London`),
typed as a `ZoneId` so a bad value fails startup. Applied via `.inTimeZone(...)` on cron
triggers and in place of `systemDefault()` for one-offs. `TZ` is set in Docker as cosmetic
only, with comments saying so. 513 unit + 10 integration tests, gate untouched, CI green.

**The reconciliation trap turned out not to apply.** `AlarmReconciler` calls `scheduleAlarm`
for every enabled alarm, and `scheduleAlarm` already does `checkExists` → `deleteJob` →
`scheduleJob`. So it rebuilds rather than skips, and the first boot after deploy replaces
every stale UTC trigger. "Idempotent" in its javadoc means no duplicates, not no-op. Snoozes
live in a different job and group (`snooze-<id>` / `snooze`) so the rebuild does not touch
them. Pinned by two integration tests: a planted stale UTC trigger is replaced with a London
one, and a snooze still counting down survives startup reconcile.

Dusk fade is unaffected — `startFade` uses `Instant.now()` and the step calculator only adds
millisecond offsets, so no zone appears in that path.

### DST changeover behaviour — established, was recorded as untested

Probed directly against Quartz 2.5.2 `CronExpression` with the London zone, which is the
same mechanism `.inTimeZone()` uses. Using 2027 (spring forward 28 Mar, fall back 31 Oct):

| Alarm | Behaviour |
|---|---|
| 07:00 weekdays, either side of spring forward | Correct — fires 07:00 local, `+01:00`. The realistic wake time is safe |
| 01:30 daily, spring-forward day | **Silently skipped.** Next fire jumps from 27 Mar to 29 Mar — 01:30 does not exist on 28 Mar, so that morning has no alarm |
| 01:30 daily, fall-back day | Fires **once**, at the second 01:30 (`01:30Z`). No double fire |
| 02:30 daily, spring-forward day | Correct — 02:30 exists after the jump |

So there is no double-fire hazard, and the only residual defect is that **an alarm set
between 01:00 and 01:59 does not fire at all on spring-forward morning** — once a year,
silently. Not worth blocking #87 for: it is pre-existing, it does not affect any plausible
wake time, and the fix would be a deliberate choice about what "01:30 on a day without an
01:30" should mean. Recorded rather than left as an unknown.

### Worth a reviewer's eye in #87

`pom.xml` now pins both surefire and failsafe JVMs to `-Duser.timezone=UTC`, matching the
production container. It is a build-wide test-environment change, and it is the right one:
this machine is in London, so the bug was invisible here, and the integration test needs a
deterministic zone. Setting the zone inside the test instead corrupted the `LocalTime`
round-trip through H2 (alarm times read an hour off), which is why it is pinned at the JVM
level.

---

## 2. Retry backoff and jitter are inactive, and the docs describe them as working

`application.yml:94-105` sets `exponential-backoff-multiplier: 2` and
`randomized-wait-factor: 0.2`, but Resilience4j ignores both unless
`enable-exponential-backoff: true` and `enable-randomized-wait: true` are also present —
and they are not. The Spotify retry is three attempts at a flat 500ms.

Two lines of YAML. It is on this list rather than dismissed as trivial because CLAUDE.md
documents exponential backoff with jitter as a feature, so the next person to reason about
retry behaviour reasons from something untrue.

### Tests

The honest test is on the **Resilience4j configuration itself** — resolve the `spotify`
retry config from the registry and assert the interval function actually produces
increasing, jittered waits. Asserting "three attempts happened" passes both before and
after the fix and is therefore worthless here. Jitter makes exact values untestable, so
assert bounds: attempt *n*'s wait must exceed attempt *n−1*'s, within the ±20% band.

Also correct the CLAUDE.md caveat once the behaviour matches the claim.

---

## 3. Circuit breakers sit above libraries that swallow errors — **worse than first recorded**

The August review recorded this as a metrics problem: breakers record success on failure
and never open, so the `CallNotPermittedException` handlers written to catch them are
unreachable. Re-verification today found a **user-visible consequence**, and corrected one
detail of the original finding.

### What is actually true (verified 2026-10-09)

**Sonos — read methods only.** `SonosClient.startStream`, `setVolume` and `pause` return
`void` and do throw, so the breaker *does* see write failures. The original finding was
too broad. But `getVolume` and `isPlaying` each carry an internal
`catch (java.lang.Exception)` — confirmed from the bytecode exception tables in
`sonos-java-client` 0.1.1 — and return `0` / `false`.

**Hue — every call.** `HueService.setBrightness` and `setOn` receive `ok == false` from
`hue-java-client` 1.0.2, log a warning, and return normally. The enclosing
`@CircuitBreaker(name = "hue")` records a success.

### The consequence that raises the severity

`SleepService.verifyPlayback` (line ~446) treats `isPlaying() == false` as "playback
dropped". It emits `playback:dropped` to the UI and **calls `startPlayback`**.

So a transient Sonos API error during a sleep ramp is indistinguishable from the speaker
genuinely stopping, and the recovery path fires: **the music audibly restarts** at
whatever volume the ramp has reached, for someone who is trying to fall asleep. The
breaker meanwhile recorded a success and will never open.

The inverse path fails safe, for the record: `startSleep` (line ~228) skips
`startPlayback` when `isPlaying()` returns true, and an error returns `false`, so an error
there causes a start rather than a silent no-op.

### How to fix it

Translate a swallowed failure into an exception *inside* the breaker boundary so the
breaker records it — then catch at the call site, because the existing contract that a
missed Hue step must never interrupt the sleep flow still holds. Getting that boundary
right is the whole job: throwing without catching turns a cosmetic light failure into a
broken sleep ramp, which is worse than the defect.

For `isPlaying` specifically, a three-state result (playing / not playing / unknown) is
worth considering over a boolean, so "unknown" stops triggering recovery.

### Tests

An error from the client must open the breaker after the configured threshold, and
`verifyPlayback` must **not** restart playback when the check errored rather than
genuinely returning "stopped". That second test is the one that matters.

---

## 4. The frontend swallows every failure into the console

32 `console.error` sites across `frontend/src`; only `LoginScreen.jsx` holds any
user-visible error state.

Not cosmetic. This is the defect that hid a total outage: from the 15 March 2026 release
until 27 August, every recurring alarm save failed with a 400 and the modal simply sat
there, because `saveAlarm`'s catch block only called `console.error`. Five months, and one
visible message would have caught it on day one.

Live today: Sonos is down, the user taps the moon to start Sleep, nothing visible happens,
and they go to bed assuming the fade is running. The backend now pushes a notification
when a *wake* alarm fails; the sleep and settings paths are still silent.

One shared mechanism — a context provider plus a hook — with all 32 sites routed through
it. Not per-screen error state, and no new UI dependency. A failed action must read
differently from a failed background refresh; blocking the screen because a device-list
refresh failed would be worse than the current silence.

### This one needs a test harness first

**There is no frontend test runner at all** — no Vitest, no Jest, no test files, nothing
in `package.json` beyond `dev` / `build` / `lint` / `preview`. So this lands as two PRs:
the harness (Vitest + Testing Library, wired into `ci.yml`, with smoke tests so it is
demonstrably running), then the error surface on top.

The harness ships with real tests deliberately. This repo already has a cautionary case of
Failsafe and Testcontainers being fully configured and running against **zero** `*IT.java`
files for months while the build reported green.

Tests must drive the failure through a screen, not assert that a toast component renders
in isolation. Minimum: the Sleep start path and the alarm save path.

---

## 5. The doc pass — closes this plan

**Do this once, after all four fixes above have landed. Not incrementally as each merges.**

CLAUDE.md is currently stale in the opposite direction from August: it was ahead of the code
and described defects as working features, and it is now behind the code and describes fixed
defects as open. Specifically, as of `78a6e3c` it still carries:

- a `### ⚠️ Alarms do not survive a restart` section, fixed in #41
- a "Known gaps" table of eleven entries, **seven of which are fixed** (#41, #42, #43/#44,
  #45, #49, #50, #51)
- test counts and coverage figures from before the hardening phases

Four Known gaps entries are still true and should be all that survives: the timezone, the
inactive retry flags, the breakers above error-swallowing reads, and the frontend's missing
error surface — i.e. exactly items 1–4 of this plan, so after they land the section reduces
to the structural causes alone.

AGENTS.md needs the same pass, for the reason it was written: so an external review spends
its findings on real defects instead of re-deriving that the docs are wrong, and so it does
not accept a stale doc as evidence that a genuine bug is deliberate.

On the pass: re-measure every number quoted rather than carrying it forward. The August
review found the coverage gate silently failing at 74%/59% while this repo's own docs claimed
it was met, which is the precedent for not trusting a quoted figure.

### Why one pass and not seven

Three partial passes leave the file wrong in between and cost three reviews. A single pass
after the batch is cheaper and is never half-true. The cost of a stale file here is not
tidiness: it is what a reviewer, human or AI, reads as ground truth, and a "Known gaps" table
listing fixed defects as open invites the next session to re-fix them, or to accept a real
regression as a known gap.

---

## Fixed in #86 + #88 (open, not merged) — item 4

**#86** adds the harness: Vitest, jsdom, Testing Library, `npm test`, and a Test step in
`ci.yml`'s frontend job. `vitest.config.js` is separate from `vite.config.js` so the PWA
plugin never runs under test, and `passWithNoTests: false` means an empty run fails — which
is the point, given this repo's history of wired-up-but-empty test machinery.

**#88** is stacked on #86 (base `test/frontend-harness`), so **merge #86 first.** It adds
`frontend/src/notify/` — provider, `useNotify`, `describeError` — mounted above `App`.
Failed actions are persistent cards with a one-line consequence ("Sleep has not started. The
volume will not fade."); failed background refreshes are quiet, grouped, self-clearing
notices that never block the screen. Errors read as words, not HTTP codes. 62 tests, lint
clean with no `eslint-disable` added — it removed one that was already in `App.jsx`.

All 32 sites now surface. The actual split, verified against `main`, is **not** what this
plan's brief assumed: `sse.js` 10, `SettingsScreen` 12, `TransitionsScreen` 4,
`AlarmsScreen` 3, `App` 3. `TestBench`, `LoginScreen` and `api.js` have **none**.

The brief also described the app as a dark PWA, which is wrong and was corrected against the
source: `styles.css` is a light warm cream theme (`--bg: #F7F4F0`, `--accent: #C4A882` tan).
Only the Sleep card (`--sleep: #4A5568`) and the Stop button are dark or red. CLAUDE.md's "UI
Structure" section describes one dark card and one amber label, and the brief generalised
those into a whole theme — worth noting for the doc pass, since that section reads as more
dark-themed than the app is.

---

## The Sonos outage found while fixing these — fixed in #92 and #91

**Sonos playback was completely non-functional on `main`.** Not degraded: every call failed
before reaching the network. Sonos is the app's only working playback path, since Spotify has
never been connected, so the app could not play anything at all.

```
isPlaying   -> java.lang.IncompatibleClassChangeError: Class org.springframework.http.HttpHeaders
               does not implement the requested interface org.springframework.util.MultiValueMap
getVolume   -> java.lang.IncompatibleClassChangeError  (same)
pause       -> java.lang.IncompatibleClassChangeError  (same)
getDevices  -> java.lang.IncompatibleClassChangeError  (same)
```

**Cause.** Dependabot #20 bumped `spring-boot-starter-parent` 3.3.5 → 4.1.1. Spring Framework 7
removed `HttpHeaders implements MultiValueMap<String,String>` — on 7.0.9 it is
`implements java.io.Serializable` only. The vendored `sonos-java-client` 0.1.1 is compiled
against Spring 6 and its bytecode calls `HttpEntity.<init>(Lorg/springframework/util/MultiValueMap;)V`
passing an `HttpHeaders`. That link no longer resolves.

### Why nothing caught it

Three independent safety nets all missed, and each failure is worth keeping:

1. **CI could not see it.** Every Sonos test mocks `SonosClient`, so 513 tests passed against
   a client incapable of making an HTTP call. The suite had no test that exercised the real
   client even once.
2. **The failure notification did not fire.** `IncompatibleClassChangeError` is an `Error`,
   not an `Exception`, and both ramp handlers caught `Exception`. So `notifyAlarmFailure` was
   never called and no `wake:failed` event was sent.
3. **The alarm was recorded as having fired anyway.** The `finally` block runs for an `Error`
   too, so a `ONE_OFF` alarm still got `enabled = false`.

Net effect: the alarm does not play, nobody is told, and the record says it fired. That is
precisely the failure this project exists to prevent, reached by a dependency bump that CI
waved through as green.

### The fixes

**#92 — downgrade to Spring Boot 3.5.16.** The newest 3.x, so nearly all security patching is
kept while staying on Spring Framework 6. Includes migrating 20 `tools.jackson` usages across
12 files back to `com.fasterxml.jackson`, since Boot 4 brought Jackson 3.

`.github/dependabot.yml` now ignores semver-major bumps of `spring-boot-starter-parent`, with
a comment on what it protects. **Do not lift that ignore** until the Sonos library is rebuilt.

**`SonosClientLinkageIT`** is the test CI was missing: it builds a *real* `SonosClient` and
asserts the failure is a `ConnectException` and specifically **not** a `LinkageError`. Six
methods covered. On `main` before the fix: 6 run, 6 failed. No Docker, no Spring context, no
external network.

**#91 — both ramp handlers now catch `Throwable`.** Independent of the downgrade, and the more
durable half: no linkage error from any dependency can bypass the only notification the user
gets. Four tests, all of which error when the handler is narrowed back to `Exception`. The
sleep failure path had no test at all before this — nothing asserted `sleep:failed` is ever
emitted.

### Held: see `offline-resilience-plan.md`

**The decompile below is no longer the recommended next step.** The argument for it was that
re-deriving the OAuth flow and the HMAC callback-signature verification from scratch would
risk a security defect, so preserving the exact behaviour was safer.

That argument does not apply to a local control path. With no cloud there is no OAuth client,
and with local GENA events there is no internet-facing callback endpoint — so there is nothing
to authenticate and `SonosSignatureVerifier` becomes unnecessary rather than needing to be
reproduced. Going local dissolves this debt instead of requiring the rebuild.

Held pending Phase 0 of `offline-resilience-plan.md`, which establishes whether local control
is viable on the actual hardware. The rest of this section stands as the record of why the
debt exists.

### The real fix is not available

**There is no `sonos-java-client` source.** No repo under the `gregochr` GitHub account (only
`hue-java-client` is there), and nothing on disk. It exists solely as a prebuilt jar in
`local-repo/org/gregochr/sonos-java-client/0.1.1/`.

So Boot 4 is blocked by an unbuildable dependency, which makes this the highest-value piece of
technical debt in the project: it pins the whole application to a maintenance-branch Spring.
The options are to recover the source, rebuild it from the jar, or reimplement the client in
the app — it is a thin REST wrapper, and #90 already reimplemented two of its methods.

### Latent trap for whoever revisits this

The Dockerfile compiles with `eclipse-temurin:25-jdk-alpine` while the pom targets Java 17.
Downgrading Boot also downgrades the managed Lombok, and Lombok before 1.18.38 fails on JDK
23+ with around a hundred bogus "cannot find symbol: variable log" errors — annotation
processing silently not running rather than broken source. Boot 3.5.16 happens to manage
Lombok 1.18.46, so this is fine today. A downgrade to any older 3.x would not be.

---

## Found while fixing these — not in the original four

Three defects surfaced by the work above. None is in scope for the PR that found it.

### LoginScreen reports the new login throttle as a wrong password — **new, caused by #83**

`LoginScreen` shows "Invalid username or password" for every failure, including the server
being down and, now, the **429 from `LoginThrottleService`**. So a throttled user is told
their credentials are wrong when they are not, and retrying is exactly the wrong response —
it extends the lockout. Security item 7 created this when it added the 429; nothing updated
the one screen that renders the result.

`LoginScreen` holds its own inline error and was not among the 32 `console.error` sites, so
the error-surface work did not touch it. Small fix, real confusion, and it lands on the
screen a locked-out user is staring at.

### `handleNotificationToggle` fails silently when permission is denied

The toggle stays visually on when notification permission is denied or unsupported. Same
class as the 32 — an invisible failure — but a distinct code path, and it is on the
**failure-alert safety net itself**: the user believes they have enabled the alerts that tell
them an alarm did not fire. Compounds the VAPID keys still being unset.

### CI tests on Node 20 while the image builds on Node 26

`ci.yml` pins `node-version: '20'`; the Dockerfile uses `node:26-alpine` (Dependabot bumped
the image in #6 and could not see the workflow pin). So the frontend is tested on one major
version and shipped from another. Surfaced concretely here: Node 25+ ships a global
`localStorage` stub that shadows jsdom's, which `src/test/setup.js` now works around — a
difference that exists between the two versions in use.

---

## Not in this plan

The three structural items — JPA entities as the wire format, the two divergent ramp
implementations, and in-process state blocking V1 clustering — are refactors, and
refactoring is what the hardened suite now makes safe. They should follow these four.

The DTO work is the one with a queue behind it: four separate fixes (`@JsonIgnore`, owner
from the principal, a `WRITE_ONLY` field, two null guards) have now each patched a symptom
of that single cause.
