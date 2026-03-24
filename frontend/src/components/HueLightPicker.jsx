import { useState } from 'react';

export default function HueLightPicker({ rooms, initialRoomIds, onSave, onCancel }) {
  const [pendingIds, setPendingIds] = useState(initialRoomIds || []);

  const toggle = (id) => {
    setPendingIds(prev =>
      prev.includes(id) ? prev.filter(x => x !== id) : [...prev, id]
    );
  };

  const handleSave = () => {
    const selectedRooms = rooms.filter(r => pendingIds.includes(r.id));
    onSave(selectedRooms.map(r => r.id), selectedRooms.map(r => r.name));
  };

  return (
    <div className="modal-overlay" onClick={onCancel}>
      <div className="modal" onClick={e => e.stopPropagation()}>
        <div className="modal-handle" />
        <div className="modal-title">Hue Rooms</div>

        <div style={{ marginBottom: 16 }}>
          <div className="section-label" style={{ marginBottom: 8 }}>
            Philips Hue · Multi-Room
          </div>

          {rooms.length === 0 ? (
            <div style={{ padding: '16px 0', color: 'var(--text-secondary)', fontSize: 13, textAlign: 'center' }}>
              No rooms found — check bridge connection
            </div>
          ) : rooms.map(room => {
            const selected = pendingIds.includes(room.id);
            return (
              <div
                key={room.id}
                className={`device-option${selected ? ' selected' : ''}`}
                onClick={() => toggle(room.id)}
              >
                <div className="device-option-info">
                  <div className="device-option-name">{room.name}</div>
                </div>
                <input
                  type="checkbox"
                  checked={selected}
                  onChange={() => toggle(room.id)}
                  onClick={e => e.stopPropagation()}
                />
              </div>
            );
          })}
        </div>

        <div className="btn-row">
          <button className="btn btn-ghost" onClick={onCancel}>Cancel</button>
          <button className="btn btn-primary" onClick={handleSave}>Save</button>
        </div>
      </div>
    </div>
  );
}
