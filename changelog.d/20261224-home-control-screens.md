### Changed — screens for the home-control API

The web app now speaks the API of home-control's `docs/STEP-9G.md` section 3.9. What is playing comes only from the live
`state` event, with Stop in every phase, Snooze and cancel, the outcome of a stop in plain words, and banners on every
screen. A lost event stream is opened again with a new ticket, and the app says that live updates are off meanwhile.
Settings chooses speaker rooms, radio favourites and Hue rooms or zones from the catalogue and saves them together.
Alerts now reach a phone: the app subscribes with the server's key, the service worker shows the push, and Settings can
send a test. Alerts can be turned off for a device, and signing out turns them off. Spotify, Sonos and Hue sign-in, device and household pickers, the mock server and `docs/Liminal.jsx` are
removed.

Alerts show as on only when the server has confirmed this device's subscription; otherwise Settings offers to turn
them on, and tries again when Settings opens and when live updates return. Saving settings, stopping and snoozing,
and changing alarms stay busy across screen changes, so nothing is sent twice.

Forms and pickers are modal dialogs: the page behind cannot be used, and notices appear above them.

Sign-in says when the account is locked out or Liminal cannot be reached, instead of blaming the password. Keyboard
focus shows on the switches and sliders.

A stop that gave up is shown as a warning naming the room or light, with Stop still offered; pressing it again says
the stop was sent.
The alarm list is read again when the alarms are opened and when the app comes back into view, so a one-off the
server switched off late shows as off.
