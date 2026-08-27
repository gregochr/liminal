import { useState, useEffect, useCallback } from 'react';
import { getToken, setToken, setAuthErrorHandler, users, alarms as alarmsApi, config as configApi } from './api.js';
import LoginScreen from './screens/LoginScreen.jsx';
import TransitionsScreen from './screens/TransitionsScreen.jsx';
import AlarmsScreen from './screens/AlarmsScreen.jsx';
import SettingsScreen from './screens/SettingsScreen.jsx';
import TestBenchScreen from './screens/TestBenchScreen.jsx';
import BottomNav from './components/BottomNav.jsx';

export default function App() {
  const [authenticated, setAuthenticated] = useState(!!getToken());
  const [loading, setLoading] = useState(true);
  const [screen, setScreen] = useState('transitions');
  const [alarmList, setAlarmList] = useState([]);
  const [playbackConfig, setPlaybackConfig] = useState(null);
  const [currentUser, setCurrentUser] = useState(null);

  useEffect(() => {
    setAuthErrorHandler(() => setAuthenticated(false));
  }, []);

  const loadData = async () => {
    setLoading(true);
    try {
      const [alarmData, configData, userData] = await Promise.all([
        alarmsApi.list(),
        configApi.get(),
        users.me(),
      ]);
      setAlarmList(alarmData || []);
      setPlaybackConfig(configData);
      setCurrentUser(userData);
    } catch (e) {
      console.error('Failed to load data:', e);
    } finally {
      setLoading(false);
    }
  };

  // Declared after loadData: referencing it above its `const` trips
  // react-hooks/immutability.
  //
  // loadData() sets the spinner synchronously before it awaits, which
  // react-hooks/set-state-in-effect flags as a cascading render. That is the
  // point of it — the spinner has to appear on the render that starts the fetch.
  // Avoiding it would mean deriving `loading` from auth state, a bigger change
  // to the auth flow than the rule is worth here.
  useEffect(() => {
    if (authenticated) {
      // eslint-disable-next-line react-hooks/set-state-in-effect
      loadData();
    } else {
      setLoading(false);
    }
  }, [authenticated]);

  const refreshAlarms = useCallback(async () => {
    try {
      const data = await alarmsApi.list();
      setAlarmList(data || []);
    } catch (e) {
      console.error('Failed to refresh alarms:', e);
    }
  }, []);

  const refreshConfig = useCallback(async () => {
    try {
      const data = await configApi.get();
      setPlaybackConfig(data);
    } catch (e) {
      console.error('Failed to refresh config:', e);
    }
  }, []);

  const handleLogin = () => {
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
