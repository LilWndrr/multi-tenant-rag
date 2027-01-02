import { useState, type FormEvent } from 'react';
import { api, type Settings, type Tenant } from '../api';
import { useAction, useLoad } from '../hooks';
import { ConfirmButton, ErrorText, Field, formatNumber, formatTime, Loaded } from '../ui';

interface Props { tenant: Tenant; settings: Settings; onChange: () => void }

export function SettingsTab({ tenant, settings, onChange }: Props) {
  const providerKey = useLoad(() => api.providerKey(tenant.id));
  return (
    <>
      <section>
        <h2>Daily limit</h2>
        {providerKey.data && <p>This limit is not in use while the client pays with its own OpenRouter key.</p>}
        <Quota key={tenant.dailyTokenQuota} tenant={tenant} settings={settings} onChange={onChange} />
      </section>
      <section>
        <h2>Own OpenRouter key</h2>
        <p>With its own key, the client pays for its questions and uploads. Without one, the platform pays.</p>
        <Loaded from={providerKey}>
          {(saved) => (
            <>
              {saved ? (
                <div className="saved-key">
                  <p>The client pays with its own key, saved {formatTime(saved.savedAt)}.</p>
                  <ConfirmButton label="Remove key" confirm="Remove key"
                    question="Remove this key? From the next question on, the platform pays again."
                    onConfirm={async () => { await api.removeProviderKey(tenant.id); providerKey.reload(); }} />
                </div>
              ) : <p>The platform pays for this client.</p>}
              {settings.clientKeys
                ? <ProviderKey key={saved?.savedAt} tenantId={tenant.id} replace={!!saved} onSaved={providerKey.reload} />
                : <p className="muted">To save a key, set <code>CLIENT_KEYS_MASTER_KEY</code> on the server and restart the API and the worker.</p>}
            </>
          )}
        </Loaded>
      </section>
    </>
  );
}

function Quota({ tenant, settings, onChange }: Props) {
  const [tokens, setTokens] = useState(String(tenant.dailyTokenQuota ?? settings.defaultDailyTokens));
  const { busy, error, run } = useAction();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    void run(async () => { await api.setQuota(tenant.id, Number(tokens)); onChange(); });
  };
  return (
    <form onSubmit={submit}>
      <Field label="Answer tokens a day"
        hint={`A question takes about 2,700 tokens. 0 turns the chat off. The default is ${formatNumber(settings.defaultDailyTokens)}.`}>
        {(id) => (
          <input id={id} type="number" min={0} max={Number.MAX_SAFE_INTEGER} step={1} required value={tokens}
            onChange={(e) => setTokens(e.target.value)} />
        )}
      </Field>
      <ErrorText>{error}</ErrorText>
      <div className="buttons">
        <button className="primary" disabled={busy || tokens === String(tenant.dailyTokenQuota)}>Save limit</button>
        {tenant.dailyTokenQuota === null
          ? <span className="muted">Uses the default now</span>
          : <button type="button" disabled={busy}
              onClick={() => run(async () => { await api.resetQuota(tenant.id); onChange(); })}>Use the default</button>}
      </div>
    </form>
  );
}

function ProviderKey({ tenantId, replace, onSaved }: { tenantId: string; replace: boolean; onSaved: () => void }) {
  const [value, setValue] = useState('');
  const { busy, error, run } = useAction();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    void run(async () => { await api.saveProviderKey(tenantId, value.trim()); onSaved(); });
  };
  return (
    <form onSubmit={submit}>
      <Field label={replace ? 'New key' : 'OpenRouter key'}
        hint="It is checked with OpenRouter for free, stored encrypted and never shown again.">
        {(id) => (
          <input id={id} type="password" autoComplete="off" required placeholder="sk-or-…" value={value}
            onChange={(e) => setValue(e.target.value)} />
        )}
      </Field>
      <ErrorText>{error}</ErrorText>
      <button className="primary" disabled={busy}>{busy ? 'Checking…' : replace ? 'Replace key' : 'Save key'}</button>
    </form>
  );
}
