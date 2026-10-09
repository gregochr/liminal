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

async function request(method, path, body) {
  const headers = {};
  if (token) headers['Authorization'] = `Bearer ${token}`;
  if (body !== undefined) headers['Content-Type'] = 'application/json';

  const res = await fetch(`${API_BASE}${path}`, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });

  if (res.status === 401) {
    setToken(null);
    if (onAuthError) onAuthError();
    throw new Error('Unauthorized');
  }

  if (!res.ok) {
    const text = await res.text().catch(() => '');
    let message = `HTTP ${res.status}`;
    let fields;
    let fromServer = false;
    if (text) {
      try {
        const json = JSON.parse(text);
        message = json.error || json.message || text;
        // The app wrote this message, as opposed to a proxy's HTML error page or our own
        // "HTTP <n>" fallback. The UI shows the former verbatim.
        fromServer = !!(json.error || json.message);
        // ValidationErrorHandler answers 400 with { error, fields: { name: problem } }.
        // Keeping the fields is what lets the UI say *which* input was rejected.
        if (json.fields && typeof json.fields === 'object') fields = json.fields;
      } catch {
        // HTML error pages (e.g. Cloudflare) — extract title or truncate
        const titleMatch = text.match(/<title>(.*?)<\/title>/i);
        message = titleMatch ? titleMatch[1] : `HTTP ${res.status}`;
      }
    }
    const err = new Error(message);
    err.status = res.status;
    if (fields) err.fields = fields;
    if (fromServer) err.fromServer = true;
    throw err;
  }

  if (res.status === 204 || res.headers.get('content-length') === '0') return null;
  const contentType = res.headers.get('content-type') || '';
  if (contentType.includes('application/json')) return res.json();
  return res.text();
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
  active: () => request('GET', '/api/alarms/active'),
  snooze: (id) => request('POST', `/api/alarms/${id}/snooze`),
  cancelSnooze: (id) => request('DELETE', `/api/alarms/${id}/snooze`),
  stop: (id) => request('POST', `/api/alarms/${id}/stop`),
};

// Config
export const config = {
  get: () => request('GET', '/api/config'),
  update: (cfg) => request('PUT', '/api/config', cfg),
  toggleSonos: (enabled) => request('PATCH', '/api/config/services/sonos', { enabled }),
  toggleSpotify: (enabled) => request('PATCH', '/api/config/services/spotify', { enabled }),
  toggleHue: (enabled) => request('PATCH', '/api/config/services/hue', { enabled }),
  devices: () => request('GET', '/api/config/devices'),
  hueRooms: () => request('GET', '/api/config/devices/hue'),
  households: () => request('GET', '/api/config/households'),
  setHousehold: (householdId) => request('PATCH', '/api/config/household', { householdId }),
  testPlayback: (deviceIds, type, streamId, volume) =>
    request('POST', '/api/config/test-playback', { deviceIds, type, streamId, volume }),
  testVolume: (deviceIds, deviceType, volume) =>
    request('POST', '/api/config/test-volume', { deviceIds, deviceType, volume }),
  testPause: (deviceIds, deviceType) =>
    request('POST', '/api/config/test-pause', { deviceIds, deviceType }),
};

// Sleep
export const sleep = {
  start: () => request('POST', '/api/sleep/start'),
  stop: () => request('POST', '/api/sleep/stop'),
  active: () => request('GET', '/api/sleep/active'),
};

// Notifications
export const notifications = {
  subscribe: (subscription) => request('POST', '/api/notifications/subscribe', subscription),
};

// Health
export const events = {
  // Exchanges the JWT for a 60-second ticket, so the token itself never enters a URL.
  ticket: () => request('POST', '/api/events/ticket'),
};

export const health = {
  check: () => fetch('/actuator/health').then(r => r.ok ? 'ok' : 'error').catch(() => 'error'),
};

// Chaos (Test Bench only)
export const chaos = {
  status: () => request('GET', '/api/test-bench/chaos'),
  setFailureRate: (rate) => request('POST', '/api/test-bench/chaos/failure-rate', { rate }),
  failNext: (steps) => request('POST', '/api/test-bench/chaos/fail-next', { steps }),
  dropPlayback: (deviceIds, deviceType) => request('POST', '/api/test-bench/chaos/drop-playback', { deviceIds, deviceType }),
  killToken: () => request('POST', '/api/test-bench/chaos/kill-token'),
  networkBlackout: (durationSeconds) => request('POST', '/api/test-bench/chaos/network-blackout', { durationSeconds }),
  blockCallbacks: (durationSeconds) => request('POST', '/api/test-bench/chaos/block-callbacks', { durationSeconds }),
  clearAll: () => request('DELETE', '/api/test-bench/chaos'),
  hue: {
    setStepFailureRate: (rate) => request('POST', '/api/test-bench/chaos/hue/step-failure-rate', { rate }),
    failNext: (steps) => request('POST', '/api/test-bench/chaos/hue/fail-next', { steps }),
    bridgeUnreachable: (seconds) => request('POST', '/api/test-bench/chaos/hue/bridge-unreachable', { seconds }),
    killAuth: () => request('POST', '/api/test-bench/chaos/hue/kill-auth'),
    rejectCt: () => request('POST', '/api/test-bench/chaos/hue/reject-ct'),
    externalOverride: (userId) => request('POST', '/api/test-bench/chaos/hue/external-override', { userId }),
    clearAll: () => request('DELETE', '/api/test-bench/chaos/hue'),
  },
};
