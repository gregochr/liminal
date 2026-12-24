export default function DoneButtons({ onCancel, onDone }) {
  return (
    <div className="btn-row">
      <button type="button" className="btn btn-ghost" onClick={onCancel}>Cancel</button>
      <button type="button" className="btn btn-primary" onClick={onDone}>Done</button>
    </div>
  );
}
