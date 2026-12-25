import SleepCard from '../session/SleepCard.jsx';
import { SnoozeCard, WakeCard } from '../session/WakeCards.jsx';
import { sleepTitle, stopGaveUp, wakeTitle } from '../session/text.js';

function announcement(state) {
  if (!state) return '';
  const parts = state.wakes.map(wake => wakeTitle(wake.phase));
  if (state.sleep) parts.unshift(sleepTitle(state.sleep.phase));
  if (state.snoozes.length) parts.push('Alarm snoozed');
  return parts.join('. ');
}

function IdleWake({ text }) {
  return (
    <div className="off-card snooze-disabled">
      <div className="off-card-left">
        <div className="snooze-title">{text}</div>
      </div>
    </div>
  );
}

export default function TransitionsScreen({ live, config, alarmList, actions }) {
  const { busy } = actions;
  const { state, down } = live;
  const wakes = state?.wakes ?? [];
  // A wake can outlive its alarm, deleted while ringing, and the list may not have loaded: ask for both.
  const stoppable = [...new Set([...alarmList.map(a => a.id), ...wakes.map(wake => wake.alarmId)])];
  const snoozes = state?.snoozes ?? [];

  const nameOf = (id) => {
    const alarm = alarmList.find(a => a.id === id);
    return alarm ? `${alarm.wakeTime.slice(0, 5)} alarm` : 'Alarm';
  };

  return (
    <>
      <div className="header">
        <div className="header-top">
          <div>
            <div className="app-name">Liminal</div>
            <div className="app-tagline">sleep transitions</div>
          </div>
        </div>
      </div>

      <p className="sr-only" aria-live="polite">{announcement(state)}</p>
      <output className="stop-notice">{actions.notice}</output>

      {/* Also when a stop gave up: what it gave up on may have no card left to press Stop on. */}
      {(down || stopGaveUp(state?.banners ?? [])) && (
        <div className="section">
          <button
            type="button"
            className="btn btn-danger btn-wide"
            disabled={busy.has('stop-all')}
            onClick={() => actions.stopEverything(stoppable)}
          >Stop everything</button>
        </div>
      )}

      {/* Sleep */}
      <div className="sleep-section">
        <div className="section-header">
          <span className="section-title">Sleep</span>
        </div>
        <SleepCard
          session={state?.sleep}
          known={Boolean(state)}
          config={config}
          busy={busy}
          onStart={actions.startSleep}
          onStop={actions.stopSleep}
        />
      </div>

      {/* Wake Up */}
      <div className="section wake-cards">
        <div className="section-header">
          <span className="section-title">Wake Up</span>
        </div>
        {!state && <IdleWake text="Not known whether an alarm is ringing" />}
        {state && !wakes.length && !snoozes.length && <IdleWake text="No active alarm" />}
        {wakes.map(wake => (
          <WakeCard
            key={wake.alarmId}
            session={wake}
            name={nameOf(wake.alarmId)}
            busy={busy}
            onStop={actions.stopAlarm}
            onSnooze={actions.snooze}
          />
        ))}
        {snoozes.map(snooze => (
          <SnoozeCard
            key={snooze.alarmId}
            snooze={snooze}
            name={nameOf(snooze.alarmId)}
            busy={busy}
            onCancel={actions.cancelSnooze}
          />
        ))}
      </div>
    </>
  );
}
