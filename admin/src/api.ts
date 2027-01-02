// Every call to the server. The login is a cookie the browser adds by itself; no token or key is kept in this app.

export interface Settings { languageProfiles: string[]; defaultDailyTokens: number; clientKeys: boolean }
export interface Tenant { id: string; name: string; languageProfile: string; dailyTokenQuota: number | null; createdAt: string }
export interface ApiKey {
  id: string; name: string; prefix: string; type: 'secret' | 'public'; allowedOrigins: string[];
  createdAt: string; lastUsedAt: string | null; revokedAt: string | null;
}
export interface CreatedApiKey { id: string; name: string; type: 'secret' | 'public'; key: string }
export interface SavedKey { savedAt: string }

export class ApiError extends Error {
  constructor(readonly status: number, message: string) {
    super(message);
  }
}

let onLoggedOut = () => {};
/** what to do when the server says the session is over */
export function whenLoggedOut(action: () => void) {
  onLoggedOut = action;
}

async function call<T>(method: string, path: string, body?: unknown): Promise<T> {
  let response: Response;
  try {
    response = await fetch('/admin' + path, {
      method,
      // X-Admin-App: the server takes the cookie only together with it (AdminTokenFilter)
      headers: { 'X-Admin-App': '1', ...(body !== undefined && { 'Content-Type': 'application/json' }) },
      body: body === undefined ? undefined : JSON.stringify(body),
    });
  } catch {
    throw new ApiError(0, "The server can't be reached. Is the API running?");
  }
  if (!response.ok) {
    if (response.status === 401 && path !== '/session') onLoggedOut();
    throw new ApiError(response.status, await reason(response));
  }
  return (response.status === 204 ? undefined : await response.json()) as T;
}

// the server explains most refusals in "detail"
async function reason(response: Response): Promise<string> {
  const problem = await response.json().catch(() => null);
  if (typeof problem?.detail === 'string') return problem.detail;
  // Vite answers 500 without a body when nothing listens on the API's port
  if (response.status >= 500) return "The server didn't answer properly. Is the API running?";
  return `The server refused this (HTTP ${response.status}).`;
}

const tenant = (id: string) => `/tenants/${encodeURIComponent(id)}`;
const key = (id: string, keyId: string) => `${tenant(id)}/api-keys/${encodeURIComponent(keyId)}`;

export const api = {
  login: (token: string) => call<void>('POST', '/session', { token }),
  session: () => call<void>('GET', '/session'),
  logout: () => call<void>('DELETE', '/session'),
  settings: () => call<Settings>('GET', '/settings'),

  tenants: () => call<Tenant[]>('GET', '/tenants'),
  createTenant: (name: string, languageProfile: string) => call<Tenant>('POST', '/tenants', { name, languageProfile }),
  setQuota: (id: string, dailyTokens: number) => call<Tenant>('PUT', `${tenant(id)}/quota`, { dailyTokens }),
  resetQuota: (id: string) => call<Tenant>('DELETE', `${tenant(id)}/quota`),

  keys: (id: string) => call<ApiKey[]>('GET', `${tenant(id)}/api-keys`),
  createKey: (id: string, request: { name: string; type: string; allowedOrigins?: string[] }) =>
    call<CreatedApiKey>('POST', `${tenant(id)}/api-keys`, request),
  setWebsites: (id: string, keyId: string, allowedOrigins: string[]) =>
    call<ApiKey>('PUT', `${key(id, keyId)}/allowed-origins`, { allowedOrigins }),
  revokeKey: (id: string, keyId: string) => call<void>('POST', `${key(id, keyId)}/revoke`),

  /** null: the client has no key of its own */
  providerKey: (id: string) =>
    call<SavedKey>('GET', `${tenant(id)}/provider-key`).catch((e: unknown) => {
      if (e instanceof ApiError && e.status === 404) return null;
      throw e;
    }),
  saveProviderKey: (id: string, value: string) => call<SavedKey>('PUT', `${tenant(id)}/provider-key`, { key: value }),
  removeProviderKey: (id: string) => call<void>('DELETE', `${tenant(id)}/provider-key`),
};
