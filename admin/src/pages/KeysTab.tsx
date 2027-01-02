import { useState, type FormEvent } from 'react';
import { api, type ApiKey, type CreatedApiKey } from '../api';
import { useAction, useLoad } from '../hooks';
import { ConfirmButton, Copyable, ErrorText, Field, formatDay, formatTime, Loaded } from '../ui';

// where the widget and the API are, for the tag a client puts on its website
const WIDGET_URL: string = import.meta.env.VITE_WIDGET_URL ?? 'http://localhost:5174/widget.js';
const API_URL: string = import.meta.env.VITE_API_URL ?? 'http://localhost:8080';

const websitesOf = (text: string) => text.split(/[\s,]+/).filter(Boolean);

export function KeysTab({ tenantId }: { tenantId: string }) {
  const loaded = useLoad(() => api.keys(tenantId));
  const [creating, setCreating] = useState(false);
  const [created, setCreated] = useState<CreatedApiKey>();

  return (
    <section>
      {created && <NewKey created={created} onClose={() => setCreated(undefined)} />}
      {creating ? (
        <CreateKey tenantId={tenantId} onCancel={() => setCreating(false)}
          onCreated={(key) => { setCreated(key); setCreating(false); loaded.reload(); }} />
      ) : (
        <button className="primary" onClick={() => { setCreated(undefined); setCreating(true); }}>New key</button>
      )}
      <Loaded from={loaded}>
        {(keys) => keys.length === 0
          ? <p className="muted">No keys yet. A public key adds the chat to a website; a secret key is for the client's own server.</p>
          : (
            <ul className="keys">
              {[...keys].sort((a, b) => Number(!!a.revokedAt) - Number(!!b.revokedAt))
                .map((k) => <KeyRow key={k.id} tenantId={tenantId} apiKey={k} onChange={loaded.reload} />)}
            </ul>
          )}
      </Loaded>
    </section>
  );
}

function KeyRow({ tenantId, apiKey: k, onChange }: { tenantId: string; apiKey: ApiKey; onChange: () => void }) {
  const [editing, setEditing] = useState(false);
  return (
    <li className={k.revokedAt ? 'revoked' : undefined}>
      <div className="key-facts">
        <h3>{k.name}</h3>
        <p>{k.type === 'public' ? 'Public key' : 'Secret key'} <code>{k.prefix}…</code></p>
        {k.type === 'public' && !editing && <p>Works on {k.allowedOrigins.join(', ')}</p>}
        <p className="muted">
          Created {formatDay(k.createdAt)}, {k.lastUsedAt ? `last used ${formatTime(k.lastUsedAt)}` : 'never used'}
          {k.revokedAt && `, revoked ${formatTime(k.revokedAt)}`}
        </p>
        {editing && (
          <EditWebsites tenantId={tenantId} apiKey={k} onCancel={() => setEditing(false)}
            onSaved={() => { setEditing(false); onChange(); }} />
        )}
      </div>
      {!k.revokedAt && !editing && (
        <div className="key-actions">
          {k.type === 'public' && <button className="quiet" onClick={() => setEditing(true)}>Edit websites</button>}
          <ConfirmButton label="Revoke" confirm="Revoke key"
            question={`Revoke "${k.name}"? Whatever uses it stops working at once. This can't be undone.`}
            onConfirm={async () => { await api.revokeKey(tenantId, k.id); onChange(); }} />
        </div>
      )}
    </li>
  );
}

function Websites({ value, onChange }: { value: string; onChange: (value: string) => void }) {
  return (
    <Field label="Websites it works on" hint="One per line, like https://example.com. Use http only for localhost.">
      {(id) => <textarea id={id} rows={3} required spellCheck={false} value={value} onChange={(e) => onChange(e.target.value)} />}
    </Field>
  );
}

function EditWebsites({ tenantId, apiKey, onCancel, onSaved }: {
  tenantId: string; apiKey: ApiKey; onCancel: () => void; onSaved: () => void;
}) {
  const [websites, setWebsites] = useState(apiKey.allowedOrigins.join('\n'));
  const { busy, error, run } = useAction();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    void run(async () => {
      await api.setWebsites(tenantId, apiKey.id, websitesOf(websites));
      onSaved();
    });
  };
  return (
    <form onSubmit={submit}>
      <Websites value={websites} onChange={setWebsites} />
      <ErrorText>{error}</ErrorText>
      <div className="buttons">
        <button className="primary" disabled={busy}>Save websites</button>
        <button type="button" onClick={onCancel}>Cancel</button>
      </div>
    </form>
  );
}

function CreateKey({ tenantId, onCancel, onCreated }: {
  tenantId: string; onCancel: () => void; onCreated: (key: CreatedApiKey) => void;
}) {
  const [name, setName] = useState('');
  const [type, setType] = useState('public');
  const [websites, setWebsites] = useState('');
  const { busy, error, run } = useAction();
  const submit = (e: FormEvent) => {
    e.preventDefault();
    void run(async () => onCreated(await api.createKey(tenantId,
      type === 'public' ? { name: name.trim(), type, allowedOrigins: websitesOf(websites) } : { name: name.trim(), type })));
  };
  return (
    <form className="panel" onSubmit={submit}>
      <h2>New key</h2>
      <fieldset>
        <legend>Where will it be used?</legend>
        <label><input type="radio" name="type" checked={type === 'public'} onChange={() => setType('public')} />
          <span>On a website, in the chat widget <small>A public key. Visitors can ask about every document of this client.</small></span></label>
        <label><input type="radio" name="type" checked={type === 'secret'} onChange={() => setType('secret')} />
          <span>On the client's server <small>A secret key. It can also upload and delete documents.</small></span></label>
      </fieldset>
      <Field label="Name" hint="For you, to tell keys apart.">
        {(id) => <input id={id} autoFocus required pattern=".*\S.*" value={name} onChange={(e) => setName(e.target.value)} />}
      </Field>
      {type === 'public' && <Websites value={websites} onChange={setWebsites} />}
      <ErrorText>{error}</ErrorText>
      <div className="buttons">
        <button className="primary" disabled={busy}>Create key</button>
        <button type="button" onClick={onCancel}>Cancel</button>
      </div>
    </form>
  );
}

// The server keeps only a hash of the key, so this is the one time it can be shown.
function NewKey({ created, onClose }: { created: CreatedApiKey; onClose: () => void }) {
  return (
    <div className="panel" role="status">
      <h2>Key "{created.name}" is ready</h2>
      <p>Copy it now. It is shown only this once.</p>
      <Copyable label="Key" text={created.key} />
      {created.type === 'public' && (
        <Copyable label="Tag for the website" text={`<script src="${WIDGET_URL}" data-key="${created.key}" data-api="${API_URL}"></script>`} />
      )}
      <button onClick={onClose}>I've copied it</button>
    </div>
  );
}
