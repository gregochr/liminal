import { useEffect, useState } from 'react';
import { connectLiveUpdates } from '../sse.js';
import { useNotify } from '../notify/useNotify.js';
import { failureText } from '../session/text.js';

/**
 * The live picture from the server: `state` is the last one received (null before the first), and `down`
 * is true from the moment the stream is lost until a fresh state arrives.
 */
export function useLiveUpdates() {
  const [state, setState] = useState(null);
  const [down, setDown] = useState(false);
  const notify = useNotify();

  useEffect(() => connectLiveUpdates({
    onState: (next) => {
      setState(next);
      setDown(false);
    },
    onDown: (error) => {
      if (error) console.error('Live updates failed:', error);
      setDown(true);
    },
    onSleepFailed: ({ reason }) => {
      notify.actionFailed("Sleep couldn't play", new Error(reason), {
        key: 'sleep-failed',
        detail: failureText(reason),
        consequence: 'The lights may still be fading.',
      });
    },
    onWakeFailed: ({ alarmId, reason }) => {
      notify.actionFailed('A wake alarm has a problem', new Error(reason), {
        key: `wake-failed-${alarmId}`,
        detail: failureText(reason),
        consequence: 'The alarm may not be playing.',
      });
    },
    onBadEvent: (name, error) => {
      notify.backgroundFailed('Got an update the app could not read', error, {
        key: 'sse-event',
        detail: `The ${name} update was ignored.`,
      });
    },
  }), [notify]);

  return { state, down };
}
