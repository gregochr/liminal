import { sessionDetail, sleepTitle } from './text.js';
import { sleepMissing, sleepSummary } from './sleepReadiness.js';

const moon = (
  <svg width="22" height="22" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24" aria-hidden="true">
    <path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"/>
  </svg>
);

function MoonButton({ label, hint, active, disabled, onClick }) {
  return (
    <div className="card-action">
      <button
        type="button"
        className={`sleep-moon-btn${active ? ' sleep-icon-active' : ''}`}
        disabled={disabled}
        aria-label={label}
        onClick={onClick}
      >{moon}</button>
      <div className="btn-hint-light">{hint}</div>
    </div>
  );
}

// `known` is false until the server has said what is playing.
function headline(session, known) {
  if (session) return { title: sleepTitle(session.phase), sub: sessionDetail(session) };
  return { title: 'Sleep?', sub: known ? null : 'Checking what is playing\u2026' };
}

export default function SleepCard({ session, known, config, busy, onStart, onStop }) {
  const { title, sub } = headline(session, known);
  // A finished fade can be started again; the server says no if it must.
  const startable = !session || session.phase === 'ENDED';

  return (
    <div className={`sleep-card${session ? ' sleep-active' : ''}`}>
      <div className="sleep-card-text">
        <div className="sleep-label">{title}</div>
        <div className="sleep-sub">{sub ?? sleepSummary(config)}</div>
      </div>
      <div className="sleep-card-actions">
        {startable && (
          <MoonButton
            label="Start sleep"
            hint="Start"
            disabled={busy.has('sleep-start') || Boolean(sleepMissing(config))}
            onClick={onStart}
          />
        )}
        {session && (
          <MoonButton label="Stop sleep" hint="Stop" active disabled={busy.has('sleep-stop')} onClick={onStop} />
        )}
      </div>
    </div>
  );
}
