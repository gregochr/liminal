import { useEffect, useRef, useState } from 'react';
import { DAYS, dayShort } from '../constants.js';
import Modal from '../components/Modal.jsx';
import AlarmNotes from './AlarmNotes.jsx';
import WakeSetting from './WakeSetting.jsx';
import { alarmProblems } from './rules.js';
import { alarmKey } from './useAlarmActions.js';

const FIELD_NAMES = {
  wakeTime: 'Time',
  days: 'Days',
  date: 'Date',
  startVolume: 'Start volume',
  targetVolume: 'Target volume',
  rampDurationMinutes: 'Ramp duration',
};

function initialValues(alarm) {
  if (!alarm) {
    return { type: 'RECURRING', days: [], time: '07:30', date: '', startVolume: 10, targetVolume: 60, ramp: 20 };
  }
  return {
    type: alarm.alarmType,
    days: alarm.days ?? [],
    time: alarm.wakeTime.slice(0, 5),
    date: alarm.date ?? '',
    startVolume: alarm.startVolume,
    targetVolume: alarm.targetVolume,
    ramp: alarm.rampDurationMinutes,
  };
}

function toBody(values, alarm) {
  const recurring = values.type === 'RECURRING';
  return {
    alarmType: values.type,
    days: recurring ? values.days : [],
    date: recurring ? null : values.date,
    wakeTime: values.time,
    startVolume: values.startVolume,
    targetVolume: values.targetVolume,
    rampDurationMinutes: values.ramp,
    enabled: alarm ? alarm.enabled : true,
  };
}

function VolumeSlider({ id, label, value, onChange }) {
  return (
    <div className="form-group">
      <label className="form-label" htmlFor={id}>{label}</label>
      <div className="slider-wrap">
        <input id={id} type="range" min="0" max="100" value={value} onChange={e => onChange(Number(e.target.value))} />
        <div className="slider-labels">
          <span className="slider-val">0%</span>
          <span className="slider-val slider-current">{value}%</span>
        </div>
      </div>
    </div>
  );
}

function WhenFields({ values, set }) {
  const toggleDay = (day) => set(
    'days',
    values.days.includes(day) ? values.days.filter(d => d !== day) : [...values.days, day],
  );

  return (
    <>
      <div className="form-group">
        <fieldset className="plain-fieldset">
          <legend className="form-label">Type</legend>
          <div className="type-toggle">
          {[['RECURRING', 'Recurring'], ['ONE_OFF', 'One-off']].map(([type, label]) => (
            <button
              type="button"
              key={type}
              className={`type-btn${values.type === type ? ' active' : ''}`}
              aria-pressed={values.type === type}
              onClick={() => set('type', type)}
            >{label}</button>
          ))}
          </div>
        </fieldset>
      </div>

      {values.type === 'RECURRING' ? (
        <div className="form-group">
          <fieldset className="plain-fieldset">
            <legend className="form-label">Days</legend>
            <div className="day-picker">
            {DAYS.map(day => (
              <button
                type="button"
                key={day}
                className={`day-pill${values.days.includes(day) ? ' selected' : ''}`}
                aria-pressed={values.days.includes(day)}
                onClick={() => toggleDay(day)}
              >{dayShort(day)}</button>
            ))}
            </div>
          </fieldset>
        </div>
      ) : (
        <div className="form-group">
          <label className="form-label" htmlFor="alarm-date">Date</label>
          <input id="alarm-date" type="date" className="form-input" value={values.date} onChange={e => set('date', e.target.value)} />
        </div>
      )}

      <div className="form-group">
        <label className="form-label" htmlFor="alarm-time">Time</label>
        <input id="alarm-time" type="time" className="form-input" value={values.time} onChange={e => set('time', e.target.value)} />
      </div>
    </>
  );
}

/** Add or edit one alarm. `alarm` is null for a new one. */
export default function AlarmForm({ alarm, config, catalogue, actions, onClose, onChangeSettings }) {
  const [values, setValues] = useState(() => initialValues(alarm));
  const [problems, setProblems] = useState({});
  const saving = actions.busy.has(alarmKey(alarm));
  // An answer that arrives after the form has gone must not close whatever is open by then.
  const open = useRef(true);
  useEffect(() => {
    open.current = true;
    return () => { open.current = false; };
  }, []);

  const set = (name, value) => {
    setProblems({});
    setValues(prev => ({ ...prev, [name]: value }));
  };

  // The form stays open with what was typed when the server refuses; its field errors show beside the toast.
  const finish = (result) => {
    if (!result || !open.current) return;
    if (result.ok) onClose();
    else setProblems(result.fields ?? {});
  };

  const save = async () => {
    const found = alarmProblems(values);
    setProblems(found);
    if (Object.keys(found).length) return;
    finish(await actions.save(alarm, toBody(values, alarm)));
  };

  const remove = async () => finish(await actions.remove(alarm));

  return (
    <Modal title={alarm ? 'Edit Alarm' : 'New Alarm'} onClose={onClose}>
      <WhenFields values={values} set={set} />

      <div className="vol-row">
        <VolumeSlider id="start-volume" label="Start Volume" value={values.startVolume} onChange={v => set('startVolume', v)} />
        <VolumeSlider id="target-volume" label="Target Volume" value={values.targetVolume} onChange={v => set('targetVolume', v)} />
      </div>

      <div className="form-group">
        <label className="form-label" htmlFor="alarm-ramp">Ramp Duration &mdash; {values.ramp} minutes</label>
        <div className="slider-wrap">
          <input id="alarm-ramp" type="range" min="5" max="60" step="5" value={values.ramp} onChange={e => set('ramp', Number(e.target.value))} />
          <div className="slider-labels">
            <span className="slider-val">5 min</span>
            <span className="slider-val">60 min</span>
          </div>
        </div>
      </div>

      <AlarmNotes
        config={config}
        catalogue={catalogue}
        target={values.targetVolume}
        type={values.type}
        days={values.days}
        time={values.time}
      />
      <WakeSetting config={config} onChangeSettings={onChangeSettings} />

      {Object.keys(problems).length > 0 && (
        <div className="field-errors" role="alert">
          {Object.entries(problems).map(([name, problem]) => (
            <p key={name}>{FIELD_NAMES[name] ?? name}: {problem}</p>
          ))}
        </div>
      )}

      <div className="btn-row">
        {alarm && <button type="button" className="btn btn-danger" onClick={remove} disabled={saving}>Delete</button>}
        <button type="button" className="btn btn-ghost" onClick={onClose}>Cancel</button>
        <button type="button" className="btn btn-primary" onClick={save} disabled={saving}>Save</button>
      </div>
    </Modal>
  );
}
