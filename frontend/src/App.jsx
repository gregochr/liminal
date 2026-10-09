import { useState, useEffect, useCallback } from 'react';
import { getToken, setToken, setAuthErrorHandler, users, alarms as alarmsApi, config as configApi } from './api.js';
import LoginScreen from './screens/LoginScreen.jsx';
import TransitionsScreen from './screens/TransitionsScreen.jsx';
import AlarmsScreen from './screens/AlarmsScreen.jsx';
import SettingsScreen from './screens/SettingsScreen.jsx';
import TestBenchScreen from './screens/TestBenchScreen.jsx';
import BottomNav from './components/BottomNav.jsx';
import { useNotify } from './notify/useNotify.js';

export default function App() {
  const [authenticated, setAuthenticated] = useState(!!getToken());
  const [loading, setLoading] = useState(true);
  const [screen, setScreen] = useState('transitions');
  const [alarmList, setAlarmList] = useState([]);
  const [playbackConfig, setPlaybackConfig] = useState(null);
  const [currentUser, setCurrentUser] = useState(null);
  const notify = useNotify();

  useEffect(() => {
    setAuthErrorHandler(() => setAuthenticated(false));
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
  // whoever triggers a (re)load instead: `loading` starts true, handleLogin sets it, and
  // retryLoad sets it. When signed out there is nothing to load and nothing to set: the
  // login screen is showing and ignores `loading`.
  useEffect(() => {
    if (!authenticated) return undefined;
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
  }, [authenticated, loadAttempt, notify, retryLoad]);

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

  const refreshConfig = useCallback(async () => {
    try {
      const data = await configApi.get();
      setPlaybackConfig(data);
    } catch (e) {
      notify.backgroundFailed("Couldn't refresh your settings", e, {
        key: 'refresh-config',
        consequence: 'What you see may be out of date.',
      });
    }
  }, [notify]);

  const handleLogin = () => {
    setLoading(true);
    setAuthenticated(true);
  };

  const handleLogout = () => {
    setToken(null);
    setAuthenticated(false);
    setCurrentUser(null);
    setScreen('transitions');
  };

  if (!authenticated) {
    return <LoginScreen onLogin={handleLogin} />;
  }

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
      {screen === 'transitions' && (
        <TransitionsScreen playbackConfig={playbackConfig} />
      )}
      {screen === 'alarms' && (
        <AlarmsScreen
          alarmList={alarmList}
          onRefresh={refreshAlarms}
          playbackConfig={playbackConfig}
          setScreen={setScreen}
        />
      )}
      {screen === 'config' && (
        <SettingsScreen
          playbackConfig={playbackConfig}
          onConfigUpdate={refreshConfig}
          currentUser={currentUser}
          onLogout={handleLogout}
        />
      )}
      {screen === 'test' && (
        <TestBenchScreen currentUser={currentUser} />
      )}
      <BottomNav screen={screen} setScreen={setScreen} isAdmin={currentUser?.username === 'admin' || currentUser?.username === 'liminaladmin'} />
    </div>
  );
}
