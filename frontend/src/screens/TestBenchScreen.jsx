import { useState, useEffect, useRef } from 'react';
import { config as configApi, health as healthApi, chaos as chaosApi } from '../api.js';
import { SONOS_LOGO_SVG, SPOTIFY_LOGO_SVG } from '../constants.js';

export default function TestBenchScreen({ currentUser }) {
  const [devices, setDevices] = useState([]);
  const [testDeviceIds, setTestDeviceIds] = useState([]);
  const [testVolume, setTestVolume] = useState(10);
  const [testTargetVolume, setTestTargetVolume] = useState(30);
  const [testRamping, setTestRamping] = useState(false);
  const [testLog, setTestLog] = useState([]);
  const [healthStatus, setHealthStatus] = useState('checking');
  const [households, setHouseholds] = useState([]);
  const [selectedHousehold, setSelectedHousehold] = useState(null);
  const [chaosStatus, setChaosStatus] = useState(null);
  const [chaosFailureRate, setChaosFailureRate] = useState(0);
  const [chaosFailNextN, setChaosFailNextN] = useState(5);
  const [chaosBlackoutDuration, setChaosBlackoutDuration] = useState(30);
  const [chaosCallbackBlockDuration, setChaosCallbackBlockDuration] = useState(300);
  const [hueChaosFadeFailureRate, setHueChaosFadeFailureRate] = useState(0);
  const [hueChaosFailNextN, setHueChaosFailNextN] = useState(5);
  const [hueChaosUnreachableDuration, setHueChaosUnreachableDuration] = useState(60);
  const rampRef = useRef(null);
  const volumeDebounceRef = useRef(null);

  const log = (msg) => setTestLog(prev => [`${new Date().toLocaleTimeString()} \u2014 ${msg}`, ...prev].slice(0, 20));

  const checkHealth = async () => {
    setHealthStatus('checking');
    setHealthStatus(await healthApi.check());
  };

  const loadChaosStatus = async () => {
    try { setChaosStatus(await chaosApi.status()); } catch { /* ignore */ }
  };

  const loadHouseholds = async () => {
    try {
      const hh = await configApi.households();
      setHouseholds(hh || []);
      if (hh?.length > 0) log(`Found ${hh.length} household(s)`);
    } catch {
      // Sonos not connected yet — that's fine
    }
  };

  const selectHousehold = async (id, name) => {
    try {
      await configApi.setHousehold(id);
      setSelectedHousehold(id);
      log(`Household set: ${name} (${id})`);
      loadDevices(); // reload devices for new household
    } catch (e) {
      log(`\u26A0\uFE0F Failed to set household: ${e.message}`);
    }
  };

  const loadDevices = async () => {
    try {
      const d = await configApi.devices();
      setDevices(d || []);
      log('Loaded devices');
    } catch {
      log('\u26A0\uFE0F Failed to load devices');
    }
  };

  // Declared after the loaders it calls: referencing them above their `const`
  // declarations trips react-hooks/immutability. checkHealth() also sets
  // 'checking' synchronously before awaiting, which set-state-in-effect flags \u2014
  // same deliberate spinner pattern as SettingsScreen.
  useEffect(() => {
    // eslint-disable-next-line react-hooks/set-state-in-effect
    checkHealth();
    loadHouseholds();
    loadDevices();
    loadChaosStatus();
    return () => { if (rampRef.current) clearInterval(rampRef.current); };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const selectedDeviceNames = () => {
    const names = devices.filter(d => testDeviceIds.includes(d.id)).map(d => d.name);
    return names.length > 0 ? names.join(', ') : 'none';
  };

  const selectedDeviceType = () => {
    const selected = devices.filter(d => testDeviceIds.includes(d.id));
    if (selected.length === 0) return 'SONOS';
    return selected[0].type;
  };

  const toggleDevice = (id) => {
    setTestDeviceIds(prev => {
      const next = prev.includes(id) ? prev.filter(x => x !== id) : [...prev, id];
      const d = devices.find(x => x.id === id);
      if (next.includes(id)) {
        log(`Selected: ${d?.name} \u00B7 ${d?.room} (${next.length} device${next.length > 1 ? 's' : ''})`);
      } else {
        log(`Deselected: ${d?.name} (${next.length} device${next.length !== 1 ? 's' : ''} selected)`);
      }
      return next;
    });
  };

  const handleRamp = () => {
    if (testRamping) {
      clearInterval(rampRef.current);
      setTestRamping(false);
      log('Ramp stopped');
      return;
    }
    if (testDeviceIds.length === 0) { log('\u26A0\uFE0F Select a device first'); return; }
    const start = testVolume;
    const target = testTargetVolume;
    const direction = target > start ? 1 : -1;
    const steps = Math.abs(target - start);
    if (steps === 0) { log('\u26A0\uFE0F Start and target volume are the same'); return; }

    setTestRamping(true);
    log(`Ramping ${selectedDeviceNames()} from ${start}% \u2192 ${target}% (${steps} steps)`);
    let v = start;
    let consecutiveErrors = 0;
    rampRef.current = setInterval(async () => {
      v += direction;
      try {
        await configApi.testVolume(testDeviceIds, selectedDeviceType(), v);
        log(`Volume \u2192 ${v}%`);
        setTestVolume(v);
        consecutiveErrors = 0;
      } catch (e) {
        consecutiveErrors++;
        log(`\u26A0\uFE0F Volume set failed: ${e.message}`);
        if (consecutiveErrors >= 3) {
          clearInterval(rampRef.current);
          setTestRamping(false);
          log('\u26A0\uFE0F Ramp aborted after 3 consecutive errors');
          return;
        }
      }
      if (v === target) { clearInterval(rampRef.current); setTestRamping(false); log('Ramp complete'); }
    }, 3000);
  };

  const handleClassicFm = async () => {
    if (testDeviceIds.length === 0) { log('\u26A0\uFE0F Select a device first'); return; }
    log(`\u25B6 Playing Classic FM on ${selectedDeviceNames()}...`);
    try {
      await configApi.testPlayback(testDeviceIds, 'CLASSIC_FM', 'classicfm', testVolume);
      log(`\u2705 Playback started on ${selectedDeviceNames()} at ${testVolume}%`);
    } catch (e) {
      log(`\u26A0\uFE0F Playback failed: ${e.message}`);
    }
  };

  const handlePlaylist = async () => {
    if (testDeviceIds.length === 0) { log('\u26A0\uFE0F Select a device first'); return; }
    log(`\u25B6 Playing Spotify playlist on ${selectedDeviceNames()}...`);
    try {
      await configApi.testPlayback(testDeviceIds, 'SPOTIFY', null, testVolume);
      log(`\u2705 Playback started on ${selectedDeviceNames()} at ${testVolume}%`);
    } catch (e) {
      log(`\u26A0\uFE0F Playback failed: ${e.message}`);
    }
  };

  const handlePause = async () => {
    if (testDeviceIds.length === 0) { log('\u26A0\uFE0F Select a device first'); return; }
    try {
      await configApi.testPause(testDeviceIds, selectedDeviceType());
      log(`\u23F8 Paused ${selectedDeviceNames()}`);
    } catch (e) {
      log(`\u26A0\uFE0F Pause failed: ${e.message}`);
    }
  };

  return (
    <>
      <div className="header">
        <div className="header-top">
          <div>
            <div className="app-name">Test Bench</div>
            <div className="app-tagline">Dev tools &mdash; for admin only</div>
          </div>
          <div style={{display:'flex', alignItems:'center', gap:10}}>
            <button className={`health-pill ${healthStatus}`} onClick={checkHealth} title="Check backend connectivity">
              <div className="health-pill-dot" />
              Health Check{currentUser?.username ? ` (${currentUser.username})` : ''}
            </button>
          </div>
        </div>
      </div>

      {/* OAuth */}
      <div className="config-section">
        <div className="section-title" style={{marginBottom:12}}>OAuth</div>
        <div className="config-card">
          <div className="config-row">
            <div style={{width:24, height:24, borderRadius:6, overflow:'hidden', flexShrink:0}} dangerouslySetInnerHTML={{__html: SONOS_LOGO_SVG.replace('<svg', '<svg width="24" height="24"')}} />
            <div className="config-label"><div className="config-name">Sonos</div><div className="config-value">Initiate OAuth flow</div></div>
            <div style={{display:'flex', flexDirection:'column', alignItems:'center'}}>
              <button className="btn btn-primary" style={{fontSize:12, padding:'4px 12px'}} onClick={() => { log('\u2192 Sonos OAuth...'); window.location.href = '/api/auth/sonos/login'; }}>Connect</button>
              <div className="btn-hint">Start OAuth</div>
            </div>
            <div style={{display:'flex', flexDirection:'column', alignItems:'center'}}>
              <button className="btn btn-ghost" style={{fontSize:12, padding:'4px 12px'}} onClick={() => { loadHouseholds(); loadDevices(); }}>Refresh</button>
              <div className="btn-hint">Reload data</div>
            </div>
          </div>
          <div className="config-row">
            <div style={{width:24, height:24, flexShrink:0}} dangerouslySetInnerHTML={{__html: SPOTIFY_LOGO_SVG.replace('<svg', '<svg width="24" height="24"')}} />
            <div className="config-label"><div className="config-name">Spotify</div><div className="config-value">Initiate OAuth flow</div></div>
            <div style={{display:'flex', flexDirection:'column', alignItems:'center'}}>
              <button className="btn btn-primary" style={{fontSize:12, padding:'4px 12px'}} onClick={() => { log('\u2192 GET /api/auth/spotify/login'); window.location.href = '/api/auth/spotify/login'; }}>Connect</button>
              <div className="btn-hint">Start OAuth</div>
            </div>
          </div>
        </div>
      </div>

      {/* Household */}
      {households.length > 0 && (
        <div className="config-section">
          <div className="section-title" style={{marginBottom:12}}>Sonos Household</div>
          <div className="config-card">
            {households.map(hh => (
              <div key={hh.id} className="config-row actionable"
                onClick={() => selectHousehold(hh.id, hh.name)}
                style={{background: selectedHousehold === hh.id ? 'rgba(196,168,130,0.12)' : 'transparent'}}>
                <div className="config-label">
                  <div className="config-name">{hh.name}</div>
                </div>
                {selectedHousehold === hh.id && <svg width="14" height="14" fill="none" stroke="var(--accent)" strokeWidth="2.5" viewBox="0 0 24 24"><path d="M20 6L9 17l-5-5"/></svg>}
              </div>
            ))}
          </div>
        </div>
      )}

      {/* Device list */}
      <div className="config-section">
        <div className="section-title" style={{marginBottom:12}}>Devices{testDeviceIds.length > 0 ? ` (${testDeviceIds.length} selected)` : ''}</div>
        <div className="config-card">
          {devices.length === 0 && (
            <div className="config-row">
              <div className="config-label">
                <div className="config-value">No devices found. Connect a service first.</div>
              </div>
            </div>
          )}
          {devices.map(d => {
            const selected = testDeviceIds.includes(d.id);
            return (
              <div key={d.id} className="config-row actionable" onClick={() => toggleDevice(d.id)}
                style={{background: selected ? 'rgba(196,168,130,0.12)' : 'transparent'}}>
                <div style={{width:18, height:18, borderRadius:4, border: selected ? '2px solid var(--accent-dark)' : '2px solid var(--border)', background: selected ? 'var(--accent)' : 'transparent', display:'flex', alignItems:'center', justifyContent:'center', flexShrink:0}}>
                  {selected && <svg width="12" height="12" fill="none" stroke="white" strokeWidth="3" viewBox="0 0 24 24"><path d="M20 6L9 17l-5-5"/></svg>}
                </div>
                <div className="config-label">
                  <div className="config-name">{d.name}</div>
                  <div className="config-value">{d.room} &middot; <span style={{color: d.type === 'SONOS' ? 'var(--accent-dark)' : '#1ED760'}}>{d.type}</span></div>
                </div>
              </div>
            );
          })}
        </div>
      </div>

      {/* Playback controls */}
      <div className="config-section" style={{opacity: testDeviceIds.length === 0 ? 0.4 : 1, pointerEvents: testDeviceIds.length === 0 ? 'none' : 'auto'}}>
        <div className="section-title" style={{marginBottom:12}}>Playback{testDeviceIds.length === 0 ? ' — select a device above' : ''}</div>
        <div className="config-card">
          <div className="config-row" style={{flexDirection:'column', alignItems:'stretch', gap:8}}>
            <div style={{display:'flex', justifyContent:'space-between'}}>
              <span className="config-name">Current/Start Volume</span>
              <span className="config-value" style={{fontWeight:600, color:'var(--accent-dark)'}}>{testVolume}%</span>
            </div>
            <input type="range" min={0} max={100} value={testVolume}
              onChange={e => {
                const v = Number(e.target.value);
                setTestVolume(v);
                if (volumeDebounceRef.current) clearTimeout(volumeDebounceRef.current);
                if (testDeviceIds.length > 0) {
                  volumeDebounceRef.current = setTimeout(async () => {
                    try {
                      await configApi.testVolume(testDeviceIds, selectedDeviceType(), v);
                      log(`Volume set to ${v}%`);
                    } catch (err) {
                      log(`\u26A0\uFE0F Volume failed: ${err.message}`);
                    }
                  }, 300);
                }
              }}
              style={{width:'100%', accentColor:'var(--accent)'}} />
          </div>
          <div className="config-row" style={{flexDirection:'column', alignItems:'stretch', gap:8}}>
            <div style={{display:'flex', justifyContent:'space-between'}}>
              <span className="config-name">Target Volume</span>
              <span className="config-value" style={{fontWeight:600, color:'var(--accent-dark)'}}>{testTargetVolume}%</span>
            </div>
            <input type="range" min={0} max={100} value={testTargetVolume}
              onChange={e => setTestTargetVolume(Number(e.target.value))}
              style={{width:'100%', accentColor:'var(--accent)'}} />
          </div>
          <div className="config-row" style={{flexWrap:'wrap', gap:8, paddingTop:4}}>
            <div style={{flex:1, minWidth:'40%'}}>
              <button className="btn btn-primary" style={{fontSize:12, padding:'6px 14px', width:'100%'}}
                onClick={handleClassicFm}>
                Classic FM
              </button>
              <div className="btn-hint">Play radio stream on device</div>
            </div>
            <div style={{flex:1, minWidth:'40%'}}>
              <button className="btn btn-primary" style={{fontSize:12, padding:'6px 14px', width:'100%', background:'rgba(30,215,96,0.15)', color:'#1a7a3a', border:'1px solid rgba(30,215,96,0.3)'}}
                onClick={handlePlaylist}>
                Playlist
              </button>
              <div className="btn-hint">Play Spotify playlist</div>
            </div>
            <div style={{flex:1, minWidth:'40%'}}>
              <button className={`btn ${testRamping ? 'btn-ghost' : 'btn-primary'}`} style={{fontSize:12, padding:'6px 14px', width:'100%', background: testRamping ? 'rgba(229,62,62,0.12)' : undefined, color: testRamping ? '#C53030' : undefined}}
                onClick={handleRamp}>
                {testRamping ? 'Stop Ramp' : 'Test Ramp'}
              </button>
              <div className="btn-hint">{testRamping ? 'Cancel volume ramp' : `Ramp ${testVolume}% \u2192 ${testTargetVolume}%`}</div>
            </div>
            <div style={{flex:1, minWidth:'40%'}}>
              <button className="btn btn-ghost" style={{fontSize:12, padding:'6px 14px', width:'100%', background:'rgba(229,62,62,0.08)', color:'#C53030', border:'1px solid rgba(229,62,62,0.2)'}}
                onClick={handlePause}>
                Pause
              </button>
              <div className="btn-hint">Pause playback on device</div>
            </div>
          </div>
        </div>
      </div>

      {/* Chaos Mode */}
      <div className="config-section">
        <div className="section-title" style={{marginBottom:12}}>
          Chaos Mode
          {chaosStatus?.anyActive && (
            <span style={{marginLeft:8, fontSize:11, color:'#C53030', fontWeight:600}}>ACTIVE</span>
          )}
        </div>

        {chaosStatus?.anyActive && (
          <div style={{background:'rgba(229,62,62,0.08)', border:'1px solid rgba(229,62,62,0.2)', borderRadius:8, padding:'8px 12px', marginBottom:10, fontSize:11, color:'#C53030'}}>
            Chaos mode active
            {chaosStatus.failureRate > 0 && ` \u00B7 failure rate ${Math.round(chaosStatus.failureRate * 100)}%`}
            {chaosStatus.failNextSteps > 0 && ` \u00B7 fail next ${chaosStatus.failNextSteps}`}
            {chaosStatus.tokenKilled && ' \u00B7 token killed'}
            {chaosStatus.networkBlackedOut && ' \u00B7 network blackout'}
            {chaosStatus.callbacksBlocked && ' \u00B7 callbacks blocked'}
          </div>
        )}

        <div className="config-card">
          {/* Volume step failure rate */}
          <div className="config-row" style={{flexDirection:'column', alignItems:'stretch', gap:6}}>
            <div style={{display:'flex', justifyContent:'space-between'}}>
              <span className="config-name">Volume Step Failure Rate</span>
              <span className="config-value" style={{fontWeight:600, color:'#C53030'}}>{Math.round(chaosFailureRate * 100)}%</span>
            </div>
            <div className="config-value" style={{fontSize:10}}>Randomly fails setVolume calls. Observe retry/backoff under sustained unreliability.</div>
            <div style={{display:'flex', gap:8, alignItems:'center'}}>
              <input type="range" min={0} max={100} value={Math.round(chaosFailureRate * 100)}
                onChange={e => setChaosFailureRate(Number(e.target.value) / 100)}
                style={{flex:1, accentColor:'#C53030'}} />
              <button className="btn btn-ghost" style={{fontSize:11, padding:'3px 10px', color:'#C53030', border:'1px solid rgba(229,62,62,0.3)'}}
                onClick={async () => { await chaosApi.setFailureRate(chaosFailureRate); log(`Chaos: failure rate set to ${Math.round(chaosFailureRate * 100)}%`); loadChaosStatus(); }}>
                Set
              </button>
            </div>
          </div>

          {/* Fail next N steps */}
          <div className="config-row" style={{flexDirection:'column', alignItems:'stretch', gap:6}}>
            <span className="config-name">Fail Next N Steps</span>
            <div className="config-value" style={{fontSize:10}}>Fails exactly N steps then stops. Set to 5 to trigger push notification, 3 for full retry sequence.</div>
            <div style={{display:'flex', gap:8, alignItems:'center'}}>
              <input type="number" min={1} max={50} value={chaosFailNextN}
                onChange={e => setChaosFailNextN(Number(e.target.value))}
                style={{width:60, padding:'4px 8px', borderRadius:6, border:'1px solid var(--border)', background:'var(--surface)', color:'var(--text)', fontSize:12}} />
              <button className="btn btn-ghost" style={{fontSize:11, padding:'3px 10px', color:'#C53030', border:'1px solid rgba(229,62,62,0.3)'}}
                onClick={async () => { await chaosApi.failNext(chaosFailNextN); log(`Chaos: will fail next ${chaosFailNextN} steps`); loadChaosStatus(); }}>
                Fail Next
              </button>
            </div>
          </div>

          {/* Drop playback */}
          <div className="config-row" style={{justifyContent:'space-between'}}>
            <div>
              <div className="config-name">Drop Playback</div>
              <div className="config-value" style={{fontSize:10}}>Pauses speaker mid-ramp. Tests callback detection and auto-restart.</div>
            </div>
            <button className="btn btn-ghost" style={{fontSize:11, padding:'3px 10px', color:'#C53030', border:'1px solid rgba(229,62,62,0.3)'}}
              disabled={testDeviceIds.length === 0}
              onClick={async () => { await chaosApi.dropPlayback(testDeviceIds, selectedDeviceType()); log('Chaos: playback dropped'); }}>
              Drop
            </button>
          </div>

          {/* Kill token */}
          <div className="config-row" style={{justifyContent:'space-between'}}>
            <div>
              <div className="config-name">Kill Token</div>
              <div className="config-value" style={{fontSize:10}}>Invalidates Sonos access token. Tests token refresh under pressure.</div>
            </div>
            <button className="btn btn-ghost" style={{fontSize:11, padding:'3px 10px', color:'#C53030', border:'1px solid rgba(229,62,62,0.3)'}}
              onClick={async () => { await chaosApi.killToken(); log('Chaos: token killed'); loadChaosStatus(); }}>
              Kill
            </button>
          </div>

          {/* Network blackout */}
          <div className="config-row" style={{flexDirection:'column', alignItems:'stretch', gap:6}}>
            <span className="config-name">Network Blackout</span>
            <div className="config-value" style={{fontSize:10}}>Fails ALL API calls for N seconds. Tests survive-and-resume after total outage.</div>
            <div style={{display:'flex', gap:8, alignItems:'center'}}>
              <input type="number" min={5} max={600} value={chaosBlackoutDuration}
                onChange={e => setChaosBlackoutDuration(Number(e.target.value))}
                style={{width:60, padding:'4px 8px', borderRadius:6, border:'1px solid var(--border)', background:'var(--surface)', color:'var(--text)', fontSize:12}} />
              <span className="config-value" style={{fontSize:11}}>seconds</span>
              <button className="btn btn-ghost" style={{fontSize:11, padding:'3px 10px', color:'#C53030', border:'1px solid rgba(229,62,62,0.3)'}}
                onClick={async () => { await chaosApi.networkBlackout(chaosBlackoutDuration); log(`Chaos: network blackout for ${chaosBlackoutDuration}s`); loadChaosStatus(); }}>
                Blackout
              </button>
            </div>
          </div>

          {/* Block callbacks */}
          <div className="config-row" style={{flexDirection:'column', alignItems:'stretch', gap:6}}>
            <span className="config-name">Block Callbacks</span>
            <div className="config-value" style={{fontSize:10}}>Rejects all Sonos callbacks. Tests periodic verification safety net and stale detection.</div>
            <div style={{display:'flex', gap:8, alignItems:'center'}}>
              <input type="number" min={10} max={600} value={chaosCallbackBlockDuration}
                onChange={e => setChaosCallbackBlockDuration(Number(e.target.value))}
                style={{width:60, padding:'4px 8px', borderRadius:6, border:'1px solid var(--border)', background:'var(--surface)', color:'var(--text)', fontSize:12}} />
              <span className="config-value" style={{fontSize:11}}>seconds</span>
              <button className="btn btn-ghost" style={{fontSize:11, padding:'3px 10px', color:'#C53030', border:'1px solid rgba(229,62,62,0.3)'}}
                onClick={async () => { await chaosApi.blockCallbacks(chaosCallbackBlockDuration); log(`Chaos: callbacks blocked for ${chaosCallbackBlockDuration}s`); loadChaosStatus(); }}>
                Block
              </button>
            </div>
          </div>

          {/* V1 placeholders (disabled) */}
          <div className="config-row" style={{justifyContent:'space-between', opacity:0.35, pointerEvents:'none'}}>
            <div>
              <div className="config-name">Kill Node</div>
              <div className="config-value" style={{fontSize:10}}>Requires V1 — Quartz Clustering</div>
            </div>
            <button className="btn btn-ghost" style={{fontSize:11, padding:'3px 10px'}} disabled>N/A</button>
          </div>

          <div className="config-row" style={{justifyContent:'space-between', opacity:0.35, pointerEvents:'none'}}>
            <div>
              <div className="config-name">Quartz Job Delay</div>
              <div className="config-value" style={{fontSize:10}}>Requires V1 — Quartz Clustering</div>
            </div>
            <button className="btn btn-ghost" style={{fontSize:11, padding:'3px 10px'}} disabled>N/A</button>
          </div>
        </div>
      </div>

      {/* Hue Chaos */}
      <div className="config-section">
        <div className="section-title" style={{marginBottom:12}}>
          Hue
          {chaosStatus?.hue?.anyActive && (
            <span style={{marginLeft:8, fontSize:11, color:'#C53030', fontWeight:600}}>ACTIVE</span>
          )}
        </div>

        {chaosStatus?.hue?.anyActive && (
          <div style={{background:'rgba(229,62,62,0.08)', border:'1px solid rgba(229,62,62,0.2)', borderRadius:8, padding:'8px 12px', marginBottom:10, fontSize:11, color:'#C53030'}}>
            Hue chaos active
            {chaosStatus.hue.stepFailureRate > 0 && ` · failure rate ${Math.round(chaosStatus.hue.stepFailureRate * 100)}%`}
            {chaosStatus.hue.failNextSteps > 0 && ` · fail next ${chaosStatus.hue.failNextSteps}`}
            {chaosStatus.hue.bridgeUnreachable && ' · bridge unreachable'}
            {chaosStatus.hue.authKilled && ' · auth killed'}
            {chaosStatus.hue.ctRejected && ' · CT rejected'}
          </div>
        )}

        <div className="config-card">
          {/* Brightness step failure rate */}
          <div className="config-row" style={{flexDirection:'column', alignItems:'stretch', gap:6}}>
            <div style={{display:'flex', justifyContent:'space-between'}}>
              <span className="config-name">Brightness Step Failure Rate</span>
              <span className="config-value" style={{fontWeight:600, color:'#C53030'}}>{Math.round(hueChaosFadeFailureRate * 100)}%</span>
            </div>
            <div className="config-value" style={{fontSize:10}}>Randomly fails Hue PUT calls. Each scheduled fade step rolls independently. Missed steps are visually masked by transition smoothing.</div>
            <div style={{display:'flex', gap:8, alignItems:'center'}}>
              <input type="range" min={0} max={100} value={Math.round(hueChaosFadeFailureRate * 100)}
                onChange={e => setHueChaosFadeFailureRate(Number(e.target.value) / 100)}
                style={{flex:1, accentColor:'#C53030'}} />
              <button className="btn btn-ghost" style={{fontSize:11, padding:'3px 10px', color:'#C53030', border:'1px solid rgba(229,62,62,0.3)'}}
                onClick={async () => { await chaosApi.hue.setStepFailureRate(hueChaosFadeFailureRate); log(`Chaos Hue: step failure rate ${Math.round(hueChaosFadeFailureRate * 100)}%`); loadChaosStatus(); }}>
                Set
              </button>
            </div>
          </div>

          {/* Fail next N steps */}
          <div className="config-row" style={{flexDirection:'column', alignItems:'stretch', gap:6}}>
            <span className="config-name">Fail Next N Steps</span>
            <div className="config-value" style={{fontSize:10}}>Fails exactly N consecutive Hue commands then stops. Simulates a brief bridge hiccup. Next successful step snaps to correct curve position.</div>
            <div style={{display:'flex', gap:8, alignItems:'center'}}>
              <input type="number" min={1} max={50} value={hueChaosFailNextN}
                onChange={e => setHueChaosFailNextN(Number(e.target.value))}
                style={{width:60, padding:'4px 8px', borderRadius:6, border:'1px solid var(--border)', background:'var(--surface)', color:'var(--text)', fontSize:12}} />
              <button className="btn btn-ghost" style={{fontSize:11, padding:'3px 10px', color:'#C53030', border:'1px solid rgba(229,62,62,0.3)'}}
                onClick={async () => { await chaosApi.hue.failNext(hueChaosFailNextN); log(`Chaos Hue: fail next ${hueChaosFailNextN} steps`); loadChaosStatus(); }}>
                Fail Next
              </button>
            </div>
          </div>

          {/* Bridge unreachable */}
          <div className="config-row" style={{flexDirection:'column', alignItems:'stretch', gap:6}}>
            <span className="config-name">Bridge Unreachable</span>
            <div className="config-value" style={{fontSize:10}}>Fails all Hue calls for N seconds. Simulates bridge reboot or LAN blip. Fade scheduler keeps running — next step after recovery sends correct curve position.</div>
            <div style={{display:'flex', gap:8, alignItems:'center'}}>
              <input type="number" min={5} max={600} value={hueChaosUnreachableDuration}
                onChange={e => setHueChaosUnreachableDuration(Number(e.target.value))}
                style={{width:60, padding:'4px 8px', borderRadius:6, border:'1px solid var(--border)', background:'var(--surface)', color:'var(--text)', fontSize:12}} />
              <span className="config-value" style={{fontSize:11}}>seconds</span>
              <button className="btn btn-ghost" style={{fontSize:11, padding:'3px 10px', color:'#C53030', border:'1px solid rgba(229,62,62,0.3)'}}
                onClick={async () => { await chaosApi.hue.bridgeUnreachable(hueChaosUnreachableDuration); log(`Chaos Hue: bridge unreachable for ${hueChaosUnreachableDuration}s`); loadChaosStatus(); }}>
                Disconnect
              </button>
            </div>
          </div>

          {/* Kill auth */}
          <div className="config-row" style={{justifyContent:'space-between'}}>
            <div>
              <div className="config-name">Kill Bridge Auth</div>
              <div className="config-value" style={{fontSize:10}}>Simulates 401 Unauthorized — bridge reset or username corruption. Fade should degrade gracefully to music-only.</div>
            </div>
            <button className="btn btn-ghost" style={{fontSize:11, padding:'3px 10px', color:'#C53030', border:'1px solid rgba(229,62,62,0.3)'}}
              onClick={async () => { await chaosApi.hue.killAuth(); log('Chaos Hue: auth killed'); loadChaosStatus(); }}>
              Kill
            </button>
          </div>

          {/* Bulb unresponsive — physical test only */}
          <div className="config-row" style={{justifyContent:'space-between', opacity:0.35, pointerEvents:'none'}}>
            <div>
              <div className="config-name">Bulb Unresponsive</div>
              <div className="config-value" style={{fontSize:10}}>Physical test only — Liminal uses group commands exclusively. Turn off one bulb's power and observe the others continue fading.</div>
            </div>
            <button className="btn btn-ghost" style={{fontSize:11, padding:'3px 10px'}} disabled>Physical</button>
          </div>

          {/* CT rejection */}
          <div className="config-row" style={{justifyContent:'space-between'}}>
            <div>
              <div className="config-name">Colour Temp Rejection</div>
              <div className="config-value" style={{fontSize:10}}>Strips CT from all Hue commands, sending brightness only. Tests that brightness fades correctly even if colour temperature fails.</div>
            </div>
            <button className="btn btn-ghost" style={{fontSize:11, padding:'3px 10px', color:'#C53030', border:'1px solid rgba(229,62,62,0.3)',
                background: chaosStatus?.hue?.ctRejected ? 'rgba(229,62,62,0.12)' : undefined}}
              onClick={async () => { await chaosApi.hue.rejectCt(); log(`Chaos Hue: CT rejection ${chaosStatus?.hue?.ctRejected ? 'off' : 'on'}`); loadChaosStatus(); }}>
              {chaosStatus?.hue?.ctRejected ? 'Restore CT' : 'Reject CT'}
            </button>
          </div>

          {/* External override */}
          <div className="config-row" style={{justifyContent:'space-between'}}>
            <div>
              <div className="config-name">External Override</div>
              <div className="config-value" style={{fontSize:10}}>Sends full-brightness cool-white to Hue group — simulates another app interfering mid-fade. Next fade step should reassert the curve position.</div>
            </div>
            <button className="btn btn-ghost" style={{fontSize:11, padding:'3px 10px', color:'#C53030', border:'1px solid rgba(229,62,62,0.3)'}}
              onClick={async () => { await chaosApi.hue.externalOverride(1); log('Chaos Hue: external override sent'); }}>
              Override
            </button>
          </div>

          {/* Clear Hue chaos */}
          <div className="config-row" style={{justifyContent:'center', paddingTop:4}}>
            <button className="btn btn-ghost" style={{fontSize:12, padding:'6px 16px', color:'#C53030', border:'1px solid rgba(229,62,62,0.3)'}}
              onClick={async () => { await chaosApi.hue.clearAll(); setHueChaosFadeFailureRate(0); log('Chaos Hue: cleared'); loadChaosStatus(); }}>
              Clear Hue Chaos
            </button>
          </div>
        </div>
      </div>

      {/* Clear all chaos */}
      <div className="config-section">
        <div className="config-card">
          <div className="config-row" style={{justifyContent:'center', paddingTop:4}}>
            <button className="btn btn-ghost" style={{fontSize:12, padding:'6px 16px', color:'#C53030', border:'1px solid rgba(229,62,62,0.3)'}}
              onClick={async () => { await chaosApi.clearAll(); setChaosFailureRate(0); setHueChaosFadeFailureRate(0); log('Chaos: all cleared (Sonos + Hue)'); loadChaosStatus(); }}>
              Clear All Chaos
            </button>
          </div>
        </div>
      </div>

      {/* Log */}
      <div className="config-section">
        <div style={{display:'flex', justifyContent:'space-between', alignItems:'center', marginBottom:12}}>
          <div className="section-title">Log</div>
          <div style={{display:'flex', alignItems:'center', gap:6}}>
            <div className="btn-hint-inline">Reset log</div>
            <button className="btn btn-ghost" style={{fontSize:11, padding:'2px 8px'}} onClick={() => setTestLog([])}>Clear</button>
          </div>
        </div>
        <div style={{background:'var(--surface)', border:'1px solid var(--border)', borderRadius:12, padding:'12px 14px', minHeight:80, maxHeight:200, overflowY:'auto'}}>
          {testLog.length === 0
            ? <div style={{color:'var(--text-secondary)', fontSize:12, fontStyle:'italic'}}>No activity yet</div>
            : testLog.map((entry, i) => (
              <div key={i} style={{fontSize:11, fontFamily:'monospace', color: entry.includes('\u26A0\uFE0F') ? '#C53030' : 'var(--text)', marginBottom:3}}>{entry}</div>
            ))
          }
        </div>
      </div>
    </>
  );
}
