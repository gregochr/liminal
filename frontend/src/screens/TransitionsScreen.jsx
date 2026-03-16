import { useState, useEffect, useRef } from 'react';
import { alarms as alarmsApi, sleep as sleepApi } from '../api.js';
import { CLASSIC_FM_STREAMS } from '../constants.js';

export default function TransitionsScreen({ playbackConfig }) {
  const [sleepStarted, setSleepStarted] = useState(false);
  const [activeAlarm, setActiveAlarm] = useState(null);
  const [snoozed, setSnoozed] = useState(false);
  const [snoozeRestartTime, setSnoozeRestartTime] = useState(null);
  const [loading, setLoading] = useState(false);
  const pollRef = useRef(null);

  const sleepRamp = playbackConfig?.sleepRampMinutes || 25;
  const sleepLabel = playbackConfig?.sleepServiceType === 'CLASSIC_FM'
    ? (CLASSIC_FM_STREAMS.find(s => s.id === playbackConfig?.sleepStreamId)?.name || 'Classic FM')
    : (playbackConfig?.sleepPlaylistId || 'Spotify');

  useEffect(() => {
    checkActive();
    checkSleepActive();
    pollRef.current = setInterval(() => { checkActive(); checkSleepActive(); }, 10000);
    return () => clearInterval(pollRef.current);
  }, []);

  const checkActive = async () => {
    try {
      const result = await alarmsApi.active();
      setActiveAlarm(result);
    } catch {
      setActiveAlarm(null);
    }
  };

  const checkSleepActive = async () => {
    try {
      const result = await sleepApi.active();
      setSleepStarted(result?.active === true);
    } catch {
      // 204 or error — not active
      setSleepStarted(false);
    }
  };

  const handleSleepStart = async () => {
    setLoading(true);
    try {
      await sleepApi.start();
      setSleepStarted(true);
    } catch (e) {
      console.error('Sleep start failed:', e);
    } finally {
      setLoading(false);
    }
  };

  const handleSleepStop = async () => {
    setLoading(true);
    try {
      await sleepApi.stop();
      setSleepStarted(false);
    } catch (e) {
      console.error('Sleep stop failed:', e);
    } finally {
      setLoading(false);
    }
  };

  const handleStop = async () => {
    if (!activeAlarm) return;
    setLoading(true);
    try {
      await alarmsApi.stop(activeAlarm.id);
      setActiveAlarm(null);
      setSnoozed(false);
      setSnoozeRestartTime(null);
    } catch (e) {
      console.error('Stop failed:', e);
    } finally {
      setLoading(false);
    }
  };

  const handleSnooze = async () => {
    if (!activeAlarm) return;
    setLoading(true);
    try {
      const result = await alarmsApi.snooze(activeAlarm.id);
      const restartTime = result ? new Date(result) : new Date(Date.now() + 9 * 60 * 1000);
      setSnoozeRestartTime(restartTime);
      setSnoozed(true);
    } catch (e) {
      if (e.status === 409) {
        setSnoozed(true);
      }
      console.error('Snooze failed:', e);
    } finally {
      setLoading(false);
    }
  };

  const alarmActive = activeAlarm !== null;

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

      {/* Sleep */}
      <div className="sleep-section">
        <div className="section-header" style={{marginBottom: 10}}>
          <span className="section-title">Sleep</span>
        </div>
        <div className={`sleep-card${sleepStarted ? ' sleep-active' : ''}`}>
          <div className="sleep-card-text">
            <div className="sleep-label">{sleepStarted ? 'Sleeping\u2026' : 'Sleep?'}</div>
            <div className="sleep-sub">
              <span className="sleep-sub-key">Playlist: </span>{sleepLabel}
              {' \u00B7 '}
              {`${sleepRamp} min ramp down`}
            </div>
          </div>
          <div className="sleep-card-actions">
            <div style={{display:'flex', flexDirection:'column', alignItems:'center'}}>
              <button
                type="button"
                className={`sleep-moon-btn${sleepStarted ? ' sleep-icon-active' : ''}`}
                disabled={loading}
                onClick={sleepStarted ? handleSleepStop : handleSleepStart}
              >
                <svg width="22" height="22" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24">
                  <path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"/>
                </svg>
              </button>
              <div className="btn-hint-light">{sleepStarted ? 'Stop' : 'Start'}</div>
            </div>
          </div>
        </div>
      </div>

      {/* Wake Up */}
      <div className="section">
        <div className="section-header" style={{marginBottom: 10}}>
          <span className="section-title">Wake Up</span>
        </div>
        <div className={`off-card${!alarmActive ? ' snooze-disabled' : ''}`}>
          <div className="off-card-left">
            <div className="snooze-title">{alarmActive ? 'Alarm playing' : 'No active alarm'}</div>
            <div className="snooze-sub">{alarmActive ? `${activeAlarm.wakeTime}` : '\u2014'}</div>
          </div>
          <div style={{display:'flex', flexDirection:'column', alignItems:'center'}}>
            <button className="alarm-off-btn" disabled={!alarmActive || loading} onClick={handleStop}>Stop</button>
            <div className="btn-hint" style={{marginTop:5}}>End alarm</div>
          </div>
        </div>
        <div className={`snooze-card${!alarmActive ? ' snooze-disabled' : ''}${snoozed ? ' snooze-active' : ''}`}>
          <div className="snooze-left">
            <div className="snooze-title">{snoozed ? 'Snoozed' : 'Snooze'}</div>
            <div className="snooze-sub">
              {snoozed && snoozeRestartTime
                ? `Restarting in 9 min (${snoozeRestartTime.toLocaleTimeString([], {hour: '2-digit', minute: '2-digit', hour12: true})})`
                : 'Stop alarm \u00B7 restart in 9 min'}
            </div>
          </div>
          <div style={{display:'flex', flexDirection:'column', alignItems:'center'}}>
            <button
              className="snooze-btn"
              disabled={!alarmActive || loading}
              onClick={handleSnooze}
            >
              <svg width="18" height="18" fill="none" stroke="currentColor" strokeWidth="2" viewBox="0 0 24 24">
                <circle cx="12" cy="12" r="10"/>
                <path d="M12 6v6l4 2"/>
              </svg>
            </button>
            <div className="btn-hint" style={{marginTop:5}}>+9 min</div>
          </div>
        </div>
      </div>
    </>
  );
}
