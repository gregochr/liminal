export default function BottomNav({ screen, setScreen, onSettingsOpen, isAdmin }) {
  return (
    <div className="bottom-nav">
      <button className={`nav-item${screen === 'transitions' ? ' active' : ''}`} onClick={() => setScreen('transitions')}>
        <div style={{display:'flex', alignItems:'center', gap:3}}>
          <svg width="13" height="13" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24">
            <path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"/>
          </svg>
          <svg width="13" height="13" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24">
            <circle cx="12" cy="12" r="4"/><path d="M12 2v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32 1.41 1.41M2 12h2m16 0h2M4.93 19.07l1.41-1.41M17.66 6.34l1.41-1.41"/>
          </svg>
        </div>
        <span className="nav-label">Transitions</span>
      </button>
      <button className={`nav-item${screen === 'alarms' ? ' active' : ''}`} onClick={() => setScreen('alarms')}>
        <svg width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24">
          <circle cx="12" cy="12" r="10"/><path d="M12 6v6l4 2"/>
        </svg>
        <span className="nav-label">Alarms</span>
      </button>
      <button className={`nav-item${screen === 'config' ? ' active' : ''}`} onClick={() => { setScreen('config'); if (onSettingsOpen) onSettingsOpen(); }}>
        <svg width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24">
          <circle cx="12" cy="12" r="3"/><path d="M12 2v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32 1.41 1.41M2 12h2m16 0h2M4.93 19.07l1.41-1.41M17.66 6.34l1.41-1.41"/>
        </svg>
        <span className="nav-label">Settings</span>
      </button>
      {isAdmin && (
        <button className={`nav-item${screen === 'test' ? ' active' : ''}`} onClick={() => setScreen('test')}>
          <svg width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24">
            <path d="M9 3h6m-6 0v7L5 20h14l-4-10V3M9 3H7m8 0h2"/><circle cx="12" cy="17" r="1" fill="currentColor"/>
          </svg>
          <span className="nav-label">Test</span>
        </button>
      )}
    </div>
  );
}
