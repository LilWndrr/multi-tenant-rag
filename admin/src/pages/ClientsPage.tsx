import { useState, type FormEvent } from 'react';
import { api, type Settings } from '../api';
import { useAction, useLoad } from '../hooks';
import { ErrorText, Field, formatDay, formatNumber, languageName, Loaded } from '../ui';

export function ClientsPage() {
  const loaded = useLoad(() => Promise.all([api.tenants(), api.settings()]));
  const [creating, setCreating] = useState(false);

  return (
    <>
      <div className="title">
        <h1>Clients</h1>
        {!creating && <button className="primary" onClick={() => setCreating(true)}>New client</button>}
      </div>
      <Loaded from={loaded}>
        {([tenants, settings]) => (
          <>
            {creating && <NewClient settings={settings} onCancel={() => setCreating(false)} />}
            {tenants.length === 0 ? (
              <p className="muted">There are no clients yet. Each client has its own documents, keys and limits.</p>
            ) : (
              <div className="scroll">
                <table>
                  <thead>
                    <tr><th>Name</th><th>Language</th><th className="number">Answer tokens a day</th><th>Created</th></tr>
                  </thead>
                  <tbody>
                    {tenants.map((t) => (
                      <tr key={t.id}>
                        <td><a href={`#/clients/${t.id}`}>{t.name}</a></td>
                        <td>{languageName(t.languageProfile)}</td>
                        <td className="number">
                          {t.dailyTokenQuota === null
                            ? <span className="muted">{formatNumber(settings.defaultDailyTokens)} (default)</span>
                            : t.dailyTokenQuota === 0 ? 'Chat is off' : formatNumber(t.dailyTokenQuota)}
                        </td>
                        <td>{formatDay(t.createdAt)}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </>
        )}
      </Loaded>
    </>
  );
}

function NewClient({ settings, onCancel }: { settings: Settings; onCancel: () => void }) {
  const [name, setName] = useState('');
  const [language, setLanguage] = useState(settings.languageProfiles[0] ?? '');
  const { busy, error, run } = useAction();

  const submit = (e: FormEvent) => {
    e.preventDefault();
    void run(async () => {
      const tenant = await api.createTenant(name.trim(), language);
      window.location.hash = `#/clients/${tenant.id}`;
    });
  };

  return (
    <form className="panel" onSubmit={submit}>
      <h2>New client</h2>
      <Field label="Name">
        {(id) => <input id={id} autoFocus required pattern=".*\S.*" value={name} onChange={(e) => setName(e.target.value)} />}
      </Field>
      <Field label="Language of its documents" hint="It decides how text is searched and can't be changed later.">
        {(id) => (
          <select id={id} value={language} onChange={(e) => setLanguage(e.target.value)}>
            {settings.languageProfiles.map((p) => <option key={p} value={p}>{languageName(p)}</option>)}
          </select>
        )}
      </Field>
      <ErrorText>{error}</ErrorText>
      <div className="buttons">
        <button className="primary" disabled={busy}>Create client</button>
        <button type="button" onClick={onCancel}>Cancel</button>
      </div>
    </form>
  );
}
