import { useState } from 'react';
import { auth, setToken } from '../api.js';
import { describeError } from '../notify/describeError.js';

const UNREACHABLE = "Liminal can't be reached. Try again in a moment.";

// A wrong password, a locked-out account and a server that is not there are different things to do about.
function refusal(problem, registering) {
  // The server's own sentence, with any rejected fields. A refused sign-in is a 401 too, which
  // describeError would take for a session that ran out.
  if (problem.fromServer) return problem.status === 401 ? problem.message : describeError(problem);
  if (problem.status === 429) return problem.message;
  if (!problem.status || problem.status >= 500) return UNREACHABLE;
  return registering ? 'Registration failed. Username may already exist.' : 'Invalid username or password.';
}

function send(registering, username, displayName, password) {
  if (registering) return auth.register(username, displayName || username, password);
  return auth.login(username, password);
}

const eyeOff = (
  <svg width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24" aria-hidden="true">
    <path d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19m-6.72-1.07a3 3 0 1 1-4.24-4.24"/>
    <line x1="1" y1="1" x2="23" y2="23"/>
  </svg>
);

const eye = (
  <svg width="20" height="20" fill="none" stroke="currentColor" strokeWidth="1.5" viewBox="0 0 24 24" aria-hidden="true">
    <path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z"/>
    <circle cx="12" cy="12" r="3"/>
  </svg>
);

function PasswordField({ value, autoComplete, onChange }) {
  const [shown, setShown] = useState(false);

  return (
    <div className="form-group">
      <label className="form-label" htmlFor="login-password">Password</label>
      <div style={{position:'relative'}}>
        <input
          id="login-password"
          type={shown ? 'text' : 'password'}
          className="form-input"
          style={{paddingRight: 44}}
          value={value}
          onChange={e => onChange(e.target.value)}
          autoComplete={autoComplete}
          required
        />
        <button
          type="button"
          aria-label={shown ? 'Hide password' : 'Show password'}
          onClick={() => setShown(!shown)}
          style={{position:'absolute', right:12, top:'50%', transform:'translateY(-50%)', background:'none', border:'none', cursor:'pointer', color:'var(--text-secondary)', padding:4, display:'flex'}}
        >
          {shown ? eyeOff : eye}
        </button>
      </div>
    </div>
  );
}

export default function LoginScreen({ onLogin }) {
  const [isRegister, setIsRegister] = useState(false);
  const [username, setUsername] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(false);

  const handleSubmit = async (e) => {
    e.preventDefault();
    setError('');
    setLoading(true);
    try {
      const answer = await send(isRegister, username, displayName, password);
      // Only a token is kept: a proxy can answer 200 with a page of its own.
      const token = answer?.token;
      if (typeof token !== 'string' || !token) {
        setError(UNREACHABLE);
        return;
      }
      setToken(token);
      onLogin();
    } catch (problem) {
      setError(refusal(problem, isRegister));
    } finally {
      setLoading(false);
    }
  };

  const submit = isRegister ? 'Create Account' : 'Sign In';

  return (
    <div className="login-screen">
      <div className="login-card">
        <div className="login-title">Liminal</div>
        <div className="login-subtitle">sleep transitions</div>

        {error && <div className="login-error" role="alert">{error}</div>}

        <form onSubmit={handleSubmit}>
          <div className="form-group">
            <label className="form-label" htmlFor="login-username">Username</label>
            <input
              id="login-username"
              type="text"
              className="form-input"
              value={username}
              onChange={e => setUsername(e.target.value)}
              autoComplete="username"
              required
            />
          </div>

          {isRegister && (
            <div className="form-group">
              <label className="form-label" htmlFor="login-display-name">Display Name</label>
              <input
                id="login-display-name"
                type="text"
                className="form-input"
                value={displayName}
                onChange={e => setDisplayName(e.target.value)}
              />
            </div>
          )}

          <PasswordField
            value={password}
            autoComplete={isRegister ? 'new-password' : 'current-password'}
            onChange={setPassword}
          />

          <button type="submit" className="btn btn-primary" style={{width:'100%'}} disabled={loading}>
            {loading ? 'Loading...' : submit}
          </button>
        </form>

        <div className="login-toggle">
          {isRegister ? 'Already have an account? ' : "Don't have an account? "}
          <button type="button" onClick={() => { setIsRegister(!isRegister); setError(''); }}>
            {isRegister ? 'Sign In' : 'Create Account'}
          </button>
        </div>
      </div>
    </div>
  );
}
