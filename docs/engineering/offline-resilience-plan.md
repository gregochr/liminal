# Offline resilience plan

> **Status (2026-10-10): opened, nothing started.** Deliberately staged behind evidence
> gates rather than sequenced as work to get through. Phase 0 is a read-only investigation
> whose result decides whether phases 3–5 are possible at all.

Every defect plan before this one asked *could this make the alarm not play, with nobody
told?* and then fixed code. This plan asks the same question of the **architecture**, and the
answer is worse than any individual defect found so far:

**If the broadband is down at 06:30, the alarm does not play — and the notification that
would tell someone also cannot be delivered.**

No circuit breaker, retry, timeout or verification added in `defect-fix-plan.md`,
`security-fix-plan.md` or `remaining-defects-plan.md` touches that, because there is nothing
to retry *for*. No audio exists to play, and no route exists to report it.

---

## The dependency chain, verified

Measured against `bebb786` on 2026-10-10 by reading the source, not inferred.

| Step in a wake alarm | Needs the internet | Host |
|---|---|---|
| Refresh the Sonos OAuth access token | Yes | `api.sonos.com` |
| Command the speaker to play | Yes | `api.ws.sonos.com` |
| **Fetch the audio** | **Yes** | `media-ice.musicradio.com` — fetched by the speaker, not by us |
| Deliver a failure push notification | Yes | VAPID → APNs |
| DNS for all of the above | Yes | — |

All three configured streams are internet-hosted:

```
http://media-ice.musicradio.com/ClassicFMMP3
http://media-ice.musicradio.com/ClassicFMCalmMP3
http://media-ice.musicradio.com/ClassicFMMoviesMP3
```

**There is no offline fallback anywhere in `src/main`.** Confirmed by search; the only
`fallback` identifiers in the codebase are Resilience4j and Hue timeout defaults.

### The compounding failure

The safety net shares its dependency with the thing it guards. A single internet outage
takes out the alarm *and* the alert about the alarm. That is the exact shape of the failure
this project exists to prevent, reached from the one direction nothing defends.

**The Hue bridge is the asset here.** It is on the LAN, needs no internet, and
`HueService` already talks to it directly. Lights are a signalling channel that survives
precisely the outage that kills every other channel.

---

## What going local does and does not buy

Local Sonos control removes **two** of the three internet dependencies — token refresh and
cloud control. It does **not** remove the audio fetch, because the speaker pulls the stream
itself. So local control alone still leaves an alarm that fails in an outage.

**Local control plus locally served audio removes all three.** Liminal is already an HTTP
server, and a Sonos player will play an HTTP URL from the LAN without caring whether the
bytes come from a CDN or from the Mac Mini. That combination gives an alarm that fires with
the internet entirely down — LAN and mains power being the only requirements.

Live Classic FM inherently needs the internet; a local file does not. So the design is
**try the live stream, fall back to the local file.** "Degraded but present" beats silence
for a health-critical wake-up.

---

## Local Sonos: what is actually available

Researched 2026-10-10.

**There is no official Sonos Java SDK.** An API directory tracking their platform lists
SDKs for Node and Rust only. The closest community option,
`engineer.nightowl:sonos-api-java`, is unofficial, self-described as "still in development",
and last published **0.0.25 in November 2023**. Adopting a three-year-dormant library
compiled against 2023's Spring and Jackson would reintroduce exactly the failure that took
Sonos out this week. Rejected.

**The official LAN Control API is gated.** Sonos's own architecture documentation says the
Control API on the LAN is *"not available for wide release"*. There is a newer secure local
endpoint at `https://{ip}:1443/api`, reportedly behind a client certificate and an approval
process.

**The unofficial local UPnP interface on port 1400 is what every third-party controller
uses**, and it covers everything this app needs:

| Need | Local mechanism |
|---|---|
| Discover players | SSDP `M-SEARCH` to `239.255.255.250:1900`, `ST: urn:schemas-upnp-org:device:ZonePlayer:1` |
| **Room names** | `GET http://<ip>:1400/xml/device_description.xml` → `<roomName>` |
| Rooms, groups, coordinators | `ZoneGroupTopology` service |
| Play a stream or file | `SetAVTransportURI` + `Play` on `AVTransport` |
| Volume ramp | `SetVolume` on `RenderingControl` |
| Multi-room grouping | `SetAVTransportURI` with `x-rincon:RINCON_…` |
| Playback-drop detection | GENA `SUBSCRIBE`/`NOTIFY` — the local equivalent of the cloud callbacks |

Risk, stated plainly: it is undocumented and unsupported, and the maintainers of
`node-sonos-http-api` warn it may break if Sonos drop UPnP. Local is pragmatically more
reliable but not officially safer.

### This dissolves the sourceless-library debt rather than requiring the decompile

`remaining-defects-plan.md` records that `sonos-java-client` 0.1.1 has no source anywhere and
pins the app to Spring Framework 6. The recommendation there was to decompile and rebuild it,
on the grounds that re-deriving the OAuth flow and HMAC callback-signature verification from
scratch would risk a security defect.

**Going local removes the need for all of it.** With no cloud there is no OAuth client, and
with local GENA events there is no internet-facing callback endpoint — so there is nothing to
authenticate and `SonosSignatureVerifier` becomes unnecessary rather than needing to be
reproduced. That argument against reimplementation does not apply to the local path, and it
was the main one.

So the decompile should be **held, not scheduled**, until Phase 0 reports.

---

## Phases, with gates

One phase at a time. Each is its own PR or small set of PRs, and **phases 1 and 2 are
independent of whether local Sonos control turns out to be viable**, which is why they come
first.

### Phase 0 — Evidence. Read-only, no production change. **Blocks phases 3–5.**

An attempt to probe the local network from this machine on 2026-10-09 found **no Sonos player
answering SSDP**. The only device that responded was the Philips Hue bridge at
`192.168.0.102` (`Signify`, `hue bridge 2015`), and port 1400 was closed on it, as expected
for a Hue bridge.

That is an unexplained result and everything else depends on it. Possible causes: the
speakers sit on a different subnet or VLAN from the Mac Mini; multicast is not crossing the
network; the speakers were unreachable at that moment; or the probe ran inside a sandbox
without the right network access.

Deliverable: a dev-only, `@Profile("!prod")` discovery endpoint that performs SSDP discovery
and fetches `device_description.xml`, reporting each player's IP, `<roomName>`, model and
firmware. Read-only — no `SetVolume`, no `Play`, nothing that changes state.

**Gate:** if players are discovered and their firmware serves port 1400, phases 3–5 proceed.
If not, the cause must be understood first — a local control path that cannot see the
speakers is worthless, and no amount of code fixes a network topology problem.

### Phase 1 — Local audio fallback. **Highest value, independent of everything else.**

Closes the only failure mode nothing else can touch, and needs no new dependency, no network
assumptions and no decision about Docker.

- Serve an audio file from liminal over the LAN, e.g. `/audio/wake.mp3`, from a configured
  directory outside the jar so it can be changed without a rebuild.
- Resolve the wake source as: live stream if reachable, else the local file. The reachability
  check must be cheap and bounded — a wake path must never block on it.
- The fallback must be **visible**: log it, emit an SSE event, and surface it in the UI. A
  silent downgrade is its own defect; the user should know they woke to the fallback.
- Decide deliberately whether a sleep ramp falls back too, or simply does not start.

Tests: the resolver returns the local file when the stream host is unreachable, returns the
stream when it is reachable, and the wake path still completes when **both** are unavailable
rather than throwing past the ramp.

### Phase 2 — Local failure signalling via Hue.

So an internet outage can still tell someone. Independent of phases 0 and 3.

- On a wake failure, if Hue is configured, signal locally — a distinctive light state, not
  the ordinary dusk fade.
- Explicitly a **second** channel, not a replacement for push. Push still fires when it can.
- Must obey the existing contract that a Hue failure never breaks the wake flow.

Tests: a wake failure with Hue enabled signals locally; with Hue disabled it does not throw;
a Hue failure during signalling does not escalate.

### Phase 3 — `LocalSonosPlaybackService`, behind the existing interface.

`PlaybackService` is already the correct seam and needs no change:

```java
void startPlayback(PlaybackSource source, List<String> deviceIds);
void setVolume(List<String> deviceIds, int volume);
void pause(List<String> deviceIds);
List<PlaybackDevice> getAvailableDevices();
```

- New implementation, selectable per user, with **the cloud path retained as fallback** until
  local control has been proven against real hardware across several real mornings.
- Build it as app code compiled against the app's own Spring. That is the whole point: this
  class of linkage break becomes structurally impossible.
- Local GENA event subscription replaces the cloud callbacks for playback-drop detection.

Tests must include the lesson from this week: **something must exercise the real client, not
only a mock.** `SonosClientLinkageIT` exists because 513 mocked tests passed against a client
that could not make an HTTP call.

### Phase 4 — Retire the cloud path and the vendored library.

**Only after Phase 3 has run on real hardware for long enough to trust.** Deletes
`SonosOAuthClient`, `SonosSubscriptionClient`, `SonosSignatureVerifier`, the OAuth endpoints,
the callback controller and its replay guard, and the `sonos-java-client` dependency — which
also lifts the Dependabot ignore blocking Spring Boot 4.

Not to be rushed, and not to be done while the cloud path is still the only one that has ever
woken anybody up.

### Phase 5 — Bluetooth, and the Docker decision it forces.

Motivation is reach, not reliability: Sonos is expensive, and someone with only a Bluetooth
speaker should be able to use this.

**Bluetooth inverts the architecture.** With Sonos and Spotify Connect, liminal commands a
remote device that fetches its own audio. Over Bluetooth, liminal must *be* the audio source —
decode and play it out of an audio device. Consequences:

- **Docker blocks it.** A container has no access to CoreAudio or the Bluetooth stack. This
  needs either liminal running natively on the host, or a small host-side helper the container
  talks to. **That decision is a prerequisite and has not been made.**
- **New host dependencies.** `afplay` is the only audio tool present on the Mac Mini; there is
  no `ffmpeg`, `ffplay` or `SwitchAudioSource`. `afplay` cannot reliably play an HTTP radio
  stream and offers no volume ramp. Prefer ramping inside the player over moving the host's
  system volume, which is global state the user also uses.
- **The host's audio state becomes alarm-critical.** Output device selection, system volume
  and whether the speaker reconnected from sleep all now sit between "alarm fires" and
  "someone wakes". Bluetooth speakers drop and do not always auto-reconnect, so this needs a
  connect → verify → retry step, in the shape `SleepService` already uses.
- Phase 1's local audio file is what makes this viable at all; streaming internet radio
  through the host has the same dependency as everything else.

AirPlay is worth considering as a middle option — many speakers support AirPlay 2 — but it
puts the host on the critical path in the same way.

---

## What this plan deliberately does not do

- **It does not start with Sonos.** Phases 1 and 2 are first because they are independent of
  the Phase 0 result and they close the worse failure.
- **It does not remove the cloud path early.** Two working paths beat one unproven one.
- **It does not schedule the library decompile.** Held pending Phase 0; the local path may
  make it unnecessary.
- **It does not touch the scheduler, ramp, snooze or alarm model.** `PlaybackService` is the
  seam; everything here is a new implementation behind it or a source-resolution change in
  front of it.

---

## Rules, unchanged from the three plans before this one

1. **One item, one PR.** Individually reviewable, individually revertable.
2. **A test that fails without the fix**, stated in the PR body.
3. **Never lower a gate.** JaCoCo is 80% line / 80% branch. Add tests.
4. **Read `test-standards.md` first.**
5. **No production code path may depend on a mock having been right.** This week's outage is
   the precedent: every Sonos test mocked the client, and the real one could not make a call.
