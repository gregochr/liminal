import { fieldName } from './choices.js';

export default function SaveBar({ fields, saving, onSave, onDiscard }) {
  return (
    <div className="config-section save-bar">
      {Object.keys(fields).length > 0 && (
        <div className="field-errors" role="alert">
          {Object.entries(fields).map(([field, problem]) => (
            <p key={field}>{fieldName(field)}: {problem}</p>
          ))}
        </div>
      )}
      <div className="curve-row">
        <button type="button" className="btn btn-ghost" disabled={saving} onClick={onDiscard}>Discard changes</button>
        <button type="button" className="btn btn-primary" disabled={saving} onClick={onSave}>Save settings</button>
      </div>
    </div>
  );
}
