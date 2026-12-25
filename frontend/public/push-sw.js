// Alerts. vite.config.js has the generated service worker import this file, so that the worker still does
// everything it did before (precaching, offline start, updating) as well as this.

const FALLBACK_ALERT = {
  title: 'Liminal',
  body: 'Something needs your attention. Open Liminal to check.',
};

// The server sends {"title": "...", "body": "..."}. Anything else still shows an alert.
function readAlert(data) {
  try {
    const { title, body } = data.json();
    if (typeof title === 'string' && title && typeof body === 'string') return { title, body };
  } catch (error) {
    console.error('Unreadable push message:', error);
  }
  return FALLBACK_ALERT;
}

async function openApp() {
  const windows = await globalThis.clients.matchAll({ type: 'window', includeUncontrolled: true });
  if (windows.length > 0) return windows[0].focus();
  return globalThis.clients.openWindow('/');
}

globalThis.addEventListener('push', (event) => {
  const { title, body } = readAlert(event.data);
  event.waitUntil(globalThis.registration.showNotification(title, { body, icon: '/icon-192.png' }));
});

globalThis.addEventListener('notificationclick', (event) => {
  event.notification.close();
  event.waitUntil(openApp());
});
