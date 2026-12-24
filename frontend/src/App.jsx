import { useState, useEffect, useCallback } from 'react';
import { getToken, setToken, setAuthErrorHandler, users, alarms as alarmsApi, config as configApi } from './api.js';
import LoginScreen from './screens/LoginScreen.jsx';
import TransitionsScreen from './screens/TransitionsScreen.jsx';
import AlarmsScreen from './screens/AlarmsScreen.jsx';
import SettingsScreen from './screens/SettingsScreen.jsx';
import BottomNav from './components/BottomNav.jsx';
import Banners from './components/Banners.jsx';
import { useLiveUpdates } from './live/useLiveUpdates.js';
import { refreshAlerts } from './push/alerts.js';
import { useNotify } from './notify/useNotify.js';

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

  // A server that has lost this device's subscription gets it back.
  useEffect(() => {
    refreshAlerts().catch(error => console.error('Could not refresh alerts:', error));
  }, []);

  // Bumping loadAttempt re-runs the load effect: that is what "Try again" on the
  // load-failure toast does.
  const [loadAttempt, setLoadAttempt] = useState(0);
  const retryLoad = useCallback(() => {
    setLoading(true);
    setLoadAttempt(n => n + 1);
  }, []);

  // Every setState in here happens in a promise callback, never synchronously in the effect
  // body, which is what react-hooks/set-state-in-effect asks for. The spinner is raised by
  // whoever triggers a (re)load instead: `loading` starts true and retryLoad sets it.
  useEffect(() => {
    let cancelled = false;

    Promise.all([alarmsApi.list(), configApi.get(), users.me()])
      .then(([alarmData, configData, userData]) => {
        if (cancelled) return;
        setAlarmList(alarmData || []);
        setPlaybackConfig(configData);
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
  }, [loadAttempt, notify, retryLoad]);

  const refreshAlarms = useCallback(async () => {
    try {
      const data = await alarmsApi.list();
      setAlarmList(data || []);
    } catch (e) {
      // This runs after a save/delete/toggle that already succeeded, so the change is
      // real; only the list on screen is stale.
      notify.backgroundFailed("Couldn't refresh your alarms", e, {
        key: 'refresh-alarms',
        consequence: 'The list may be out of date.',
      });
    }
  }, [notify]);

  // After a save: show what the server now holds (it chooses the names), or failing that, what was sent.
  const settingsSaved = useCallback(async (sent) => {
    try {
      setPlaybackConfig(await configApi.get());
    } catch (e) {
      setPlaybackConfig(sent);
      notify.backgroundFailed("Couldn't refresh your settings", e, {
        key: 'refresh-config',
        consequence: 'Your changes were saved.',
      });
    }
  }, [notify]);

  if (loading) {
    return (
      <div className="loading-screen">
        <div className="app-name">Liminal</div>
        <div className="app-tagline">sleep transitions</div>
        <div className="spinner" />
      </div>
    );
  }

  return (
    <div className="app">
      <Banners banners={live.state?.banners ?? []} down={live.down} unsaved={draft !== null} />
      {screen === 'transitions' && (
        <TransitionsScreen live={live} config={playbackConfig} alarmList={alarmList} />
      )}
      {screen === 'alarms' && (
        <AlarmsScreen
          alarmList={alarmList}
          onRefresh={refreshAlarms}
          config={playbackConfig}
          setScreen={setScreen}
        />
      )}
      {screen === 'config' && (
        <SettingsScreen
          config={playbackConfig}
          draft={draft}
          setDraft={setDraft}
          onSaved={settingsSaved}
          onReload={retryLoad}
          currentUser={currentUser}
          onLogout={onLogout}
        />
      )}
      <BottomNav screen={screen} setScreen={setScreen} />
    </div>
  );
}

export default function App() {
  const [authenticated, setAuthenticated] = useState(!!getToken());

  useEffect(() => {
    setAuthErrorHandler(() => setAuthenticated(false));
  }, []);

  const handleLogout = () => {
    setToken(null);
    setAuthenticated(false);
  };

  if (!authenticated) {
    return <LoginScreen onLogin={() => setAuthenticated(true)} />;
  }

  return <SignedIn onLogout={handleLogout} />;
}
