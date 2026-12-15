/**
 * Liminal mock server — run alongside `npm run dev` to preview the frontend without a backend.
 *
 * Usage:
 *   node mock-server.cjs
 *
 * Starts on port 8081 (matches vite.config.js proxy target).
 * JWT is not verified — any request is treated as the mock user.
 */

const http = require('http');

// ---------------------------------------------------------------------------
// Mock data
// ---------------------------------------------------------------------------

let config = {
  id: 1,
  sonosEnabled: true,
  spotifyEnabled: false,
  spotifyConnected: false,
  wakeServiceType: 'CLASSIC_FM',
  wakeStreamId: 'classicfm',
  wakePlaylistId: null,
  sleepServiceType: 'CLASSIC_FM',
  sleepStreamId: 'classicfm-calm',
  sleepPlaylistId: null,
  sonosDeviceIds: ['player-1'],
  sonosDeviceNames: ['Living Room'],
  sonosHouseholdId: null,
  sonosHouseholdName: null,
  spotifyDeviceId: null,
  sleepRampMinutes: 35,
  sleepFadeCurve: 'LOGARITHMIC',
  hueEnabled: false,
  hueBridgeIp: null,
  hueAppKey: null,
  hueRoomIds: [],
  hueRoomNames: [],
};

const devices = [
  { id: 'player-1', name: 'Era 100', room: 'Living Room', type: 'SONOS', active: false },
  { id: 'player-2', name: 'Era 300', room: 'Bedroom',     type: 'SONOS', active: false },
];

const hueRooms = [
  { id: 'gl-uuid-living',  name: 'Living Room' },
  { id: 'gl-uuid-bedroom', name: 'Bedroom'     },
  { id: 'gl-uuid-kitchen', name: 'Kitchen'     },
];

const households = [
  { id: 'household-abc', name: 'Home' },
];

const alarms = [
  {
    id: 1,
    alarmType: 'RECURRING',
    days: ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY'],
    date: null,
    wakeTime: '07:00',
    startVolume: 10,
    targetVolume: 60,
    rampDurationMinutes: 30,
    enabled: true,
  },
];

// ---------------------------------------------------------------------------
// Router helpers
// ---------------------------------------------------------------------------

function readBody(req) {
  return new Promise((resolve) => {
    let data = '';
    req.on('data', chunk => { data += chunk; });
    req.on('end', () => {
      try { resolve(JSON.parse(data)); } catch { resolve({}); }
    });
  });
}

function send(res, status, body) {
  const json = JSON.stringify(body);
  res.writeHead(status, { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(json) });
  res.end(json);
}

// ---------------------------------------------------------------------------
// Request handler
// ---------------------------------------------------------------------------

const server = http.createServer(async (req, res) => {
  const url = req.url.split('?')[0];
  const method = req.method;

  // Newlines in a request path must not be able to forge a log line.
  console.log(`${method} ${url.replace(/[\r\n]/g, '')}`);

  // Health
  if (url === '/actuator/health') {
    return send(res, 200, { status: 'UP' });
  }

  // Auth
  if (method === 'POST' && url === '/api/auth/login') {
    return send(res, 200, { token: 'mock-jwt-token' });
  }
  if (method === 'POST' && url === '/api/auth/register') {
    return send(res, 200, { token: 'mock-jwt-token' });
  }

  // User
  if (method === 'GET' && url === '/api/users/me') {
    return send(res, 200, { id: 1, username: 'admin', displayName: 'Admin', role: 'ADMIN' });
  }

  // Config
  if (method === 'GET' && url === '/api/config') {
    return send(res, 200, config);
  }
  if (method === 'PUT' && url === '/api/config') {
    const body = await readBody(req);
    // Preserve fields not in body (e.g. hueAppKey if omitted)
    config = {
      ...config,
      ...body,
      hueAppKey: body.hueAppKey ?? config.hueAppKey,
    };
    return send(res, 200, config);
  }
  if (method === 'PATCH' && url === '/api/config/services/sonos') {
    const body = await readBody(req);
    config.sonosEnabled = body.enabled;
    return send(res, 200, config);
  }
  if (method === 'PATCH' && url === '/api/config/services/spotify') {
    const body = await readBody(req);
    if (body.enabled && !config.spotifyConnected) {
      return send(res, 409, { error: 'Connect Spotify first via OAuth.' });
    }
    config.spotifyEnabled = body.enabled;
    return send(res, 200, config);
  }
  if (method === 'PATCH' && url === '/api/config/services/hue') {
    const body = await readBody(req);
    if (body.enabled && !config.hueBridgeIp) {
      return send(res, 409, { error: 'Configure Hue bridge IP and app key first.' });
    }
    config.hueEnabled = body.enabled;
    return send(res, 200, config);
  }
  if (method === 'GET' && url === '/api/config/devices') {
    return send(res, 200, devices);
  }
  if (method === 'GET' && url === '/api/config/devices/hue') {
    return send(res, 200, hueRooms);
  }
  if (method === 'GET' && url === '/api/config/households') {
    return send(res, 200, households);
  }
  if (method === 'PATCH' && url === '/api/config/household') {
    const body = await readBody(req);
    config.sonosHouseholdId = body.householdId;
    config.sonosHouseholdName = households.find(h => h.id === body.householdId)?.name || body.householdId;
    return send(res, 200, config);
  }

  // Alarms
  if (method === 'GET' && url === '/api/alarms') {
    return send(res, 200, alarms);
  }
  if (method === 'GET' && url === '/api/alarms/active') {
    return send(res, 200, null);
  }
  if (method === 'POST' && url === '/api/alarms') {
    const body = await readBody(req);
    const alarm = { ...body, id: alarms.length + 1 };
    alarms.push(alarm);
    return send(res, 200, alarm);
  }
  if (method === 'PUT' && /^\/api\/alarms\/\d+$/.test(url)) {
    const id = parseInt(url.split('/')[3]);
    const body = await readBody(req);
    const idx = alarms.findIndex(a => a.id === id);
    if (idx >= 0) alarms[idx] = { ...alarms[idx], ...body };
    return send(res, 200, alarms[idx] || body);
  }
  if (method === 'DELETE' && /^\/api\/alarms\/\d+$/.test(url)) {
    const id = parseInt(url.split('/')[3]);
    const idx = alarms.findIndex(a => a.id === id);
    if (idx >= 0) alarms.splice(idx, 1);
    return send(res, 204, {});
  }
  if (method === 'PATCH' && /^\/api\/alarms\/\d+\/enabled$/.test(url)) {
    const id = parseInt(url.split('/')[3]);
    const body = await readBody(req);
    const alarm = alarms.find(a => a.id === id);
    if (alarm) alarm.enabled = body.enabled;
    return send(res, 200, alarm || {});
  }
  if (method === 'POST' && /^\/api\/alarms\/\d+\/snooze$/.test(url)) {
    const restartTime = new Date(Date.now() + 9 * 60_000).toISOString();
    return send(res, 200, { restartTime });
  }
  if (method === 'DELETE' && /^\/api\/alarms\/\d+\/snooze$/.test(url)) {
    return send(res, 204, {});
  }
  if (method === 'POST' && /^\/api\/alarms\/\d+\/stop$/.test(url)) {
    return send(res, 204, {});
  }

  // Sleep
  if (method === 'POST' && url === '/api/sleep/start') {
    return send(res, 200, {});
  }
  if (method === 'POST' && url === '/api/sleep/stop') {
    return send(res, 200, {});
  }
  if (method === 'GET' && url === '/api/sleep/active') {
    return send(res, 200, false);
  }

  // Chaos — Sonos (existing)
  if (method === 'GET' && url === '/api/test-bench/chaos') {
    return send(res, 200, {
      failureRate: 0, failNextSteps: 0, tokenKilled: false,
      networkBlackedOut: false, callbacksBlocked: false,
      anyActive: false,
      hue: { stepFailureRate: 0, failNextSteps: 0, bridgeUnreachable: false, authKilled: false, ctRejected: false, anyActive: false },
    });
  }
  if (method === 'POST' && url === '/api/test-bench/chaos/failure-rate') { return send(res, 200, {}); }
  if (method === 'POST' && url === '/api/test-bench/chaos/fail-next') { return send(res, 200, {}); }
  if (method === 'POST' && url === '/api/test-bench/chaos/drop-playback') { return send(res, 200, {}); }
  if (method === 'POST' && url === '/api/test-bench/chaos/kill-token') { return send(res, 200, {}); }
  if (method === 'POST' && url === '/api/test-bench/chaos/network-blackout') { return send(res, 200, {}); }
  if (method === 'POST' && url === '/api/test-bench/chaos/block-callbacks') { return send(res, 200, {}); }
  if (method === 'DELETE' && url === '/api/test-bench/chaos') { return send(res, 200, {}); }

  // Chaos — Hue
  if (method === 'POST' && url === '/api/test-bench/chaos/hue/step-failure-rate') { return send(res, 200, {}); }
  if (method === 'POST' && url === '/api/test-bench/chaos/hue/fail-next') { return send(res, 200, {}); }
  if (method === 'POST' && url === '/api/test-bench/chaos/hue/bridge-unreachable') { return send(res, 200, {}); }
  if (method === 'POST' && url === '/api/test-bench/chaos/hue/kill-auth') { return send(res, 200, {}); }
  if (method === 'POST' && url === '/api/test-bench/chaos/hue/reject-ct') { return send(res, 200, {}); }
  if (method === 'POST' && url === '/api/test-bench/chaos/hue/external-override') { return send(res, 200, {}); }
  if (method === 'DELETE' && url === '/api/test-bench/chaos/hue') { return send(res, 200, {}); }

  // Notifications
  if (method === 'POST' && url === '/api/notifications/subscribe') {
    return send(res, 200, {});
  }

  // 404 fallback
  console.warn(`  → 404 Not Found`);
  send(res, 404, { error: 'Not found' });
});

server.listen(8081, () => {
  console.log('Liminal mock server running on http://localhost:8081');
  console.log('Run `npm run dev` in another terminal, then open http://localhost:5173');
});
