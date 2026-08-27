import { getToken, events } from './api.js';

// The JWT is never put in a URL. It lives 7 days, and query strings end up in proxy and
// access logs, browser history and Referer headers — none of which we control. Instead we
// exchange it (over a normal authenticated request) for a ticket worth 60 seconds that
// grants only the event stream.
export async function createEventSource(handlers) {
  const token = getToken();
  if (!token) return null;

  let ticket;
  try {
    ({ ticket } = await events.ticket());
  } catch (e) {
    console.error('SSE ticket request failed:', e);
    return null;
  }

  const url = `/api/events?ticket=${encodeURIComponent(ticket)}`;
  const es = new EventSource(url);

  es.addEventListener('state', (e) => {
    try {
      handlers.onState?.(JSON.parse(e.data));
    } catch (err) {
      console.error('SSE state parse error:', err);
    }
  });

  es.addEventListener('sleep:started', (e) => {
    try {
      handlers.onSleepStarted?.(JSON.parse(e.data));
    } catch (err) {
      console.error('SSE sleep:started parse error:', err);
    }
  });

  es.addEventListener('sleep:progress', (e) => {
    try {
      handlers.onSleepProgress?.(JSON.parse(e.data));
    } catch (err) {
      console.error('SSE sleep:progress parse error:', err);
    }
  });

  es.addEventListener('sleep:stopped', (e) => {
    try {
      handlers.onSleepStopped?.(JSON.parse(e.data));
    } catch (err) {
      console.error('SSE sleep:stopped parse error:', err);
    }
  });

  es.addEventListener('sleep:failed', (e) => {
    try {
      handlers.onSleepFailed?.(JSON.parse(e.data));
    } catch (err) {
      console.error('SSE sleep:failed parse error:', err);
    }
  });

  es.addEventListener('wake:started', (e) => {
    try {
      handlers.onWakeStarted?.(JSON.parse(e.data));
    } catch (err) {
      console.error('SSE wake:started parse error:', err);
    }
  });

  es.addEventListener('wake:progress', (e) => {
    try {
      handlers.onWakeProgress?.(JSON.parse(e.data));
    } catch (err) {
      console.error('SSE wake:progress parse error:', err);
    }
  });

  es.addEventListener('wake:snoozed', (e) => {
    try {
      handlers.onWakeSnoozed?.(JSON.parse(e.data));
    } catch (err) {
      console.error('SSE wake:snoozed parse error:', err);
    }
  });

  es.addEventListener('wake:stopped', (e) => {
    try {
      handlers.onWakeStopped?.(JSON.parse(e.data));
    } catch (err) {
      console.error('SSE wake:stopped parse error:', err);
    }
  });

  es.onerror = () => {
    // EventSource auto-reconnects; server sends fresh state on reconnect
  };

  return es;
}
