import { alarms as alarmsApi } from '../api.js';
import { useBusy } from '../live/useBusy.js';
import { useNotify } from '../notify/useNotify.js';

export const alarmKey = (alarm) => (alarm ? `alarm-${alarm.id}` : 'alarm-new');

/**
 * Changes to alarms, held above the screens: one at a time for each alarm, whatever is showing. `onChanged`
 * is given what the server confirmed, as { saved } or { removed }.
 */
export function useAlarmActions(onChanged) {
  const notify = useNotify();
  const { busy, run } = useBusy();

  // Resolves to { ok, fields }, or to nothing if this alarm already had a change on its way.
  const attempt = (alarm, call, confirmed, title, consequence) => run(alarmKey(alarm), async () => {
    try {
      onChanged(confirmed(await call()));
      return { ok: true };
    } catch (error) {
      notify.actionFailed(title, error, { consequence });
      return { ok: false, fields: error.fields };
    }
  });

  const save = (alarm, body) => attempt(
    alarm,
    () => (alarm ? alarmsApi.update(alarm.id, body) : alarmsApi.create(body)),
    saved => ({ saved }),
    "Couldn't save the alarm",
    alarm ? 'Your changes were not saved.' : 'The alarm was not created.',
  );

  const remove = (alarm) => attempt(
    alarm,
    () => alarmsApi.delete(alarm.id),
    () => ({ removed: alarm.id }),
    "Couldn't delete the alarm",
    'The alarm is still scheduled.',
  );

  const toggle = (alarm) => attempt(
    alarm,
    () => alarmsApi.toggleEnabled(alarm.id, !alarm.enabled),
    saved => ({ saved }),
    `Couldn't turn the alarm ${alarm.enabled ? 'off' : 'on'}`,
    `The alarm is still ${alarm.enabled ? 'on' : 'off'}.`,
  );

  return { busy, save, remove, toggle };
}
