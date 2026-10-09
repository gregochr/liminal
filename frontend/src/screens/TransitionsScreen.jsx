import { useState, useEffect, useRef } from 'react';
import { alarms as alarmsApi, sleep as sleepApi } from '../api.js';
import { createEventSource } from '../sse.js';
import { CLASSIC_FM_STREAMS } from '../constants.js';
import { useNotify } from '../notify/useNotify.js';

export default function TransitionsScreen({ playbackConfig }) {
  const [sleepStarted, setSleepStarted] = useState(false);
  const [sleepProgress, setSleepProgress] = useState(null); // { volume, step, totalSteps }
  const [activeAlarm, setActiveAlarm] = useState(null); // { alarmId, volume, targetVolume, step, totalSteps }
  const [snoozed, setSnoozed] = useState(false);
  const [snoozeRestartTime, setSnoozeRestartTime] = useState(null);
  const [loading, setLoading] = useState(false);
  const esRef = useRef(null);
  const notify = useNotify();

  const sleepRamp = playbackConfig?.sleepRampMinutes || 25;
  const sleepLabel = playbackConfig?.sleepServiceType === 'CLASSIC_FM'
    ? (CLASSIC_FM_STREAMS.find(s => s.id === playbackConfig?.sleepStreamId)?.name || 'Not configured')
    : (playbackConfig?.sleepPlaylistId || 'Not configured');

  const hasDevice = (playbackConfig?.sonosDeviceIds?.length > 0) || !!playbackConfig?.spotifyDeviceId;
  const hasStream = playbackConfig?.sleepServiceType === 'CLASSIC_FM'
    ? !!playbackConfig?.sleepStreamId
    : !!playbackConfig?.sleepPlaylistId;
  const sleepReady = hasDevice && hasStream;

  useEffect(() => {
    // createEventSource is async now: it exchanges the JWT for a short-lived ticket before
    // opening the stream, so the token never appears in the URL.
    let es = null;
    let cancelled = false;

    createEventSource({
      // Without the live stream nothing on this screen updates itself: Sleep could be
      // running and the card would still say "Sleep?". Say so, and keep saying so.
      onError: ({ kind, event, error }) => {
        if (kind === 'ticket') {
          notify.backgroundFailed("Live updates are off", error, {
            key: 'sse-ticket',
            persist: true,
            consequence: "Sleep and alarm progress won't update on this screen. Reopen the app to reconnect.",
          });
        } else {
          notify.backgroundFailed('Got an update the app could not read', error, {
            key: 'sse-event',
            detail: `The ${event} update was ignored.`,
          });
        }
      },
      onState: (data) => {
        if (data.sleep) {
          setSleepStarted(true);
          setSleepProgress({ volume: data.sleep.currentVolume, step: data.sleep.step, totalSteps: data.sleep.totalSteps });
        } else {
          setSleepStarted(false);
          setSleepProgress(null);
        }
        if (data.wake) {
          setActiveAlarm({
            alarmId: data.wake.alarmId,
            volume: data.wake.currentVolume,
            targetVolume: data.wake.targetVolume,
            step: data.wake.step,
            totalSteps: data.wake.totalSteps,
          });
        } else {
          setActiveAlarm(null);
        }
        if (data.snooze) {
          setSnoozed(true);
          setSnoozeRestartTime(new Date(data.snooze.restartTime));
        } else {
          setSnoozed(false);
          setSnoozeRestartTime(null);
        }
      },
      onSleepStarted: (data) => {
        setSleepStarted(true);
        setSleepProgress({ volume: data.volume, step: 0, totalSteps: data.totalSteps });
      },
      onSleepProgress: (data) => {
        setSleepProgress({ volume: data.volume, step: data.step, totalSteps: data.totalSteps });
      },
      onSleepStopped: () => {
        setSleepStarted(false);
        setSleepProgress(null);
      },
      onSleepFailed: () => {
        setSleepStarted(false);
        setSleepProgress(null);
      },
      onWakeStarted: (data) => {
        setActiveAlarm({
          alarmId: data.alarmId,
          volume: data.startVolume,
          targetVolume: data.targetVolume,
          step: 0,
          totalSteps: 0,
        });
        setSnoozed(false);
        setSnoozeRestartTime(null);
      },
      onWakeProgress: (data) => {
        setActiveAlarm(prev => prev ? {
          ...prev,
          volume: data.volume,
          step: data.step,
          totalSteps: data.totalSteps,
        } : prev);
      },
      onWakeSnoozed: (data) => {
        setSnoozed(true);
        setSnoozeRestartTime(new Date(data.restartTime));
      },
      onWakeStopped: () => {
        setActiveAlarm(null);
        setSnoozed(false);
        setSnoozeRestartTime(null);
      },
    }).then((source) => {
      // The component may have unmounted while the ticket request was in flight; closing a
      // stream nobody is listening to would leak the connection.
      if (cancelled) {
        if (source) source.close();
        return;
      }
      es = source;
      esRef.current = source;
      // Connected, so an earlier "live updates are off" no longer holds.
      if (source) notify.clear('sse-ticket');
    });

    return () => {
      cancelled = true;
      if (es) es.close();
    };
    // `notify` is memoised by the provider and never changes, so this still opens the
    // stream exactly once.
  }, [notify]);

  const handleSleepStart = async () => {
    setLoading(true);
    try {
      await sleepApi.start();
      // SSE will update state
    } catch (e) {
      notify.actionFailed("Couldn't start Sleep", e, {
        consequence: 'Sleep has not started. The volume will not fade.',
      });
    } finally {
      setLoading(false);
    }
  };

  const handleSleepStop = async () => {
    setLoading(true);
    try {
      await sleepApi.stop();
      // SSE will update state
    } catch (e) {
      notify.actionFailed("Couldn't stop Sleep", e, {
        consequence: 'Sleep may still be running.',
      });
    } finally {
      setLoading(false);
    }
  };

  const handleStop = async () => {
    if (!activeAlarm) return;
    setLoading(true);
    try {
      await alarmsApi.stop(activeAlarm.alarmId);
      // SSE will update state
    } catch (e) {
      notify.actionFailed("Couldn't stop the alarm", e, {
        consequence: 'The alarm may still be playing.',
      });
    } finally {
      setLoading(false);
    }
  };

  const handleSnooze = async () => {
    if (!activeAlarm) return;
    setLoading(true);
    try {
      await alarmsApi.snooze(activeAlarm.alarmId);
      // SSE will update state
    } catch (e) {
      if (e.status === 409) {
        // Already snoozed: the server agrees with where the user wants to be, so there is
        // nothing to report. Show the Snoozed card and be done.
        setSnoozed(true);
        return;
      }
      notify.actionFailed("Couldn't snooze the alarm", e, {
        consequence: 'The alarm is still playing.',
      });
    } finally {
      setLoading(false);
    }
  };

  const alarmActive = activeAlarm !== null;

  // Build sleep subtitle with progress
  const sleepSub = !sleepReady
    ? `Configure ${!hasDevice ? 'playback device' : ''}${!hasDevice && !hasStream ? ' and ' : ''}${!hasStream ? 'sleep stream' : ''} in Settings`
    : sleepStarted && sleepProgress
      ? `${sleepLabel} · Vol ${sleepProgress.volume}% · Step ${sleepProgress.step}/${sleepProgress.totalSteps}`
      : `${sleepLabel} · ${sleepRamp} min ramp down (${playbackConfig?.sleepFadeCurve === 'LINEAR' ? 'Simple' : 'Advanced'})`;

  // Build wake subtitle with progress
  const wakeSub = alarmActive && activeAlarm.totalSteps > 0
    ? `Vol ${activeAlarm.volume}% → ${activeAlarm.targetVolume}% · Step ${activeAlarm.step}/${activeAlarm.totalSteps}`
    : alarmActive ? `Volume ${activeAlarm.volume}%` : '\u2014';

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
              {sleepSub}
            </div>
          </div>
          <div className="sleep-card-actions">
            <div style={{display:'flex', flexDirection:'column', alignItems:'center'}}>
              <button
                type="button"
                className={`sleep-moon-btn${sleepStarted ? ' sleep-icon-active' : ''}`}
                disabled={loading || (!sleepStarted && !sleepReady)}
                aria-label={sleepStarted ? 'Stop sleep' : 'Start sleep'}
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
            <div className="snooze-sub">{wakeSub}</div>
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
              aria-label="Snooze for 9 minutes"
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
