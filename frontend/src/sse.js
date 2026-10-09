import { getToken, events } from './api.js';

// Event name on the wire -> the handler a screen supplies for it.
const EVENT_HANDLERS = {
  'state': 'onState',
  'sleep:started': 'onSleepStarted',
  'sleep:progress': 'onSleepProgress',
  'sleep:stopped': 'onSleepStopped',
  'sleep:failed': 'onSleepFailed',
  'wake:started': 'onWakeStarted',
  'wake:progress': 'onWakeProgress',
  'wake:snoozed': 'onWakeSnoozed',
  'wake:stopped': 'onWakeStopped',
};

// This module has no React in it, so it cannot raise a notification itself. A screen that
// passes `onError` gets every failure as { kind: 'ticket' | 'event', event?, error } and
// decides how to show it. Without one the failure is only logged, which is the old
// behaviour and the reason a dead live stream used to look exactly like a quiet night.
function reporter(handlers) {
  return (failure) => {
    if (handlers.onError) {
      handlers.onError(failure);
    } else {
      console.error(
        failure.kind === 'ticket'
          ? 'SSE ticket request failed:'
          : `SSE ${failure.event} handling failed:`,
        failure.error,
      );
    }
  };
}

// The JWT is never put in a URL. It lives 7 days, and query strings end up in proxy and
// access logs, browser history and Referer headers — none of which we control. Instead we
// exchange it (over a normal authenticated request) for a ticket worth 60 seconds that
// grants only the event stream.
export async function createEventSource(handlers) {
  const token = getToken();
  if (!token) return null;

  const report = reporter(handlers);

  let ticket;
  try {
    ({ ticket } = await events.ticket());
  } catch (error) {
    report({ kind: 'ticket', error });
    return null;
  }

  const url = `/api/events?ticket=${encodeURIComponent(ticket)}`;
  const es = new EventSource(url);

  for (const [event, handlerName] of Object.entries(EVENT_HANDLERS)) {
    es.addEventListener(event, (e) => {
      try {
        handlers[handlerName]?.(JSON.parse(e.data));
      } catch (error) {
        report({ kind: 'event', event, error });
      }
    });
  }

  es.onerror = () => {
    // EventSource auto-reconnects; server sends fresh state on reconnect
  };

  return es;
}
