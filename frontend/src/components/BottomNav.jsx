const transitionsIcon = (
  <div style={{display:'flex', alignItems:'center', gap:2}}>
    <svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24" aria-hidden="true">
      <path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"/>
    </svg>
    <svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24" aria-hidden="true">
      <circle cx="12" cy="12" r="4"/><path d="M12 2v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32 1.41 1.41M2 12h2m16 0h2M4.93 19.07l1.41-1.41M17.66 6.34l1.41-1.41"/>
    </svg>
  </div>
);

const alarmsIcon = (
  <svg width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24" aria-hidden="true">
    <circle cx="12" cy="12" r="10"/><path d="M12 6v6l4 2"/>
  </svg>
);

const settingsIcon = (
  <svg width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24" aria-hidden="true">
    <circle cx="12" cy="12" r="3"/><path d="M12 2v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32 1.41 1.41M2 12h2m16 0h2M4.93 19.07l1.41-1.41M17.66 6.34l1.41-1.41"/>
  </svg>
);

const TABS = [
  ['transitions', 'Transitions', transitionsIcon],
  ['alarms', 'Alarms', alarmsIcon],
  ['config', 'Settings', settingsIcon],
];

export default function BottomNav({ screen, setScreen }) {
  return (
    <nav className="bottom-nav" aria-label="Main">
      {TABS.map(([name, label, icon]) => (
        <button
          type="button"
          key={name}
          className={`nav-item${screen === name ? ' active' : ''}`}
          aria-current={screen === name ? 'page' : undefined}
          onClick={() => setScreen(name)}
        >
          {icon}
          <span className="nav-label">{label}</span>
        </button>
      ))}
    </nav>
  );
}
