import { useState, type FormEvent } from 'react';
import { api, ApiError } from '../api';
import { useAction } from '../hooks';
import { ErrorText, Field } from '../ui';

export function LoginPage({ problem, onLogin }: { problem?: string; onLogin: () => void }) {
  const [token, setToken] = useState('');
  const { busy, error, run } = useAction();

  const submit = (e: FormEvent) => {
    e.preventDefault();
    void run(async () => {
      try {
        await api.login(token.trim());
      } catch (e) {
        if (e instanceof ApiError && e.status === 401) throw new Error('This is not the admin token.');
        throw e;
      }
      onLogin();
    });
  };

  return (
    <main className="login">
      <form onSubmit={submit}>
        <h1>RAG platform admin</h1>
        <Field label="Admin token" hint={<>The value of <code>ADMIN_TOKEN</code> on the server. You stay logged in for 8 hours.</>}>
          {(id) => (
            <input id={id} type="password" autoComplete="current-password" autoFocus required value={token}
              onChange={(e) => setToken(e.target.value)} />
          )}
        </Field>
        <ErrorText>{error ?? problem}</ErrorText>
        <button className="primary" disabled={busy}>Log in</button>
      </form>
    </main>
  );
}
