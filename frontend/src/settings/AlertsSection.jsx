import { useAlerts } from './useAlerts.js';

const PROBLEMS = {
  install: 'To get alerts on this iPhone, add Liminal to the home screen (Share, then Add to Home Screen) and open it from there.',
  unsupported: 'This browser cannot receive alerts.',
  blocked: 'Alerts are blocked for Liminal. Allow notifications for it in your browser or phone settings.',
};

function status({ key, support, on }) {
  if (key === null) return 'Alerts are not set up on the server, so nobody can be told if an alarm fails.';
  if (support !== 'ok') return PROBLEMS[support];
  return on ? 'Alerts are on for this device.' : 'Alerts are not on for this device.';
}

export default function AlertsSection() {
  const alerts = useAlerts();

  return (
    <div className="config-section">
      <div className="section-title">Notifications</div>
      <div className="config-card">
        <div className="config-row config-column">
          <div className="config-name">Failure Alerts</div>
          <p className="config-value">{status(alerts)}</p>
          <div className="curve-row">
            {alerts.on && (
              <button type="button" className="btn btn-ghost btn-small" disabled={alerts.busy} onClick={alerts.turnOff}>
                Turn alerts off
              </button>
            )}
            {!alerts.on && alerts.support === 'ok' && alerts.key && (
              <button type="button" className="btn btn-primary btn-small" disabled={alerts.busy} onClick={alerts.turnOn}>
                Turn on alerts on this device
              </button>
            )}
            <button type="button" className="btn btn-ghost btn-small" disabled={alerts.busy} onClick={alerts.test}>
              Send a test alert
            </button>
          </div>
          <output className="config-value">{alerts.result}</output>
        </div>
      </div>
    </div>
  );
}
