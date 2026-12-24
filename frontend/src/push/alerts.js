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

// Set by "Turn alerts off", so that the silent re-registration respects it.
const OFF_KEY = 'liminal_alerts_off';

// Turning off, or signing out, takes a new number; a registration already on its way then gives up.
let generation = 0;

async function register(key) {
  const mine = generation;
  const registration = await workerRegistration();
  const bytes = decodeKey(key);
  let subscription = await registration.pushManager.getSubscription();
  if (subscription && !hasKey(subscription, bytes)) {
    await subscription.unsubscribe();
    subscription = null;
  }
  if (mine !== generation) return;
  subscription ??= await registration.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: bytes });
  if (mine !== generation) {
    await subscription.unsubscribe();
    return;
  }
  await notifications.subscribe(subscription.toJSON());
}

async function currentSubscription() {
  if (!('serviceWorker' in navigator)) return null;
  const registration = await navigator.serviceWorker.getRegistration();
  return await registration?.pushManager?.getSubscription() ?? null;
}

// The server and the browser are told at the same time, so that a server which is slow or down still leaves
// this browser unsubscribed: a push to it is then refused and the server drops it.
async function dropSubscription() {
  generation += 1;
  const subscription = await currentSubscription();
  if (!subscription) return;
  const results = await Promise.allSettled([
    notifications.unsubscribe(subscription.endpoint),
    subscription.unsubscribe(),
  ]);
  const failed = results.find(result => result.status === 'rejected');
  if (failed) throw failed.reason;
}

/**
 * Asks for permission and registers this device with the server. Call it straight from a tap, with the
 * key already read: an iPhone only asks from a tap. Resolves to false if permission was not given.
 */
export async function turnOnAlerts(key) {
  if (await Notification.requestPermission() !== 'granted') return false;
  localStorage.removeItem(OFF_KEY);
  await register(key);
  return true;
}

/** Stops alerts to this device until somebody turns them on again. */
export async function turnOffAlerts() {
  localStorage.setItem(OFF_KEY, 'true');
  await dropSubscription();
}

/** Takes this device's alerts away from the user who is signing out. Call it while still signed in. */
export async function signOutAlerts() {
  await dropSubscription();
}

/** True when this browser already holds a push subscription. */
export async function isSubscribed() {
  if (alertSupport() !== 'ok' || Notification.permission !== 'granted') return false;
  return Boolean(await currentSubscription());
}

/**
 * Tells the server again about a device where alerts were already allowed, so that a server that has lost
 * the subscription gets it back without anyone having to notice. Asks nothing of the user.
 */
export async function refreshAlerts() {
  if (localStorage.getItem(OFF_KEY) || alertSupport() !== 'ok' || Notification.permission !== 'granted') return;
  const mine = generation;
  const { key } = await notifications.key();
  if (key && mine === generation) await register(key);
}
