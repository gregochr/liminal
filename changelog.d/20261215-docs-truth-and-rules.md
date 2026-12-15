### Docs — real test and coverage numbers, and home-control's merge rules

`CLAUDE.md` and `AGENTS.md` now state the measured numbers (573 unit, 34 integration, 62 frontend tests; JaCoCo is a
bundle rule; PIT 70% with no threshold) instead of "388 tests, zero ITs". They adopt home-control's engineering
standards and merge rules, add the `changelog.d/` convention and a `docs/NITS.md` ledger, record that checks cannot be
required until the owner enables protection on the now-public repo, and turn the known-debt lists into defects to fix.
