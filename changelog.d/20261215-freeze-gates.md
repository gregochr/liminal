### CI — coverage and mutation gates frozen at the measured level

JaCoCo gains a per-class rule beside the bundle rule (21% lines, 0% branches: the lowest class today), PIT gets a
mutation threshold of 70, and the frontend gets `@vitest/coverage-v8` with thresholds at the measured floor (41
statements, 40 branches, 30 functions, 44 lines), run in CI. Nothing is lowered; each is ratcheted up in later changes
towards 95/90 per class, 85% mutation and 85% frontend.
