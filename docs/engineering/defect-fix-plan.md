# Defect fix plan

> **Status: all seven defects fixed** (2026-08-27). Every characterisation test has
> been inverted and renamed. Kept as the record of what was wrong and why each fix took
> the shape it did.

Sequenced work for after the test-hardening phases land. The hardened suite is the
regression net these fixes are made against — that is the whole reason the tests came first.

**Do not start this until the `any()`/`lenient()` phases are complete** (see
`test-hardening-prompts.md`). Fixing production against a suite that verifies with wildcards
is how the `stop()` defect shipped in the first place.

---

## The trap in this plan

Three tests currently **assert behaviour that is wrong on purpose**. They were written during
test hardening to characterise defects rather than fix them, so the suite would be honest
about what the code does today.

That means **fixing the defect will turn those tests red — by design.** The failure is the
signal working, not a regression.

The danger is obvious once stated: someone sees a red test after a fix, and "repairs" the
test to match the old behaviour. That silently reverts the fix while leaving it looking done.
So for each defect below, the plan names the test and states what it must *become*.

| Test | Currently asserts | After the fix it must assert |
|---|---|---|
| ~~`AlarmJobTest.rampVolume_rangeExceedsDuration…`~~ | ✅ **fixed** — inverted and renamed to `…spreadsTheRemainderInsteadOfDumpingItOnTheFinalStep` | |
| `SleepServiceTest.stopSleep_duringOpeningNetworkCallsIsUndoneByRampReinsertingState` | `sleep:stopped` with `reason=complete` — the ramp ran to completion despite the Stop | the ramp exits early; **no** `reason=complete` event is emitted |
| ~~`SleepServiceTest.runSleepRamp_userStopLeaks…`~~ | ✅ **fixed** — inverted and renamed to `…deregistersSonosRampContextOnUserStop` | |
| ~~`PlaybackConfigServiceTest.updateConfig_wipesHueBridgeIpWhenOmitted`~~ | ✅ **fixed** — inverted and renamed to `…keepsHueBridgeIpWhenOmitted` | |
| ~~`PlaybackConfigServiceTest.updateConfig_wipesWakeStreamIdWhenOmitted`~~ | ✅ **fixed** — inverted and renamed to `…keepsWakeStreamIdWhenOmitted` | |

Rename each test when you invert it — the current names describe the bug
(`...IsUndoneByRampReinsertingState`) and would be actively misleading once fixed.

---

## Where the regression net is thin

The hardened suite catches the *intended* change well. Its value on this plan, though, is
catching **unintended ripple effects** — and there is one place where it structurally cannot,
which happens to be exactly where fix #1 lands.

**`org.quartz.Scheduler` is `@Mock`ed** in both `SchedulerServiceTest` and
`DuskLightFadeSchedulerTest`. So switching to a JDBC job store changes nothing those tests can
observe: every one stays green while production behaviour changes fundamentally. Verified, not
assumed — the mocks are at `SchedulerServiceTest:38` and `DuskLightFadeSchedulerTest:32`.

Three concrete ripples that a mocked `Scheduler` will not surface. Each needs a deliberate
check during fix #1, and they are the argument for that fix carrying the repo's first
integration test rather than more unit tests.

**The Hue bridge credential gets written to the database.**
`DuskLightFadeScheduler` puts `config.getHueAppKey()` into the `JobDataMap`
(`DuskLightFadeScheduler.java:83`). Under the in-memory RAMJobStore that lives only in RAM.
Under a JDBC store Quartz serialises the map into `QRTZ_JOB_DETAILS.JOB_DATA`, so a
credential that is currently transient becomes plaintext at rest — as a side effect of fixing
alarm persistence, in a change whose PR title says nothing about secrets. Decide deliberately:
store a reference and re-read the key at execution time, or accept it and say so.

**Pending snoozes start surviving restarts.** A snooze is a one-shot Quartz job nine minutes
out (`SchedulerService.java:98`). Today a restart discards it. With a JDBC store it persists
and fires whenever the app comes back — potentially hours later, long after the morning it
belonged to. That is a behaviour change nobody asked for; it needs either a misfire policy or
explicit cleanup on startup.

**Per-step Hue fade jobs become database writes.** A Dusk fade schedules one Quartz job per
step across `musicDurationMinutes + 10` minutes, with a floor of 500ms between steps
(`DuskLightFadeStepCalculator:31`). That is fine as in-memory objects and materially different
as insert/delete churn against Postgres on every sleep session.

Everywhere else the net is genuinely good — 0.88 line / 0.85 branch. The exception worth
remembering is that **every controller and `SecurityConfig` are excluded from coverage
measurement entirely** (see `pom.xml`), so a ripple that reaches the REST or auth layer is
unmeasured. Fixes #2 and #4 touch services the controllers call straight into.

---

## Order

Sequenced by *could this make the alarm not play, with nobody told?* — not by effort.
Each is its own PR.

### 1. Alarms do not survive a restart — **highest value**

No Quartz job store is configured, so it uses the in-memory RAMJobStore, and nothing
re-registers alarms on startup. A container restart cancels every alarm while Postgres still
holds the rows and the UI still lists them as enabled.

- Set `spring.quartz.job-store-type=jdbc` and let Spring Boot create the Quartz tables
  (`spring.quartz.jdbc.initialize-schema`), Postgres in prod and H2 in dev.
- Add a startup reconciliation pass — an `ApplicationRunner` or
  `@EventListener(ApplicationReadyEvent.class)` — that reads every enabled alarm and calls
  the existing `scheduleAlarm`. It must be idempotent: with a JDBC store the triggers may
  already be there.
- **New tests, not characterisations.** An integration test is the honest way to cover this:
  start the context, assert triggers exist for enabled alarms, restart, assert they are still
  there. This is the natural moment to write the repo's first `*IT.java` — Failsafe and
  Testcontainers are wired and currently run against zero files.
- V1 clustering needs the JDBC store anyway, so this is owed twice.

### 2. Wake failures are silent

`AlarmJob` catches everything around the wake flow and logs. The `// TODO: send push
notification via NotificationService` is still there, and `notifyAlarmFailure`,
`notifyPlaybackStopped` and `notifyTokenRefreshFailed` have no callers anywhere in
`src/main`.

- Inject `NotificationService` into `AlarmJob` and call `notifyAlarmFailure` from the catch.
- Note `NotificationService.init()` disables itself when the VAPID keys are blank, so this is
  only half the job: generate the keys and set `VAPID_PUBLIC_KEY` / `VAPID_PRIVATE_KEY`, or
  the call will no-op exactly when it matters.
- Assert the notification is sent on the failure path, and that a normal ramp sends none.

### 3. No HTTP timeouts on Sonos or Hue

The configured `RestTemplate` (10s connect / 30s read) is injected only into the Spotify
services. The Sonos client bean comes from the library's autoconfiguration and builds a bare
`new RestTemplate()`; the Hue client builds a fresh `HttpClient` per call. Both have infinite
timeouts, so a hung call at wake time blocks the Quartz worker thread indefinitely — and the
circuit breaker's slow-call threshold cannot help, because it only records calls that return.

- Override the `SonosClient` bean with one built on the timeout-configured `RestTemplate`.
- Give the Hue client an explicit `connectTimeout` and per-request timeout.
- While here: `HueService` and `HueFadeStepJob` build a new client per call — worth reusing.

### 4. Snooze does not silence the ramp

`snooze()` schedules a one-shot job and emits SSE, but never calls `clearActive` and never
pauses playback. The current ramp keeps playing, and nine minutes later a second `AlarmJob`
starts on the same alarm — volume snaps back to `startVolume` and two loops write to the same
map key and the same speaker.

- Pause playback and clear the active ramp in `snooze()`.
- Clear `pendingSnoozes` when the snooze job actually fires. Today only `cancelSnooze` removes
  it, so the second snooze of a morning returns 409 while the alarm is ringing.

### 5. The two sleep races

Both are characterised by tests already — see the table above. Fix together, since they are
the same underlying problem: presence in a `ConcurrentHashMap` used as a cancellation signal
with unguarded writes in between.

- Replace the `containsKey`/`put` pattern with a per-session object carrying an atomic
  cancelled flag, or use `compute`-based transitions so the check and the write are one step.
- Call `deregisterRamp` and `unsubscribeAll` on every exit path, not just normal completion —
  a `finally` block is the obvious home.

### 6. The wake ramp's final-step jump

`rampVolume` floors `volumePerStep` and dumps the remainder on the final step, so a 10%→60%
ramp over 30 minutes sits at 39% at minute 29 and then moves 21 points at once. Characterised
by the `AlarmJobTest` test above.

- Distribute the remainder across steps rather than saving it for last.
- Lowest of the six on ordering only because the alarm *does* still reach target volume — it
  is a bad experience, not a silent failure. Worth fixing when touching `AlarmJob` for #2.

---

### 7. Partial config saves silently wipe fields

`PlaybackConfigService.updateConfig` overwrites `hueBridgeIp` and `wakeStreamId`
unconditionally, unlike the null-guarded fields beside them. A save that omits either — a
stale Settings screen, or a screen that only edits Hue rooms — clears the stored value with
no warning. Clearing `wakeStreamId` removes the wake-up stream selection, so this is a
reliability defect, not only a data one.

Found during Phase 4 test hardening, not in the original review, and characterised by the two
tests above.

- Null-guard both fields to match their neighbours, or move the endpoint to a partial-update
  DTO so "absent" and "explicitly null" stop being the same thing. The DTO route is the real
  fix and is the same root cause as the structural item below — entities used as the wire
  format.

---

## Not in this plan

Security items — alarm ownership checks, the unguarded `ChaosController`, the committed JWT
default, the JWT in the SSE query string — are real and tracked in CLAUDE.md's "Known gaps",
but they are a different kind of work with a different review need. They deserve their own
sequence rather than being mixed into reliability fixes.

Same for the structural items: JPA entities as the wire format, and the two divergent ramp
implementations. Those are refactors, and refactoring is exactly what the hardened suite now
makes safe — but they should follow the defect fixes, not precede them.

---

## Rules for every fix in this plan

1. **One defect, one PR.** These are individually reviewable and individually revertable.
2. **Invert the characterisation test in the same PR as its fix**, and rename it. A fix whose
   test still describes the bug is not finished.
3. **Coverage only goes up.** Currently 0.88 line / 0.85 branch against an 0.80 gate.
4. **Do not weaken a hardened test to make a fix pass.** If a fix breaks a pinned assertion
   that is not in the table above, that is the regression net doing its job — understand it
   before changing anything.
