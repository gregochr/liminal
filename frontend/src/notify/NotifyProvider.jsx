import { useState, useRef, useCallback, useEffect, useMemo } from 'react';
import { createPortal } from 'react-dom';
import { NotifyContext } from './NotifyContext.js';
import { ToastHostContext } from './ToastHostContext.js';
import { describeError, isAuthError } from './describeError.js';
import './toast.css';

// Background notices clear themselves; action failures never do.
const BACKGROUND_MS = 10000;
// A burst of failures (server down: three loaders and a poll) must not bury the screen.
// The oldest give way first.
const MAX_VISIBLE = 4;

const timeFormat = { hour: '2-digit', minute: '2-digit', hour12: true };

// Over the cap, a background notice goes before an action failure: the one you can
// afford to miss gives way to the one you cannot.
function trim(items) {
  const next = [...items];
  while (next.length > MAX_VISIBLE) {
    let victim = next.length - 1;
    for (let i = next.length - 1; i >= 0; i--) {
      if (next[i].kind === 'background') { victim = i; break; }
    }
    next.splice(victim, 1);
  }
  return next;
}

const closeIcon = (
  <svg width="12" height="12" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" viewBox="0 0 24 24" aria-hidden="true">
    <path d="M6 6l12 12M18 6L6 18" />
  </svg>
);

// A failed action. Its own card, red, and it stays until dismissed.
function ActionToast({ item, onDismiss }) {
  return (
    // alert interrupts a screen reader; status waits its turn. That is the same
    // distinction the visual design makes.
    <div className="toast toast-action" role="alert">
      <div className="toast-icon" aria-hidden="true">!</div>
      <div className="toast-body">
        <div className="toast-title">{item.title}</div>
        {item.detail && <div className="toast-detail">{item.detail}</div>}
        {item.consequence && <div className="toast-consequence">{item.consequence}</div>}
        <div className="toast-meta">
          {item.at.toLocaleTimeString([], timeFormat)}
          {item.onRetry && (
            <button
              type="button"
              className="toast-retry"
              onClick={() => { onDismiss(item.id); item.onRetry(); }}
            >Try again</button>
          )}
        </div>
      </div>
      <button
        type="button"
        className="toast-dismiss"
        aria-label={`Dismiss: ${item.title}`}
        onClick={() => onDismiss(item.id)}
      >{closeIcon}</button>
    </div>
  );
}

function NoticeRow({ item, onDismiss }) {
  useEffect(() => {
    if (item.persist) return undefined;
    const timer = setTimeout(() => onDismiss(item.id), BACKGROUND_MS);
    return () => clearTimeout(timer);
  }, [item.persist, item.id, onDismiss]);

  // Detail and consequence share a line here, so each must read as its own sentence.
  const sentence = (text) => (/[.!?]$/.test(text) ? text : `${text}.`);
  const detail = [item.detail, item.consequence].filter(Boolean).map(sentence).join(' ');
  return (
    <div className="notice-row">
      <div className="notice-text">
        <div className="toast-title">{item.title}</div>
        {detail && <div className="toast-detail">{detail}</div>}
      </div>
      <button
        type="button"
        className="toast-dismiss toast-dismiss-sm"
        aria-label={`Dismiss: ${item.title}`}
        onClick={() => onDismiss(item.id)}
      >{closeIcon}</button>
    </div>
  );
}

// Failed background refreshes share ONE quiet card, however many there are. A server that
// is down fails three loaders at once; three cards would cover half the screen to report
// something the user did not ask for and cannot act on.
function NoticeCard({ items, onDismiss }) {
  return (
    <div className="toast toast-background" role="status">
      <div className="toast-icon" aria-hidden="true">i</div>
      <div className="toast-body">
        {items.map(item => (
          <NoticeRow key={item.id} item={item} onDismiss={onDismiss} />
        ))}
      </div>
    </div>
  );
}

export default function NotifyProvider({ children }) {
  const [items, setItems] = useState([]);
  // An open modal dialog, which everything outside is behind.
  const [host, setHost] = useState(null);
  const nextId = useRef(1);

  const dismiss = useCallback((id) => {
    setItems(prev => prev.filter(i => i.id !== id));
  }, []);

  const report = useCallback((kind, title, error, options = {}) => {
    // The stack is still the fastest way to debug. It just no longer has to be the only
    // thing that happens.
    console.error(`${title}:`, error);

    // A 401 bounces the app to the login screen. Three requests in flight means three
    // 401s; one "signed out" explains the bounce better than three "couldn't ..."s.
    const signedOut = isAuthError(error);

    const item = signedOut
      ? {
          kind: 'action',
          key: 'session-expired',
          title: 'Signed out',
          detail: describeError(error),
        }
      : {
          kind,
          key: options.key ?? `${kind}:${title}`,
          title,
          detail: options.detail ?? describeError(error),
          consequence: options.consequence,
          onRetry: options.onRetry,
          persist: options.persist,
        };

    setItems(prev => {
      const without = prev.filter(i => i.key !== item.key);
      return trim([{ ...item, id: nextId.current++, at: new Date() }, ...without]);
    });
  }, []);

  // For a failure that has fixed itself: a warning that outlives its cause is its own lie.
  const clear = useCallback((key) => {
    setItems(prev => prev.filter(i => i.key !== key));
  }, []);

  const notify = useMemo(() => ({
    actionFailed: (title, error, options) => report('action', title, error, options),
    backgroundFailed: (title, error, options) => report('background', title, error, options),
    clear,
  }), [report, clear]);

  const region = (
    <div className="toast-region" role="region" aria-label="Notifications">
      {items.filter(i => i.kind === 'action').map(item => (
        <ActionToast key={item.id} item={item} onDismiss={dismiss} />
      ))}
      {items.some(i => i.kind === 'background') && (
        <NoticeCard items={items.filter(i => i.kind === 'background')} onDismiss={dismiss} />
      )}
    </div>
  );

  return (
    <NotifyContext.Provider value={notify}>
      <ToastHostContext.Provider value={setHost}>
        {children}
      </ToastHostContext.Provider>
      {host ? createPortal(region, host) : region}
    </NotifyContext.Provider>
  );
}
