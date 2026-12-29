import { useState } from 'react';
import Login from './Login.jsx';
import Search from './Search.jsx';

export default function App() {
  // Held in memory only: refreshing the page signs the user out by design.
  const [session, setSession] = useState(null);
  const [notice, setNotice] = useState('');

  function signIn(newSession) {
    setNotice('');
    setSession(newSession);
  }

  function expire(token) {
    // Ignore a late 401 that belongs to an earlier session.
    setSession(current => (current?.token === token ? null : current));
    setNotice('Your session has expired. Please sign in again.');
  }

  return <main className="container py-4">
    <header className="d-flex justify-content-between align-items-center mb-4">
      <h1 className="h3 mb-0">Catalog Search</h1>
      {session && <div>
        <span className="text-secondary me-3">{session.username} ({session.role})</span>
        <button type="button" className="btn btn-outline-secondary btn-sm" onClick={() => setSession(null)}>Sign out</button>
      </div>}
    </header>
    {session
      ? <Search key={session.token} session={session} onExpired={expire} />
      : <Login notice={notice} onSignIn={signIn} />}
  </main>;
}
