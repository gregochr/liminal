import { wakeLabel } from './wakeLabel.js';

export default function WakeSetting({ config, onChangeSettings }) {
  return (
    <div className="config-card wake-setting">
      <div className="config-row wake-setting-row">
        <div className="wake-setting-head">
          <div className="config-icon red">
            <svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24" aria-hidden="true">
              <path d="M12 2v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32 1.41 1.41M2 12h2m16 0h2M4.93 19.07l1.41-1.41M17.66 6.34l1.41-1.41"/>
              <circle cx="12" cy="12" r="4"/>
            </svg>
          </div>
          <div className="config-label">
            <div className="config-name">Wake Up Favourite</div>
            <div className="config-value">{wakeLabel(config)}</div>
          </div>
        </div>
        <button type="button" className="link-button wake-setting-link" onClick={onChangeSettings}>
          Change in Settings &rarr;
        </button>
      </div>
    </div>
  );
}
