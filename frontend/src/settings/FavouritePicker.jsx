import { useState } from 'react';
import Modal from '../components/Modal.jsx';
import DoneButtons from './DoneButtons.jsx';

/** One radio favourite. A saved one that Sonos no longer has stays listed, marked missing. */
export default function FavouritePicker({ title, offered, chosen, onDone, onCancel }) {
  const [pending, setPending] = useState(chosen);
  const missing = chosen && !offered.some(f => f.id === chosen.key)
    ? [{ id: chosen.key, name: chosen.name, missing: true }]
    : [];

  return (
    <Modal title={title} onClose={onCancel}>
      <fieldset className="config-card choice-list">
        <legend className="section-title">Radio favourites</legend>
        {[...missing, ...offered].map(favourite => (
          <label key={favourite.id} className="config-row actionable">
            <span className="config-label">
              {favourite.name}
              {favourite.missing && ' (missing from Sonos)'}
            </span>
            <input
              type="radio"
              name="favourite"
              checked={pending?.key === favourite.id}
              onChange={() => setPending({ key: favourite.id, name: favourite.name })}
            />
          </label>
        ))}
      </fieldset>
      <DoneButtons onCancel={onCancel} onDone={() => onDone(pending)} />
    </Modal>
  );
}
