import { useState } from 'react';
import { alarms as alarmsApi, sleep as sleepApi } from '../api.js';
import { useBusy } from '../live/useBusy.js';
import { useNotify } from '../notify/useNotify.js';
import { outcomeText, stopFailed } from './text.js';

const NOTHING_FOUND = 'NO_SESSION';
// A press alone does not clear the warning, so it needs an answer of its own.
const SENT_AGAIN = 'Stop sent. The warning goes away when it works.';

/**
 * The buttons of the Transitions screen. None of them changes what is shown as playing: that comes from
 * the live state. `notice` says what a stop did when the state will not. `stuck` is true while the server
 * says a stop gave up.
 */
export function useSessionActions(stuck = false) {
  const notify = useNotify();
  const { busy, run } = useBusy();
  const [notice, setNotice] = useState(null);

  const act = (key, action, title, consequence) => run(key, async () => {
    setNotice(null);
    try {
      await action();
    } catch (error) {
      notify.actionFailed(title, error, { key, consequence });
    }
  });

  const report = (key, outcome) => {
    const text = outcomeText(outcome);
    if (text && stopFailed(outcome)) {
      notify.actionFailed("Couldn't stop the music", new Error(outcome), { key: `${key}-outcome`, detail: text });
    } else {
      setNotice(text ?? (stuck ? SENT_AGAIN : null));
    }
  };

  const stopOne = (key, call, title, consequence) => act(key, async () => {
    const { outcome } = await call();
    report(key, outcome);
  }, title, consequence);

  // For when the live state is missing or old, so that there is no card to press Stop on.
  const stopEverything = (alarmIds) => run('stop-all', async () => {
    setNotice(null);
    const calls = [sleepApi.stop, ...alarmIds.map(id => () => alarmsApi.stop(id))];
    const results = await Promise.allSettled(calls.map(call => call()));
    const failure = results.find(r => r.status === 'rejected');
    if (failure) {
      notify.actionFailed("Couldn't stop everything", failure.reason, {
        key: 'stop-all',
        consequence: 'Something may still be playing.',
      });
      return;
    }
    const outcomes = results.map(r => r.value.outcome);
    const bad = outcomes.find(stopFailed);
    if (bad !== undefined) {
      report('stop-all', bad);
      return;
    }
    const found = outcomes.find(o => o !== NOTHING_FOUND) ?? NOTHING_FOUND;
    setNotice(outcomeText(found) ?? (stuck ? SENT_AGAIN : 'Stopping.'));
  });

  return {
    busy,
    // Once the warning has gone, so has what was said about it.
    notice: !stuck && notice === SENT_AGAIN ? null : notice,
    stopEverything,
    startSleep: () => act('sleep-start', sleepApi.start,
      "Couldn't start Sleep", 'Sleep has not started. The volume will not fade.'),
    stopSleep: () => stopOne('sleep-stop', sleepApi.stop, "Couldn't stop Sleep", 'Sleep may still be running.'),
    stopAlarm: (id) => stopOne(`stop-${id}`, () => alarmsApi.stop(id),
      "Couldn't stop the alarm", 'The alarm may still be playing.'),
    snooze: (id) => act(`snooze-${id}`, () => alarmsApi.snooze(id),
      "Couldn't snooze the alarm", 'The alarm may still be playing.'),
    cancelSnooze: (id) => act(`cancel-${id}`, () => alarmsApi.cancelSnooze(id),
      "Couldn't cancel the snooze", 'The alarm may still ring again.'),
  };
}
