import { useState, useEffect, useCallback, useRef } from 'react';
import { getToken, setToken, setAuthErrorHandler, users, alarms as alarmsApi, config as configApi } from './api.js';
import LoginScreen from './screens/LoginScreen.jsx';
import TransitionsScreen from './screens/TransitionsScreen.jsx';
import AlarmsScreen from './screens/AlarmsScreen.jsx';
import SettingsScreen from './screens/SettingsScreen.jsx';
import BottomNav from './components/BottomNav.jsx';
import Banners from './components/Banners.jsx';
import { useLiveUpdates } from './live/useLiveUpdates.js';
import { signOutAlerts } from './push/alerts.js';
import { useAlerts } from './settings/useAlerts.js';
import { useSaveSettings } from './settings/useSaveSettings.js';
import { useSessionActions } from './session/useSessionActions.js';
import { stopGaveUp } from './session/text.js';
import { useAlarmActions } from './alarms/useAlarmActions.js';
import { useNotify } from './notify/useNotify.js';
import { logText } from './notify/describeError.js';

// Signing out waits this long, at most, for the server to forget this device.
const SIGN_OUT_WAIT_MS = 3000;

async function forgetAlerts() {
  let timer;
  const limit = new Promise(resolve => { timer = setTimeout(resolve, SIGN_OUT_WAIT_MS); });
  try {
    await Promise.race([signOutAlerts(), limit]);
  } catch (error) {
    console.error('Could not turn off alerts at sign-out:', logText(error));
  } finally {
    clearTimeout(timer);
  }
}

// The confirmed alarm in place of the old one, or added.
function withAlarm(list, saved) {
  if (!saved?.id) return list;
  return list.some(a => a.id === saved.id) ? list.map(a => (a.id === saved.id ? saved : a)) : [...list, saved];
}

// Changes when an alarm starts or stops ringing, moves on, or is snoozed.
function alarmKey({ wakes, snoozes }) {
  return [...wakes.map(w => `${w.alarmId}:${w.phase}`), ...snoozes.map(s => `${s.alarmId}:snoozed`)].sort((a, b) => a.localeCompare(b)).join(',');
}

// Everything behind the sign-in. It is unmounted on sign-out, which closes the event stream and forgets
// what was loaded.
function SignedIn({ onLogout }) {
  const [loading, setLoading] = useState(true);
  const [screen, setScreen] = useState('transitions');
  const [alarmList, setAlarmList] = useState([]);
  const [playbackConfig, setPlaybackConfig] = useState(null);
  // Unsaved settings live here so that changing screen does not lose them.
  const [draft, setDraft] = useState(null);
  const [currentUser, setCurrentUser] = useState(null);
  const notify = useNotify();
  const live = useLiveUpdates();

  // What has been sent and not yet answered is held here, not in a screen, so that changing screen does
  // not forget it.
  const settings = useSaveSettings({ config: playbackConfig, draft, setDraft, onSaved: setPlaybackConfig });
  const { stamp } = settings;
  const sessionActions = useSessionActions(stopGaveUp(live.state?.banners ?? []));
  const alerts = useAlerts(screen === 'config', live.down);

  // Bumping loadAttempt re-runs the load effect: that is what "Try again" on the
  // load-failure toast does.
  const [loadAttempt, setLoadAttempt] = useState(0);
  const retryLoad = useCallback(() => {
    setLoading(true);
    setLoadAttempt(n => n + 1);
  }, []);

  // Counts confirmed alarm changes, so that a list read before one is not put over it.
  const alarmChanges = useRef(0);

  // Every setState in here happens in a promise callback, never synchronously in the effect
  // body, which is what react-hooks/set-state-in-effect asks for. The spinner is raised by
  // whoever triggers a (re)load instead: `loading` starts true and retryLoad sets it.
  useEffect(() => {
    let cancelled = false;
    const nothingSavedSince = stamp();
    const changesAtRead = alarmChanges.current;

    Promise.all([alarmsApi.list(), configApi.get(), users.me()])
      .then(([alarmData, configData, userData]) => {
        if (cancelled) return;
        if (alarmChanges.current === changesAtRead) setAlarmList(alarmData || []);
        if (nothingSavedSince()) setPlaybackConfig(configData);
        setCurrentUser(userData);
        setLoading(false);
      })
      .catch((e) => {
        // Reported even when cancelled: a 401 here signs the user out, which cancels this
        // very effect, and "Signed out" is exactly what they need to be told. Repeats share
        // a key, so a StrictMode double-run still shows one.
        // The screens render regardless, and with nothing loaded they look like a fresh
        // install: "No alarms yet". That is a lie worth interrupting for.
        notify.actionFailed("Couldn't load your alarms and settings", e, {
          key: 'load-data',
          consequence: 'What you see may be empty or out of date.',
          onRetry: retryLoad,
        });
        if (!cancelled) setLoading(false);
      });

    return () => { cancelled = true; };
  }, [loadAttempt, notify, retryLoad, stamp]);

  // The list is read again after a change, and when what the state says of an alarm changes: the server switches
  // off a one-off that has rung. It may do so late, with nothing in the state to show it, so the list is also read
  // when the alarms are opened and when the page comes back into view. The key is null until the first state.
  const wakeKey = live.state ? alarmKey(live.state) : null;
  const [listVersion, setListVersion] = useState(0);
  const refreshAlarms = useCallback(() => setListVersion(n => n + 1), []);
  const alarmActions = useAlarmActions(({ saved, removed }) => {
    alarmChanges.current += 1;
    setAlarmList(list => (removed ? list.filter(a => a.id !== removed) : withAlarm(list, saved)));
    refreshAlarms();
    // A failure that leaves the list in doubt only reads it again: nothing was confirmed to count.
  }, refreshAlarms);

  const showScreen = (next) => {
    setScreen(next);
    if (next === 'alarms') refreshAlarms();
  };

  useEffect(() => {
    const onVisible = () => {
      if (document.visibilityState === 'visible') refreshAlarms();
    };
    document.addEventListener('visibilitychange', onVisible);
    return () => document.removeEventListener('visibilitychange', onVisible);
  }, [refreshAlarms]);

  useEffect(() => {
    if (loading || (wakeKey === null && listVersion === 0)) return undefined;
    // A later read wins, whatever order the answers come in.
    let superseded = false;
    alarmsApi.list().then(
      (data) => {
        if (!superseded) setAlarmList(data || []);
      },
      (e) => {
        // A save, delete or toggle that led here has succeeded, so only the list on screen is stale.
        if (superseded) return;
        notify.backgroundFailed("Couldn't refresh your alarms", e, {
          key: 'refresh-alarms',
          consequence: 'The list may be out of date.',
        });
      },
    );
    return () => { superseded = true; };
  }, [loading, wakeKey, listVersion, notify]);

  if (loading) {
    return (
      <div className="loading-screen">
        <div className="app-name">Liminal</div>
        <div className="app-tagline">sleep transitions</div>
        <div className="spinner" />
        <output className="sr-only">Loading</output>
      </div>
    );
  }

  return (
    <div className="app">
      <Banners banners={live.state?.banners ?? []} down={live.down} unsaved={draft !== null} />
      {screen === 'transitions' && (
        <TransitionsScreen live={live} config={playbackConfig} alarmList={alarmList} actions={sessionActions} />
      )}
      {screen === 'alarms' && (
        <AlarmsScreen
          alarmList={alarmList}
          actions={alarmActions}
          config={playbackConfig}
          setScreen={setScreen}
        />
      )}
      {screen === 'config' && (
        <SettingsScreen
          config={playbackConfig}
          draft={draft}
          settings={settings}
          alerts={alerts}
          banners={live.state?.banners ?? []}
          onReload={retryLoad}
          currentUser={currentUser}
          onLogout={onLogout}
        />
      )}
      <BottomNav screen={screen} setScreen={showScreen} />
    </div>
  );
}

export default function App() {
  const [authenticated, setAuthenticated] = useState(!!getToken());
  const [signingOut, setSigningOut] = useState(false);

  useEffect(() => {
    setAuthErrorHandler(() => setAuthenticated(false));
  }, []);

  // The token goes only once the server has been asked to forget this device, or has had its chance.
  const handleLogout = async () => {
    setSigningOut(true);
    await forgetAlerts();
    setToken(null);
    setAuthenticated(false);
    setSigningOut(false);
  };

  if (signingOut) {
    return (
      <div className="loading-screen">
        <div className="app-name">Liminal</div>
        <output className="app-tagline">Signing out</output>
      </div>
    );
  }

  if (!authenticated) {
    return <LoginScreen onLogin={() => setAuthenticated(true)} />;
  }

  return <SignedIn onLogout={handleLogout} />;
}
