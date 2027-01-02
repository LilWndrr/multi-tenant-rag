import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { textsFor } from '../src/texts';
import { mount } from '../src/widget';

const CITATIONS = {
  answered: true,
  citations: [
    { number: 3, document: 'jobs.md', heading: null, snippet: 'A job runs once…' },
    { number: 1, document: 'pods.md', heading: 'Pods {#pods} > Restarts {#restarts}', snippet: 'A <b>pod</b> restarts…' },
  ],
};

let stream: ReadableStreamDefaultController<Uint8Array>;
const fetchMock = vi.fn();

function reply(status = 200): Response {
  return new Response(new ReadableStream<Uint8Array>({ start: (c) => void (stream = c) }), { status });
}
function push(event: string, data: unknown): void {
  stream.enqueue(new TextEncoder().encode(`event:${event}\ndata:${JSON.stringify(data)}\n\n`));
}
function root(): ShadowRoot {
  return document.querySelector('rag-chat-widget')!.shadowRoot!;
}
function find<T extends HTMLElement>(selector: string): T {
  return root().querySelector<T>(selector)!;
}
function submit(question: string): void {
  find<HTMLTextAreaElement>('textarea').value = question;
  find<HTMLFormElement>('form').requestSubmit();
}
const settled = () => vi.waitFor(() => expect(find<HTMLButtonElement>('.send').disabled).toBe(false));

beforeEach(() => {
  vi.stubGlobal('fetch', fetchMock);
  fetchMock.mockReset().mockImplementation(async () => reply());
  mount({ api: 'https://api.test', key: 'pk_x', texts: textsFor('en') });
});
afterEach(() => {
  document.body.replaceChildren();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

test('opens and closes, moving the focus with it', () => {
  expect(find('.panel').hidden).toBe(true);
  find('.launcher').click();
  expect(find('.panel').hidden).toBe(false);
  expect(root().activeElement).toBe(find('textarea'));
  find('textarea').dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
  expect(find('.panel').hidden).toBe(true);
  expect(root().activeElement).toBe(find('.launcher'));
  expect(find('.notice').textContent).toBe("Please don't type personal information.");
});

test('a second tag adds no second chat', () => {
  mount({ api: 'https://api.test', key: 'pk_x', texts: textsFor('en') });
  expect(document.querySelectorAll('rag-chat-widget')).toHaveLength(1);
});

test('streams the answer, then its sources open a passage', async () => {
  submit('  Why?  ');
  const [url, init] = fetchMock.mock.calls[0]!;
  expect(url).toBe('https://api.test/v1/chat');
  expect(init.headers.Authorization).toBe('Bearer pk_x');
  expect(JSON.parse(init.body)).toEqual({ question: 'Why?' });
  expect(find('.text').textContent).toBe('Searching the documents…');

  await vi.waitFor(() => push('token', { text: 'Pods' }));
  await vi.waitFor(() => expect(find('.text').textContent).toBe('Pods'));
  push('token', { text: ' restart [1], jobs do not [3].' });
  push('citations', CITATIONS);
  await settled();

  expect([...root().querySelectorAll('.source')].map((s) => s.textContent)).toEqual([
    '1. pods.md (Restarts)',
    '3. jobs.md',
  ]);
  const [first, second] = [...root().querySelectorAll<HTMLButtonElement>('.marker')];
  const passage = find('.passage');
  expect(passage.hidden).toBe(true);
  first!.click();
  expect(find('.passage-text').textContent).toBe('pods.mdPods > RestartsA <b>pod</b> restarts…');
  expect(first!.getAttribute('aria-expanded')).toBe('true');
  second!.click();
  expect(passage.textContent).toContain('jobs.md');
  expect(first!.getAttribute('aria-expanded')).toBe('false');
  root().querySelectorAll<HTMLButtonElement>('.source')[1]!.click(); // the same source again closes it
  expect(passage.hidden).toBe(true);
});

test('asks one question at a time and keeps what was typed meanwhile', async () => {
  submit('one');
  submit('two');
  expect(fetchMock).toHaveBeenCalledTimes(1);
  expect(find<HTMLTextAreaElement>('textarea').value).toBe('two');
});

test.each(['error event', 'stream ends early'])('%s: keeps the text and offers a retry', async (kind) => {
  submit('Why?');
  await vi.waitFor(() => push('token', { text: 'Half an' }));
  if (kind === 'error event') push('error', { message: 'x' });
  else stream.close();
  await settled();
  expect(find('.text').textContent).toBe('Half an');
  expect(find('.problem').textContent).toBe('The answer could not be finished. Try again');

  find('.retry').click();
  expect(fetchMock).toHaveBeenCalledTimes(2);
  expect(root().querySelectorAll('.question')).toHaveLength(1);
  expect(root().querySelectorAll('.answer')).toHaveLength(1);
});

test('no connection: tells the visitor, and the site owner in the console', async () => {
  const log = vi.spyOn(console, 'error').mockImplementation(() => {});
  fetchMock.mockRejectedValue(new TypeError('Failed to fetch'));
  submit('Why?');
  await settled();
  expect(find('.problem').textContent).toContain("can't be reached");
  expect(log.mock.calls[0]![0]).toContain('allowed websites');
  expect(log.mock.calls[0]![0]).not.toContain('pk_x');
});

test('a refused key offers no retry', async () => {
  fetchMock.mockImplementation(async () => reply(403));
  submit('Why?');
  await settled();
  expect(find('.problem').textContent).toBe("The chat isn't available on this website.");
  expect(root().querySelector('.retry')).toBeNull();
});

test('too many questions: says how long to wait', async () => {
  fetchMock.mockImplementation(async () => new Response(null, { status: 429, headers: { 'Retry-After': '6' } }));
  submit('Why?');
  await settled();
  expect(find('.problem').textContent).toBe('Too many questions right now. Try again in 6 seconds. Try again');
});

test('the daily limit: says about when it opens again, and offers no retry', async () => {
  fetchMock.mockImplementation(async () => new Response(null, { status: 429, headers: { 'Retry-After': '16300' } }));
  submit('Why?');
  await settled();
  expect(find('.problem').textContent).toBe('The chat has reached its limit for today. Try again in about 5 hours.');
  expect(root().querySelector('.retry')).toBeNull();
});

test('the language falls back to English', () => {
  expect(textsFor('tr-TR').send).toBe('Gönder');
  expect(textsFor('de').send).toBe('Send');
  expect(textsFor('').send).toBe('Send');
});
