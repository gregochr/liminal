# Test Standards — Liminal Backend

Adapted from the goldenhour repo's `docs/engineering/test-improvement-standards.md`.
Same philosophy, same code smells; the examples and priorities are Liminal's own.

## Philosophy

Tests exist to protect features, not to hit coverage targets. A test that passes when
the feature is broken is worse than no test at all — it creates false confidence.

Liminal raises the stakes on that. This app wakes someone whose mornings depend on it,
unattended, with no daily interaction. **A silent failure at alarm time is the worst
possible outcome** — worse than a crash, because a crash is visible. When judging whether
a test is worth writing, ask: *would this catch an alarm that does not play, with nobody
told?*

Read this before making any test changes.

---

## The three questions every test must answer

1. **What specific behaviour is being tested?** — One test, one behaviour. Not "the
   scheduler works" but "a 10%→60% ramp over 30 minutes reaches 60% on the final step,
   not 39%".

2. **What exact inputs produce what exact outputs?** — Specific values, not `any()`. If
   you are testing a ramp boundary, use the boundary, one below and one above.

3. **What breaks if this test fails?** — If you cannot answer this, the test is not
   protecting a feature.

---

## Code smells to eliminate

Counts below were measured on the tree as of 2026-08-27. They are not hypothetical.

### 1. `any()` in `verify()` calls — **97 of 164 verify calls**

```java
// BAD — confirms a pause happened, not who it happened for
verify(sonosPlaybackService).pause(any(), any());

// GOOD — the owning user is the behaviour under test
verify(configRepository).findByUserId(42L);
verify(configRepository, never()).findByUserId(7L);
verify(sonosPlaybackService).pause(eq(List.of("player-1")), any());
```

This is not a style preference. `SchedulerService.stop()` shipped calling
`findByUserId(alarmId)` — an alarm id where a user id belongs — so Stop cleared the ramp
state while the music kept playing. The test verified that a pause was *reached*. It could
not see that it was reached for the wrong user.

Reserve `any()` for arguments genuinely irrelevant to the assertion (a callback, a
timestamp). Reach for `ArgumentCaptor` when you want to assert on a compound object.

### 2. Fixtures where ids coincide

```java
// BAD — alarmId and userId are both 1, so passing the wrong one still works
WakeRampState state = new WakeRampState(1L, 1L, 10, 60, 0, 30, 30);
when(configRepository.findByUserId(1L)).thenReturn(Optional.of(config));

// GOOD — a mix-up now fails
service.markActive(7L, new WakeRampState(7L, 42L, 10, 60, 0, 30, 30));
when(configRepository.findByUserId(42L)).thenReturn(Optional.of(config));
```

This is the second half of the `stop()` story. Two independent safety nets — the verify
and the fixture — had the same hole. Give every entity in a fixture a distinct id.

### 3. Class-wide strictness relaxation — **3 classes, masking 17 unused stubs**

```java
// BAD — switches off unused-stub detection for the entire file
@MockitoSettings(strictness = Strictness.LENIENT)
class HueServiceTest { ... }
```

`HueServiceTest`, `HueFadeStepJobTest` and `DuskLightFadeSchedulerTest` all set this.
Switching them to `STRICT_STUBS` fails **17 of 26 tests** with
`UnnecessaryStubbingException` — so the leniency is hiding `@BeforeEach` stubs that most
tests in those classes never exercise. That is a sign the setup is doing work the tests do
not need, not that the tests are subtle.

If Mockito says a stub is unnecessary, either:
- **delete the stub** — the code path does not need it, or
- **fix the test** — it is not exercising the path you think it is.

If one stub is legitimately shared and only conditionally used, mark *that stub*
`lenient()` and say why in a comment. Do not disable the check for the file.

### 4. `any()` in `when()` stubs where the input is knowable

```java
// BAD — returns config for any user, so a wrong-user lookup still succeeds
when(configRepository.findByUserId(any())).thenReturn(Optional.of(config));

// GOOD — only the owning user resolves
when(configRepository.findByUserId(42L)).thenReturn(Optional.of(config));
```

A stub that accepts anything cannot fail when the wrong thing is passed.

### 5. Not crossing the boundary the caller actually crosses

```java
// BAD — builds the entity in Java, never touching the wire format
Alarm alarm = Alarm.builder().days(List.of(DayOfWeek.MONDAY)).build();
controller.createAlarm(alarm);

// GOOD — the payload the browser actually posts
mapper.readValue("""
    {"alarmType":"RECURRING","days":["MONDAY"],"wakeTime":"07:30", ...}
    """, Alarm.class);
```

Every alarm test built its objects in Java. None crossed JSON. That blind spot hid a
**total outage of recurring alarms for five months**: the UI sent `["Mon"]` into a
`List<DayOfWeek>`, Jackson rejected every save with a 400, and the frontend discarded the
error into `console.error`.

A controller test that calls the method directly is not an API test. See
`AlarmJsonContractTest` for the pattern to follow for anything binding from a request body.

### 6. Missing boundary tests

Every threshold in ramp and fade logic deserves a test at the boundary, one below, and one
above — the arithmetic is where silent wrongness lives.

```java
@Test void rampReachesTargetOnFinalStep() { ... }
@Test void rampOfZeroMinutesDoesNotDivideByZero() { ... }
@Test void rampWhereRangeExceedsMinutesDistributesRemainder() { ... }
```

`AlarmJob`'s integer division currently floors `volumePerStep` and dumps the remainder on
the last step: 10%→60% over 30 min sits at 39% at minute 29, then jumps 21 points in one
command. A boundary test on the final step would have caught it.

---

## What good tests look like here

### Ramp arithmetic and fade curves

Pure functions with no mocks. Assert the whole schedule, not a sampled point.

```java
@Test
void logarithmicFadeReachesZeroAtFullDuration() {
    List<FadeStep> steps = FadeCurve.LOGARITHMIC.buildSchedule(40, 25);

    assertThat(steps).isNotEmpty();
    assertThat(steps.get(0).volume()).isEqualTo(40);
    assertThat(steps.get(steps.size() - 1).volume()).isZero();
    assertThat(steps).isSortedAccordingTo(comparing(FadeStep::volume).reversed());
}
```

### Scheduling and cron mapping

Assert the produced expression, and cover the empty case explicitly — it is a live trap.

```java
@Test
void emptyDaysProducesEveryDayCron() {
    // Documents a real hazard: an empty day list becomes "*", so a RECURRING
    // alarm with no days selected fires every morning.
    assertThat(service.toCronDays(List.of())).isEqualTo("*");
}
```

### State transitions (snooze, stop, active tracking)

Assert the state *after* the transition, including what should have been cleared.

```java
@Test
void snoozeFiringClearsPendingSnoozeSoASecondSnoozeIsAccepted() { ... }
```

### External clients

Assert the request as well as the response handling — wrong endpoint and wrong body are
both silent failures at 07:00.

---

## Process for each test class

1. **Read the class under test first** — understand what it does before touching tests.
2. **List every strictness relaxation** — for each, determine whether the stub is needed.
   Delete it, or restructure the test to exercise it, then remove the relaxation.
3. **List every `any()` in `verify()`** — replace with `eq(...)`, literals, or
   `ArgumentCaptor` and assert specific content.
4. **List every `any()` in `when()`** — replace with specific values where the expected
   input is knowable from the test context.
5. **Check the fixtures for coinciding ids** — give each entity a distinct one.
6. **Identify missing boundary tests** — for every threshold, add boundary, below, above.
7. **Run the full suite** — everything must still pass.

---

## Priority order for test improvement work

Highest feature-protection value first. The wake path leads because it is the one the app
exists for, and it is currently the *least* defended.

1. **`AlarmJobTest`** (27 `any(`) — the wake ramp. No per-step error handling, no retry, no
   verification in the code under test; the tests should at minimum pin the arithmetic and
   the failure paths.
2. **`SchedulerServiceTest`** (25 `any(`) — trigger construction, snooze state, stop.
   Already proved it can hide a live defect.
3. **`SleepServiceTest`** (45 `any(`) — largest surface. Bounded retry, verification
   polling, and the stop/resurrection race deserve explicit tests.
4. **`HueServiceTest` / `HueFadeStepJobTest` / `DuskLightFadeSchedulerTest`** — remove the
   class-wide leniency and fix the 17 unnecessary stubs it hides.
5. **`PlaybackConfigServiceTest`** (31 `any(`) — the whole-object PUT and its lost-update
   behaviour.
6. **Controller tests** — currently excluded from coverage entirely, and none cross JSON.

---

## What NOT to do

- Do not raise coverage with tests that assert nothing meaningful (a constructor setting a
  field). The 80% gate measures lines executed, not behaviour asserted — PIT is the check
  on whether assertions mean anything.
- Do not lower the coverage gate. It only goes up.
- Do not add `@Disabled` tests — fix them or delete them.
- Do not use `Thread.sleep()` — inject a `Clock` or drive the scheduler directly.
- Do not test private methods directly — test through the public API.
- Do not write a test that could never fail. If you cannot imagine a code change that
  breaks it, it is not protecting anything.
