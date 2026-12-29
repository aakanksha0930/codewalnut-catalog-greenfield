import { useState } from 'react';
import { login } from './api.js';

function messageFor(error) {
  if (error.status === 401) return 'Incorrect username or password.';
  if (error.status === 400) return 'Enter a username and password.';
  return 'Sign-in is unavailable right now. Please try again.';
}

export default function Login({ notice, onSignIn }) {
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState('');
  const [submitting, setSubmitting] = useState(false);

  async function submit(event) {
    event.preventDefault();
    setError('');
    setSubmitting(true);
    try {
      const { accessToken, role } = await login(username, password);
      onSignIn({ token: accessToken, role, username });
    } catch (failure) {
      setError(messageFor(failure));
      setSubmitting(false);
    }
  }

  return <form className="card card-body mx-auto" style={{ maxWidth: 400 }} onSubmit={submit}>
    <h2 className="h5">Sign in</h2>
    {notice && !error && <div className="alert alert-warning" role="status">{notice}</div>}
    {error && <div className="alert alert-danger" role="alert">{error}</div>}
    <label className="form-label" htmlFor="username">Username</label>
    <input id="username" className="form-control mb-3" autoComplete="username" required
      value={username} onChange={event => setUsername(event.target.value)} />
    <label className="form-label" htmlFor="password">Password</label>
    <input id="password" type="password" className="form-control mb-3" autoComplete="current-password" required
      value={password} onChange={event => setPassword(event.target.value)} />
    <button className="btn btn-primary" disabled={submitting}>{submitting ? 'Signing in…' : 'Sign in'}</button>
  </form>;
}
