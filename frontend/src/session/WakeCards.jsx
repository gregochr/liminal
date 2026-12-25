import { canSnooze, clockTime, sessionDetail, wakeTitle } from './text.js';

const clockIcon = (
  <svg width="18" height="18" fill="none" stroke="currentColor" strokeWidth="2" viewBox="0 0 24 24" aria-hidden="true">
    <circle cx="12" cy="12" r="10"/>
    <path d="M12 6v6l4 2"/>
  </svg>
);

export function WakeCard({ session, name, busy, onStop, onSnooze }) {
  return (
    <section className="off-card" aria-label={name}>
      <div className="off-card-left">
        <div className="snooze-title">{wakeTitle(session.phase)}</div>
        <div className="snooze-sub">{[name, sessionDetail(session)].filter(Boolean).join(' \u00b7 ')}</div>
      </div>
      <div className="card-actions">
        {canSnooze(session.phase) && (
          <div className="card-action">
            <button
              type="button"
              className="snooze-btn"
              aria-label={`Snooze ${name} for 9 minutes`}
              disabled={busy.has(`snooze-${session.alarmId}`)}
              onClick={() => onSnooze(session.alarmId)}
            >{clockIcon}</button>
            <div className="btn-hint">+9 min</div>
          </div>
        )}
        <div className="card-action">
          <button
            type="button"
            className="alarm-off-btn"
            aria-label={`Stop ${name}`}
            disabled={busy.has(`stop-${session.alarmId}`)}
            onClick={() => onStop(session.alarmId)}
          >Stop</button>
          <div className="btn-hint">End alarm</div>
        </div>
      </div>
    </section>
  );
}

export function SnoozeCard({ snooze, name, busy, onCancel }) {
  return (
    <section className="snooze-card snooze-active" aria-label={`Snoozed ${name}`}>
      <div className="snooze-left">
        <div className="snooze-title">Snoozed</div>
        <div className="snooze-sub">{name} rings again at {clockTime(snooze.restartAt)}</div>
      </div>
      <button
        type="button"
        className="btn btn-ghost btn-small"
        aria-label={`Cancel snooze of ${name}`}
        disabled={busy.has(`cancel-${snooze.alarmId}`)}
        onClick={() => onCancel(snooze.alarmId)}
      >Cancel snooze</button>
    </section>
  );
}
