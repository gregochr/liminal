# Nit ledger

Nits found in review that don't block a merge. Must-fix and should-fix findings are never parked here: they are fixed
before the PR that raised them merges.

## The rule (owner, 2026-12-15, adopted from home-control)

- **What counts as a nit:** a finding a reviewer (Opus, Codex, or a review subagent) rates "nit" because it changes
  nothing a user can see: cosmetic naming, a log line, a test that is weaker than its name, an equivalent mutant, a
  comment that is out of date. **Behaviour is never a nit**; anything that can lose state, silence or misfire an alarm,
  leak an identifier or flake a build is a must-fix.
- **When one is found:** add it here, in the same PR, under that PR, with where it is and what to do.
- **The sweep:** a PR after a batch of work fixes each item (tick it) or closes it with a written reason (for example
  "equivalent mutant"). Nothing is silently dropped.

## Open

Nothing is open.

## Done

Nothing yet.
