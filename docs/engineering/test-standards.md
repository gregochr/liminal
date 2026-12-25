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

Each of these hid a real defect here. The examples name classes of the time, some of them since deleted.

### 1. `any()` in `verify()` calls

```java
// BAD — confirms a pause happened, not who it happened for
verify(sonosPlaybackService).pause(any(), any());

// GOOD — the owning user is the behaviour under test
verify(configRepository).findByUserId(42L);
verify(configRepository, never()).findByUserId(7L);
verify(sonosPlaybackService).pause(List.of("player-1"), householdId);
```

This is not a style preference. `SchedulerService.stop()` shipped calling
`findByUserId(alarmId)` — an alarm id where a user id belongs — so Stop cleared the ramp
state while the music kept playing. The test verified that a pause was *reached*. It could
not see that it was reached for the wrong user.

Ask whether a plausible bug could change the argument and leave the test green. If it could, pin the value.

New tests use no `any()` or `anyX()` in `verify()` at all (`CLAUDE.md`, "Rules for every change"): where a value cannot be
known, use an `ArgumentCaptor` and assert what must hold of it. Never pin a value by copying the production calculation into
the test; that only asserts that the code agrees with itself. Mockito wants a matcher for every argument or for none, so one
captor means `eq(...)` for the rest.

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

### 3. Relaxed strictness

`@MockitoSettings(strictness = Strictness.LENIENT)` switches off unused-stub detection for a whole file, and `lenient()` for
one stub. Neither belongs in a new test. If Mockito says a stub is unnecessary, either:
- **delete the stub** — the code path does not need it, or
- **fix the test** — it is not exercising the path you think it is.

A stub that only some tests use goes into those tests, not into `@BeforeEach`.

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

The first wake ramp rounded each step down and put the remainder on the last one: 10% to 60% over 30 minutes stood at 39%
at minute 29 and then jumped 21 points. A test of the step before the last would have caught it.

### 7. A mock in place of the thing that breaks

Every Sonos test once mocked the client, so a dependency bump that broke every call left the suite green. Every scheduler
test mocked Quartz, so nothing noticed that alarms were lost on a restart. For each outside boundary keep tests that cross
it: HTTP against a server that answers (`FakeService`), Quartz with its real store (`SchedulingStoreContract`), and the
services' own rules in the fakes, which must be as strict as the services.

---

## What good tests look like here

### Scheduling

Assert the **computed next fire time**, not the cron expression: a test that finds a time zone in a string proves nothing
about when Quartz fires. Cover both sides of a clock change. The test JVMs run in UTC, as the container does, so an alarm
that forgets its zone fails.

### Races

Prove an order by holding threads at latches and with an injected clock. A test that can pass by luck of the schedule is
a defect.

### State transitions (snooze, stop, restart)

Assert the state *after* the transition, including what should have been cleared.

### External clients

Assert the request as well as the response handling — wrong endpoint and wrong body are
both silent failures at 07:00.

---

## Fixing a defect

- The fix's test fails without the fix. Say in the pull request which one it is.
- If a test pinned the old behaviour on purpose, change it and **rename it in the same pull request**. Never bend it back to
  make a fix pass.
- If a fix breaks some other assertion, understand why before touching the test: that is the net doing its job.
- A test clean-up changes no production code. A defect found on the way gets a pull request of its own.

---

## What NOT to do

- Do not raise coverage with tests that assert nothing meaningful (a constructor setting a
  field). The coverage gate measures lines executed, not behaviour asserted — PIT is the check
  on whether assertions mean anything.
- Do not lower the coverage gate. It only goes up.
- Do not add `@Disabled` tests — fix them or delete them.
- Do not use `Thread.sleep()` — inject a `Clock`, hold threads at latches, or drive the scheduler directly.
- Do not test private methods directly — test through the public API.
- Do not write a test that could never fail. If you cannot imagine a code change that
  breaks it, it is not protecting anything.
