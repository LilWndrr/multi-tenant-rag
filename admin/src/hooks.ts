import { useCallback, useEffect, useState, useSyncExternalStore } from 'react';

export const messageOf = (e: unknown) => (e instanceof Error ? e.message : String(e));

/** Loads data when the page opens; reload() fetches it again and keeps the old data on screen meanwhile. */
export function useLoad<T>(load: () => Promise<T>, key = '') {
  const [state, setState] = useState<{ data?: T; error?: string; key: string }>({ key });
  const [round, setRound] = useState(0);
  useEffect(() => {
    let current = true; // an answer that arrives after the page changed is dropped
    load().then(
      (data) => current && setState({ data, key }),
      (e: unknown) => current && setState((old) => ({ ...old, key, error: messageOf(e) })),
    );
    return () => {
      current = false;
    };
    // load is a new function on every render; key says when it really is another request
  }, [key, round]);
  const reload = useCallback(() => setRound((n) => n + 1), []);
  return state.key === key ? { data: state.data, error: state.error, reload } : { reload };
}

/** One button or form: runs the action once at a time and keeps its error. */
export function useAction() {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const run = async (action: () => Promise<void>) => {
    if (busy) return;
    setBusy(true);
    setError(undefined);
    try {
      await action();
    } catch (e) {
      setError(messageOf(e));
    } finally {
      setBusy(false);
    }
  };
  return { busy, error, run };
}

const subscribe = (changed: () => void) => {
  window.addEventListener('hashchange', changed);
  return () => window.removeEventListener('hashchange', changed);
};

/** The page, from the address after #: ["clients", "<id>", "keys"]. The server never needs to know these addresses. */
export function useRoute(): string[] {
  const hash = useSyncExternalStore(subscribe, () => window.location.hash);
  return hash.replace(/^#\/?/, '').split('/').filter(Boolean);
}
