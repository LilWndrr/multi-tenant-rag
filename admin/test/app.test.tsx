import { cleanup, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../src/App';

// A small stand-in for the API: it keeps clients and keys in memory and writes down every request.
let server: { loggedIn: boolean; tenants: any[]; keys: any[]; providerKey: string | null; clientKeys: boolean; requests: any[] };
const now = '2027-01-02T10:00:00Z';

function answer(method: string, path: string, body: any): [number, unknown?] {
  if (path === '/admin/session' && method === 'POST') {
    server.loggedIn = body.token === 'right-token';
    return server.loggedIn ? [204] : [401];
  }
  if (!server.loggedIn) return [401];
  if (path === '/admin/session') { if (method === 'DELETE') server.loggedIn = false; return [204]; }
  if (path === '/admin/settings') return [200, { languageProfiles: ['en', 'tr'], defaultDailyTokens: 1000000, clientKeys: server.clientKeys }];
  if (path === '/admin/tenants') {
    if (method === 'GET') return [200, server.tenants];
    if (server.tenants.some((t) => t.name === body.name)) return [409, { detail: 'Tenant name already exists' }];
    const tenant = { id: 't' + (server.tenants.length + 1), dailyTokenQuota: null, createdAt: now, ...body };
    server.tenants.push(tenant);
    return [201, tenant];
  }
  if (path.endsWith('/quota')) {
    server.tenants[0].dailyTokenQuota = method === 'PUT' ? body.dailyTokens : null;
    return [200, server.tenants[0]];
  }
  if (path.endsWith('/provider-key')) {
    if (method === 'PUT' && body.key === 'bad') return [400, { detail: 'OpenRouter does not accept this key for model calls.' }];
    if (method !== 'GET') server.providerKey = method === 'PUT' ? now : null;
    return server.providerKey ? [200, { savedAt: server.providerKey }] : [method === 'DELETE' ? 204 : 404];
  }
  if (path.endsWith('/revoke')) { server.keys.find((k) => path.includes(k.id)).revokedAt = now; return [204]; }
  if (path.endsWith('/allowed-origins')) { server.keys[0].allowedOrigins = body.allowedOrigins; return [200, server.keys[0]]; }
  if (method === 'GET') return [200, server.keys];
  const key = { id: 'k' + (server.keys.length + 1), prefix: 'pk_abc', allowedOrigins: [], createdAt: now, lastUsedAt: null, revokedAt: null, ...body };
  server.keys.push(key);
  return [201, { ...key, key: 'pk_full-value' }];
}

beforeEach(() => {
  server = {
    loggedIn: true, keys: [], providerKey: null, clientKeys: true, requests: [],
    tenants: [{ id: 't1', name: 'Acme', languageProfile: 'tr', dailyTokenQuota: null, createdAt: now }],
  };
  window.location.hash = '';
  vi.stubGlobal('fetch', async (path: string, init: RequestInit) => {
    const body = init.body ? JSON.parse(init.body as string) : undefined;
    server.requests.push({ method: init.method, path, body, headers: init.headers });
    const [status, result] = answer(init.method!, path, body);
    return new Response(result === undefined ? null : JSON.stringify(result), { status });
  });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const open = (hash: string) => { window.location.hash = hash; render(<App />); return userEvent.setup(); };
const button = (name: string) => screen.findByRole('button', { name });

test('logging in, with a wrong token first; the token stays nowhere', async () => {
  server.loggedIn = false;
  const user = open('');
  const field = await screen.findByLabelText('Admin token');
  await user.type(field, 'wrong{Enter}');
  expect((await screen.findByRole('alert')).textContent).toBe('This is not the admin token.');
  await user.clear(field);
  await user.type(field, 'right-token{Enter}');
  await screen.findByRole('link', { name: 'Acme' });
  expect(localStorage.length + sessionStorage.length).toBe(0);
  expect(server.requests.every((r) => r.headers['X-Admin-App'])).toBe(true);

  await user.click(await button('Log out'));
  await screen.findByLabelText('Admin token');
});

test('a session that ended on the server leads back to the login', async () => {
  const user = open('#/clients/t1/settings');
  const save = await button('Save limit');
  server.loggedIn = false;
  await user.click(save);
  await screen.findByLabelText('Admin token');
});

test('creating a client opens it; a name that exists is explained', async () => {
  const user = open('');
  await user.click(await button('New client'));
  const name = screen.getByLabelText('Name');
  await user.type(name, 'Acme');
  await user.click(await button('Create client'));
  expect((await screen.findByRole('alert')).textContent).toBe('Tenant name already exists');

  await user.clear(name);
  await user.type(name, ' Borealis ');
  await user.selectOptions(screen.getByLabelText('Language of its documents'), 'Turkish');
  await user.click(await button('Create client'));
  await screen.findByRole('heading', { name: 'Borealis' });
  expect(server.tenants[1]).toMatchObject({ name: 'Borealis', languageProfile: 'tr' });
});

test('a public key: shown once with its tag, websites edited, then revoked after a question', async () => {
  const user = open('#/clients/t1');
  await user.click(await button('New key'));
  await user.type(screen.getByLabelText('Name'), 'site');
  await user.type(screen.getByLabelText('Websites it works on'), 'https://a.com{Enter}https://b.com');
  await user.click(await button('Create key'));

  const shown = await screen.findByRole('status');
  expect(shown.textContent).toContain('<script src="http://localhost:5174/widget.js" data-key="pk_full-value"');
  await user.click(await button("I've copied it"));
  expect(document.body.textContent).not.toContain('pk_full-value');

  await user.click(await button('Edit websites'));
  const websites = screen.getByLabelText('Websites it works on');
  await user.clear(websites);
  await user.type(websites, 'https://c.com');
  await user.click(await button('Save websites'));
  await screen.findByText('Works on https://c.com');

  await user.click(await button('Revoke'));
  expect(server.keys[0].revokedAt).toBeNull();
  await user.click(await button('Revoke key'));
  await waitFor(() => expect(within(screen.getByRole('listitem')).queryAllByRole('button')).toHaveLength(0));
  expect(server.keys[0].revokedAt).toBe(now);
});

test('a secret key is created without websites and without a tag', async () => {
  const user = open('#/clients/t1/keys');
  await user.click(await button('New key'));
  await user.click(screen.getByRole('radio', { name: /client's server/ }));
  await user.type(screen.getByLabelText('Name'), 'backend');
  await user.click(await button('Create key'));
  expect((await screen.findByRole('status')).textContent).not.toContain('<script');
  expect(server.requests.find((r) => r.method === 'POST')!.body).toEqual({ name: 'backend', type: 'secret' });
});

test('the daily limit is saved and set back to the default', async () => {
  const user = open('#/clients/t1/settings');
  const tokens = await screen.findByLabelText('Answer tokens a day');
  await user.clear(tokens);
  await user.type(tokens, '5000');
  await user.click(await button('Save limit'));
  await user.click(await button('Use the default'));
  await screen.findByText('Uses the default now');
  expect(server.requests.filter((r) => r.path.endsWith('/quota')).map((r) => r.body?.dailyTokens)).toEqual([5000, undefined]);
  expect((screen.getByLabelText('Answer tokens a day') as HTMLInputElement).value).toBe('1000000');
});

test("a client's own OpenRouter key: refused, saved, never shown, removed", async () => {
  const user = open('#/clients/t1/settings');
  const field = await screen.findByLabelText('OpenRouter key');
  await user.type(field, 'bad');
  await user.click(await button('Save key'));
  expect((await screen.findByRole('alert')).textContent).toContain('does not accept this key');
  await user.clear(field);
  await user.type(field, 'sk-or-good');
  await user.click(await button('Save key'));
  await screen.findByText(/The client pays with its own key/);
  expect((screen.getByLabelText('New key') as HTMLInputElement).value).toBe('');

  await user.click(await button('Remove key'));
  await user.click(await button('Remove key'));
  await screen.findByText('The platform pays for this client.');
});

test('without a master key the page says what to set instead of offering the form', async () => {
  server.clientKeys = false;
  open('#/clients/t1/settings');
  await screen.findByText('CLIENT_KEYS_MASTER_KEY');
  expect(screen.queryByLabelText('OpenRouter key')).toBeNull();
});
