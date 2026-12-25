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
  **Required: set a new `JWT_SECRET`.** Ids start again at 1 in the new database, so an old sign-in must not survive it.
- **Sign-in**: a token is refused unless a stored user still has its id and its name; a database that cannot be asked
  within a second lets the signed token through, so Stop still works.
- **Screens**: every browser of a user keeps the last stored part read when the database is down, volume steps no longer
  restart database reads, a sleep's Stop is shown at once, and a stop that failed says whether it was a speaker or
  lights.

- **Stop** reaches the engine before any lock or the database. A change to an alarm, its settings or alerts is shown on
  the open screens at once; a database that is down or slow does not hold back a ringing alarm on them.
- **Schedules** are checked every two minutes, and a trigger that cannot be read is replaced, so one never silences
  the others.
- **Alerts** go only to the browsers' push services (`liminal.push.allowed-hosts`), with high urgency, and no redirect
  is followed. An expired sign-in is answered 401.

- **The engine** is joined in: a Stop pressed while liminal is still starting is carried out, an ended session can be
  stopped from the screens for an hour, and music that cannot be started is shown as well as pushed.
- **Alarm times** are kept to the minute. A snooze that rings leaves alone a one-off since set for later that day, an
  alarm moved as it falls due does not ring at its old time, and saving an alarm again keeps a firing that is due.
- **A database that is down**: switching off or deleting a ringing alarm still stops it, and alerts go to the devices
  last known. A Stop counts only for the alarm's owner.
- **A Stop that gives up** is also shown on the screens, as a `STOP_FAILED` banner naming the room or light, until a
  stop of it lands; a later press tries its lights again even once the session is over.
- **What a person is told**: a failure to play is a plain sentence, a session cut short says when it really ended, and
  a refused alarm field says what to choose. Spring makes no default user.

### Fixed — a database that hangs does not hold an alarm that is firing, or its Stop

As an alarm fires, is stopped or is snoozed, the app waits at most five seconds for the alarm's lock and for each read
of the database or the schedule. An alarm that cannot be read in that time rings. A Stop answers with what the speakers
and lights did.
Stopping the wake of an alarm that has been deleted answers with what the stop did, not that there is no such alarm.
What a person stops, switches off, deletes or un-snoozes is remembered until the database or the schedule can be told:
a stopped snooze does not ring, a ringing wake is stopped though the alarm cannot be had, and a Stop that lands late
leaves a later firing or snooze alone.
A sleep whose light could not be turned off stays on the screens, with its Stop, until a later one works, also a sleep
of lights alone or one whose speakers an alarm has since taken.
A Snooze pressed just as an alarm starts is kept: the firing replaces only a snooze that was already waiting.
That an alarm has no music to play is said only as it starts, so not for one stopped while its settings were read.
A snooze that cannot be looked up as it fires rings, and a one-off switched off late is shown on the open screens.
