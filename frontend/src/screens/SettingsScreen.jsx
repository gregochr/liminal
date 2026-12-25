import { useEffect, useState } from 'react';
import { health as healthApi } from '../api.js';
import { useCatalogue } from '../live/useCatalogue.js';
import { useCatalogueRecovery } from '../live/useCatalogueRecovery.js';
import ServiceSwitches from '../settings/ServiceSwitches.jsx';
import Choices from '../settings/Choices.jsx';
import FadeSettings from '../settings/FadeSettings.jsx';
import AlertsSection from '../settings/AlertsSection.jsx';
import SaveBar from '../settings/SaveBar.jsx';

// The colour alone says nothing to a screen reader.
const HEALTH_WORDS = { ok: 'connected', error: 'not reachable', checking: 'checking' };

function HealthPill({ username }) {
  const [status, setStatus] = useState('checking');
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let cancelled = false;
    // check() resolves to 'error' rather than rejecting.
    healthApi.check().then((result) => {
      if (!cancelled) setStatus(result);
    });
    return () => { cancelled = true; };
  }, [attempt]);

  const check = () => {
    setStatus('checking');
    setAttempt(n => n + 1);
  };

  return (
    <button type="button" className={`health-pill ${status}`} onClick={check} title="Check backend connectivity">
      <span className="health-pill-dot" aria-hidden="true" />
      Health Check{username ? ` (${username})` : ''}
      <span className="sr-only">: {HEALTH_WORDS[status]}</span>
    </button>
  );
}

// PUT replaces everything, so there is nothing to edit until the settings have been read.
function Settings({ config, draft, settings, banners }) {
  const { catalogue, reload } = useCatalogue();
  useCatalogueRecovery(catalogue, banners, reload);
  const { fields, saving, change, discard, save } = settings;
  const cfg = draft ?? config;

  return (
    <>
      <ServiceSwitches cfg={cfg} change={change} />
      <Choices cfg={cfg} change={change} catalogue={catalogue} onOpenPicker={reload} />
      <div className="config-section">
        <div className="section-title">Sleep Defaults</div>
        <FadeSettings minutes={cfg.sleepMinutes} curve={cfg.sleepCurve} onChange={change} />
      </div>
      {draft && <SaveBar fields={fields} saving={saving} onSave={save} onDiscard={discard} />}
    </>
  );
}

export default function SettingsScreen({ config, draft, settings, alerts, onReload, currentUser, onLogout, banners = [] }) {
  return (
    <>
      <div className="header">
        <div className="header-top">
          <div>
            <div className="app-name">Settings</div>
            <div className="app-tagline">Liminal configuration</div>
          </div>
          <HealthPill username={currentUser?.username} />
        </div>
      </div>

      {config ? (
        <Settings config={config} draft={draft} settings={settings} banners={banners} />
      ) : (
        <div className="config-section">
          <p className="note">Your settings could not be loaded, so they cannot be changed yet.</p>
          <button type="button" className="btn btn-ghost btn-wide" onClick={onReload}>Load settings again</button>
        </div>
      )}

      <AlertsSection alerts={alerts} />

      <div className="config-section last-section">
        <button type="button" className="btn btn-ghost btn-wide" onClick={onLogout}>Sign Out</button>
        <div className="btn-hint">Log out of Liminal</div>
      </div>
    </>
  );
}
