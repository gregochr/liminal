import { useState } from 'react';
import { alarms as alarmsApi } from '../api.js';
import { DAYS, CLASSIC_FM_STREAMS, dayShort, dayFull } from '../constants.js';
import { useNotify } from '../notify/useNotify.js';

function groupByDay(alarmList) {
  const grouped = {};
  alarmList.forEach(a => {
    if (a.alarmType === 'ONE_OFF') {
      const key = a.date || 'One-off';
      if (!grouped[key]) grouped[key] = [];
      grouped[key].push(a);
    } else {
      (a.days || []).forEach(day => {
        if (!grouped[day]) grouped[day] = [];
        if (!grouped[day].find(x => x.id === a.id)) grouped[day].push(a);
      });
    }
  });
  return grouped;
}

export default function AlarmsScreen({ alarmList, onRefresh, playbackConfig, setScreen }) {
  const [showAddModal, setShowAddModal] = useState(false);
  const [editAlarm, setEditAlarm] = useState(null);
  const [formType, setFormType] = useState('RECURRING');
  const [formDays, setFormDays] = useState([]);
  const [formTime, setFormTime] = useState('07:30');
  const [formDate, setFormDate] = useState('');
  const [formStartVol, setFormStartVol] = useState(10);
  const [formTargetVol, setFormTargetVol] = useState(60);
  const [formRamp, setFormRamp] = useState(20);
  const [saving, setSaving] = useState(false);
  const notify = useNotify();

  const wakeLabel = playbackConfig?.wakeServiceType === 'CLASSIC_FM'
    ? (CLASSIC_FM_STREAMS.find(s => s.id === playbackConfig?.wakeStreamId)?.name || 'Classic FM')
    : (playbackConfig?.wakePlaylistId || 'Spotify');

  const openAdd = () => {
    setEditAlarm(null);
    setFormType('RECURRING');
    setFormDays([]);
    setFormTime('07:30');
    setFormDate('');
    setFormStartVol(10);
    setFormTargetVol(60);
    setFormRamp(20);
    setShowAddModal(true);
  };

  const openEdit = (alarm) => {
    setEditAlarm(alarm);
    setFormType(alarm.alarmType);
    setFormDays(alarm.alarmType === 'RECURRING' ? (alarm.days || []) : []);
    setFormTime(alarm.wakeTime);
    setFormDate(alarm.date || '');
    setFormStartVol(alarm.startVolume);
    setFormTargetVol(alarm.targetVolume);
    setFormRamp(alarm.rampDurationMinutes);
    setShowAddModal(true);
  };

  const toggleDay = (day) => {
    setFormDays(prev => prev.includes(day) ? prev.filter(d => d !== day) : [...prev, day]);
  };

  // A RECURRING alarm with no days maps to cron "*" server-side, i.e. it fires every
  // morning. Until the API validates this, don't let the UI submit it.
  const formValid = formType === 'RECURRING' ? formDays.length > 0 : !!formDate;

  const saveAlarm = async () => {
    if (!formValid) return;
    setSaving(true);
    const body = {
      alarmType: formType,
      days: formType === 'RECURRING' ? formDays : [],
      date: formType === 'ONE_OFF' ? formDate : null,
      wakeTime: formTime,
      startVolume: formStartVol,
      targetVolume: formTargetVol,
      rampDurationMinutes: formRamp,
      enabled: editAlarm ? editAlarm.enabled : true,
    };
    try {
      if (editAlarm) {
        await alarmsApi.update(editAlarm.id, body);
      } else {
        await alarmsApi.create(body);
      }
      setShowAddModal(false);
      onRefresh();
    } catch (e) {
      // The modal stays open with the user's input intact; the toast says why.
      notify.actionFailed("Couldn't save the alarm", e, {
        consequence: editAlarm ? 'Your changes were not saved.' : 'The alarm was not created.',
      });
    } finally {
      setSaving(false);
    }
  };

  const deleteAlarm = async () => {
    setSaving(true);
    try {
      await alarmsApi.delete(editAlarm.id);
      setShowAddModal(false);
      onRefresh();
    } catch (e) {
      notify.actionFailed("Couldn't delete the alarm", e, {
        consequence: 'The alarm is still scheduled.',
      });
    } finally {
      setSaving(false);
    }
  };

  const toggleAlarm = async (id, enabled, e) => {
    e.stopPropagation();
    try {
      await alarmsApi.toggleEnabled(id, !enabled);
      onRefresh();
    } catch (err) {
      // The checkbox is controlled by alarm.enabled, so it has already snapped back.
      notify.actionFailed(`Couldn't turn the alarm ${enabled ? 'off' : 'on'}`, err, {
        consequence: `The alarm is still ${enabled ? 'on' : 'off'}.`,
      });
    }
  };

  const grouped = groupByDay(alarmList);
  const dayOrder = [...DAYS, ...alarmList.filter(a => a.alarmType === 'ONE_OFF').map(a => a.date)];
  const sortedKeys = Object.keys(grouped).sort((a, b) => dayOrder.indexOf(a) - dayOrder.indexOf(b));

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
          <div style={{display:'flex', alignItems:'center', gap:8}}>
            <div className="btn-hint-inline">Add alarm</div>
            <button className="add-btn" onClick={openAdd} aria-label="Add alarm">
              <svg width="14" height="14" fill="none" stroke="white" strokeWidth="2.5" viewBox="0 0 24 24">
                <path d="M12 5v14M5 12h14"/>
              </svg>
            </button>
          </div>
        </div>

        {sortedKeys.length === 0 && (
          <div className="empty">
            <div className="empty-icon"><svg width="48" height="48" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><circle cx="12" cy="13" r="9"/><path d="M12 9v4l3 2"/><path d="M5 3L2 6m20-3l-3 3"/></svg></div>
            <div className="empty-text">No alarms yet. Tap + to add one.</div>
          </div>
        )}

        {sortedKeys.map(key => (
          <div className="day-group" key={key}>
            <div className="day-label">{dayFull(key)}</div>
            {grouped[key].map(alarm => (
              <div key={alarm.id} className={`alarm-card${!alarm.enabled ? ' disabled' : ''}`}>
                <div className="alarm-time">{alarm.wakeTime}</div>
                <div style={{fontSize:12, color:'var(--accent)', fontWeight:500, marginBottom:4}}>{wakeLabel}</div>
                <div className="alarm-meta">
                  <div className="vol-bar">
                    <div className="vol-line" />
                    <span className="vol-text">{alarm.startVolume}% &rarr; {alarm.targetVolume}%</span>
                  </div>
                  <div className="alarm-ramp">{alarm.rampDurationMinutes} min ramp up</div>
                  <div className="alarm-recur">
                    {alarm.alarmType === 'RECURRING' ? (
                      <span className="recur-icon" title={`Every ${(alarm.days||[]).map(dayFull).join(', ')}`}>
                        <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round">
                          <path d="M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8"/>
                          <path d="M3 3v5h5"/>
                        </svg>
                        <span>{(alarm.days||[]).map(dayShort).join(', ')}</span>
                      </span>
                    ) : (
                      <span className="alarm-badge">One-off</span>
                    )}
                  </div>
                </div>
                <div className="alarm-actions">
                  <div style={{display:'flex', flexDirection:'column', alignItems:'center'}}>
                    <button className="alarm-edit-btn" onClick={() => openEdit(alarm)} aria-label="Edit alarm">
                      <svg width="13" height="13" fill="none" stroke="currentColor" strokeWidth="2" viewBox="0 0 24 24">
                        <path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7"/>
                        <path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z"/>
                      </svg>
                    </button>
                    <div className="btn-hint">Edit</div>
                  </div>
                  <div style={{display:'flex', flexDirection:'column', alignItems:'center'}}>
                    <label className="alarm-toggle" onClick={e => e.stopPropagation()}>
                      <input type="checkbox" checked={alarm.enabled} onChange={e => toggleAlarm(alarm.id, alarm.enabled, e)} />
                      <span className="toggle-track" />
                    </label>
                    <div className="btn-hint">{alarm.enabled ? 'On' : 'Off'}</div>
                  </div>
                </div>
              </div>
            ))}
          </div>
        ))}
      </div>

      {/* Add / Edit Modal */}
      {showAddModal && (
        <div className="modal-overlay" onClick={() => setShowAddModal(false)}>
          <div className="modal" onClick={e => e.stopPropagation()}>
            <div className="modal-handle" />
            <div className="modal-title">{editAlarm ? 'Edit Alarm' : 'New Alarm'}</div>

            <div className="form-group">
              <label className="form-label">Type</label>
              <div className="type-toggle">
                <button className={`type-btn${formType === 'RECURRING' ? ' active' : ''}`} onClick={() => setFormType('RECURRING')}>Recurring</button>
                <button className={`type-btn${formType === 'ONE_OFF' ? ' active' : ''}`} onClick={() => setFormType('ONE_OFF')}>One-off</button>
              </div>
            </div>

            {formType === 'RECURRING' ? (
              <div className="form-group">
                <label className="form-label">Days</label>
                <div className="day-picker">
                  {DAYS.map(d => (
                    <button key={d} className={`day-pill${formDays.includes(d) ? ' selected' : ''}`} onClick={() => toggleDay(d)}>{dayShort(d)}</button>
                  ))}
                </div>
              </div>
            ) : (
              <div className="form-group">
                <label className="form-label">Date</label>
                <input type="date" className="form-input" value={formDate} onChange={e => setFormDate(e.target.value)} />
              </div>
            )}

            <div className="form-group">
              <label className="form-label">Time</label>
              <input type="time" className="form-input" value={formTime} onChange={e => setFormTime(e.target.value)} />
            </div>

            <div className="vol-row">
              <div className="form-group">
                <label className="form-label">Start Volume</label>
                <div className="slider-wrap">
                  <input type="range" min="0" max="100" value={formStartVol} onChange={e => setFormStartVol(+e.target.value)} />
                  <div className="slider-labels">
                    <span className="slider-val">0%</span>
                    <span className="slider-val" style={{color: 'var(--accent-dark)', fontWeight: 500}}>{formStartVol}%</span>
                  </div>
                </div>
              </div>
              <div className="form-group">
                <label className="form-label">Target Volume</label>
                <div className="slider-wrap">
                  <input type="range" min="0" max="100" value={formTargetVol} onChange={e => setFormTargetVol(+e.target.value)} />
                  <div className="slider-labels">
                    <span className="slider-val">0%</span>
                    <span className="slider-val" style={{color: 'var(--accent-dark)', fontWeight: 500}}>{formTargetVol}%</span>
                  </div>
                </div>
              </div>
            </div>

            <div className="form-group">
              <label className="form-label">Ramp Duration &mdash; {formRamp} minutes</label>
              <div className="slider-wrap">
                <input type="range" min="5" max="60" step="5" value={formRamp} onChange={e => setFormRamp(+e.target.value)} />
                <div className="slider-labels">
                  <span className="slider-val">5 min</span>
                  <span className="slider-val">60 min</span>
                </div>
              </div>
            </div>

            <div className="config-card" style={{marginTop:20}}>
              <div className="config-row" style={{flexDirection:'column', alignItems:'flex-start', gap:4}}>
                <div style={{display:'flex', alignItems:'center', gap:6}}>
                  <div className="config-icon red" style={{flexShrink:0}}>
                    <svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24">
                      <path d="M12 2v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32 1.41 1.41M2 12h2m16 0h2M4.93 19.07l1.41-1.41M17.66 6.34l1.41-1.41"/>
                      <circle cx="12" cy="12" r="4"/>
                    </svg>
                  </div>
                  <div className="config-label">
                    <div className="config-name">Wake Up Stream</div>
                    <div className="config-value">{wakeLabel}</div>
                  </div>
                </div>
                <div
                  style={{fontSize:11, color:'var(--accent)', marginLeft:34, cursor:'pointer', fontWeight:500}}
                  onClick={() => { setShowAddModal(false); setScreen('config'); }}
                >Change in Settings &rarr;</div>
              </div>
            </div>

            <div className="btn-row">
              {editAlarm && <button className="btn btn-danger" onClick={deleteAlarm} disabled={saving}>Delete</button>}
              <button className="btn btn-ghost" onClick={() => setShowAddModal(false)}>Cancel</button>
              <button className="btn btn-primary" onClick={saveAlarm} disabled={saving || !formValid}>Save</button>
            </div>
          </div>
        </div>
      )}
    </>
  );
}
