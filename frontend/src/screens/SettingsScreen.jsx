import { useState, useEffect } from 'react';
import { config as configApi, health as healthApi, notifications as notificationsApi } from '../api.js';
import { CLASSIC_FM_STREAMS, SONOS_LOGO_SVG, SPOTIFY_LOGO_SVG } from '../constants.js';
import StreamPicker from '../components/StreamPicker.jsx';
import DevicePicker from '../components/DevicePicker.jsx';
import DuskCurveGraph from '../components/DuskCurveGraph.jsx';
import HueLightPicker from '../components/HueLightPicker.jsx';
import { useNotify } from '../notify/useNotify.js';

export default function SettingsScreen({ playbackConfig, onConfigUpdate, currentUser, onLogout }) {
  const [healthStatus, setHealthStatus] = useState('checking');
  const [showDevicePicker, setShowDevicePicker] = useState(false);
  const [showWakeStreamPicker, setShowWakeStreamPicker] = useState(false);
  const [showSleepStreamPicker, setShowSleepStreamPicker] = useState(false);
  const [showSleepEdit, setShowSleepEdit] = useState(false);
  const [sleepRamp, setSleepRamp] = useState(playbackConfig?.sleepRampMinutes || 35);
  const [sleepFadeCurve, setSleepFadeCurve] = useState(playbackConfig?.sleepFadeCurve || 'LOGARITHMIC');
  const [showCurveInfo, setShowCurveInfo] = useState(false);
  const [devices, setDevices] = useState([]);
  const [playlists] = useState([]);
  const [failureAlertsEnabled, setFailureAlertsEnabled] = useState(true);
  const [households, setHouseholds] = useState([]);
  const [showHouseholdPicker, setShowHouseholdPicker] = useState(false);
  const [hueRooms, setHueRooms] = useState([]);
  const [showHueLightPicker, setShowHueLightPicker] = useState(false);
  const [showHueConfigure, setShowHueConfigure] = useState(false);
  const [hueBridgeIpInput, setHueBridgeIpInput] = useState('');
  const [hueAppKeyInput, setHueAppKeyInput] = useState('');

  const cfg = playbackConfig || {};
  const notify = useNotify();

  const checkHealth = async () => {
    setHealthStatus('checking');
    const result = await healthApi.check();
    setHealthStatus(result);
  };

  const loadDevices = async () => {
    try {
      const d = await configApi.devices();
      setDevices(d || []);
    } catch (e) {
      setDevices([]);
      notify.backgroundFailed("Couldn't load your speakers", e, {
        key: 'load-devices',
        consequence: 'The device list may be empty or out of date.',
      });
    }
  };

  const loadHouseholds = async () => {
    try {
      const h = await configApi.households();
      setHouseholds(h || []);
    } catch (e) {
      setHouseholds([]);
      notify.backgroundFailed("Couldn't load your Sonos households", e, {
        key: 'load-households',
      });
    }
  };

  const loadHueRooms = async () => {
    try {
      const r = await configApi.hueRooms();
      setHueRooms(r || []);
    } catch (e) {
      setHueRooms([]);
      notify.backgroundFailed("Couldn't load your Hue rooms", e, {
        key: 'load-hue-rooms',
      });
    }
  };

  // Declared after the loaders it calls: referencing them above their `const`
  // declarations trips react-hooks/immutability, which CI gates on.
  //
  // checkHealth() sets 'checking' synchronously before it awaits, which
  // react-hooks/set-state-in-effect flags. That set is what drives the amber
  // pulse on the health indicator, and the same function backs the manual
  // re-check, so it cannot simply move into the useState initialiser.
  useEffect(() => {
    // eslint-disable-next-line react-hooks/set-state-in-effect
    checkHealth();
    loadDevices();
    loadHouseholds();
    if (cfg.hueEnabled) loadHueRooms();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const toggleHue = async (enabled) => {
    try {
      await configApi.toggleHue(enabled);
      onConfigUpdate();
      if (enabled) loadHueRooms();
    } catch (e) {
      notify.actionFailed(`Couldn't turn Philips Hue ${enabled ? 'on' : 'off'}`, e, {
        // A 409 is the server saying the bridge isn't configured, which is more useful
        // spelled out than as "Conflict". It replaces a blocking alert().
        detail: e.status === 409 ? 'Set the Hue bridge IP and app key first.' : undefined,
        consequence: 'Your lights setting was not changed.',
      });
    }
  };

  const configureHue = async () => {
    try {
      // The app key is write-only server-side, so it is never prefilled. Sending it only
      // when the user actually typed one means "change just the bridge IP" works: an
      // omitted field leaves the stored value alone.
      const key = hueAppKeyInput.trim();
      await configApi.update({
        ...cfg,
        hueBridgeIp: hueBridgeIpInput.trim(),
        ...(key ? { hueAppKey: key } : {}),
        hueEnabled: true,
      });
      setShowHueConfigure(false);
      onConfigUpdate();
      loadHueRooms();
    } catch (e) {
      notify.actionFailed("Couldn't save the Hue bridge", e, {
        consequence: 'The bridge settings were not saved.',
      });
    }
  };

  const saveHueRooms = async (roomIds, roomNames) => {
    try {
      await configApi.update({ ...cfg, hueRoomIds: roomIds, hueRoomNames: roomNames });
      setShowHueLightPicker(false);
      onConfigUpdate();
    } catch (e) {
      notify.actionFailed("Couldn't save your Hue rooms", e, {
        consequence: 'Your room selection was not saved.',
      });
    }
  };

  const selectHousehold = async (id) => {
    try {
      await configApi.setHousehold(id);
      setShowHouseholdPicker(false);
      onConfigUpdate();
      loadDevices();
    } catch (e) {
      notify.actionFailed("Couldn't switch Sonos household", e, {
        consequence: 'The household was not changed.',
      });
    }
  };

  const toggleSonos = async (enabled) => {
    try {
      await configApi.toggleSonos(enabled);
      onConfigUpdate();
    } catch (e) {
      notify.actionFailed(`Couldn't turn Sonos ${enabled ? 'on' : 'off'}`, e, {
        consequence: 'Your Sonos setting was not changed.',
      });
    }
  };

  const toggleSpotify = async (enabled) => {
    try {
      await configApi.toggleSpotify(enabled);
      onConfigUpdate();
    } catch (e) {
      notify.actionFailed(`Couldn't turn Spotify ${enabled ? 'on' : 'off'}`, e, {
        detail: e.status === 409 ? 'Connect Spotify first.' : undefined,
        consequence: 'Your Spotify setting was not changed.',
      });
    }
  };

  const connectSpotify = () => {
    window.location.href = '/api/auth/spotify/login';
  };

  const saveDevices = async (sonosIds, spotifyId) => {
    try {
      const sonosDeviceNames = devices
        .filter(d => sonosIds.includes(d.id) && d.type === 'SONOS')
        .map(d => d.name);
      await configApi.update({
        ...cfg,
        sonosDeviceIds: sonosIds,
        sonosDeviceNames,
        spotifyDeviceId: spotifyId,
      });
      setShowDevicePicker(false);
      onConfigUpdate();
    } catch (e) {
      notify.actionFailed("Couldn't save your playback device", e, {
        consequence: 'Alarms and Sleep will keep using the previous device.',
      });
    }
  };

  const saveWakeStream = async (service, streamId, playlistId) => {
    try {
      await configApi.update({
        ...cfg,
        wakeServiceType: service,
        wakeStreamId: service === 'CLASSIC_FM' ? streamId : null,
        wakePlaylistId: service === 'SPOTIFY' ? playlistId : null,
      });
      setShowWakeStreamPicker(false);
      onConfigUpdate();
    } catch (e) {
      notify.actionFailed("Couldn't save the wake-up stream", e, {
        consequence: 'Alarms will keep using the previous stream.',
      });
    }
  };

  const saveSleepStream = async (service, streamId, playlistId) => {
    try {
      await configApi.update({
        ...cfg,
        sleepServiceType: service,
        sleepStreamId: service === 'CLASSIC_FM' ? streamId : null,
        sleepPlaylistId: service === 'SPOTIFY' ? playlistId : null,
      });
      setShowSleepStreamPicker(false);
      onConfigUpdate();
    } catch (e) {
      notify.actionFailed("Couldn't save the sleep stream", e, {
        consequence: 'Sleep will keep using the previous stream.',
      });
    }
  };

  const saveSleepDefaults = async () => {
    try {
      await configApi.update({
        ...cfg,
        sleepRampMinutes: sleepRamp,
        sleepFadeCurve,
      });
      setShowSleepEdit(false);
      onConfigUpdate();
    } catch (e) {
      notify.actionFailed("Couldn't save the sleep fade", e, {
        consequence: 'The fade duration was not changed.',
      });
    }
  };

  const handleNotificationToggle = async (enabled) => {
    setFailureAlertsEnabled(enabled);
    if (enabled && 'Notification' in window) {
      const permission = await Notification.requestPermission();
      if (permission === 'granted' && 'serviceWorker' in navigator) {
        try {
          const reg = await navigator.serviceWorker.ready;
          const sub = await reg.pushManager.subscribe({
            userVisibleOnly: true,
            applicationServerKey: cfg.vapidPublicKey,
          });
          await notificationsApi.subscribe(sub.toJSON());
        } catch (e) {
          notify.actionFailed("Couldn't set up failure alerts on this device", e, {
            consequence: "You won't be notified if an alarm fails to play.",
          });
        }
      }
    }
  };

  const wakeLabel = cfg.wakeServiceType === 'CLASSIC_FM'
    ? (CLASSIC_FM_STREAMS.find(s => s.id === cfg.wakeStreamId)?.name || 'Not configured')
    : (cfg.wakePlaylistId || 'Not configured');

  const sleepLabel = cfg.sleepServiceType === 'CLASSIC_FM'
    ? (CLASSIC_FM_STREAMS.find(s => s.id === cfg.sleepStreamId)?.name || 'Not configured')
    : (cfg.sleepPlaylistId || 'Not configured');

  const hueConfigured = !!(cfg.hueBridgeIp);

  const hueRoomLabel = () => {
    if (!cfg.hueRoomNames?.length && !cfg.hueRoomIds?.length) return 'None selected';
    const names = cfg.hueRoomNames?.length ? cfg.hueRoomNames : cfg.hueRoomIds;
    return names.join(', ');
  };

  const deviceLabel = () => {
    const parts = [];
    if (cfg.sonosDeviceIds?.length > 0) {
      const sonosNames = devices.filter(d => cfg.sonosDeviceIds.includes(d.id)).map(d => `${d.name} \u00B7 ${d.room}`);
      parts.push(...sonosNames);
    }
    if (cfg.spotifyDeviceId) {
      const sp = devices.find(d => d.id === cfg.spotifyDeviceId);
      if (sp) parts.push(`${sp.name} \u00B7 ${sp.room}`);
    }
    return parts.length > 0 ? parts.join(', ') : 'None selected';
  };

  return (
    <>
      <div className="header">
        <div className="header-top">
          <div>
            <div className="app-name">Settings</div>
            <div className="app-tagline">Liminal configuration</div>
          </div>
          <div style={{display:'flex', alignItems:'center', gap:10}}>
            <button className={`health-pill ${healthStatus}`} onClick={checkHealth} title="Check backend connectivity">
              <div className="health-pill-dot" />
              Health Check{currentUser?.username ? ` (${currentUser.username})` : ''}
            </button>
          </div>
        </div>
      </div>

      {/* Connected Services */}
      <div className="config-section">
        <div className="section-title" style={{marginBottom: 12}}>Connected Services</div>
        <div className="config-card">
          <div className="config-row">
            <div className="config-icon" style={{background:'transparent', overflow:'hidden', borderRadius:8}} dangerouslySetInnerHTML={{__html: SONOS_LOGO_SVG.replace('<svg', '<svg width="32" height="32"')}} />
            <div className="config-label">
              <div className="config-name">Sonos</div>
              <div className="config-value">{cfg.sonosEnabled ? 'Enabled' : 'Disabled'}</div>
            </div>
            <label className="alarm-toggle" onClick={e => e.stopPropagation()}>
              <input type="checkbox" checked={cfg.sonosEnabled || false} onChange={e => toggleSonos(e.target.checked)} />
              <span className="toggle-track" />
            </label>
          </div>
          {cfg.sonosEnabled && (
            <div className="config-row actionable" onClick={() => { loadHouseholds(); setShowHouseholdPicker(true); }}>
              <div className="config-icon amber">
                <svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><path d="M3 9l9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/><polyline points="9 22 9 12 15 12 15 22"/></svg>
              </div>
              <div className="config-label">
                <div className="config-name">Sonos Household</div>
                <div className="config-value">{cfg.sonosHouseholdId ? households.find(h => h.id === cfg.sonosHouseholdId)?.name || cfg.sonosHouseholdId : 'Auto (first)'}</div>
              </div>
              <div className="config-chevron"><svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" viewBox="0 0 24 24"><path d="M9 18l6-6-6-6"/></svg></div>
            </div>
          )}
          <div className="config-row" style={{flexWrap:'wrap', gap:6}}>
            <div className="config-icon" style={{background:'transparent', overflow:'hidden'}} dangerouslySetInnerHTML={{__html: SPOTIFY_LOGO_SVG.replace('<svg', '<svg width="32" height="32"')}} />
            <div className="config-label" style={{flex:1}}>
              <div className="config-name">Spotify</div>
              <div className="config-value">{!cfg.spotifyConnected ? 'Not connected' : cfg.spotifyEnabled ? 'Connected \u00B7 enabled' : 'Connected \u00B7 disabled'}</div>
            </div>
            {!cfg.spotifyConnected ? (
              <div style={{display:'flex', flexDirection:'column', alignItems:'center'}}>
                <button
                  className="btn btn-primary"
                  style={{fontSize:12, padding:'4px 12px', marginLeft:'auto'}}
                  onClick={connectSpotify}
                >Connect</button>
                <div className="btn-hint">Start OAuth</div>
              </div>
            ) : (
              <label className="alarm-toggle" onClick={e => e.stopPropagation()}>
                <input type="checkbox" checked={cfg.spotifyEnabled || false} onChange={e => toggleSpotify(e.target.checked)} />
                <span className="toggle-track" />
              </label>
            )}
          </div>
          <div className="config-row" style={{flexWrap:'wrap', gap:6}}>
            <div className="config-icon amber">
              <svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><path d="M12 2v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32 1.41 1.41M2 12h2m16 0h2M4.93 19.07l1.41-1.41M17.66 6.34l1.41-1.41"/><circle cx="12" cy="12" r="4"/></svg>
            </div>
            <div className="config-label" style={{flex:1}}>
              <div className="config-name">Philips Hue</div>
              <div className="config-value">
                {!hueConfigured ? 'Not configured' : cfg.hueEnabled ? 'Enabled' : 'Configured \u00B7 disabled'}
              </div>
            </div>
            {!hueConfigured ? (
              <div style={{display:'flex', flexDirection:'column', alignItems:'center'}}>
                <button
                  className="btn btn-primary"
                  style={{fontSize:12, padding:'4px 12px', marginLeft:'auto'}}
                  onClick={() => { setHueBridgeIpInput(''); setHueAppKeyInput(''); setShowHueConfigure(true); }}
                >Configure</button>
                <div className="btn-hint">Bridge IP + key</div>
              </div>
            ) : (
              <label className="alarm-toggle" onClick={e => e.stopPropagation()}>
                <input type="checkbox" checked={cfg.hueEnabled || false} onChange={e => toggleHue(e.target.checked)} />
                <span className="toggle-track" />
              </label>
            )}
          </div>
          {hueConfigured && (
            <div className="config-row actionable" onClick={() => { setHueBridgeIpInput(cfg.hueBridgeIp || ''); setHueAppKeyInput(''); setShowHueConfigure(true); }}>
              <div className="config-icon" style={{background:'var(--surface-raised)'}}>
                <svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><circle cx="12" cy="12" r="3"/><path d="M19.07 4.93A10 10 0 0 0 4.93 19.07M4.93 4.93A10 10 0 0 0 19.07 19.07"/></svg>
              </div>
              <div className="config-label">
                <div className="config-name">Bridge</div>
                <div className="config-value">{cfg.hueBridgeIp}</div>
              </div>
              <div className="config-chevron"><svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" viewBox="0 0 24 24"><path d="M9 18l6-6-6-6"/></svg></div>
            </div>
          )}
        </div>
      </div>

      {/* Playback */}
      <div className="config-section">
        <div className="section-title" style={{marginBottom: 12}}>Playback</div>
        <div className="config-card">
          <div className="config-row actionable" onClick={() => { loadDevices(); setShowDevicePicker(true); }}>
            <div className="config-icon green">
              <svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><rect x="4" y="2" width="16" height="20" rx="2"/><circle cx="12" cy="14" r="4"/><line x1="8" y1="6" x2="16" y2="6"/></svg>
            </div>
            <div className="config-label">
              <div className="config-name">Playback Device</div>
              <div className="config-value">{deviceLabel()}</div>
            </div>
            <div className="config-chevron"><svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" viewBox="0 0 24 24"><path d="M9 18l6-6-6-6"/></svg></div>
          </div>
          <div className="config-row actionable" onClick={() => setShowWakeStreamPicker(true)}>
            <div className="config-icon red">
              <svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><path d="M12 2v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32 1.41 1.41M2 12h2m16 0h2M4.93 19.07l1.41-1.41M17.66 6.34l1.41-1.41"/><circle cx="12" cy="12" r="4"/></svg>
            </div>
            <div className="config-label">
              <div className="config-name">Wake Up Stream</div>
              <div className="config-value">{wakeLabel}</div>
            </div>
            <div className="config-chevron"><svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" viewBox="0 0 24 24"><path d="M9 18l6-6-6-6"/></svg></div>
          </div>
          <div className="config-row actionable" onClick={() => setShowSleepStreamPicker(true)}>
            <div className="config-icon green">
              <svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"/></svg>
            </div>
            <div className="config-label">
              <div className="config-name">Sleep Stream</div>
              <div className="config-value">{sleepLabel}</div>
            </div>
            <div className="config-chevron"><svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" viewBox="0 0 24 24"><path d="M9 18l6-6-6-6"/></svg></div>
          </div>
          {cfg.hueEnabled && (
            <div className="config-row actionable" onClick={() => { loadHueRooms(); setShowHueLightPicker(true); }}>
              <div className="config-icon amber">
                <svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><path d="M12 2v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32 1.41 1.41M2 12h2m16 0h2M4.93 19.07l1.41-1.41M17.66 6.34l1.41-1.41"/><circle cx="12" cy="12" r="4"/></svg>
              </div>
              <div className="config-label">
                <div className="config-name">Hue Rooms</div>
                <div className="config-value">{hueRoomLabel()}</div>
              </div>
              <div className="config-chevron"><svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" viewBox="0 0 24 24"><path d="M9 18l6-6-6-6"/></svg></div>
            </div>
          )}
        </div>
      </div>

      {/* Sleep Defaults */}
      <div className="config-section">
        <div className="section-title" style={{marginBottom: 12}}>Sleep Defaults</div>
        <div className="config-card">
          <div className="config-row actionable" onClick={() => setShowSleepEdit(true)}>
            <div className="config-icon amber">
              <svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"/></svg>
            </div>
            <div className="config-label">
              <div className="config-name">Fade Duration</div>
              <div className="config-value">{cfg.sleepRampMinutes || 35} minutes</div>
            </div>
            <div className="config-chevron"><svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" viewBox="0 0 24 24"><path d="M9 18l6-6-6-6"/></svg></div>
          </div>
          <div className="config-row" style={{flexDirection:'column', alignItems:'stretch', gap:8}}>
            <div className="config-name">Fade Curve</div>
            <div style={{display:'flex', gap:6, alignItems:'flex-start'}}>
              {['LINEAR', 'LOGARITHMIC'].map(curve => (
                <div key={curve} style={{flex:1, display:'flex', flexDirection:'column', gap:4}}>
                  <button
                    className={`btn ${sleepFadeCurve === curve ? 'btn-primary' : 'btn-ghost'}`}
                    style={{width:'100%', fontSize:11, padding:'6px 10px', position:'relative'}}
                    onClick={async () => {
                      if (curve === sleepFadeCurve) return;
                      setSleepFadeCurve(curve);
                      const newRamp = curve === 'LOGARITHMIC' ? 35 : (cfg.sleepRampMinutes || 25);
                      setSleepRamp(newRamp);
                      try {
                        await configApi.update({ ...cfg, sleepFadeCurve: curve, sleepRampMinutes: newRamp });
                        onConfigUpdate();
                      } catch (e) {
                        notify.actionFailed("Couldn't save the fade curve", e, {
                          consequence: 'The fade curve was not changed.',
                        });
                      }
                    }}>
                    {curve === 'LINEAR' ? 'Simple' : 'Advanced'}
                    {curve === 'LOGARITHMIC' && (
                      <span
                        title="Research-backed: fast initial drop, gentle tail. Perceived as a steady even decrease. A 35-minute default is applied when switching to this mode."
                        style={{position:'absolute', right:7, top:'50%', transform:'translateY(-50%)', display:'inline-flex', alignItems:'center', opacity:0.7, cursor:'pointer'}}
                        onClick={e => { e.stopPropagation(); setShowCurveInfo(v => !v); }}>
                        <svg width="13" height="13" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" viewBox="0 0 24 24"><circle cx="12" cy="12" r="10"/><line x1="12" y1="8" x2="12" y2="8"/><path d="M12 12v5"/></svg>
                      </span>
                    )}
                  </button>
                  <div className="config-value" style={{fontSize:10, paddingLeft:2}}>
                    {curve === 'LOGARITHMIC'
                      ? 'Research-backed: fast initial drop, gentle tail. Perceived as a steady even decrease. A 35-minute default is applied when switching to this mode.'
                      : 'Constant 2% steps at uniform intervals.'}
                  </div>
                </div>
              ))}
            </div>
            {showCurveInfo && <DuskCurveGraph />}
          </div>
        </div>
      </div>

      {/* Notifications */}
      <div className="config-section">
        <div className="section-title" style={{marginBottom: 12}}>Notifications</div>
        <div className="config-card">
          <div className="config-row">
            <div className="config-icon blue">
              <svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><path d="M18 8A6 6 0 0 0 6 8c0 7-3 9-3 9h18s-3-2-3-9"/><path d="M13.73 21a2 2 0 0 1-3.46 0"/></svg>
            </div>
            <div className="config-label">
              <div className="config-name">Failure Alerts</div>
              <div className="config-value">{failureAlertsEnabled ? 'Push notifications enabled' : 'Push notifications disabled'}</div>
            </div>
            <label className="alarm-toggle" onClick={e => e.stopPropagation()}>
              <input type="checkbox" checked={failureAlertsEnabled} onChange={e => handleNotificationToggle(e.target.checked)} />
              <span className="toggle-track" />
            </label>
          </div>
        </div>
      </div>

      {/* Logout */}
      <div className="config-section" style={{paddingBottom: 100}}>
        <button className="btn btn-ghost" style={{width:'100%', color:'var(--text-secondary)'}} onClick={onLogout}>
          Sign Out
        </button>
        <div className="btn-hint" style={{marginTop:6}}>Log out of Liminal</div>
      </div>

      {/* Modals */}
      {showSleepEdit && (
        <div className="modal-overlay" onClick={() => setShowSleepEdit(false)}>
          <div className="modal" onClick={e => e.stopPropagation()}>
            <div className="modal-handle" />
            <div className="modal-title">Sleep Settings</div>
            <div className="form-group">
              <label className="form-label">Ramp Duration &mdash; {sleepRamp} minutes</label>
              <div className="slider-wrap">
                <input type="range" min="5" max="90" step="5" value={sleepRamp} onChange={e => setSleepRamp(+e.target.value)} />
                <div className="slider-labels" style={{position:'relative', height:16}}>
                  {[5, 15, 30, 45, 60, 75, 90].map(v => (
                    <span key={v} className="slider-val" style={{position:'absolute', left:`${((v - 5) / 85) * 100}%`, transform:'translateX(-50%)'}}>{v}</span>
                  ))}
                </div>
              </div>
            </div>
            <div className="btn-row">
              <button className="btn btn-ghost" onClick={() => setShowSleepEdit(false)}>Cancel</button>
              <button className="btn btn-primary" onClick={saveSleepDefaults}>Save</button>
            </div>
          </div>
        </div>
      )}

      {showWakeStreamPicker && (
        <StreamPicker
          title="Wake Up Stream"
          initialService={cfg.wakeServiceType || 'CLASSIC_FM'}
          initialStreamId={cfg.wakeStreamId}
          initialPlaylistId={cfg.wakePlaylistId}
          playlists={playlists}
          sonosEnabled={cfg.sonosEnabled}
          spotifyEnabled={cfg.spotifyEnabled && cfg.spotifyConnected}
          onSave={saveWakeStream}
          onCancel={() => setShowWakeStreamPicker(false)}
        />
      )}

      {showSleepStreamPicker && (
        <StreamPicker
          title="Sleep Stream"
          initialService={cfg.sleepServiceType || 'CLASSIC_FM'}
          initialStreamId={cfg.sleepStreamId}
          initialPlaylistId={cfg.sleepPlaylistId}
          playlists={playlists}
          sonosEnabled={cfg.sonosEnabled}
          spotifyEnabled={cfg.spotifyEnabled && cfg.spotifyConnected}
          onSave={saveSleepStream}
          onCancel={() => setShowSleepStreamPicker(false)}
        />
      )}

      {showHouseholdPicker && (
        <div className="modal-overlay" onClick={() => setShowHouseholdPicker(false)}>
          <div className="modal" onClick={e => e.stopPropagation()}>
            <div className="modal-handle" />
            <div className="modal-title">Sonos Household</div>
            {households.length === 0 ? (
              <div style={{padding:'20px 0', textAlign:'center', color:'var(--text-secondary)'}}>Loading...</div>
            ) : households.map(h => (
              <div key={h.id} className={`config-row actionable${cfg.sonosHouseholdId === h.id ? ' selected' : ''}`}
                onClick={() => selectHousehold(h.id)}
                style={{background: cfg.sonosHouseholdId === h.id ? 'var(--accent-light)' : undefined, borderRadius:8, marginBottom:4}}>
                <div className="config-icon amber">
                  <svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><path d="M3 9l9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/><polyline points="9 22 9 12 15 12 15 22"/></svg>
                </div>
                <div className="config-label">
                  <div className="config-name">{h.name}</div>
                  <div className="config-value" style={{fontSize:11, fontFamily:'monospace'}}>{h.id}</div>
                </div>
              </div>
            ))}
            <div className="btn-row">
              <button className="btn btn-ghost" onClick={() => setShowHouseholdPicker(false)}>Cancel</button>
            </div>
          </div>
        </div>
      )}

      {showHueConfigure && (
        <div className="modal-overlay" onClick={() => setShowHueConfigure(false)}>
          <div className="modal" onClick={e => e.stopPropagation()}>
            <div className="modal-handle" />
            <div className="modal-title">Philips Hue Bridge</div>
            <div className="form-group">
              <label className="form-label">Bridge IP Address</label>
              <input
                className="form-input"
                type="text"
                placeholder="e.g. 192.168.1.100"
                value={hueBridgeIpInput}
                onChange={e => setHueBridgeIpInput(e.target.value)}
              />
            </div>
            <div className="form-group">
              <label className="form-label">Application Key</label>
              <input
                className="form-input"
                type="text"
                placeholder={cfg.hueAppKeyConfigured ? 'Stored — leave blank to keep' : 'Hue CLIP v2 app key'}
                value={hueAppKeyInput}
                onChange={e => setHueAppKeyInput(e.target.value)}
              />
            </div>
            <div className="btn-row">
              <button className="btn btn-ghost" onClick={() => setShowHueConfigure(false)}>Cancel</button>
              <button
                className="btn btn-primary"
                disabled={!hueBridgeIpInput.trim() || (!hueAppKeyInput.trim() && !cfg.hueAppKeyConfigured)}
                onClick={configureHue}
              >Save</button>
            </div>
          </div>
        </div>
      )}

      {showHueLightPicker && (
        <HueLightPicker
          rooms={hueRooms}
          initialRoomIds={cfg.hueRoomIds || []}
          onSave={saveHueRooms}
          onCancel={() => setShowHueLightPicker(false)}
        />
      )}

      {showDevicePicker && (
        <DevicePicker
          devices={devices}
          initialSonosIds={cfg.sonosDeviceIds || []}
          initialSpotifyId={cfg.spotifyDeviceId}
          sonosEnabled={cfg.sonosEnabled}
          spotifyEnabled={cfg.spotifyEnabled && cfg.spotifyConnected}
          onSave={saveDevices}
          onCancel={() => setShowDevicePicker(false)}
        />
      )}
    </>
  );
}
