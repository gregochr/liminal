import { useEffect, useRef, useState } from 'react';
import Modal from '../components/Modal.jsx';
import DoneButtons from './DoneButtons.jsx';
import { describeChoice } from './choices.js';

function ChosenRoom({ room, position, onUp, onRemove }) {
  return (
    <li className="chosen-room">
      <span className="config-label">
        {position + 1}. {room.name}
        {position === 0 && ' (leads)'}
        {room.missing && ' (missing from Sonos)'}
      </span>
      {position > 0 && (
        <button type="button" className="link-button" aria-label={`Move ${room.name} up`} onClick={onUp}>Up</button>
      )}
      <button type="button" className="link-button" aria-label={`Remove ${room.name}`} onClick={onRemove}>Remove</button>
    </li>
  );
}

/** Rooms in order: the first chosen leads the group. */
export default function RoomPicker({ offered, chosen, onDone, onCancel }) {
  const [pending, setPending] = useState(chosen);
  const ids = new Set(pending.map(room => room.key));
  const list = useRef(null);
  const pressed = useRef(null);

  // "Up" and "Remove" can take away the very button pressed, which would leave the keyboard nowhere.
  useEffect(() => {
    if (pressed.current && !pressed.current.isConnected) list.current.focus();
    pressed.current = null;
  }, [pending]);

  const press = (button, next) => {
    pressed.current = button;
    setPending(next);
  };

  const toggle = (room) => setPending(ids.has(room.id)
    ? pending.filter(r => r.key !== room.id)
    : [...pending, { key: room.id, name: room.name }]);

  const movedUp = (index) => pending.map((room, i) => {
    if (i === index - 1) return pending[index];
    return i === index ? pending[index - 1] : room;
  });

  return (
    <Modal title="Speaker Rooms" onClose={onCancel}>
      <ol className="chosen-rooms" aria-label="Chosen rooms, the first leads" tabIndex={-1} ref={list}>
        {pending.map((room, index) => (
          <ChosenRoom
            key={room.key}
            room={describeChoice({ id: room.key, name: room.name }, offered, true)}
            position={index}
            onUp={event => press(event.currentTarget, movedUp(index))}
            onRemove={event => press(event.currentTarget, pending.filter(r => r.key !== room.key))}
          />
        ))}
      </ol>
      <fieldset className="config-card choice-list">
        <legend className="section-title">All rooms</legend>
        {offered.map(room => (
          <label key={room.id} className="config-row actionable">
            <span className="config-label">{room.name}</span>
            <input type="checkbox" checked={ids.has(room.id)} onChange={() => toggle(room)} />
          </label>
        ))}
      </fieldset>
      <DoneButtons onCancel={onCancel} onDone={() => onDone(pending)} />
    </Modal>
  );
}
