import { useEffect, useState } from 'react';
import { api, ApiError, whenLoggedOut } from './api';
import { messageOf, useRoute } from './hooks';
import { ClientPage } from './pages/ClientPage';
import { ClientsPage } from './pages/ClientsPage';
import { LoginPage } from './pages/LoginPage';
import { ErrorText } from './ui';

export function App() {
  const [loggedIn, setLoggedIn] = useState<boolean>();
  const [error, setError] = useState<string>();
  const [page, id, tab] = useRoute();

  useEffect(() => {
    whenLoggedOut(() => setLoggedIn(false));
    api.session().then(
      () => setLoggedIn(true),
      (e: unknown) => {
        if (!(e instanceof ApiError && e.status === 401)) setError(messageOf(e));
        setLoggedIn(false);
      },
    );
  }, []);

  if (loggedIn === undefined) return null; // one short request; a flash of the login page would be worse
  if (!loggedIn) return <LoginPage problem={error} onLogin={() => { setError(undefined); setLoggedIn(true); }} />;

  const logout = () => api.logout().then(() => setLoggedIn(false), (e: unknown) => setError(messageOf(e)));
  return (
    <>
      <header className="top">
        <a className="brand" href="#/">RAG platform</a>
        <nav><a href="#/" aria-current={page === 'clients' ? undefined : 'page'}>Clients</a></nav>
        <button className="quiet" onClick={logout}>Log out</button>
      </header>
      <main>
        <ErrorText>{error}</ErrorText>
        {page === 'clients' && id ? <ClientPage key={id} id={id} tab={tab} /> : <ClientsPage />}
      </main>
    </>
  );
}
