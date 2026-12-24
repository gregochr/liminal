import { notifications } from '../api.js';

function isIos() {
  return /iPhone|iPad|iPod/.test(navigator.userAgent)
    || (/Macintosh/.test(navigator.userAgent) && navigator.maxTouchPoints > 1);
}

function isInstalled() {
  return navigator.standalone === true || globalThis.matchMedia?.('(display-mode: standalone)').matches === true;
}

/** Whether alerts can be turned on here: 'ok', 'install' (iPhone, not on the home screen), 'unsupported' or 'blocked'. */
export function alertSupport() {
  if (isIos() && !isInstalled()) return 'install';
  if (!('Notification' in globalThis) || !('serviceWorker' in navigator) || !('PushManager' in globalThis)) return 'unsupported';
  if (Notification.permission === 'denied') return 'blocked';
  return 'ok';
}

function decodeKey(key) {
  const base64 = key.replaceAll('-', '+').replaceAll('_', '/');
  const padded = base64.padEnd(Math.ceil(base64.length / 4) * 4, '=');
  return Uint8Array.from(atob(padded), c => c.codePointAt(0));
}

// A subscription made with another server key is useless: pushes to it are refused.
function hasKey(subscription, bytes) {
  const current = subscription.options?.applicationServerKey;
  if (!current) return true;
  const have = new Uint8Array(current);
  return have.length === bytes.length && have.every((byte, i) => byte === bytes[i]);
}

async function workerRegistration() {
  if (!await navigator.serviceWorker.getRegistration()) {
    throw new Error("The app's background worker is not installed yet. Reload the app and try again.");
  }
  return navigator.serviceWorker.ready;
}

async function register(key) {
  const registration = await workerRegistration();
  const bytes = decodeKey(key);
  let subscription = await registration.pushManager.getSubscription();
  if (subscription && !hasKey(subscription, bytes)) {
    await subscription.unsubscribe();
    subscription = null;
  }
  subscription ??= await registration.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: bytes });
  await notifications.subscribe(subscription.toJSON());
}

/**
 * Asks for permission and registers this device with the server. Call it straight from a tap, with the
 * key already read: an iPhone only asks from a tap. Resolves to false if permission was not given.
 */
export async function turnOnAlerts(key) {
  if (await Notification.requestPermission() !== 'granted') return false;
  await register(key);
  return true;
}

/** True when this browser already holds a push subscription. */
export async function isSubscribed() {
  if (alertSupport() !== 'ok' || Notification.permission !== 'granted') return false;
  const registration = await navigator.serviceWorker.getRegistration();
  return Boolean(await registration?.pushManager.getSubscription());
}

/**
 * Tells the server again about a device where alerts were already allowed, so that a server that has lost
 * the subscription gets it back without anyone having to notice. Asks nothing of the user.
 */
export async function refreshAlerts() {
  if (alertSupport() !== 'ok' || Notification.permission !== 'granted') return;
  const { key } = await notifications.key();
  if (key) await register(key);
}
