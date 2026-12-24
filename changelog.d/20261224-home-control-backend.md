### Changed — the backend plays through home-control's services

The sleep and wake scheduling, settings, alerts and event stream are rebuilt for sonos-service and hue-service; the
cloud Sonos, Spotify, both OAuth flows and the Hue bridge client are gone, with their settings and environment variables.

- **Settings**: `GET`/`PUT /api/config` hold Sonos rooms, wake and sleep favourites and Hue rooms or zones, checked
  against the services' catalogues only where they changed. `GET /api/catalogue` lists what there is to choose.
- **Alerts** work: the server's public key is served, a device can subscribe, unsubscribe and be tested, and a push
  service's 404 or 410 removes the subscription.
- **Alarms**: the row and its Quartz schedule change in one transaction; a firing slept through is rung or told once,
  with the time it was due; one cut short by a restart is fired again. Past one-offs and alarms with no days are refused.
- **Events**: `GET /api/events` sends the whole picture (`state`) and `sleep:failed`/`wake:failed`.
- **Deploying**: a new database volume, and `LIMINAL_SUBNET` and `LIMINAL_GATEWAY` in `.env`. The app refuses to start
  under `prod` without the two home-control addresses.

The session engine is joined to the app in a following change; until then an alarm pushes that it could not play.
