import { useCallback, useEffect, useRef, useState } from 'react';
import { notifications as notificationsApi } from '../api.js';
import { alertSupport, refreshAlerts, turnOffAlerts, turnOnAlerts } from '../push/alerts.js';
import { useBusy } from '../live/useBusy.js';
import { useNotify } from '../notify/useNotify.js';

function testResult(devices) {
  if (devices === 0) return 'The test alert reached 0 devices. Nobody would be told if an alarm failed.';
  return `The test alert reached ${devices} ${devices === 1 ? 'device' : 'devices'}.`;
}

/**
 * Alerts on this device, held for the whole signed-in session. They are "on" only once the server has
 * confirmed this browser's subscription; that is tried again when Settings opens and when live updates
 * come back. `key` is undefined while it is read, and null when the server has none.
 */
export function useAlerts(settingsOpen, down) {
  const notify = useNotify();
  const { busy, run, isRunning } = useBusy();
  const [key, setKey] = useState(undefined);
  const [support, setSupport] = useState(alertSupport);
  const [endpoint, setEndpoint] = useState(null);
  const [result, setResult] = useState(null);
  // Only the latest attempt to confirm may say whether alerts are on.
  const latest = useRef(0);

  const sync = useCallback(async () => {
    if (isRunning('alerts')) return;
    latest.current += 1;
    const mine = latest.current;
    const current = () => mine === latest.current;
    const reading = notificationsApi.key().then((answer) => {
      if (current()) setKey(answer.key);
      return answer.key;
    });
    try {
      const confirmed = await refreshAlerts(() => reading);
      await reading;
      if (current()) setEndpoint(confirmed);
    } catch (error) {
      if (!current()) return;
      setEndpoint(null);
      notify.backgroundFailed("Couldn't confirm alerts with the server", error, { key: 'alert-sync' });
    }
    if (current()) setSupport(alertSupport());
  }, [isRunning, notify]);

  const report = useCallback((error) => console.error('Could not check alerts:', error), []);

  useEffect(() => {
    if (!down) sync().catch(report);
  }, [down, sync, report]);

  useEffect(() => {
    if (settingsOpen) sync().catch(report);
  }, [settingsOpen, sync, report]);

  // Signed out: nothing still on its way may speak.
  useEffect(() => () => { latest.current += 1; }, []);

  const attempt = (action, title) => run('alerts', async () => {
    latest.current += 1;
    setResult(null);
    try {
      await action();
    } catch (error) {
      notify.actionFailed(title, error, { consequence: 'You may not be told if an alarm fails.' });
    } finally {
      setSupport(alertSupport());
    }
  });

  const turnOn = () => attempt(async () => {
    setEndpoint(null);
    const confirmed = await turnOnAlerts(key);
    if (confirmed === false) setResult('Alerts were not allowed, so this device will not be told.');
    setEndpoint(confirmed || null);
  }, "Couldn't turn on alerts on this device");

  const turnOff = () => attempt(async () => {
    try {
      await turnOffAlerts();
      setEndpoint(null);
    } catch (error) {
      if (!error.stillOn) setEndpoint(null);
      throw error;
    }
  }, "Couldn't finish turning alerts off");

  const test = () => attempt(async () => {
    const { devices } = await notificationsApi.test();
    setResult(testResult(devices));
  }, "Couldn't send a test alert");

  return { key, support, on: endpoint !== null, result, busy: busy.has('alerts'), turnOn, turnOff, test };
}
