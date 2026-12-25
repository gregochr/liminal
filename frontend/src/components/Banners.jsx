const named = (name, fallback) => name ?? fallback;

const SENTENCES = {
  SONOS_UNREACHABLE: () => "Liminal can't reach Sonos, so music may not play.",
  HUE_UNREACHABLE: () => "Liminal can't reach the Hue lights, so they may not change.",
  ROOM_OFFLINE: (name) => `${named(name, 'A chosen speaker')} is offline and will not play.`,
  ROOM_MISSING: (name) => `${named(name, 'A chosen room')} is no longer in Sonos, so choose your rooms again in Settings.`,
  FAVOURITE_MISSING: (name) => `${named(name, 'A chosen favourite')} is no longer in Sonos, so choose another in Settings.`,
  LIGHT_MISSING: (name) => `${named(name, 'A chosen light')} is no longer in Hue, so choose your lights again in Settings.`,
  NOT_SET_UP: () => 'An alarm is on but something it needs has not been chosen, so check Settings.',
  STOP_FAILED: (name) => `Liminal could not stop ${named(name, 'a room or light')}. It may still be on. Press Stop again on the Transitions screen.`,
  NO_ALERTS: () => 'No device has alerts on, so nobody will be told if an alarm fails. Turn them on in Settings.',
};

function bannerText({ kind, name }) {
  return SENTENCES[kind]?.(name) ?? 'Something needs your attention, so check Settings.';
}

/** What is wrong right now, above every screen. */
export default function Banners({ banners, down, unsaved }) {
  return (
    <div className="banners" aria-live="polite">
      {down && (
        <p className="banner">Live updates are off, so what you see may be out of date. Trying to reconnect.</p>
      )}
      {banners.map(banner => (
        <p
          className="banner"
          key={`${banner.kind}:${banner.name}`}
          // Something left on is worth interrupting for; the rest wait their turn.
          role={banner.kind === 'STOP_FAILED' ? 'alert' : undefined}
        >{bannerText(banner)}</p>
      ))}
      {unsaved && <p className="banner">Your settings have changes that are not saved.</p>}
    </div>
  );
}
