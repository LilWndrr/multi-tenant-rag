import { useId, useState, type ReactNode } from 'react';
import { useAction } from './hooks';

const day = new Intl.DateTimeFormat('en-GB', { day: 'numeric', month: 'short', year: 'numeric' });
const dayAndTime = new Intl.DateTimeFormat('en-GB', { dateStyle: 'medium', timeStyle: 'short' });
export const formatDay = (iso: string) => day.format(new Date(iso));
export const formatTime = (iso: string) => dayAndTime.format(new Date(iso));
export const formatNumber = (n: number) => n.toLocaleString('en-GB');

const languages = new Intl.DisplayNames('en', { type: 'language' });
export const languageName = (profile: string) => languages.of(profile) ?? profile;

export function Field({ label, hint, children }: { label: string; hint?: ReactNode; children: (id: string) => ReactNode }) {
  const id = useId();
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      {children(id)}
      {hint && <p className="hint">{hint}</p>}
    </div>
  );
}

export function ErrorText({ children }: { children?: string }) {
  return children ? <p role="alert" className="error">{children}</p> : null;
}

/** Shows a page's data, or why there is none yet. */
export function Loaded<T>({ from, children }: { from: { data?: T; error?: string }; children: (data: T) => ReactNode }) {
  return (
    <>
      <ErrorText>{from.error}</ErrorText>
      {from.data !== undefined ? children(from.data) : !from.error && <p className="muted">Loading…</p>}
    </>
  );
}

/** A button for something that can't be undone: the first click only asks. */
export function ConfirmButton({ label, question, confirm, onConfirm }: {
  label: string; question: string; confirm: string; onConfirm: () => Promise<void>;
}) {
  const [asking, setAsking] = useState(false);
  const { busy, error, run } = useAction();
  if (!asking) return <button className="quiet danger" onClick={() => setAsking(true)}>{label}</button>;
  return (
    <div className="confirm">
      <p>{question}</p>
      <ErrorText>{error}</ErrorText>
      <div className="buttons">
        <button autoFocus onClick={() => setAsking(false)}>Cancel</button>
        <button className="danger filled" disabled={busy} onClick={() => run(onConfirm)}>{confirm}</button>
      </div>
    </div>
  );
}

export function Copyable({ label, text }: { label: string; text: string }) {
  const [result, setResult] = useState('Copy');
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(text);
      setResult('Copied');
    } catch {
      setResult('Select and copy it');
    }
  };
  return (
    <div className="copyable">
      <span className="copy-label">{label}</span>
      <code>{text}</code>
      <button onClick={copy} aria-label={`Copy ${label.toLowerCase()}`}>{result}</button>
    </div>
  );
}
