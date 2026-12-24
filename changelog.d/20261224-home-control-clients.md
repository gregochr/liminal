### Added — clients for the home-control services

A new `homecontrol` package holds liminal's clients for sonos-service and hue-service: commands with one of four results
(done, not applied, refused, unknown), the settling of an unknown one, and a follower for each service's event stream.
Nothing in the app uses it yet. Their addresses are `HOME_CONTROL_SONOS_URL` and `HOME_CONTROL_HUE_URL`. The consumer
pacts in `pacts/external` now cover these calls, and PIT runs on every pull request: the service layer at its existing
threshold of 70, and the new package at 85 with the STRONGER mutators.
