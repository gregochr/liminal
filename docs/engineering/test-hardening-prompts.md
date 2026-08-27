# Test hardening — kickoff prompts for the implementing sessions

Paste one prompt into a **fresh Claude Code session**, in order. Each phase lands as its own
PR before the next session starts, so a new session never needs the previous one's context —
step one of every prompt is reading the current state from the repo.

The standard: `docs/engineering/test-standards.md`. Read it before touching anything.

**Sizing.** 190 `any(` occurrences across 15 test classes, plus 3 classes relaxing Mockito
strictness for the whole file. That is too much for one session and far too much for one
reviewable PR, so it is split by file along the standards doc's priority order — wake path
first, because it is what the app exists for and is currently the least defended.

**Between phases (owner):** review the PR, merge. Sessions open a PR and stop; they do not merge.

---

## A correction to the brief, before you start

The goal is **not** "remove every `any()`". Some are correct, and mechanically replacing them
makes tests brittle without making them stronger. The goal is to remove every `any()` that is
hiding a value the test could have asserted.

**Keep `any()` when:**
- the argument is genuinely irrelevant to what the test asserts;
- the value is non-deterministic (`Instant.now()`, a generated job key, a random state token);
- it is a lambda or callback with no meaningful equality;
- pinning it would mean reimplementing production logic in the test, which only asserts that
  the code agrees with itself.

**Replace `any()` when:**
- the argument *is* the behaviour under test — an id, a volume, a device list, a stream URL,
  a cron expression;
- you could write the expected value from the test's own setup.

When in doubt, ask whether a plausible bug could change that argument and leave the test
green. If yes, pin it.

---

## Rules that apply to every phase

1. **Do not change production code.** This is a test-hardening exercise. If tightening a test
   reveals what looks like a production defect, *stop*: leave that one assertion loose with a
   `// TODO:` naming the suspected defect, and describe it in the PR body. Do not fix it in
   this PR — a production fix buried in a 400-line test diff is invisible to review.

2. **Never weaken a test to make it pass.** Deleting an assertion, loosening a matcher, or
   adding `@Disabled` is a failure of the task, not a completion of it.

3. **All 388 tests must still pass**, and the JaCoCo gate must still hold. Headroom is thinner
   than it looks: **0.86 line / 0.83 branch against an 0.80/0.80 gate.** Deleting an
   unnecessary stub can stop a production branch executing, so branch coverage can fall.
   If it drops below 0.80, add the missing test — **do not lower the gate.**

4. **Mockito is all-or-nothing on matchers.** The moment one argument uses `eq()` or `any()`,
   every argument in that call must use a matcher. `verify(x).f(eq(1L), deviceList)` will not
   compile; `verify(x).f(eq(1L), eq(deviceList))` will.

5. **Give every entity in a fixture a distinct id.** `alarmId == userId == 1` is how the
   `stop()` defect survived. Alarm 7, user 42.

6. **Commit in reviewable steps** — one commit per test class, not one commit per phase.

---

## Verification — gate on exit codes, never on output

```bash
JAVA_HOME=$(/usr/libexec/java_home -v 21) ./mvnw --batch-mode --no-transfer-progress clean verify
```

Build on **JDK 17 or 21**. Newer JDKs have worked since Lombok reached 1.18.46, but 21 is what
these instructions assume. A green `verify` covers tests *and* the coverage gate.

To see coverage without failing the build:

```bash
./mvnw jacoco:check@check -Djacoco.line.coverage=0.99 -Djacoco.branch.coverage=0.99
```

The reported ratios in the WARNING lines are the real numbers.

---

## Phase 1 · Remove class-wide strictness relaxation

> You are hardening tests in the Liminal repo. Read `docs/engineering/test-standards.md` first,
> then this file's "correction to the brief" and "rules that apply to every phase" sections.
> Create a branch `test/phase1-strictness` off up-to-date `main`.
>
> Scope is exactly three files, and nothing else:
> `src/test/java/org/gregochr/liminal/service/HueServiceTest.java`,
> `HueFadeStepJobTest.java`, `DuskLightFadeSchedulerTest.java`.
>
> Each sets `@MockitoSettings(strictness = Strictness.LENIENT)`, which switches off unused-stub
> detection for the whole file. Switch all three to `Strictness.STRICT_STUBS`. That will fail
> **17 of 26 tests** with `UnnecessaryStubbingException` — this is measured, not a guess, and it
> is the work.
>
> For each failure, decide between the two honest options: **delete the stub**, because that
> code path does not need it; or **fix the test**, because it is not exercising the path it
> claims to. Most will be `@BeforeEach` stubs that only some tests use — move those into the
> tests that need them rather than deleting blindly. If one stub is genuinely shared and only
> conditionally reached, mark *that single stub* `lenient()` with a comment saying why.
> `Strictness.LENIENT` on the class must not survive in any of the three files.
>
> Then read the class under test and check the tests still assert something real — these three
> classes were written to reach a coverage gate, so treat their assertions with suspicion.
> `HueFadeStepJobTest` in particular has 20 `verify(` calls against 2 `assertThat`.
>
> Verify with the command in the "Verification" section above. Open a PR describing what you
> deleted versus what you restructured, and list anything you left `lenient()` with its reason.
> Do not merge.

---

## Phase 2 · The wake path

> You are hardening tests in the Liminal repo. Read `docs/engineering/test-standards.md` first,
> then this file's "correction to the brief" and "rules that apply to every phase" sections.
> Create a branch `test/phase2-wake` off up-to-date `main`.
>
> Scope is exactly two files: `SchedulerServiceTest.java` (25 `any(`) and `AlarmJobTest.java`
> (27 `any(`). These lead the priority order because the wake ramp is what the app exists for
> and is the less defended of the two ramps.
>
> Apply the `any()` decision rule to every occurrence in both files. The arguments that matter
> most here are ids, volumes, device lists and cron expressions — all of them are behaviour, not
> incidental. Where a compound object is passed, use `ArgumentCaptor` and assert its fields.
>
> Check every fixture for coinciding ids and give each entity a distinct one.
> `stop_pausesSonosPlayback` and `stop_pausesSpotifyPlayback` were fixed already and show the
> intended shape; the rest of the file has not been checked.
>
> Add boundary tests for the wake ramp arithmetic in `AlarmJob` — at minimum: the final step
> reaches `targetVolume` exactly; a ramp whose volume range exceeds its duration in minutes;
> and a zero or one-minute ramp. Be aware the current implementation floors `volumePerStep` and
> dumps the remainder on the last step, so a 10%→60% ramp over 30 minutes sits at 39% at minute
> 29 and then jumps 21 points. **Write the test to describe what the code does today, note the
> jump in a `// TODO:` and in the PR body, and do not change `AlarmJob` in this PR.**
>
> Verify with the command in the "Verification" section above. Open a PR. Do not merge.

---

## Phase 3 · The sleep path

> You are hardening tests in the Liminal repo. Read `docs/engineering/test-standards.md` first,
> then this file's "correction to the brief" and "rules that apply to every phase" sections.
> Create a branch `test/phase3-sleep` off up-to-date `main`.
>
> Scope is exactly one file: `SleepServiceTest.java` — 45 `any(`, the largest single
> concentration in the suite. One file, because at that size the diff is already a full PR.
>
> Apply the `any()` decision rule throughout. `SleepService` has real behaviour worth pinning
> that the current tests do not: `executeWithBoundedRetry`'s budget arithmetic, the
> verification-polling path, and the interaction between `stopSleep` and the ramp thread.
>
> Two known defects are in scope to *characterise* but not to fix — write tests describing
> current behaviour, flag each with a `// TODO:` and in the PR body:
>   - `stopSleep` removes the session key while the ramp thread unconditionally re-inserts it,
>     so a Stop during the opening network calls can be undone.
>   - `deregisterRamp` is only called on normal completion, so the user-stop path leaks the
>     ramp context and Sonos's paused event can restart playback.
>
> Verify with the command in the "Verification" section above. Open a PR. Do not merge.

---

## Phase 4 · Config, controllers and the tail

> You are hardening tests in the Liminal repo. Read `docs/engineering/test-standards.md` first,
> then this file's "correction to the brief" and "rules that apply to every phase" sections.
> Create a branch `test/phase4-config` off up-to-date `main`.
>
> Scope is the remaining classes, in this order:
> `PlaybackConfigServiceTest.java` (31 `any(`, 62 `when(`),
> `PlaybackConfigControllerTest.java` (15), `SpotifyPlaybackServiceTest.java` (10),
> `SonosEventServiceTest.java` (6), then the small tail —
> `SpotifyOAuthServiceTest`, `AlarmControllerTest`, `AlarmServiceTest`,
> `NotificationServiceTest`, `UserServiceTest` (1–3 each).
>
> `PlaybackConfigServiceTest` is the one that matters: the whole-object config PUT overwrites
> nearly every field unconditionally, so two saves can silently revert each other. Pin which
> fields are written and which are null-guarded.
>
> If the diff grows past roughly 600 lines, stop and open the PR — the tail can be a fifth
> session. A reviewable PR beats a complete one.
>
> Verify with the command in the "Verification" section above. Open a PR. Do not merge.

---

## Definition of done, across all phases

- No `Strictness.LENIENT` at class level anywhere in `src/test`.
- Every surviving `any()` is defensible under the decision rule above — ideally with a comment
  where it is not obvious.
- No fixture has two entities sharing an id.
- `./mvnw clean verify` green: all tests pass, coverage gate holds at 0.80/0.80.
- No production file changed. Suspected defects are written up, not fixed.

## What NOT to do

- Do not lower the coverage gate. It only goes up.
- Do not add `@Disabled`.
- Do not replace `any()` with a value copied out of the production code you are testing — that
  asserts the code agrees with itself.
- Do not merge your own PR.
