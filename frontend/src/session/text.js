export function clockTime(instant) {
  return new Date(instant).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', hour12: true });
}

const SLEEP_TITLES = {
  STARTING: 'Starting sleep\u2026',
  RUNNING: 'Sleeping\u2026',
  STOPPING: 'Stopping\u2026',
  ENDED: 'Sleep fade has finished',
};

const WAKE_TITLES = {
  STARTING: 'Alarm starting',
  RUNNING: 'Alarm playing',
  STOPPING: 'Alarm stopping',
  ENDED: 'Alarm fade has finished',
};

export const sleepTitle = (phase) => SLEEP_TITLES[phase] ?? 'Sleep';
export const wakeTitle = (phase) => WAKE_TITLES[phase] ?? 'Alarm';

export const canSnooze = (phase) => phase === 'STARTING' || phase === 'RUNNING';

function volumeText({ volume, targetVolume }) {
  if (targetVolume === null || targetVolume === undefined) {
    return volume === null || volume === undefined ? null : `Volume ${volume}%`;
  }
  return volume === null || volume === undefined
    ? `Volume to ${targetVolume}%`
    : `Volume ${volume}% to ${targetVolume}%`;
}

// Once ended, `endAt` is when it really ended, which may be before the fade was done. While stopping it is
// the fade's planned end again, which says nothing about the stop.
function endText({ phase, endAt }) {
  if (!endAt || phase === 'STOPPING') return null;
  return `${phase === 'ENDED' ? 'Fade ended' : 'Fade ends'} at ${clockTime(endAt)}`;
}

/** Volume and end time of a session, leaving out what is not known yet. */
export function sessionDetail(session) {
  const stillPlaying = session.phase === 'ENDED' ? 'Stop is here if music is still playing' : null;
  return [volumeText(session), endText(session), stillPlaying].filter(Boolean).join(' \u00b7 ');
}

// What a stop did, in plain words. STOPPING needs none: the live state shows it.
const OUTCOMES = {
  NO_SESSION: 'There was nothing to stop.',
  QUIET: 'The speakers were already quiet, so nothing was paused.',
  OTHER_MUSIC: 'Something else is playing now, so it was left alone.',
  REGROUPED: 'The speaker group has been changed, so the music was left alone. Use the Sonos app to stop it.',
  COULD_NOT_STOP: "The music couldn't be stopped. Stop it on the speaker or in the Sonos app.",
};

/** The sentence for a stop's outcome, or null when there is nothing to say. */
export function outcomeText(outcome) {
  if (outcome === 'STOPPING') return null;
  return OUTCOMES[outcome] ?? "It isn't known whether the music stopped. Check the speaker.";
}

/** True while the server says a stop gave up on something, which may therefore still be on. */
export const stopGaveUp = (banners) => banners.some(banner => banner.kind === 'STOP_FAILED');

/** True when the music may still be playing after a stop, so the message must not go away by itself. */
export const stopFailed = (outcome) => !['STOPPING', 'NO_SESSION', 'QUIET', 'OTHER_MUSIC'].includes(outcome);
