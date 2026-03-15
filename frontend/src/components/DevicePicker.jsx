import { useState } from 'react';
import { SONOS_LOGO_SVG, SPOTIFY_LOGO_SVG } from '../constants.js';

export default function DevicePicker({ devices, initialSonosIds, initialSpotifyId, sonosEnabled, spotifyEnabled, onSave, onCancel }) {
  const sonosDevices = devices.filter(d => d.type === 'SONOS');
  const spotifyDevices = devices.filter(d => d.type === 'SPOTIFY');
  const [pendingSonos, setPendingSonos] = useState(initialSonosIds || []);
  const [pendingSpotify, setPendingSpotify] = useState(initialSpotifyId || null);

  const toggleSonos = (id) => setPendingSonos(prev => prev.includes(id) ? prev.filter(x => x !== id) : [...prev, id]);

  const save = () => {
    onSave(pendingSonos, pendingSpotify);
  };

  const checkStyle = (active) => ({
    width: 18, height: 18, borderRadius: 4, border: `2px solid ${active ? 'var(--accent)' : 'var(--border)'}`,
    background: active ? 'var(--accent)' : 'transparent', display: 'flex', alignItems: 'center', justifyContent: 'center', flexShrink: 0,
  });
  const radioStyle = (active) => ({
    width: 18, height: 18, borderRadius: '50%', border: `2px solid ${active ? 'var(--accent)' : 'var(--border)'}`,
    background: 'transparent', display: 'flex', alignItems: 'center', justifyContent: 'center', flexShrink: 0,
  });

  const sectionLabelStyle = (enabled) => ({
    fontSize:11, fontWeight:600, letterSpacing:'0.08em',
    color: enabled ? 'var(--text-secondary)' : 'var(--border)',
    marginBottom:8, marginTop:4, display:'flex', alignItems:'center', gap:6
  });

  const disabledOverlay = { opacity: 0.38, pointerEvents: 'none', userSelect: 'none' };

  return (
    <div className="modal-overlay" onClick={onCancel}>
      <div className="modal" onClick={e => e.stopPropagation()}>
        <div className="modal-handle" />
        <div className="modal-title">Playback Device</div>

        <div style={sectionLabelStyle(sonosEnabled)}>
          <span dangerouslySetInnerHTML={{__html: SONOS_LOGO_SVG.replace('<svg', '<svg width="16" height="16"')}} />
          SONOS &middot; MULTI-ROOM
          {!sonosEnabled && <span style={{fontWeight:400, fontSize:10, letterSpacing:0}}>&mdash; disabled in Connected Services</span>}
        </div>
        <div className="config-card" style={{marginBottom:16, ...(sonosEnabled ? {} : disabledOverlay)}}>
          {sonosDevices.map(device => {
            const active = pendingSonos.includes(device.id);
            return (
              <div key={device.id} className={`config-row${sonosEnabled ? ' actionable' : ''}`} onClick={() => sonosEnabled && toggleSonos(device.id)}>
                <div className="config-label">
                  <div className="config-name">{device.name}</div>
                  <div className="config-value">{device.room}</div>
                </div>
                <div style={checkStyle(active && sonosEnabled)}>
                  {active && sonosEnabled && <svg width="10" height="10" fill="none" stroke="white" strokeWidth="3" viewBox="0 0 24 24"><path d="M20 6L9 17l-5-5"/></svg>}
                </div>
              </div>
            );
          })}
        </div>

        <div style={sectionLabelStyle(spotifyEnabled)}>
          <span dangerouslySetInnerHTML={{__html: SPOTIFY_LOGO_SVG.replace('<svg', '<svg width="16" height="16"')}} />
          SPOTIFY CONNECT &middot; SINGLE DEVICE
          {!spotifyEnabled && <span style={{fontWeight:400, fontSize:10, letterSpacing:0}}>&mdash; not connected</span>}
        </div>
        <div className="config-card" style={{marginBottom:20, ...(spotifyEnabled ? {} : disabledOverlay)}}>
          {spotifyDevices.map(device => {
            const active = pendingSpotify === device.id;
            return (
              <div key={device.id} className={`config-row${spotifyEnabled ? ' actionable' : ''}`} onClick={() => spotifyEnabled && setPendingSpotify(active ? null : device.id)}>
                <div className="config-label">
                  <div className="config-name">{device.name}</div>
                  <div className="config-value">{device.room}</div>
                </div>
                <div style={radioStyle(active && spotifyEnabled)}>
                  {active && spotifyEnabled && <div style={{width:8, height:8, borderRadius:'50%', background:'var(--accent)'}} />}
                </div>
              </div>
            );
          })}
        </div>

        <div className="btn-row">
          <button className="btn btn-ghost" onClick={onCancel}>Cancel</button>
          <button className="btn btn-primary" onClick={save}>Save</button>
        </div>
      </div>
    </div>
  );
}
