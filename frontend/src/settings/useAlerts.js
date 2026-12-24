import { useEffect, useState } from 'react';
import { notifications as notificationsApi } from '../api.js';
import { alertSupport, isSubscribed, turnOffAlerts, turnOnAlerts } from '../push/alerts.js';
import { useNotify } from '../notify/useNotify.js';

function testResult(devices) {
  if (devices === 0) return 'The test alert reached 0 devices. Nobody would be told if an alarm failed.';
  return `The test alert reached ${devices} ${devices === 1 ? 'device' : 'devices'}.`;
}

/** Alerts on this device. `key` is undefined while it is read, and null when the server has none. */
export function useAlerts() {
  const notify = useNotify();
  const [key, setKey] = useState(undefined);
  const [support, setSupport] = useState(alertSupport);
  const [on, setOn] = useState(false);
  const [result, setResult] = useState(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    let cancelled = false;
    notificationsApi.key()
      .then((answer) => {
        if (!cancelled) setKey(answer.key);
      })
      .catch((error) => {
        if (!cancelled) notify.backgroundFailed("Couldn't check whether alerts are set up", error, { key: 'alert-key' });
      });
    isSubscribed()
      .then((subscribed) => {
        if (!cancelled) setOn(subscribed);
      })
      .catch(error => console.error('Could not read the push subscription:', error));
    return () => { cancelled = true; };
  }, [notify]);

  const attempt = async (action, title) => {
    setBusy(true);
    setResult(null);
    try {
      await action();
    } catch (error) {
      notify.actionFailed(title, error, { consequence: 'You may not be told if an alarm fails.' });
    } finally {
      setSupport(alertSupport());
      setBusy(false);
    }
  };

  const turnOn = () => attempt(async () => {
    const allowed = await turnOnAlerts(key);
    setOn(allowed);
    if (!allowed) setResult('Alerts were not allowed, so this device will not be told.');
  }, "Couldn't turn on alerts on this device");

  const test = () => attempt(async () => {
    const { devices } = await notificationsApi.test();
    setResult(testResult(devices));
  }, "Couldn't send a test alert");

  const turnOff = () => attempt(async () => {
    try {
      await turnOffAlerts();
    } finally {
      // The browser is unsubscribed even when the server could not be told.
      setOn(await isSubscribed());
    }
  }, "Couldn't finish turning alerts off");

  return { key, support, on, result, busy, turnOn, turnOff, test };
}
