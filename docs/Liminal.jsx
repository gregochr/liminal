import { useState } from "react";

const DAYS = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];
const DAYS_FULL = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"];

const PLAYLISTS = {
  wakeUp: { id: "wakeUp", name: "Morning Chill", tracks: 47 },
  sleep: { id: "sleep", name: "Night Drift", tracks: 31 },
};

const CLASSIC_FM_STREAMS = [
  { id: "classicfm", name: "Classic FM", description: "The UK's biggest classical music station" },
  { id: "classicfm-calm", name: "Classic FM Calm", description: "Peaceful, relaxing classical music" },
  { id: "classicfm-movies", name: "Classic FM at the Movies", description: "The greatest film music" },
];

const CLASSICFM_LOGO = "data:image/webp;base64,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";

const SPOTIFY_LOGO_SVG = `<svg viewBox="349 102 124 124" xmlns="http://www.w3.org/2000/svg"><path d="M413.43 102.851C379.665 101.509 351.207 127.791 349.87 161.556C348.528 195.321 374.817 223.773 408.576 225.115C442.34 226.457 470.793 200.175 472.135 166.41C473.471 132.645 447.189 104.187 413.43 102.851ZM439.254 192.48C438.493 193.822 437.011 194.493 435.568 194.292C435.127 194.23 434.685 194.085 434.271 193.85C426.185 189.248 417.372 186.251 408.078 184.942C398.784 183.633 389.484 184.086 380.442 186.284C378.479 186.759 376.505 185.557 376.03 183.594C375.555 181.632 376.757 179.658 378.72 179.182C388.662 176.766 398.885 176.269 409.096 177.706C419.307 179.143 428.992 182.437 437.889 187.498C439.639 188.499 440.255 190.724 439.259 192.48H439.254ZM447.295 176.42C446.048 178.724 443.162 179.585 440.858 178.338C431.397 173.221 421.152 169.86 410.41 168.35C399.668 166.841 388.897 167.249 378.39 169.558C377.819 169.681 377.255 169.704 376.707 169.625C374.8 169.357 373.167 167.937 372.731 165.94C372.166 163.379 373.788 160.846 376.349 160.281C387.963 157.726 399.869 157.273 411.735 158.939C423.596 160.605 434.92 164.319 445.377 169.978C447.686 171.225 448.542 174.105 447.295 176.414V176.42ZM456.209 158.313C455.034 160.572 452.591 161.741 450.208 161.405C449.565 161.316 448.933 161.114 448.324 160.801C437.308 155.069 425.441 151.284 413.055 149.544C400.669 147.805 388.215 148.174 376.047 150.646C372.882 151.289 369.8 149.242 369.157 146.083C368.514 142.918 370.561 139.837 373.721 139.194C387.197 136.459 400.976 136.051 414.682 137.975C428.388 139.898 441.518 144.092 453.72 150.439C456.583 151.927 457.696 155.455 456.209 158.318V158.313Z" fill="#1ED760"/></svg>`;


const SONOS_LOGO_SVG = `<svg id="sonos_favicon" data-name="Layer 1" xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100" fill="none"><path d="M50,0h0c27.61,0,50,22.39,50,50h0c0,27.61-22.39,50-50,50h0C22.39,100,0,77.61,0,50H0C0,22.39,22.39,0,50,0Z" fill="#000000"/><path d="M53.75,42.26h3.12v16.69l-10.53-9.8v9.29h-3.12v-16.64l10.53,9.82v-9.35Zm-15.47,8.07c0,4.82-3.92,8.73-8.73,8.73s-8.73-3.92-8.73-8.73,3.92-8.74,8.73-8.74,8.73,3.92,8.73,8.74Zm-3.19,0c0-3.09-2.48-5.6-5.54-5.6s-5.54,2.51-5.54,5.6,2.48,5.6,5.54,5.6,5.54-2.51,5.54-5.6Zm-19.58,.14c-.83-.63-1.92-1.14-3.54-1.66-3.16-1.01-3.16-1.8-3.16-2.19,0-.9,1-1.83,2.68-1.83,1.41,0,2.51,.71,2.92,1.01l.22,.16,2.51-1.7-.27-.33c-.08-.1-2.02-2.35-5.38-2.35-1.62,0-3.1,.52-4.19,1.46-1.08,.94-1.7,2.24-1.7,3.58,0,1.43,.63,2.64,1.86,3.58,.83,.63,1.92,1.14,3.54,1.66,3.16,1.01,3.16,1.8,3.16,2.19,0,.9-1,1.83-2.68,1.83-1.42,0-2.51-.71-2.92-1.01l-.22-.16-2.52,1.7,.28,.33c.08,.09,2.01,2.35,5.38,2.35,1.62,0,3.1-.52,4.19-1.46,1.08-.94,1.7-2.24,1.7-3.58,0-1.43-.63-2.64-1.86-3.58Zm63.76-.08c0,4.82-3.92,8.73-8.73,8.73s-8.73-3.92-8.73-8.73,3.92-8.74,8.73-8.74,8.73,3.92,8.73,8.74Zm-3.2,0c0-3.08-2.48-5.6-5.54-5.6s-5.54,2.51-5.54,5.6,2.48,5.6,5.54,5.6,5.54-2.51,5.54-5.6Zm16.55,.12c-.83-.63-1.92-1.14-3.54-1.66-3.16-1.01-3.16-1.8-3.16-2.19,0-.9,1-1.83,2.68-1.83,1.42,0,2.51,.71,2.92,1.01l.22,.16,2.51-1.7-.27-.33c-.08-.09-2.01-2.35-5.38-2.35-1.62,0-3.1,.52-4.19,1.46-1.08,.94-1.7,2.24-1.7,3.58,0,1.43,.62,2.64,1.86,3.58,.83,.63,1.92,1.14,3.54,1.66,3.16,1,3.16,1.8,3.16,2.18,0,.9-1,1.83-2.68,1.83-1.41,0-2.51-.71-2.92-1.01l-.22-.16-2.51,1.7,.27,.33c.08,.1,2.01,2.35,5.38,2.35,1.62,0,3.1-.52,4.19-1.46,1.08-.94,1.7-2.24,1.7-3.58,0-1.43-.63-2.64-1.86-3.58Z" fill="#ffffff" fill-rule="evenodd"/></svg>`;
const MOCK_DEVICES = [
  { id: "d1", name: "Echo Dot", room: "Living Room", type: "SPOTIFY" },
  { id: "d2", name: "Echo Studio", room: "Bedroom", type: "SPOTIFY" },
  { id: "d3", name: "Sonos Era 100", room: "Kitchen", type: "SONOS" },
  { id: "d4", name: "Sonos Move", room: "Study", type: "SONOS" },
  { id: "d5", name: "Sonos Era 300", room: "Living Room", type: "SONOS" },
];

const MOCK_PLAYLISTS = [
  { id: "p1", name: "Morning Chill", tracks: 47 },
  { id: "p2", name: "Peaceful Piano", tracks: 62 },
  { id: "p3", name: "Acoustic Sunrise", tracks: 38 },
  { id: "p4", name: "Night Drift", tracks: 31 },
  { id: "p5", name: "Sleep Easy", tracks: 55 },
  { id: "p6", name: "Deep Calm", tracks: 29 },
];

const mockAlarms = [
  { id: 1, type: "RECURRING", days: ["Mon", "Tue", "Wed", "Thu", "Fri"], time: "07:30", startVol: 10, targetVol: 60, ramp: 20, enabled: true },
  { id: 2, type: "RECURRING", days: ["Mon"], time: "09:00", startVol: 5, targetVol: 40, ramp: 15, enabled: true },
  { id: 3, type: "RECURRING", days: ["Sat", "Sun"], time: "09:00", startVol: 10, targetVol: 60, ramp: 30, enabled: true },
  { id: 4, type: "RECURRING", days: ["Wed"], time: "06:30", startVol: 10, targetVol: 60, ramp: 20, enabled: false },
  { id: 5, type: "ONE_OFF", days: [], date: "Thu 20 Mar", time: "09:30", startVol: 5, targetVol: 50, ramp: 25, enabled: true },
];

function groupByDay(alarms) {
  const grouped = {};
  alarms.forEach(a => {
    if (a.type === "ONE_OFF") {
      if (!grouped[a.date]) grouped[a.date] = [];
      grouped[a.date].push(a);
    } else {
      a.days.forEach(day => {
        if (!grouped[day]) grouped[day] = [];
        // Avoid duplicates
        if (!grouped[day].find(x => x.id === a.id)) grouped[day].push(a);
      });
    }
  });
  return grouped;
}

const styles = `
  @import url('https://fonts.googleapis.com/css2?family=DM+Serif+Display:ital@0;1&family=DM+Sans:wght@300;400;500&display=swap');

  * { box-sizing: border-box; margin: 0; padding: 0; }

  :root {
    --bg: #F7F4F0;
    --surface: #FFFFFF;
    --surface-2: #F0EDE8;
    --text: #1C1917;
    --text-secondary: #78716C;
    --accent: #C4A882;
    --accent-dark: #A8896A;
    --sleep: #4A5568;
    --success: #6B8F71;
    --danger: #C17B6F;
    --border: #E5E0D8;
    --shadow: 0 1px 3px rgba(0,0,0,0.06), 0 4px 16px rgba(0,0,0,0.04);
    --shadow-lg: 0 4px 24px rgba(0,0,0,0.10);
    --radius: 16px;
    --radius-sm: 10px;
  }

  body { background: var(--bg); font-family: 'DM Sans', sans-serif; color: var(--text); }

  .app {
    min-height: 100vh;
    max-width: 480px;
    margin: 0 auto;
    padding: 0 0 100px;
    background: var(--bg);
  }

  @media (min-width: 768px) {
    .app { max-width: 680px; padding-bottom: 40px; }
  }

  /* Header */
  .header {
    padding: 56px 24px 24px;
    position: relative;
  }
  .header-top {
    display: flex;
    justify-content: space-between;
    align-items: flex-start;
  }
  .app-name {
    font-family: 'DM Serif Display', serif;
    font-size: 32px;
    color: var(--text);
    letter-spacing: -0.5px;
    line-height: 1;
  }
  .app-tagline {
    font-size: 13px;
    color: var(--text-secondary);
    font-weight: 300;
    margin-top: 4px;
    letter-spacing: 0.3px;
  }
  .settings-btn {
    width: 40px; height: 40px;
    background: var(--surface);
    border: 1px solid var(--border);
    border-radius: 50%;
    display: flex; align-items: center; justify-content: center;
    cursor: pointer;
    color: var(--text-secondary);
    transition: all 0.2s;
    flex-shrink: 0;
  }
  .settings-btn:hover { background: var(--surface-2); color: var(--text); }

  /* Sleep Button */
  .sleep-section {
    padding: 8px 24px 28px;
  }
  .sleep-card {
    background: var(--sleep);
    border-radius: var(--radius);
    padding: 24px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    box-shadow: var(--shadow);
    position: relative;
    overflow: hidden;
  }
  .sleep-card.sleep-active { background: #2D3748; box-shadow: 0 0 0 2px rgba(196,168,130,0.5), var(--shadow-lg); }
  .sleep-card-text { flex: 1; cursor: pointer; }
  .sleep-card-actions { display: flex; align-items: center; gap: 10px; position: relative; z-index: 1; }
  .sleep-label { font-size: 18px; font-weight: 500; color: #FFFFFF; letter-spacing: -0.2px; }
  .sleep-sub { font-size: 13px; color: rgba(255,255,255,0.6); margin-top: 2px; font-weight: 300; }
  .sleep-sub-key { color: rgba(255,255,255,0.4); }
  .sleep-edit-btn {
    width: 32px; height: 32px;
    background: rgba(255,255,255,0.1);
    border: 1px solid rgba(255,255,255,0.15);
    border-radius: 50%;
    display: flex; align-items: center; justify-content: center;
    cursor: pointer;
    color: rgba(255,255,255,0.6);
    transition: all 0.2s;
    flex-shrink: 0;
  }
  .sleep-edit-btn:hover { background: rgba(255,255,255,0.2); color: rgba(255,255,255,0.9); }
  .sleep-edit-btn:disabled, .sleep-edit-btn.sleep-edit-disabled {
    opacity: 0.25;
    cursor: not-allowed;
    pointer-events: none;
  }
  .sleep-moon-btn {
    width: 48px; height: 48px;
    background: rgba(255,255,255,0.1);
    border: none;
    border-radius: 50%;
    display: flex; align-items: center; justify-content: center;
    color: rgba(255,255,255,0.5);
    cursor: pointer;
    flex-shrink: 0;
    transition: all 0.3s;
  }
  .sleep-moon-btn:hover { background: rgba(255,255,255,0.15); }
  .sleep-moon-btn.sleep-icon-active {
    background: rgba(196,168,130,0.25);
    color: #C4A882;
    box-shadow: 0 0 12px rgba(196,168,130,0.4);
  }

  /* Section */
  .section { padding: 0 24px; margin-bottom: 28px; }
  .section-header {
    display: flex; align-items: center; justify-content: space-between;
    margin-bottom: 14px;
  }
  .section-title {
    font-size: 11px;
    font-weight: 500;
    color: var(--text-secondary);
    letter-spacing: 1.2px;
    text-transform: uppercase;
  }
  .add-btn {
    width: 28px; height: 28px;
    background: var(--accent);
    border: none;
    border-radius: 50%;
    display: flex; align-items: center; justify-content: center;
    cursor: pointer;
    color: white;
    transition: all 0.2s;
    flex-shrink: 0;
  }
  .add-btn:hover { background: var(--accent-dark); transform: scale(1.05); }

  /* Day Group */
  .day-group { margin-bottom: 18px; }
  .day-label {
    font-size: 12px;
    font-weight: 500;
    color: var(--text-secondary);
    margin-bottom: 8px;
    padding-left: 2px;
  }

  /* Alarm Card */
  .alarm-card {
    background: var(--surface);
    border-radius: var(--radius-sm);
    padding: 16px 18px;
    display: flex;
    align-items: center;
    gap: 14px;
    margin-bottom: 8px;
    box-shadow: var(--shadow);
    border: 1px solid var(--border);
  }
  .alarm-card.disabled { opacity: 0.45; }
  .alarm-time {
    font-family: 'DM Serif Display', serif;
    font-size: 26px;
    color: var(--text);
    letter-spacing: -0.5px;
    line-height: 1;
    min-width: 80px;
  }
  .alarm-card.disabled .alarm-time { color: var(--text-secondary); }
  .alarm-meta { flex: 1; }
  .alarm-ramp {
    font-size: 12px;
    color: var(--text-secondary);
    font-weight: 300;
  }
  .alarm-badge {
    font-size: 10px;
    font-weight: 500;
    color: var(--accent-dark);
    background: #F5EDE0;
    padding: 2px 8px;
    border-radius: 20px;
    margin-top: 4px;
    display: inline-block;
    letter-spacing: 0.3px;
  }
  .alarm-toggle {
    position: relative;
    width: 44px; height: 26px;
    flex-shrink: 0;
  }
  .alarm-toggle input { opacity: 0; width: 0; height: 0; }
  .toggle-track {
    position: absolute; inset: 0;
    background: var(--surface-2);
    border-radius: 13px;
    cursor: pointer;
    transition: background 0.25s;
    border: 1px solid var(--border);
  }
  .toggle-track::after {
    content: '';
    position: absolute;
    left: 3px; top: 3px;
    width: 18px; height: 18px;
    border-radius: 50%;
    background: white;
    box-shadow: 0 1px 3px rgba(0,0,0,0.15);
    transition: transform 0.25s;
  }
  input:checked + .toggle-track { background: var(--accent); border-color: var(--accent); }
  input:checked + .toggle-track::after { transform: translateX(18px); }

  .alarm-recur { margin-top: 5px; }
  .recur-icon {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    font-size: 11px;
    font-weight: 500;
    color: var(--accent-dark);
    background: #F5EDE0;
    padding: 2px 8px 2px 6px;
    border-radius: 20px;
  }
  .recur-icon svg { color: var(--accent-dark); flex-shrink: 0; }

  .alarm-actions {
    display: flex;
    flex-direction: row;
    align-items: center;
    gap: 8px;
    flex-shrink: 0;
  }
  .alarm-edit-btn {
    width: 28px; height: 28px;
    background: var(--surface-2);
    border: 1px solid var(--border);
    border-radius: 50%;
    display: flex; align-items: center; justify-content: center;
    cursor: pointer;
    color: var(--text-secondary);
    transition: all 0.2s;
    flex-shrink: 0;
  }
  .alarm-edit-btn:hover { background: var(--accent); border-color: var(--accent); color: white; }

  /* Volume indicator */
  .vol-bar {
    display: flex;
    align-items: center;
    gap: 6px;
    margin-top: 5px;
  }
  .vol-line {
    height: 2px;
    background: linear-gradient(to right, var(--surface-2) 0%, var(--accent) 100%);
    border-radius: 2px;
    flex: 1;
    max-width: 60px;
  }
  .vol-text {
    font-size: 11px;
    color: var(--text-secondary);
    font-weight: 300;
  }

  /* Bottom Nav */
  .bottom-nav {
    position: fixed;
    bottom: 0; left: 0; right: 0;
    background: rgba(247,244,240,0.92);
    backdrop-filter: blur(12px);
    border-top: 1px solid var(--border);
    padding: 12px 0 28px;
    display: flex;
    justify-content: space-around;
    z-index: 100;
  }
  @media (min-width: 768px) {
    .bottom-nav { max-width: 680px; left: 50%; transform: translateX(-50%); border-radius: 0; }
  }
  .nav-item {
    display: flex; flex-direction: column; align-items: center; gap: 4px;
    cursor: pointer; background: none; border: none;
    color: var(--text-secondary);
    transition: color 0.2s;
    padding: 6px 24px;
    border-radius: 20px;
    font-family: 'DM Sans', sans-serif;
    transition: color 0.2s, background 0.2s;
  }
  .nav-item.active { color: var(--accent-dark); background: rgba(196,168,130,0.18); }
  .nav-item.active .nav-label { font-weight: 700; }
  .nav-label { font-size: 10px; font-weight: 500; letter-spacing: 0.3px; }

  /* Modal Overlay */
  .modal-overlay {
    position: fixed; inset: 0;
    background: rgba(28,25,23,0.4);
    backdrop-filter: blur(4px);
    z-index: 200;
    display: flex; align-items: flex-end;
    animation: fadeIn 0.2s ease;
  }
  @keyframes fadeIn { from { opacity: 0; } to { opacity: 1; } }
  .modal {
    background: var(--surface);
    border-radius: 24px 24px 0 0;
    padding: 28px 24px 48px;
    width: 100%;
    max-width: 480px;
    margin: 0 auto;
    animation: slideUp 0.3s ease;
    max-height: 90vh;
    overflow-y: auto;
  }
  @media (min-width: 768px) {
    .modal-overlay { align-items: center; }
    .modal { border-radius: 24px; max-width: 480px; padding: 32px; }
  }
  @keyframes slideUp { from { transform: translateY(40px); opacity: 0; } to { transform: translateY(0); opacity: 1; } }
  .modal-handle {
    width: 36px; height: 4px;
    background: var(--border);
    border-radius: 2px;
    margin: 0 auto 24px;
  }
  @media (min-width: 768px) { .modal-handle { display: none; } }
  .modal-title {
    font-family: 'DM Serif Display', serif;
    font-size: 22px;
    margin-bottom: 24px;
    color: var(--text);
  }

  /* Form */
  .form-group { margin-bottom: 20px; }
  .form-label {
    font-size: 11px;
    font-weight: 500;
    color: var(--text-secondary);
    letter-spacing: 0.8px;
    text-transform: uppercase;
    margin-bottom: 8px;
    display: block;
  }
  .form-input {
    width: 100%;
    background: var(--surface-2);
    border: 1px solid var(--border);
    border-radius: var(--radius-sm);
    padding: 14px 16px;
    font-size: 16px;
    font-family: 'DM Sans', sans-serif;
    color: var(--text);
    outline: none;
    transition: border-color 0.2s;
    appearance: none;
  }
  .form-input:focus { border-color: var(--accent); }

  /* Day Picker */
  .day-picker { display: flex; gap: 8px; flex-wrap: wrap; }
  .day-pill {
    width: 40px; height: 40px;
    border-radius: 50%;
    border: 1px solid var(--border);
    background: var(--surface-2);
    font-size: 12px;
    font-weight: 500;
    color: var(--text-secondary);
    cursor: pointer;
    transition: all 0.2s;
    display: flex; align-items: center; justify-content: center;
    font-family: 'DM Sans', sans-serif;
  }
  .day-pill.selected { background: var(--accent); border-color: var(--accent); color: white; }

  /* Type Toggle */
  .type-toggle {
    display: flex;
    background: var(--surface-2);
    border-radius: var(--radius-sm);
    padding: 4px;
    gap: 4px;
    border: 1px solid var(--border);
  }
  .type-btn {
    flex: 1; padding: 10px;
    border: none; border-radius: 8px;
    font-size: 13px; font-weight: 500;
    cursor: pointer;
    transition: all 0.2s;
    font-family: 'DM Sans', sans-serif;
    color: var(--text-secondary);
    background: transparent;
  }
  .type-btn.active { background: white; color: var(--text); box-shadow: 0 1px 4px rgba(0,0,0,0.08); }

  /* Volume Row */
  .vol-row { display: flex; gap: 12px; }
  .vol-row .form-group { flex: 1; }

  /* Slider */
  .slider-wrap { padding: 4px 0; }
  input[type=range] {
    width: 100%; height: 4px;
    appearance: none;
    background: linear-gradient(to right, var(--accent) 0%, var(--accent) 50%, var(--surface-2) 50%);
    border-radius: 2px;
    outline: none;
    cursor: pointer;
  }
  input[type=range]::-webkit-slider-thumb {
    appearance: none;
    width: 20px; height: 20px;
    border-radius: 50%;
    background: white;
    border: 2px solid var(--accent);
    box-shadow: 0 1px 4px rgba(0,0,0,0.15);
  }
  .slider-labels { display: flex; justify-content: space-between; margin-top: 4px; }
  .slider-val { font-size: 12px; color: var(--text-secondary); }

  /* Buttons */
  .btn-row { display: flex; gap: 10px; margin-top: 28px; }
  .btn {
    flex: 1; padding: 16px;
    border-radius: var(--radius-sm);
    font-size: 15px; font-weight: 500;
    cursor: pointer;
    border: none;
    font-family: 'DM Sans', sans-serif;
    transition: all 0.2s;
  }
  .btn-primary { background: var(--accent); color: white; }
  .btn-primary:hover { background: var(--accent-dark); }
  .btn-ghost { background: var(--surface-2); color: var(--text-secondary); border: 1px solid var(--border); }
  .btn-ghost:hover { color: var(--text); }
  .btn-danger { background: #FDF0EE; color: var(--danger); border: 1px solid #F5D5D1; }
  .btn-danger:hover { background: #FAE0DC; }

  /* Config Screen */
  .config-section { padding: 0 24px; margin-bottom: 24px; }
  .config-card {
    background: var(--surface);
    border-radius: var(--radius);
    border: 1px solid var(--border);
    overflow: hidden;
    box-shadow: var(--shadow);
  }
  .config-row {
    display: flex; align-items: center;
    padding: 16px 18px;
    border-bottom: 1px solid var(--border);
    gap: 14px;
    transition: background 0.15s;
  }
  .config-row:last-child { border-bottom: none; }
  .config-row.actionable { cursor: pointer; }
  .config-row.actionable:hover { background: var(--surface-2); }
  .config-row.actionable:active { background: var(--border); }
  .config-icon {
    width: 36px; height: 36px;
    border-radius: 9px;
    display: flex; align-items: center; justify-content: center;
    flex-shrink: 0;
    font-size: 16px;
  }
  .config-icon.green { background: #E8F4EA; }
  .config-icon.blue { background: #E8EFF8; }
  .config-icon.amber { background: #F8F0E3; }
  .config-label { flex: 1; }
  .config-name { font-size: 15px; font-weight: 400; color: var(--text); }
  .config-value { font-size: 12px; color: var(--text-secondary); font-weight: 300; margin-top: 1px; }
  .config-chevron { color: var(--accent-dark); font-size: 20px; font-weight: 600; line-height: 1; }

  /* Status dot */
  .status-dot {
    width: 8px; height: 8px;
    border-radius: 50%;
    background: var(--success);
    flex-shrink: 0;
  }
  .status-dot.error { background: var(--danger); }

  /* Empty */
  .empty {
    text-align: center;
    padding: 40px 24px;
    color: var(--text-secondary);
  }
  .empty-icon { font-size: 32px; margin-bottom: 12px; opacity: 0.4; }
  .empty-text { font-size: 14px; font-weight: 300; }

  .off-card {
    background: var(--surface);
    border-radius: var(--radius);
    border: 1px solid var(--border);
    padding: 16px 18px;
    min-height: 80px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-bottom: 10px;
    transition: opacity 0.2s;
  }
  .off-card-left { flex: 1; }

  .alarm-off-btn {
    width: 48px; height: 48px;
    border-radius: 50%;
    border: none;
    background: #E53E3E;
    color: white;
    display: flex; align-items: center; justify-content: center;
    cursor: pointer;
    font-family: 'DM Sans', sans-serif;
    font-size: 11px;
    font-weight: 600;
    letter-spacing: 0.3px;
    transition: background 0.2s, transform 0.1s;
    flex-shrink: 0;
  }
  .alarm-off-btn:hover { background: #C53030; }
  .alarm-off-btn:disabled { background: var(--border); color: var(--text-secondary); cursor: default; }

  /* Snooze Card */
  .snooze-card {
    background: var(--surface);
    border-radius: var(--radius);
    border: 1px solid var(--border);
    padding: 16px 18px;
    min-height: 80px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    transition: opacity 0.2s;
  }
  .snooze-card.snooze-disabled { opacity: 0.4; }
  .snooze-card.snooze-active { border-color: var(--accent); background: rgba(196,168,130,0.08); }
  .snooze-left { flex: 1; }
  .snooze-title { font-size: 16px; font-weight: 500; color: var(--text); margin-bottom: 3px; }
  .snooze-sub { font-size: 12px; color: var(--text-secondary); font-weight: 300; }
  .snooze-btn {
    width: 48px; height: 48px;
    border-radius: 50%;
    border: none;
    background: var(--accent);
    color: white;
    display: flex; align-items: center; justify-content: center;
    cursor: pointer;
    transition: background 0.2s, transform 0.1s;
    flex-shrink: 0;
  }
  .snooze-btn:disabled { background: var(--border); cursor: default; }
  .snooze-btn:not(:disabled):hover { background: var(--accent-dark); }
  .snooze-btn:not(:disabled):active { transform: scale(0.94); }

  .service-selector {
    display: flex; gap: 10px; margin-bottom: 12px;
  }
  .service-card {
    flex: 1; display: flex; flex-direction: column; align-items: center;
    padding: 14px 10px 12px;
    background: var(--surface); border: 2px solid var(--border);
    border-radius: var(--radius); cursor: pointer;
    position: relative; transition: all 0.2s;
    font-family: 'DM Sans', sans-serif;
  }
  .service-card:hover { border-color: var(--accent); background: var(--surface-2); }
  .service-card.selected { border-color: var(--accent-dark); background: rgba(196,168,130,0.08); }
  .service-card-label {
    font-size: 12px; font-weight: 600; color: var(--text-secondary);
    letter-spacing: 0.3px;
  }
  .service-card.selected .service-card-label { color: var(--accent-dark); }
  .service-card-check {
    position: absolute; top: 8px; right: 8px;
    width: 18px; height: 18px; border-radius: 50%;
    background: var(--accent-dark);
    display: flex; align-items: center; justify-content: center;
  }

  .service-logo-row {
    padding: 12px 16px 8px;
    border-bottom: 1px solid var(--border);
    margin-bottom: 4px;
  }
  .config-icon.red { background: rgba(228,0,59,0.1); color: #E4003B; }

  /* Health check */
  .health-pill {
    display: flex; align-items: center; gap: 5px;
    padding: 4px 10px; border-radius: 20px; border: none; cursor: pointer;
    font-size: 11px; font-weight: 600; letter-spacing: 0.04em;
    font-family: 'DM Sans', sans-serif;
    transition: opacity 0.2s;
  }
  .health-pill:hover { opacity: 0.8; }
  .health-pill.ok { background: rgba(72,187,120,0.18); color: #2F855A; }
  .health-pill.error { background: rgba(229,62,62,0.15); color: #C53030; }
  .health-pill.checking { background: rgba(196,168,130,0.18); color: var(--text-secondary); }
  .health-pill-dot {
    width: 6px; height: 6px; border-radius: 50%; flex-shrink: 0;
  }
  .health-pill.ok .health-pill-dot { background: #48BB78; box-shadow: 0 0 5px rgba(72,187,120,0.7); }
  .health-pill.error .health-pill-dot { background: #E53E3E; box-shadow: 0 0 5px rgba(229,62,62,0.7); }
  .health-pill.checking .health-pill-dot { background: var(--accent); animation: pulse 1s ease-in-out infinite; }
  @keyframes pulse { 0%, 100% { opacity: 1; } 50% { opacity: 0.3; } }

  /* Sleep Modal specific */
  .sleep-config { background: var(--surface-2); border-radius: var(--radius-sm); padding: 18px; margin-bottom: 20px; border: 1px solid var(--border); }
  .sleep-config-row { display: flex; justify-content: space-between; align-items: center; margin-bottom: 12px; }
  .sleep-config-row:last-child { margin-bottom: 0; }
  .sleep-config-label { font-size: 13px; color: var(--text-secondary); }
  .sleep-config-val { font-size: 13px; font-weight: 500; color: var(--text); }
`;

function StreamPicker({ title, initialService, initialStream, initialPlaylist, sonosEnabled, spotifyEnabled, onSave, onCancel }) {
  const [pendingService, setPendingService] = React.useState(initialService);
  const [pendingStream, setPendingStream] = React.useState(initialStream);
  const [pendingPlaylist, setPendingPlaylist] = React.useState(initialPlaylist);

  const classicFmAvailable = sonosEnabled;
  const spotifyAvailable = spotifyEnabled;

  const disabledCardStyle = { opacity: 0.35, pointerEvents: "none" };

  return (
    <div className="modal-overlay" onClick={onCancel}>
      <div className="modal" onClick={e => e.stopPropagation()}>
        <div className="modal-handle" />
        <div className="modal-title">{title}</div>
        <div className="service-selector" style={{marginBottom:16}}>
          <button
            className={`service-card${pendingService === "CLASSIC_FM" ? " selected" : ""}`}
            onClick={() => classicFmAvailable && setPendingService("CLASSIC_FM")}
            style={{padding:"10px 8px", ...(classicFmAvailable ? {} : disabledCardStyle)}}
          >
            <img src={CLASSICFM_LOGO} alt="Classic FM" style={{width:48, height:48, objectFit:"contain", borderRadius:6, marginBottom:4}} />
            <span className="service-card-label" style={{fontSize:11}}>Classic FM</span>
            {!classicFmAvailable && <span style={{fontSize:9, color:"var(--text-secondary)", display:"block"}}>Disabled</span>}
            {pendingService === "CLASSIC_FM" && classicFmAvailable && <div className="service-card-check"><svg width="12" height="12" fill="none" stroke="white" strokeWidth="2.5" viewBox="0 0 24 24"><path d="M20 6L9 17l-5-5"/></svg></div>}
          </button>
          <button
            className={`service-card${pendingService === "SPOTIFY" ? " selected" : ""}`}
            onClick={() => spotifyAvailable && setPendingService("SPOTIFY")}
            style={{padding:"10px 8px", ...(spotifyAvailable ? {} : disabledCardStyle)}}
          >
            <div style={{width:48, height:48, display:"flex", alignItems:"center", justifyContent:"center", marginBottom:4}} dangerouslySetInnerHTML={{__html: SPOTIFY_LOGO_SVG.replace('<svg', '<svg width="48" height="48"')}} />
            <span className="service-card-label" style={{fontSize:11}}>Spotify</span>
            {!spotifyAvailable && <span style={{fontSize:9, color:"var(--text-secondary)", display:"block"}}>Not connected</span>}
            {pendingService === "SPOTIFY" && spotifyAvailable && <div className="service-card-check"><svg width="12" height="12" fill="none" stroke="white" strokeWidth="2.5" viewBox="0 0 24 24"><path d="M20 6L9 17l-5-5"/></svg></div>}
          </button>
        </div>
        <div className="config-card" style={{marginBottom:20}}>
          {pendingService === "CLASSIC_FM" && CLASSIC_FM_STREAMS.map(stream => (
            <div key={stream.id} className="config-row actionable" onClick={() => setPendingStream(stream)}>
              <div className="config-label">
                <div className="config-name">{stream.name}</div>
                <div className="config-value">{stream.description}</div>
              </div>
              {pendingStream.id === stream.id && <svg width="16" height="16" fill="none" stroke="var(--accent)" strokeWidth="2.5" viewBox="0 0 24 24"><path d="M20 6L9 17l-5-5"/></svg>}
            </div>
          ))}
          {pendingService === "SPOTIFY" && MOCK_PLAYLISTS.map(pl => (
            <div key={pl.id} className="config-row actionable" onClick={() => setPendingPlaylist(pl)}>
              <div className="config-label">
                <div className="config-name">{pl.name}</div>
                <div className="config-value">{pl.tracks} tracks</div>
              </div>
              {pendingPlaylist.id === pl.id && <svg width="16" height="16" fill="none" stroke="var(--accent)" strokeWidth="2.5" viewBox="0 0 24 24"><path d="M20 6L9 17l-5-5"/></svg>}
            </div>
          ))}
        </div>
        <div className="btn-row">
          <button className="btn btn-ghost" onClick={onCancel}>Cancel</button>
          <button className="btn btn-primary" onClick={() => onSave(pendingService, pendingStream, pendingPlaylist)}>Save</button>
        </div>
      </div>
    </div>
  );
}

function DevicePicker({ initialDevices, sonosEnabled, spotifyEnabled, onSave, onCancel }) {
  const sonosDevices = MOCK_DEVICES.filter(d => d.type === "SONOS");
  const spotifyDevices = MOCK_DEVICES.filter(d => d.type === "SPOTIFY");
  const initSonos = (initialDevices || []).filter(d => d.type === "SONOS");
  const initSpotify = (initialDevices || []).find(d => d.type === "SPOTIFY") || null;
  const [pendingSonos, setPendingSonos] = React.useState(initSonos.map(d => d.id));
  const [pendingSpotify, setPendingSpotify] = React.useState(initSpotify ? initSpotify.id : null);

  const toggleSonos = (id) => setPendingSonos(prev => prev.includes(id) ? prev.filter(x => x !== id) : [...prev, id]);

  const save = () => {
    const selected = [
      ...sonosDevices.filter(d => pendingSonos.includes(d.id)),
      ...spotifyDevices.filter(d => d.id === pendingSpotify),
    ];
    onSave(selected);
  };

  const checkStyle = (active) => ({
    width: 18, height: 18, borderRadius: 4, border: `2px solid ${active ? "var(--accent)" : "var(--border)"}`,
    background: active ? "var(--accent)" : "transparent", display: "flex", alignItems: "center", justifyContent: "center", flexShrink: 0,
  });
  const radioStyle = (active) => ({
    width: 18, height: 18, borderRadius: "50%", border: `2px solid ${active ? "var(--accent)" : "var(--border)"}`,
    background: "transparent", display: "flex", alignItems: "center", justifyContent: "center", flexShrink: 0,
  });

  const sectionLabelStyle = (enabled) => ({
    fontSize:11, fontWeight:600, letterSpacing:"0.08em",
    color: enabled ? "var(--text-secondary)" : "var(--border)",
    marginBottom:8, marginTop:4, display:"flex", alignItems:"center", gap:6
  });

  const disabledOverlay = {
    opacity: 0.38, pointerEvents: "none", userSelect: "none",
  };

  return (
    <div className="modal-overlay" onClick={onCancel}>
      <div className="modal" onClick={e => e.stopPropagation()}>
        <div className="modal-handle" />
        <div className="modal-title">Playback Device</div>

        {/* Sonos section */}
        <div style={sectionLabelStyle(sonosEnabled)}>
          <span dangerouslySetInnerHTML={{__html: SONOS_LOGO_SVG.replace('<svg', '<svg width="16" height="16"')}} />
          SONOS · MULTI-ROOM
          {!sonosEnabled && <span style={{fontWeight:400, fontSize:10, letterSpacing:0}}>— disabled in Connected Services</span>}
        </div>
        <div className="config-card" style={{marginBottom:16, ...(sonosEnabled ? {} : disabledOverlay)}}>
          {sonosDevices.map(device => {
            const active = pendingSonos.includes(device.id);
            return (
              <div key={device.id} className={`config-row${sonosEnabled ? " actionable" : ""}`} onClick={() => sonosEnabled && toggleSonos(device.id)}>
                <div className="config-label">
                  <div className="config-name">{device.name}</div>
                  <div className="config-value">{device.room}</div>
                </div>
                <div style={checkStyle(active && sonosEnabled)}>
                  {active && sonosEnabled && <svg width="10" height="10" fill="none" stroke="white" strokeWidth="3" viewBox="0 0 24 24"><path d="M20 6L9 17l-5-5"/></svg>}
                </div>
              </div>
            );
          })}
        </div>

        {/* Spotify section */}
        <div style={sectionLabelStyle(spotifyEnabled)}>
          <span dangerouslySetInnerHTML={{__html: SPOTIFY_LOGO_SVG.replace('<svg', '<svg width="16" height="16"')}} />
          SPOTIFY CONNECT · SINGLE DEVICE
          {!spotifyEnabled && <span style={{fontWeight:400, fontSize:10, letterSpacing:0}}>— not connected</span>}
        </div>
        <div className="config-card" style={{marginBottom:20, ...(spotifyEnabled ? {} : disabledOverlay)}}>
          {spotifyDevices.map(device => {
            const active = pendingSpotify === device.id;
            return (
              <div key={device.id} className={`config-row${spotifyEnabled ? " actionable" : ""}`} onClick={() => spotifyEnabled && setPendingSpotify(active ? null : device.id)}>
                <div className="config-label">
                  <div className="config-name">{device.name}</div>
                  <div className="config-value">{device.room}</div>
                </div>
                <div style={radioStyle(active && spotifyEnabled)}>
                  {active && spotifyEnabled && <div style={{width:8, height:8, borderRadius:"50%", background:"var(--accent)"}} />}
                </div>
              </div>
            );
          })}
        </div>

        <div className="btn-row">
          <button className="btn btn-ghost" onClick={onCancel}>Cancel</button>
          <button className="btn btn-primary" onClick={save}>Save</button>
        </div>
      </div>
    </div>
  );
}

export default function LiminalApp() {
  const [screen, setScreen] = useState("transitions");
  const [alarms, setAlarms] = useState(mockAlarms);
  const [showAddModal, setShowAddModal] = useState(false);
  const [editAlarm, setEditAlarm] = useState(null);
  const [sleepStarted, setSleepStarted] = useState(false);
  const [alarmActive, setAlarmActive] = useState(false);
  const [snoozed, setSnoozed] = useState(false);
  const [snoozeRestartTime, setSnoozeRestartTime] = useState(null);
  const [showSleepEdit, setShowSleepEdit] = useState(false);
  const [sleepRamp, setSleepRamp] = useState(25);

  const [showDevicePicker, setShowDevicePicker] = useState(false);
  const [selectedDevices, setSelectedDevices] = useState([MOCK_DEVICES[0]]);
  const [showWakeStreamPicker, setShowWakeStreamPicker] = useState(false);
  const [wakeService, setWakeService] = useState("SPOTIFY");
  const [selectedWakePlaylist, setSelectedWakePlaylist] = useState(MOCK_PLAYLISTS[0]);
  const [selectedWakeStream, setSelectedWakeStream] = useState(CLASSIC_FM_STREAMS[0]);
  const [showSleepStreamPicker, setShowSleepStreamPicker] = useState(false);
  const [sleepService, setSleepService] = useState("CLASSIC_FM");
  const [selectedSleepPlaylist, setSelectedSleepPlaylist] = useState(MOCK_PLAYLISTS[3]);
  const [selectedSleepStream, setSelectedSleepStream] = useState(CLASSIC_FM_STREAMS[1]);
  const [healthStatus, setHealthStatus] = useState("checking");

  // Platform enablement
  const [sonosEnabled, setSonosEnabled] = useState(true);
  const [spotifyEnabled, setSpotifyEnabled] = useState(false);
  const [spotifyConnected, setSpotifyConnected] = useState(false);
  const [failureAlertsEnabled, setFailureAlertsEnabled] = useState(true);

  // Test screen state
  const [testVolume, setTestVolume] = useState(30);
  const [testRamping, setTestRamping] = useState(false);
  const [testDeviceId, setTestDeviceId] = useState(null);
  const [testLog, setTestLog] = useState([]); // true once OAuth done

  // Simulate health check on settings open
  const checkHealth = () => {
    setHealthStatus("checking");
    setTimeout(() => setHealthStatus(Math.random() > 0.2 ? "ok" : "error"), 1200);
  };

  // Form state
  const [formType, setFormType] = useState("RECURRING");
  const [formDays, setFormDays] = useState([]);
  const [formTime, setFormTime] = useState("07:30");
  const [formDate, setFormDate] = useState("");
  const [formStartVol, setFormStartVol] = useState(10);
  const [formTargetVol, setFormTargetVol] = useState(60);
  const [formRamp, setFormRamp] = useState(20);

  const SLEEP_DEFAULTS = { fadeDurationMinutes: sleepRamp };

  const toggleAlarm = (id, e) => {
    e.stopPropagation();
    setAlarms(alarms.map(a => a.id === id ? { ...a, enabled: !a.enabled } : a));
  };

  const openAdd = () => {
    setEditAlarm(null);
    setFormType("RECURRING");
    setFormDays([]);
    setFormTime("07:30");
    setFormDate("");
    setFormStartVol(10);
    setFormTargetVol(60);
    setFormRamp(20);
    setShowAddModal(true);
  };

  const openEdit = (alarm) => {
    setEditAlarm(alarm);
    setFormType(alarm.type);
    setFormDays(alarm.type === "RECURRING" ? alarm.days : []);
    setFormTime(alarm.time);
    setFormDate(alarm.date || "");
    setFormStartVol(alarm.startVol);
    setFormTargetVol(alarm.targetVol);
    setFormRamp(alarm.ramp);
    setShowAddModal(true);
  };

  const toggleDay = (day) => {
    setFormDays(prev => prev.includes(day) ? prev.filter(d => d !== day) : [...prev, day]);
  };

  const saveAlarm = () => {
    if (editAlarm) {
      setAlarms(alarms.map(a => a.id === editAlarm.id ? {
        ...a, type: formType, days: formDays, date: formDate,
        time: formTime, startVol: formStartVol, targetVol: formTargetVol, ramp: formRamp
      } : a));
    } else {
      setAlarms([...alarms, {
        id: Date.now(), type: formType, days: formDays, date: formDate,
        time: formTime, startVol: formStartVol, targetVol: formTargetVol, ramp: formRamp, enabled: true
      }]);
    }
    setShowAddModal(false);
  };

  const deleteAlarm = () => {
    setAlarms(alarms.filter(a => a.id !== editAlarm.id));
    setShowAddModal(false);
  };

  const grouped = groupByDay(alarms);
  const dayOrder = [...DAYS, ...alarms.filter(a => a.type === "ONE_OFF").map(a => a.date)];
  const sortedKeys = Object.keys(grouped).sort((a, b) => dayOrder.indexOf(a) - dayOrder.indexOf(b));

  return (
    <>
      <style>{styles}</style>
      <div className="app">

        {/* TRANSITIONS SCREEN */}
        {screen === "transitions" && (
          <>
            <div className="header">
              <div className="header-top">
                <div>
                  <div className="app-name">Liminal</div>
                  <div className="app-tagline">sleep transitions</div>
                </div>
              </div>
            </div>

            {/* Sleep */}
            <div className="sleep-section">
              <div className="section-header" style={{marginBottom: 10}}>
                <span className="section-title">Sleep</span>
              </div>
              <div className={`sleep-card${sleepStarted ? " sleep-active" : ""}`}>
                <div className="sleep-card-text" onClick={() => setSleepStarted(!sleepStarted)}>
                  <div className="sleep-label">{sleepStarted ? "Sleeping…" : "Sleep?"}</div>
                  <div className="sleep-sub">
                    <span className="sleep-sub-key">Playlist: </span>{PLAYLISTS.sleep.name}
                    {" · "}
                    {`${sleepRamp} min ramp down`}
                  </div>
                </div>
                <div className="sleep-card-actions">
                  <button
                    type="button"
                    className={`sleep-edit-btn${sleepStarted ? " sleep-edit-disabled" : ""}`}
                    onClick={() => setShowSleepEdit(true)}
                    disabled={sleepStarted}
                  >
                    <svg width="14" height="14" fill="none" stroke="currentColor" strokeWidth="2" viewBox="0 0 24 24">
                      <path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7"/>
                      <path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z"/>
                    </svg>
                  </button>
                  <button
                    type="button"
                    className={`sleep-moon-btn${sleepStarted ? " sleep-icon-active" : ""}`}
                    onClick={() => setSleepStarted(!sleepStarted)}
                  >
                    <svg width="22" height="22" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24">
                      <path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"/>
                    </svg>
                  </button>
                </div>
              </div>
            </div>

            {/* Wake Up */}
            <div className="section">
              <div className="section-header" style={{marginBottom: 10}}>
                <span className="section-title">Wake Up</span>
              </div>
              <div className={`off-card${!alarmActive ? " snooze-disabled" : ""}`} onClick={() => { if (!alarmActive && !snoozed) setAlarmActive(true); }}>
                <div className="off-card-left">
                  <div className="snooze-title">{alarmActive ? "Alarm playing" : "No active alarm"}</div>
                  <div className="snooze-sub">{alarmActive ? "07:30 · Morning Chill" : "—"}</div>
                </div>
                <button className="alarm-off-btn" disabled={!alarmActive} onClick={e => { e.stopPropagation(); setAlarmActive(false); setSnoozed(false); setSnoozeRestartTime(null); }}>Stop</button>
              </div>
              <div className={`snooze-card${!alarmActive ? " snooze-disabled" : ""}${snoozed ? " snooze-active" : ""}`} onClick={() => { if (!alarmActive && !snoozed) setAlarmActive(true); }}>
                <div className="snooze-left">
                  <div className="snooze-title">{snoozed ? "Snoozed" : "Snooze"}</div>
                  <div className="snooze-sub">{snoozed && snoozeRestartTime ? `Restarting in 9 min (${snoozeRestartTime.toLocaleTimeString([], {hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: true})})` : "Stop alarm · restart in 9 min"}</div>
                </div>
                <button
                  className="snooze-btn"
                  disabled={!alarmActive}
                  onClick={() => { if (alarmActive) { const t = new Date(Date.now() + 9 * 60 * 1000); setSnoozeRestartTime(t); setSnoozed(true); setAlarmActive(false); setTimeout(() => { setSnoozed(false); setSnoozeRestartTime(null); }, 3000); } }}
                >
                  <svg width="18" height="18" fill="none" stroke="currentColor" strokeWidth="2" viewBox="0 0 24 24">
                    <circle cx="12" cy="12" r="10"/>
                    <path d="M12 6v6l4 2"/>
                  </svg>
                </button>
              </div>
            </div>
          </>
        )}

        {/* ALARMS SCREEN */}
        {screen === "alarms" && (
          <>
            <div className="header">
              <div className="header-top">
                <div>
                  <div className="app-name">Alarms</div>
                  <div className="app-tagline">wake up schedule</div>
                </div>
              </div>
            </div>

            <div className="section">
              <div className="section-header">
                <span className="section-title">Wake Up Alarms</span>
                <button className="add-btn" onClick={openAdd}>
                  <svg width="14" height="14" fill="none" stroke="white" strokeWidth="2.5" viewBox="0 0 24 24">
                    <path d="M12 5v14M5 12h14"/>
                  </svg>
                </button>
              </div>

              {sortedKeys.length === 0 && (
                <div className="empty">
                  <div className="empty-icon">◌</div>
                  <div className="empty-text">No alarms yet. Tap + to add one.</div>
                </div>
              )}

              {sortedKeys.map(key => (
                <div className="day-group" key={key}>
                  <div className="day-label">{DAYS_FULL[DAYS.indexOf(key)] || key}</div>
                  {grouped[key].map(alarm => (
                    <div
                      key={alarm.id}
                      className={`alarm-card${!alarm.enabled ? " disabled" : ""}`}
                    >
                      <div className="alarm-time">{alarm.time}</div>
                      <div style={{fontSize:12, color:"var(--accent)", fontWeight:500, marginBottom:4}}>{wakeService === "CLASSIC_FM" ? selectedWakeStream.name : selectedWakePlaylist.name}</div>
                      <div className="alarm-meta">
                        <div className="vol-bar">
                          <div className="vol-line" />
                          <span className="vol-text">{alarm.startVol}% → {alarm.targetVol}%</span>
                        </div>
                        <div className="alarm-ramp">{alarm.ramp} min ramp up</div>
                        <div className="alarm-recur">
                          {alarm.type === "RECURRING" ? (
                            <span className="recur-icon" title={`Every ${alarm.days.map(d => DAYS_FULL[DAYS.indexOf(d)]).join(", ")}`}>
                              <svg width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round">
                                <path d="M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8"/>
                                <path d="M3 3v5h5"/>
                              </svg>
                              <span>{alarm.days.join(", ")}</span>
                            </span>
                          ) : (
                            <span className="alarm-badge">One-off</span>
                          )}
                        </div>
                      </div>
                      <div className="alarm-actions">
                        <button className="alarm-edit-btn" onClick={() => openEdit(alarm)} title="Edit alarm">
                          <svg width="13" height="13" fill="none" stroke="currentColor" strokeWidth="2" viewBox="0 0 24 24">
                            <path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7"/>
                            <path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z"/>
                          </svg>
                        </button>
                        <label className="alarm-toggle" onClick={e => e.stopPropagation()}>
                          <input type="checkbox" checked={alarm.enabled} onChange={e => toggleAlarm(alarm.id, e)} />
                          <span className="toggle-track" />
                        </label>
                      </div>
                    </div>
                  ))}
                </div>
              ))}
            </div>
          </>
        )}

        {/* CONFIG SCREEN */}
        {screen === "config" && (
          <>
            <div className="header">
              <div className="header-top">
                <div>
                  <div className="app-name">Settings</div>
                  <div className="app-tagline">Liminal configuration</div>
                </div>
                <div style={{display:"flex", alignItems:"center", gap:10}}>
                  {/* Health check indicator */}
                  <button className={`health-pill ${healthStatus}`} onClick={checkHealth} title="Check backend connectivity">
                    <div className="health-pill-dot" />
                    Health Check
                  </button>
                </div>
              </div>
            </div>

            {/* Connected Services */}
            <div className="config-section">
              <div className="section-title" style={{marginBottom: 12}}>Connected Services</div>
              <div className="config-card">
                {/* Sonos */}
                <div className="config-row">
                  <div className="config-icon" style={{background:"transparent", overflow:"hidden", borderRadius:8}} dangerouslySetInnerHTML={{__html: SONOS_LOGO_SVG.replace('<svg', '<svg width="32" height="32"')}} />
                  <div className="config-label">
                    <div className="config-name">Sonos</div>
                    <div className="config-value">{sonosEnabled ? "Enabled" : "Disabled"}</div>
                  </div>
                  <label className="alarm-toggle" onClick={e => e.stopPropagation()}>
                    <input type="checkbox" checked={sonosEnabled} onChange={e => setSonosEnabled(e.target.checked)} />
                    <span className="toggle-track" />
                  </label>
                </div>
                {/* Spotify */}
                <div className="config-row" style={{flexWrap:"wrap", gap:6}}>
                  <div className="config-icon" style={{background:"transparent", overflow:"hidden"}} dangerouslySetInnerHTML={{__html: SPOTIFY_LOGO_SVG.replace('<svg', '<svg width="32" height="32"')}} />
                  <div className="config-label" style={{flex:1}}>
                    <div className="config-name">Spotify</div>
                    <div className="config-value">{!spotifyConnected ? "Not connected" : spotifyEnabled ? "Connected · enabled" : "Connected · disabled"}</div>
                  </div>
                  {!spotifyConnected ? (
                    <button
                      className="btn btn-primary"
                      style={{fontSize:12, padding:"4px 12px", marginLeft:"auto"}}
                      onClick={() => setSpotifyConnected(true)}
                    >Connect</button>
                  ) : (
                    <label className="alarm-toggle" onClick={e => e.stopPropagation()}>
                      <input type="checkbox" checked={spotifyEnabled} onChange={e => setSpotifyEnabled(e.target.checked)} />
                      <span className="toggle-track" />
                    </label>
                  )}
                </div>
              </div>
            </div>

            {/* Playback */}
            <div className="config-section">
              <div className="section-title" style={{marginBottom: 12}}>Playback</div>
              <div className="config-card">
                <div className="config-row actionable" onClick={() => setShowDevicePicker(true)}>
                  <div className="config-icon green"><svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><rect x="4" y="2" width="16" height="20" rx="2"/><circle cx="12" cy="14" r="4"/><line x1="8" y1="6" x2="16" y2="6"/></svg></div>
                  <div className="config-label">
                    <div className="config-name">Playback Device</div>
                    <div className="config-value">{selectedDevices.length === 0 ? "None selected" : selectedDevices.map(d => `${d.name} · ${d.room}`).join(", ")}</div>
                  </div>
                  <div className="config-chevron"><svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" viewBox="0 0 24 24"><path d="M9 18l6-6-6-6"/></svg></div>
                </div>
                <div className="config-row actionable" onClick={() => setShowWakeStreamPicker(true)}>
                  <div className="config-icon red"><svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><path d="M12 2v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32 1.41 1.41M2 12h2m16 0h2M4.93 19.07l1.41-1.41M17.66 6.34l1.41-1.41"/><circle cx="12" cy="12" r="4"/></svg></div>
                  <div className="config-label">
                    <div className="config-name">Wake Up Stream</div>
                    <div className="config-value">
                      {wakeService === "CLASSIC_FM" ? selectedWakeStream.name : `${selectedWakePlaylist.name} · ${selectedWakePlaylist.tracks} tracks`}
                    </div>
                  </div>
                  <div className="config-chevron"><svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" viewBox="0 0 24 24"><path d="M9 18l6-6-6-6"/></svg></div>
                </div>
                <div className="config-row actionable" onClick={() => setShowSleepStreamPicker(true)}>
                  <div className="config-icon green"><svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"/></svg></div>
                  <div className="config-label">
                    <div className="config-name">Sleep Stream</div>
                    <div className="config-value">
                      {sleepService === "CLASSIC_FM" ? selectedSleepStream.name : `${selectedSleepPlaylist.name} · ${selectedSleepPlaylist.tracks} tracks`}
                    </div>
                  </div>
                  <div className="config-chevron"><svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" viewBox="0 0 24 24"><path d="M9 18l6-6-6-6"/></svg></div>
                </div>
              </div>
            </div>

            <div className="config-section">
              <div className="section-title" style={{marginBottom: 12}}>Sleep Defaults</div>
              <div className="config-card">
                <div className="config-row actionable" onClick={() => setShowSleepEdit(true)}>
                  <div className="config-icon amber"><svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"/></svg></div>
                  <div className="config-label">
                    <div className="config-name">Fade Duration</div>
                    <div className="config-value">{sleepRamp} minutes</div>
                  </div>
                  <div className="config-chevron"><svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="2.5" strokeLinecap="round" strokeLinejoin="round" viewBox="0 0 24 24"><path d="M9 18l6-6-6-6"/></svg></div>
                </div>
              </div>
            </div>

            <div className="config-section">
              <div className="section-title" style={{marginBottom: 12}}>Notifications</div>
              <div className="config-card">
                <div className="config-row">
                  <div className="config-icon blue"><svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><path d="M18 8A6 6 0 0 0 6 8c0 7-3 9-3 9h18s-3-2-3-9"/><path d="M13.73 21a2 2 0 0 1-3.46 0"/></svg></div>
                  <div className="config-label">
                    <div className="config-name">Failure Alerts</div>
                    <div className="config-value">{failureAlertsEnabled ? "Push notifications enabled" : "Push notifications disabled"}</div>
                  </div>
                  <label className="alarm-toggle" onClick={e => e.stopPropagation()}>
                    <input type="checkbox" checked={failureAlertsEnabled} onChange={e => setFailureAlertsEnabled(e.target.checked)} />
                    <span className="toggle-track" />
                  </label>
                </div>
              </div>
            </div>
          </>
        )}

        {screen === "test" && (() => {
          const log = (msg) => setTestLog(prev => [`${new Date().toLocaleTimeString()} — ${msg}`, ...prev].slice(0, 20));
          const allDevices = MOCK_DEVICES;

          const handleRamp = () => {
            if (testRamping) { setTestRamping(false); log("Ramp stopped"); return; }
            if (!testDeviceId) { log("⚠️ Select a device first"); return; }
            const device = allDevices.find(d => d.id === testDeviceId);
            setTestRamping(true);
            log(`Starting volume ramp on ${device.name} · ${device.room} from ${testVolume}%`);
            let v = testVolume;
            const interval = setInterval(() => {
              v = Math.min(v + 5, 80);
              log(`Volume → ${v}%`);
              setTestVolume(v);
              if (v >= 80) { clearInterval(interval); setTestRamping(false); log("Ramp complete"); }
            }, 800);
          };

          return (
            <>
              <div className="header">
                <div className="header-top">
                  <div>
                    <div className="app-name">Test Bench</div>
                    <div className="app-tagline">Dev tools — remove before shipping</div>
                  </div>
                </div>
              </div>

              {/* OAuth */}
              <div className="config-section">
                <div className="section-title" style={{marginBottom:12}}>OAuth</div>
                <div className="config-card">
                  <div className="config-row">
                    <div style={{width:24, height:24, borderRadius:6, overflow:"hidden", flexShrink:0}} dangerouslySetInnerHTML={{__html: SONOS_LOGO_SVG.replace('<svg', '<svg width="24" height="24"')}} />
                    <div className="config-label"><div className="config-name">Sonos</div><div className="config-value">Initiate OAuth flow</div></div>
                    <button className="btn btn-primary" style={{fontSize:12, padding:"4px 12px"}} onClick={() => log("→ GET /api/auth/sonos/login")}>Connect</button>
                  </div>
                  <div className="config-row">
                    <div style={{width:24, height:24, flexShrink:0}} dangerouslySetInnerHTML={{__html: SPOTIFY_LOGO_SVG.replace('<svg', '<svg width="24" height="24"')}} />
                    <div className="config-label"><div className="config-name">Spotify</div><div className="config-value">Initiate OAuth flow</div></div>
                    <button className="btn btn-primary" style={{fontSize:12, padding:"4px 12px"}} onClick={() => log("→ GET /api/auth/spotify/login")}>Connect</button>
                  </div>
                </div>
              </div>

              {/* Device list */}
              <div className="config-section">
                <div className="section-title" style={{marginBottom:12}}>Raw Device List</div>
                <div className="config-card">
                  {allDevices.map(d => (
                    <div key={d.id} className="config-row actionable" onClick={() => { setTestDeviceId(d.id); log(`Selected: ${d.name} · ${d.room} (${d.type})`); }}
                      style={{background: testDeviceId === d.id ? "rgba(196,168,130,0.12)" : "transparent"}}>
                      <div className="config-label">
                        <div className="config-name" style={{fontFamily:"monospace", fontSize:11}}>{d.id}</div>
                        <div className="config-value">{d.name} · {d.room} · <span style={{color: d.type === "SONOS" ? "var(--accent-dark)" : "#1ED760"}}>{d.type}</span></div>
                      </div>
                      {testDeviceId === d.id && <svg width="14" height="14" fill="none" stroke="var(--accent)" strokeWidth="2.5" viewBox="0 0 24 24"><path d="M20 6L9 17l-5-5"/></svg>}
                    </div>
                  ))}
                </div>
              </div>

              {/* Playback controls */}
              <div className="config-section">
                <div className="section-title" style={{marginBottom:12}}>Playback</div>
                <div className="config-card">

                  {/* Volume slider */}
                  <div className="config-row" style={{flexDirection:"column", alignItems:"stretch", gap:8}}>
                    <div style={{display:"flex", justifyContent:"space-between"}}>
                      <span className="config-name">Volume</span>
                      <span className="config-value" style={{fontWeight:600, color:"var(--accent-dark)"}}>{testVolume}%</span>
                    </div>
                    <input type="range" min={0} max={100} value={testVolume}
                      onChange={e => { setTestVolume(Number(e.target.value)); log(`Volume set to ${e.target.value}%`); }}
                      style={{width:"100%", accentColor:"var(--accent)"}} />
                  </div>

                  {/* Action buttons */}
                  <div className="config-row" style={{flexWrap:"wrap", gap:8, paddingTop:4}}>
                    <button className="btn btn-primary" style={{fontSize:12, padding:"6px 14px", flex:1}}
                      onClick={() => { if(!testDeviceId){log("⚠️ Select a device first");return;} log(`▶ Playing Classic FM on ${allDevices.find(d=>d.id===testDeviceId)?.name}`); }}>
                      Classic FM
                    </button>
                    <button className="btn btn-primary" style={{fontSize:12, padding:"6px 14px", flex:1, background:"rgba(30,215,96,0.15)", color:"#1a7a3a", border:"1px solid rgba(30,215,96,0.3)"}}
                      onClick={() => { if(!testDeviceId){log("⚠️ Select a device first");return;} log(`▶ Playing Spotify playlist on ${allDevices.find(d=>d.id===testDeviceId)?.name}`); }}>
                      Playlist
                    </button>
                    <button className={`btn ${testRamping ? "btn-ghost" : "btn-primary"}`} style={{fontSize:12, padding:"6px 14px", flex:1, background: testRamping ? "rgba(229,62,62,0.12)" : undefined, color: testRamping ? "#C53030" : undefined}}
                      onClick={handleRamp}>
                      {testRamping ? "Stop Ramp" : "Test Ramp"}
                    </button>
                  </div>
                </div>
              </div>

              {/* Log */}
              <div className="config-section">
                <div style={{display:"flex", justifyContent:"space-between", alignItems:"center", marginBottom:12}}>
                  <div className="section-title">Log</div>
                  <button className="btn btn-ghost" style={{fontSize:11, padding:"2px 8px"}} onClick={() => setTestLog([])}>Clear</button>
                </div>
                <div style={{background:"var(--surface)", border:"1px solid var(--border)", borderRadius:12, padding:"12px 14px", minHeight:80, maxHeight:200, overflowY:"auto"}}>
                  {testLog.length === 0
                    ? <div style={{color:"var(--text-secondary)", fontSize:12, fontStyle:"italic"}}>No activity yet</div>
                    : testLog.map((entry, i) => (
                      <div key={i} style={{fontSize:11, fontFamily:"monospace", color: entry.includes("⚠️") ? "#C53030" : "var(--text-primary)", marginBottom:3}}>{entry}</div>
                    ))
                  }
                </div>
              </div>
            </>
          );
        })()}


        <div className="bottom-nav">
          <button className={`nav-item${screen === "transitions" ? " active" : ""}`} onClick={() => setScreen("transitions")}>
            <div style={{display:"flex", alignItems:"center", gap:3}}>
              <svg width="13" height="13" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24">
                <path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"/>
              </svg>
              <svg width="13" height="13" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24">
                <circle cx="12" cy="12" r="4"/><path d="M12 2v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32 1.41 1.41M2 12h2m16 0h2M4.93 19.07l1.41-1.41M17.66 6.34l1.41-1.41"/>
              </svg>
            </div>
            <span className="nav-label">Transitions</span>
          </button>
          <button className={`nav-item${screen === "alarms" ? " active" : ""}`} onClick={() => setScreen("alarms")}>
            <svg width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24">
              <circle cx="12" cy="12" r="10"/><path d="M12 6v6l4 2"/>
            </svg>
            <span className="nav-label">Alarms</span>
          </button>
          <button className={`nav-item${screen === "config" ? " active" : ""}`} onClick={() => { setScreen("config"); checkHealth(); }}>
            <svg width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24">
              <circle cx="12" cy="12" r="3"/><path d="M12 2v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32 1.41 1.41M2 12h2m16 0h2M4.93 19.07l1.41-1.41M17.66 6.34l1.41-1.41"/>
            </svg>
            <span className="nav-label">Settings</span>
          </button>
          <button className={`nav-item${screen === "test" ? " active" : ""}`} onClick={() => setScreen("test")}>
            <svg width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24">
              <path d="M9 3h6m-6 0v7L5 20h14l-4-10V3M9 3H7m8 0h2"/><circle cx="12" cy="17" r="1" fill="currentColor"/>
            </svg>
            <span className="nav-label">Test</span>
          </button>
        </div>

        {/* ADD / EDIT MODAL */}
        {showAddModal && (
          <div className="modal-overlay" onClick={() => setShowAddModal(false)}>
            <div className="modal" onClick={e => e.stopPropagation()}>
              <div className="modal-handle" />
              <div className="modal-title">{editAlarm ? "Edit Alarm" : "New Alarm"}</div>

              {/* Type */}
              <div className="form-group">
                <label className="form-label">Type</label>
                <div className="type-toggle">
                  <button className={`type-btn${formType === "RECURRING" ? " active" : ""}`} onClick={() => setFormType("RECURRING")}>Recurring</button>
                  <button className={`type-btn${formType === "ONE_OFF" ? " active" : ""}`} onClick={() => setFormType("ONE_OFF")}>One-off</button>
                </div>
              </div>

              {/* Days / Date */}
              {formType === "RECURRING" ? (
                <div className="form-group">
                  <label className="form-label">Days</label>
                  <div className="day-picker">
                    {DAYS.map(d => (
                      <button key={d} className={`day-pill${formDays.includes(d) ? " selected" : ""}`} onClick={() => toggleDay(d)}>{d}</button>
                    ))}
                  </div>
                </div>
              ) : (
                <div className="form-group">
                  <label className="form-label">Date</label>
                  <input type="date" className="form-input" value={formDate} onChange={e => setFormDate(e.target.value)} />
                </div>
              )}

              {/* Time */}
              <div className="form-group">
                <label className="form-label">Time</label>
                <input type="time" className="form-input" value={formTime} onChange={e => setFormTime(e.target.value)} />
              </div>

              {/* Volume */}
              <div className="vol-row">
                <div className="form-group">
                  <label className="form-label">Start Volume</label>
                  <div className="slider-wrap">
                    <input type="range" min="0" max="100" value={formStartVol} onChange={e => setFormStartVol(+e.target.value)} />
                    <div className="slider-labels">
                      <span className="slider-val">0%</span>
                      <span className="slider-val" style={{color: "var(--accent-dark)", fontWeight: 500}}>{formStartVol}%</span>
                    </div>
                  </div>
                </div>
                <div className="form-group">
                  <label className="form-label">Target Volume</label>
                  <div className="slider-wrap">
                    <input type="range" min="0" max="100" value={formTargetVol} onChange={e => setFormTargetVol(+e.target.value)} />
                    <div className="slider-labels">
                      <span className="slider-val">0%</span>
                      <span className="slider-val" style={{color: "var(--accent-dark)", fontWeight: 500}}>{formTargetVol}%</span>
                    </div>
                  </div>
                </div>
              </div>

              {/* Ramp */}
              <div className="form-group">
                <label className="form-label">Ramp Duration — {formRamp} minutes</label>
                <div className="slider-wrap">
                  <input type="range" min="5" max="60" step="5" value={formRamp} onChange={e => setFormRamp(+e.target.value)} />
                  <div className="slider-labels">
                    <span className="slider-val">5 min</span>
                    <span className="slider-val">60 min</span>
                  </div>
                </div>
              </div>

              <div className="config-card" style={{marginTop:20}}>
                <div className="config-row" style={{flexDirection:"column", alignItems:"flex-start", gap:4}}>
                  <div style={{display:"flex", alignItems:"center", gap:6}}>
                    <div className="config-icon red" style={{flexShrink:0}}><svg width="16" height="16" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24"><path d="M12 2v2m0 16v2M4.93 4.93l1.41 1.41m11.32 11.32 1.41 1.41M2 12h2m16 0h2M4.93 19.07l1.41-1.41M17.66 6.34l1.41-1.41"/><circle cx="12" cy="12" r="4"/></svg></div>
                    <div className="config-label">
                      <div className="config-name">Wake Up Stream</div>
                      <div className="config-value">{wakeService === "CLASSIC_FM" ? selectedWakeStream.name : `${selectedWakePlaylist.name} · ${selectedWakePlaylist.tracks} tracks`}</div>
                    </div>
                  </div>
                  <div
                    style={{fontSize:11, color:"var(--accent)", marginLeft:34, cursor:"pointer", fontWeight:500}}
                    onClick={() => { setShowAddModal(false); setScreen("config"); }}
                  >Change in Settings →</div>
                </div>
              </div>

              <div className="btn-row">
                {editAlarm && <button className="btn btn-danger" onClick={deleteAlarm}>Delete</button>}
                <button className="btn btn-ghost" onClick={() => setShowAddModal(false)}>Cancel</button>
                <button className="btn btn-primary" onClick={saveAlarm}>Save</button>
              </div>
            </div>
          </div>
        )}


        {/* SLEEP EDIT MODAL */}
        {showSleepEdit && (
          <div className="modal-overlay" onClick={() => setShowSleepEdit(false)}>
            <div className="modal" onClick={e => e.stopPropagation()}>
              <div className="modal-handle" />
              <div className="modal-title">Sleep Settings</div>
              <div className="form-group">
                <label className="form-label">Ramp Duration — {sleepRamp} minutes</label>
                <div className="slider-wrap">
                  <input
                    type="range" min="5" max="60" step="5"
                    value={sleepRamp}
                    onChange={e => setSleepRamp(+e.target.value)}
                  />
                  <div className="slider-labels">
                    <span className="slider-val">5 min</span>
                    <span className="slider-val">60 min</span>
                  </div>
                </div>
              </div>
              <div className="btn-row">
                <button className="btn btn-ghost" onClick={() => setShowSleepEdit(false)}>Cancel</button>
                <button className="btn btn-primary" onClick={() => setShowSleepEdit(false)}>Save</button>
              </div>
            </div>
          </div>
        )}

        {/* Wake Stream Picker */}
        {showWakeStreamPicker && (
          <StreamPicker
            title="Wake Up Stream"
            initialService={wakeService}
            initialStream={selectedWakeStream}
            initialPlaylist={selectedWakePlaylist}
            sonosEnabled={sonosEnabled}
            spotifyEnabled={spotifyEnabled && spotifyConnected}
            onSave={(svc, stream, pl) => { setWakeService(svc); setSelectedWakeStream(stream); setSelectedWakePlaylist(pl); setShowWakeStreamPicker(false); }}
            onCancel={() => setShowWakeStreamPicker(false)}
          />
        )}

        {/* Sleep Stream Picker */}
        {showSleepStreamPicker && (
          <StreamPicker
            title="Sleep Stream"
            initialService={sleepService}
            initialStream={selectedSleepStream}
            initialPlaylist={selectedSleepPlaylist}
            sonosEnabled={sonosEnabled}
            spotifyEnabled={spotifyEnabled && spotifyConnected}
            onSave={(svc, stream, pl) => { setSleepService(svc); setSelectedSleepStream(stream); setSelectedSleepPlaylist(pl); setShowSleepStreamPicker(false); }}
            onCancel={() => setShowSleepStreamPicker(false)}
          />
        )}

        {/* Device Picker */}
        {showDevicePicker && (
          <DevicePicker
            initialDevices={selectedDevices}
            sonosEnabled={sonosEnabled}
            spotifyEnabled={spotifyEnabled && spotifyConnected}
            onSave={(devices) => { setSelectedDevices(devices); setShowDevicePicker(false); }}
            onCancel={() => setShowDevicePicker(false)}
          />
        )}



      </div>
    </>
  );
}
