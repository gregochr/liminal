import { useState } from 'react';
import { DAYS, dayShort, dayFull } from '../constants.js';
import { useCatalogue } from '../live/useCatalogue.js';
import AlarmForm from '../alarms/AlarmForm.jsx';
import AlarmNotes from '../alarms/AlarmNotes.jsx';
import { wakeLabel } from '../alarms/wakeLabel.js';
import { alarmKey } from '../alarms/useAlarmActions.js';

function daysOf(alarm) {
  return alarm.alarmType === 'ONE_OFF' ? [alarm.date || 'One-off'] : [...new Set(alarm.days ?? [])];
}

// Weekdays in week order, then one-off dates.
function groupByDay(alarmList) {
  const groups = new Map();
  alarmList.forEach(alarm => daysOf(alarm).forEach(day => {
    groups.set(day, [...(groups.get(day) ?? []), alarm]);
  }));
  const order = [...DAYS, ...alarmList.filter(a => a.alarmType === 'ONE_OFF').map(a => a.date)];
  return [...groups].sort(([a], [b]) => order.indexOf(a) - order.indexOf(b));
}

const repeatIcon = (
  <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
    <path d="M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8"/>
    <path d="M3 3v5h5"/>
  </svg>
);

function Recurrence({ alarm }) {
  if (alarm.alarmType !== 'RECURRING') return <span className="alarm-badge">One-off</span>;
  // Only an alarm with days is listed, under each of them.
  const { days } = alarm;
  return (
    <span className="recur-icon" title={`Every ${days.map(dayFull).join(', ')}`}>
      {repeatIcon}
      <span>{days.map(dayShort).join(', ')}</span>
    </span>
  );
}

function AlarmCard({ alarm, config, catalogue, busy, onEdit, onToggle }) {
  const time = alarm.wakeTime.slice(0, 5);
  // Time and days or date, so that two alarms do not have controls with the same name.
  const spoken = [time, ...daysOf(alarm).map(dayShort)].join(', ');

  return (
    <div className="alarm-entry">
      <div className={`alarm-card${alarm.enabled ? '' : ' disabled'}`}>
        <div className="alarm-time">{time}</div>
        <div className="alarm-label">{wakeLabel(config)}</div>
        <div className="alarm-meta">
          <div className="vol-bar">
            <div className="vol-line" />
            <span className="vol-text">{alarm.startVolume}% &rarr; {alarm.targetVolume}%</span>
          </div>
          <div className="alarm-ramp">{alarm.rampDurationMinutes} min ramp up</div>
          <div className="alarm-recur"><Recurrence alarm={alarm} /></div>
        </div>
        <div className="alarm-actions">
          <div className="card-action">
            <button type="button" className="alarm-edit-btn" onClick={() => onEdit(alarm)} aria-label={`Edit alarm at ${spoken}`}>
              <svg width="13" height="13" fill="none" stroke="currentColor" strokeWidth="2" viewBox="0 0 24 24" aria-hidden="true">
                <path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7"/>
                <path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z"/>
              </svg>
            </button>
            <div className="btn-hint">Edit</div>
          </div>
          <div className="card-action">
            <label className="alarm-toggle">
              <span className="sr-only">Alarm at {spoken}</span>
              <input
                type="checkbox"
                checked={alarm.enabled}
                disabled={busy}
                onChange={() => onToggle(alarm)}
              />
              <span className="toggle-track" />
            </label>
            <div className="btn-hint">{alarm.enabled ? 'On' : 'Off'}</div>
          </div>
        </div>
      </div>
      <AlarmNotes
        config={config}
        catalogue={catalogue}
        target={alarm.targetVolume}
        type={alarm.alarmType}
        days={alarm.days}
        time={alarm.wakeTime}
      />
    </div>
  );
}

export default function AlarmsScreen({ alarmList, config, setScreen, actions }) {
  // null: closed. { id: null }: a new alarm.
  const [editing, setEditing] = useState(null);
  const { catalogue } = useCatalogue();
  // Looked up each time, so that the form never sends back what has since been changed.
  const edited = alarmList.find(alarm => alarm.id === editing?.id) ?? null;

  const groups = groupByDay(alarmList);

  return (
    <>
      <div className="header">
        <div className="header-top">
          <div>
            <div className="app-name">Alarms</div>
            <div className="app-tagline">wake up schedule</div>
          </div>
        </div>
      </div>

      <div className="section">
        <div className="section-header">
          <span className="section-title">Wake Up Alarms</span>
          <div className="add-row">
            <div className="btn-hint-inline">Add alarm</div>
            <button type="button" className="add-btn" onClick={() => setEditing({ id: null })} aria-label="Add alarm">
              <svg width="14" height="14" fill="none" stroke="white" strokeWidth="2.5" viewBox="0 0 24 24" aria-hidden="true">
                <path d="M12 5v14M5 12h14"/>
              </svg>
            </button>
          </div>
        </div>

        {groups.length === 0 && (
          <div className="empty">
            <div className="empty-icon"><svg width="48" height="48" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="13" r="9"/><path d="M12 9v4l3 2"/><path d="M5 3L2 6m20-3l-3 3"/></svg></div>
            <div className="empty-text">No alarms yet. Tap + to add one.</div>
          </div>
        )}

        {groups.map(([day, alarms]) => (
          <div className="day-group" key={day}>
            <div className="day-label">{dayFull(day)}</div>
            {alarms.map(alarm => (
              <AlarmCard
                key={alarm.id}
                alarm={alarm}
                config={config}
                catalogue={catalogue}
                busy={actions.busy.has(alarmKey(alarm))}
                onEdit={chosen => setEditing({ id: chosen.id })}
                onToggle={actions.toggle}
              />
            ))}
          </div>
        ))}
      </div>

      {editing && (editing.id === null || edited) && (
        <AlarmForm
          // Its fields are copied from the alarm once, so another alarm needs another form.
          key={editing.id ?? 'new'}
          alarm={edited}
          config={config}
          catalogue={catalogue}
          actions={actions}
          onClose={() => setEditing(null)}
          onChangeSettings={() => { setEditing(null); setScreen('config'); }}
        />
      )}
    </>
  );
}
