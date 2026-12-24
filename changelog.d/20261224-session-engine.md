### Added — the engine for sleep and wake on the home-control services

A new `session` package plays, fades and follows a sleep or a wake through sonos-service and hue-service: Stop always
wins, a wake is saved before its first call (a new `wake_runs` table) and taken up again after a restart, and every way
a fade can end has its answer. Nothing in the app uses it yet. PIT holds it to 85 with the STRONGER mutators, in the
same run as the home-control clients.
