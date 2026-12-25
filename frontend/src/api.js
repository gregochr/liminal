const API_BASE = '';

let token = localStorage.getItem('liminal_token');
let onAuthError = null;

export function setAuthErrorHandler(handler) {
  onAuthError = handler;
}

export function getToken() {
  return token;
}

export function setToken(t) {
  token = t;
  if (t) {
    localStorage.setItem('liminal_token', t);
  } else {
    localStorage.removeItem('liminal_token');
  }
}

// Why the server, or whatever stood in for it, refused.
function reasonIn(text, status) {
  const fallback = { message: `HTTP ${status}` };
  if (!text) return fallback;
  let json;
  try {
    json = JSON.parse(text);
  } catch {
    // HTML error pages (e.g. Cloudflare): their title says more than the markup.
    const title = /<title>(.*?)<\/title>/i.exec(text);
    return title ? { message: title[1] } : fallback;
  }
  // Spring's own body for an exception the app did not handle: its "error" is not a sentence for a person.
  if (json?.timestamp && json?.path) return fallback;
  const said = json?.error || json?.message;
  return {
    message: said || fallback.message,
    // The app wrote this message, as opposed to a proxy's HTML error page or our own
    // "HTTP <n>" fallback. The UI shows the former verbatim.
    fromServer: Boolean(said),
    // ValidationErrorHandler answers 400 with { error, fields: { name: problem } }.
    // Keeping the fields is what lets the UI say *which* input was rejected.
    fields: typeof json?.fields === 'object' ? json.fields : null,
  };
}

async function errorFrom(res) {
  const text = await res.text().catch(() => '');
  const { message, fields, fromServer } = reasonIn(text, res.status);
  const err = new Error(message);
  err.status = res.status;
  if (fields) err.fields = fields;
  if (fromServer) err.fromServer = true;
  return err;
}

// Every answer of the app is JSON or empty. Anything else is somebody else's page, such as a proxy's
// sign-in, and must not pass for success.
async function answerOf(res) {
  const text = await res.text();
  if (!text) return null;
  try {
    return JSON.parse(text);
  } catch {
    throw new Error('The answer was not from the Liminal server.');
  }
}

// A 401 ends the session only if the refused token is still the one held: it may have been replaced
// by signing in again while the request was on its way.
function signOut(refused) {
  if (refused !== token) return;
  setToken(null);
  if (onAuthError) onAuthError();
}

async function request(method, path, body) {
  const sent = token;
  const headers = {};
  if (sent) headers.Authorization = `Bearer ${sent}`;
  if (body !== undefined) headers['Content-Type'] = 'application/json';

  const res = await fetch(`${API_BASE}${path}`, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  });

  // With no token there is no session to end: a refused sign-in is an ordinary error.
  if (res.status === 401 && sent) {
    const error = new Error('Unauthorized');
    // Another token is held now, so nobody has been signed out. None held means this session has ended.
    error.superseded = token !== null && token !== sent;
    signOut(sent);
    throw error;
  }
  if (!res.ok) throw await errorFrom(res);
  return answerOf(res);
}

// Auth
export const auth = {
  login: (username, password) => request('POST', '/api/auth/login', { username, password }),
  register: (username, displayName, password) =>
    request('POST', '/api/auth/register', { username, displayName, password }),
};

// Users
export const users = {
  me: () => request('GET', '/api/users/me'),
};

// Alarms
export const alarms = {
  list: () => request('GET', '/api/alarms'),
  create: (alarm) => request('POST', '/api/alarms', alarm),
  update: (id, alarm) => request('PUT', `/api/alarms/${id}`, alarm),
  delete: (id) => request('DELETE', `/api/alarms/${id}`),
  toggleEnabled: (id, enabled) => request('PATCH', `/api/alarms/${id}/enabled`, { enabled }),
  snooze: (id) => request('POST', `/api/alarms/${id}/snooze`),
  cancelSnooze: (id) => request('DELETE', `/api/alarms/${id}/snooze`),
  stop: (id) => request('POST', `/api/alarms/${id}/stop`),
};

// Config. update() sends the whole object: the server replaces what it holds.
export const config = {
  get: () => request('GET', '/api/config'),
  update: (cfg) => request('PUT', '/api/config', cfg),
};

// What sonos-service and hue-service offer, through the Liminal server.
export const catalogue = {
  get: () => request('GET', '/api/catalogue'),
};

// Sleep
export const sleep = {
  start: () => request('POST', '/api/sleep/start'),
  stop: () => request('POST', '/api/sleep/stop'),
};

// Notifications
export const notifications = {
  key: () => request('GET', '/api/notifications/key'),
  subscribe: (subscription) => request('POST', '/api/notifications/subscribe', subscription),
  test: () => request('POST', '/api/notifications/test'),
  unsubscribe: (endpoint) => request('DELETE', '/api/notifications/subscribe', { endpoint }),
};

export const events = {
  // Exchanges the JWT for a 60-second ticket, so the token itself never enters a URL.
  ticket: () => request('POST', '/api/events/ticket'),
};

// Health
export const health = {
  check: () => fetch('/actuator/health').then(r => r.ok ? 'ok' : 'error').catch(() => 'error'),
};
