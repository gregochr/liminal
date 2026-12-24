import { SONOS_LOGO_SVG } from '../constants.js';

function Switch({ name, on, onChange }) {
  return (
    <>
      <div className="config-label">
        <div className="config-name">{name}</div>
        <div className="config-value">{on ? 'Enabled' : 'Disabled'}</div>
      </div>
      <label className="alarm-toggle">
        <span className="sr-only">{name}</span>
        <input type="checkbox" checked={on} onChange={e => onChange(e.target.checked)} />
        <span className="toggle-track" />
      </label>
    </>
  );
}

export default function ServiceSwitches({ cfg, change }) {
  return (
    <div className="config-section">
      <div className="section-title">Connected Services</div>
      <div className="config-card">
        <div className="config-row">
          <div className="config-icon sonos-logo" aria-hidden="true" dangerouslySetInnerHTML={{__html: SONOS_LOGO_SVG.replace('<svg', '<svg width="32" height="32"')}} />
          <Switch name="Sonos" on={Boolean(cfg.sonosEnabled)} onChange={on => change({ sonosEnabled: on })} />
        </div>
        <div className="config-row">
          <div className="config-icon amber" aria-hidden="true">
            <svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><path d="M12 2v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32 1.41 1.41M2 12h2m16 0h2M4.93 19.07l1.41-1.41M17.66 6.34l1.41-1.41"/><circle cx="12" cy="12" r="4"/></svg>
          </div>
          <Switch name="Philips Hue" on={Boolean(cfg.hueEnabled)} onChange={on => change({ hueEnabled: on })} />
        </div>
      </div>
    </div>
  );
}
