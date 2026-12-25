### Added — the engine for sleep and wake on the home-control services

A new `session` package plays, fades and follows a sleep or a wake through sonos-service and hue-service: Stop always
wins; a sleep and a wake are each saved whole before their first call (a new `sessions` table) and found again after a
restart or a power cut; a wake looks after its music until its end and starts it again once if it stops with nobody
named; and nothing overrides what a person has done since, which it learns from the
rooms and from the services' own list of commands (`GET /v1/commands`, now in the Sonos client and its pact).
A second sleep is refused while one runs. Nothing in the app uses it yet. PIT holds it to 85 with the STRONGER mutators, in the
same run as the home-control clients.
