### Fixed — a resumed event stream counts as current at the first heartbeat

liminal looked for the heartbeat as `: heartbeat`, but the home-control services send `:heartbeat`. A stream resumed
with nothing missed was therefore not counted as current until the next event. The heartbeat is now recognised with or
without the space, and whatever follows the word.
