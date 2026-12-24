import { useState } from 'react';
import { alarms as alarmsApi } from '../api.js';
import { DAYS, dayShort } from '../constants.js';
import { useNotify } from '../notify/useNotify.js';
import Modal from '../components/Modal.jsx';
import AlarmNotes from './AlarmNotes.jsx';
import WakeSetting from './WakeSetting.jsx';
import { alarmProblems } from './rules.js';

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
export default function AlarmForm({ alarm, config, catalogue, onClose, onSaved, onChangeSettings }) {
  const [values, setValues] = useState(() => initialValues(alarm));
  const [problems, setProblems] = useState({});
  const [saving, setSaving] = useState(false);
  const notify = useNotify();

  const set = (name, value) => {
    setProblems({});
    setValues(prev => ({ ...prev, [name]: value }));
  };

  const send = async (call, title, consequence) => {
    setSaving(true);
    try {
      await call();
      onClose();
      onSaved();
    } catch (error) {
      // The form stays open with what was typed; the server's field errors show beside the toast.
      setProblems(error.fields ?? {});
      notify.actionFailed(title, error, { consequence });
    } finally {
      setSaving(false);
    }
  };

  const save = async () => {
    const found = alarmProblems(values);
    setProblems(found);
    if (Object.keys(found).length) return;
    const body = toBody(values, alarm);
    await send(
      () => (alarm ? alarmsApi.update(alarm.id, body) : alarmsApi.create(body)),
      "Couldn't save the alarm",
      alarm ? 'Your changes were not saved.' : 'The alarm was not created.',
    );
  };

  const remove = () => send(
    () => alarmsApi.delete(alarm.id),
    "Couldn't delete the alarm",
    'The alarm is still scheduled.',
  );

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
