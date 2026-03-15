import { useState } from 'react';
import { CLASSIC_FM_STREAMS, CLASSICFM_LOGO, SPOTIFY_LOGO_SVG } from '../constants.js';

export default function StreamPicker({ title, initialService, initialStreamId, initialPlaylistId, playlists, sonosEnabled, spotifyEnabled, onSave, onCancel }) {
  const [pendingService, setPendingService] = useState(initialService);
  const [pendingStreamId, setPendingStreamId] = useState(initialStreamId || CLASSIC_FM_STREAMS[0].id);
  const [pendingPlaylistId, setPendingPlaylistId] = useState(initialPlaylistId || (playlists[0]?.id ?? ''));

  const classicFmAvailable = sonosEnabled;
  const spotifyAvailable = spotifyEnabled;
  const disabledCardStyle = { opacity: 0.35, pointerEvents: 'none' };

  return (
    <div className="modal-overlay" onClick={onCancel}>
      <div className="modal" onClick={e => e.stopPropagation()}>
        <div className="modal-handle" />
        <div className="modal-title">{title}</div>
        <div className="service-selector" style={{marginBottom:16}}>
          <button
            className={`service-card${pendingService === 'CLASSIC_FM' ? ' selected' : ''}`}
            onClick={() => classicFmAvailable && setPendingService('CLASSIC_FM')}
            style={{padding:'10px 8px', ...(classicFmAvailable ? {} : disabledCardStyle)}}
          >
            <img src={CLASSICFM_LOGO} alt="Classic FM" style={{width:48, height:48, objectFit:'contain', borderRadius:6, marginBottom:4}} />
            <span className="service-card-label" style={{fontSize:11}}>Classic FM</span>
            {!classicFmAvailable && <span style={{fontSize:9, color:'var(--text-secondary)', display:'block'}}>Disabled</span>}
            {pendingService === 'CLASSIC_FM' && classicFmAvailable && (
              <div className="service-card-check">
                <svg width="12" height="12" fill="none" stroke="white" strokeWidth="2.5" viewBox="0 0 24 24"><path d="M20 6L9 17l-5-5"/></svg>
              </div>
            )}
          </button>
          <button
            className={`service-card${pendingService === 'SPOTIFY' ? ' selected' : ''}`}
            onClick={() => spotifyAvailable && setPendingService('SPOTIFY')}
            style={{padding:'10px 8px', ...(spotifyAvailable ? {} : disabledCardStyle)}}
          >
            <div style={{width:48, height:48, display:'flex', alignItems:'center', justifyContent:'center', marginBottom:4}} dangerouslySetInnerHTML={{__html: SPOTIFY_LOGO_SVG.replace('<svg', '<svg width="48" height="48"')}} />
            <span className="service-card-label" style={{fontSize:11}}>Spotify</span>
            {!spotifyAvailable && <span style={{fontSize:9, color:'var(--text-secondary)', display:'block'}}>Not connected</span>}
            {pendingService === 'SPOTIFY' && spotifyAvailable && (
              <div className="service-card-check">
                <svg width="12" height="12" fill="none" stroke="white" strokeWidth="2.5" viewBox="0 0 24 24"><path d="M20 6L9 17l-5-5"/></svg>
              </div>
            )}
          </button>
        </div>
        <div className="config-card" style={{marginBottom:20}}>
          {pendingService === 'CLASSIC_FM' && CLASSIC_FM_STREAMS.map(stream => (
            <div key={stream.id} className="config-row actionable" onClick={() => setPendingStreamId(stream.id)}>
              <div className="config-label">
                <div className="config-name">{stream.name}</div>
                <div className="config-value">{stream.description}</div>
              </div>
              {pendingStreamId === stream.id && <svg width="16" height="16" fill="none" stroke="var(--accent)" strokeWidth="2.5" viewBox="0 0 24 24"><path d="M20 6L9 17l-5-5"/></svg>}
            </div>
          ))}
          {pendingService === 'SPOTIFY' && playlists.map(pl => (
            <div key={pl.id} className="config-row actionable" onClick={() => setPendingPlaylistId(pl.id)}>
              <div className="config-label">
                <div className="config-name">{pl.name}</div>
                <div className="config-value">{pl.tracks} tracks</div>
              </div>
              {pendingPlaylistId === pl.id && <svg width="16" height="16" fill="none" stroke="var(--accent)" strokeWidth="2.5" viewBox="0 0 24 24"><path d="M20 6L9 17l-5-5"/></svg>}
            </div>
          ))}
        </div>
        <div className="btn-row">
          <button className="btn btn-ghost" onClick={onCancel}>Cancel</button>
          <button className="btn btn-primary" onClick={() => onSave(pendingService, pendingStreamId, pendingPlaylistId)}>Save</button>
        </div>
      </div>
    </div>
  );
}
