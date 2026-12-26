const chevron = (
  <div className="config-chevron" aria-hidden="true">
    <svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" viewBox="0 0 24 24" aria-hidden="true"><path d="M9 18l6-6-6-6"/></svg>
  </div>
);

function ChoiceNote({ choice, service }) {
  if (choice.missing) {
    return <p className="note note-warning">{choice.name} is missing from {service}. Choose another.</p>;
  }
  if (choice.unpinned) {
    return (
      <p className="note">
        Renaming {choice.name} would lose this choice. You can add a pin for it in home-control to keep it.
      </p>
    );
  }
  return null;
}

/** One setting that opens a picker. `available` false means shown but not changeable. */
export default function PickerRow({ label, choices, empty, service, available, loading, onOpen }) {
  const value = choices.map(c => (c.missing ? `${c.name} (missing)` : c.name)).join(', ') || empty;

  return (
    <div className="picker-row">
      <button
        type="button"
        className={`config-row row-button${available ? ' actionable' : ''}`}
        disabled={!available}
        onClick={onOpen}
      >
        <span className="config-label">
          <span className="config-name">{label}</span>
          <span className="config-value">{value}</span>
        </span>
        {chevron}
      </button>
      {!available && !loading && (
        <p className="note">{service} can&apos;t be reached, so this can&apos;t be changed now.</p>
      )}
      {choices.map(choice => <ChoiceNote key={choice.id} choice={choice} service={service} />)}
    </div>
  );
}
