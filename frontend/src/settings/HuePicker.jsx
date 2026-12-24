import { useState } from 'react';
import Modal from '../components/Modal.jsx';
import DoneButtons from './DoneButtons.jsx';
import { clashOf } from './choices.js';

function HueOption({ entry, checked, clash, onToggle }) {
  return (
    <label className="config-row actionable">
      <span className="config-label">
        <span className="config-name">
          {entry.name}
          {entry.missing && ' (missing from Hue)'}
        </span>
        {clash && <span className="config-value">Not with {clash}</span>}
      </span>
      <input type="checkbox" checked={checked} disabled={Boolean(clash) && !checked} onChange={onToggle} />
    </label>
  );
}

/** Rooms and zones. A zone and one of its rooms cannot both be chosen. */
export default function HuePicker({ offered, chosen, onDone, onCancel }) {
  const [pending, setPending] = useState(chosen);
  const ids = new Set(pending.map(group => group.resource));
  const missing = chosen
    .filter(group => !offered.some(entry => entry.id === group.resource))
    .map(group => ({ id: group.resource, name: group.name, missing: true }));
  const groups = [
    ['No longer in Hue', missing],
    ['Rooms', offered.filter(e => e.kind === 'room')],
    ['Zones', offered.filter(e => e.kind === 'zone')],
  ].filter(([, entries]) => entries.length);

  const toggle = (entry) => setPending(ids.has(entry.id)
    ? pending.filter(g => g.resource !== entry.id)
    : [...pending, { resource: entry.id, name: entry.name }]);

  return (
    <Modal title="Hue Rooms and Zones" onClose={onCancel}>
      {groups.map(([title, entries]) => (
        <fieldset className="config-card choice-list" key={title}>
          <legend className="section-title">{title}</legend>
          {entries.map(entry => (
            <HueOption
              key={entry.id}
              entry={entry}
              checked={ids.has(entry.id)}
              clash={entry.missing ? null : clashOf(entry, ids, offered)}
              onToggle={() => toggle(entry)}
            />
          ))}
        </fieldset>
      ))}
      <DoneButtons onCancel={onCancel} onDone={() => onDone(pending)} />
    </Modal>
  );
}
