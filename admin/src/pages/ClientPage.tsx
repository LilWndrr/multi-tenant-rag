import { api } from '../api';
import { useLoad } from '../hooks';
import { formatDay, languageName, Loaded } from '../ui';
import { KeysTab } from './KeysTab';
import { SettingsTab } from './SettingsTab';

const TABS = [['keys', 'Keys'], ['settings', 'Settings']] as const;

export function ClientPage({ id, tab = 'keys' }: { id: string; tab?: string }) {
  const loaded = useLoad(() => Promise.all([api.tenants(), api.settings()]));
  return (
    <Loaded from={loaded}>
      {([tenants, settings]) => {
        const tenant = tenants.find((t) => t.id === id);
        if (!tenant) return <p>This client doesn't exist. <a href="#/">All clients</a></p>;
        return (
          <>
            <a className="back" href="#/">All clients</a>
            <h1>{tenant.name}</h1>
            <p className="muted">
              {languageName(tenant.languageProfile)}, since {formatDay(tenant.createdAt)}. ID <code>{tenant.id}</code>
            </p>
            <nav className="tabs">
              {TABS.map(([name, label]) => (
                <a key={name} href={`#/clients/${id}/${name}`} aria-current={name === tab ? 'page' : undefined}>{label}</a>
              ))}
            </nav>
            {tab === 'settings'
              ? <SettingsTab tenant={tenant} settings={settings} onChange={loaded.reload} />
              : <KeysTab tenantId={id} />}
          </>
        );
      }}
    </Loaded>
  );
}
