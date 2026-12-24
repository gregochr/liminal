import { getToken, events } from './api.js';

const FIRST_DELAY_MS = 1000;
const MAX_DELAY_MS = 30000;
const TICKET = /^[\w-]+$/;

// Event name on the wire -> the handler that takes its data.
const EVENT_HANDLERS = {
  'state': 'onState',
  'sleep:failed': 'onSleepFailed',
  'wake:failed': 'onWakeFailed',
};

/**
 * Follows the event stream until the returned function is called.
 *
 * The JWT is never put in a URL: it is exchanged for a ticket worth 60 seconds. So the browser's own
 * retry, with the old ticket, would be refused. On any error the stream is closed and opened again with
 * a new ticket, after 1, 2, 4, 8, 16 and then 30 seconds. The wait starts over once a state arrives.
 * A page that comes back into view connects afresh, because a phone can leave a stream silently dead.
 *
 * handlers: onState, onSleepFailed, onWakeFailed, onDown(error), onBadEvent(name, error).
 */
export function connectLiveUpdates(handlers) {
  let source = null;
  let timer = null;
  let delay = FIRST_DELAY_MS;
  // Each connection attempt takes a number; a later attempt or a close() makes the earlier ones void.
  let attempt = 0;

  const drop = () => {
    attempt += 1;
    clearTimeout(timer);
    source?.close();
    source = null;
  };

  const retry = (error) => {
    drop();
    handlers.onDown(error);
    timer = setTimeout(connect, delay);
    delay = Math.min(delay * 2, MAX_DELAY_MS);
  };

  const listen = (stream, name, handlerName) => {
    stream.addEventListener(name, (event) => {
      try {
        handlers[handlerName](JSON.parse(event.data));
        if (name === 'state') delay = FIRST_DELAY_MS;
      } catch (error) {
        handlers.onBadEvent(name, error);
      }
    });
  };

  // Anything that goes wrong while opening is a reason to try again.
  const connect = () => {
    open().catch(retry);
  };

  async function open() {
    if (!getToken()) return;
    drop();
    const mine = attempt;
    let ticket;
    try {
      ({ ticket } = await events.ticket());
    } catch (error) {
      if (mine === attempt) retry(error);
      return;
    }
    if (mine !== attempt) return;
    // The server's tickets are URL-safe base64. Nothing else goes into the address.
    if (!TICKET.test(ticket)) {
      retry(new Error('The server sent an unusable ticket'));
      return;
    }
    source = new EventSource(`/api/events?ticket=${encodeURIComponent(ticket)}`);
    Object.entries(EVENT_HANDLERS).forEach(([name, handlerName]) => listen(source, name, handlerName));
    source.onerror = () => retry();
  }

  const onVisible = () => {
    if (document.visibilityState !== 'visible') return;
    delay = FIRST_DELAY_MS;
    connect();
  };
  document.addEventListener('visibilitychange', onVisible);
  connect();

  return () => {
    document.removeEventListener('visibilitychange', onVisible);
    drop();
  };
}
