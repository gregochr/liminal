// Turns whatever a failed request threw into one sentence a person can act on.
//
// api.js throws Error(message) with `.status` set for HTTP failures, where message is the
// server's `error`/`message` field if it sent one and "HTTP <status>" otherwise. A failed
// fetch() itself (offline, DNS, tunnel down) rejects with a bare TypeError.

const SESSION_EXPIRED = 'Unauthorized';

export function isAuthError(error) {
  return error?.status === 401 || error?.message === SESSION_EXPIRED;
}

/**
 * True when it is certain that nothing was changed: the server refused the request (4xx), or said in its
 * own words why it did not do it. A lost answer, or one from a proxy, leaves that open.
 */
export function isDefiniteNo(error) {
  return (error?.status >= 400 && error?.status < 500) || error?.fromServer === true;
}

function isNetworkError(error) {
  // fetch() rejects with TypeError for every transport-level failure. Nothing the server
  // returned ever has one, because api.js wraps those in Error with a status.
  return error instanceof TypeError;
}

function fieldSummary(fields) {
  if (!fields || typeof fields !== 'object') return '';
  // liminal's own checks answer with a whole sentence; bean validation's "must not be null" needs its field.
  const parts = Object.entries(fields)
    .map(([name, problem]) => (/^[A-Z]/.test(problem) ? problem : `${name} ${problem}`));
  return parts.join('; ');
}

/**
 * A failure as one line for the console: its own text and its stack. Much of that text comes from the
 * server, so its line breaks are taken out: it must not be able to start a log line of its own.
 */
export function logText(error) {
  const own = String(error);
  const stack = typeof error?.stack === 'string' ? error.stack : '';
  // Chrome's stack starts with the error's own text; Safari's and Firefox's leave it out.
  const text = stack.includes(own) ? stack : `${own} ${stack}`;
  return text.replaceAll(/[\r\n]+/g, ' ').trim();
}

export function describeError(error) {
  if (!error) return '';

  if (isAuthError(error)) return 'Your session has expired. Sign in again.';

  if (isNetworkError(error)) {
    return "Can't reach the Liminal server. Check your connection.";
  }

  const status = error.status;
  const message = typeof error.message === 'string' ? error.message : '';
  // When the app itself wrote the message ({"error": "..."}), it knows more than we can
  // infer from the status code, so it wins. Otherwise the message is a proxy's HTML title
  // or api.js's "HTTP <n>" fallback, which is the transport talking, not the app.
  const fromServer = error.fromServer === true;

  if (status === 400 && error.fields) {
    const summary = fieldSummary(error.fields);
    if (summary) return `${(message || 'Invalid request').replace(/\.$/, '')}: ${summary}`;
  }

  if (fromServer && message) return message;

  if (status === 502 || status === 503 || status === 504) {
    return `The Liminal server isn't responding (HTTP ${status}).`;
  }
  if (status === 429) {
    return 'Too many requests. Wait a moment and try again.';
  }
  if (status >= 500) {
    return `The server hit an error (HTTP ${status}).`;
  }

  return message || 'Something went wrong.';
}
