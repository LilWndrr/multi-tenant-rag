import { readEvents } from './sse';

export interface Citation {
  number: number; // the [n] in the answer
  document: string;
  heading: string | null;
  snippet: string;
}

// unreachable: no reply the page may read. refused: the key doesn't work here. limited: too many questions.
// unfinished: anything after that.
export type Problem = 'unreachable' | 'refused' | 'limited' | 'unfinished';

export class ChatError extends Error {
  // waitSeconds: only for limited, when the next question is allowed
  constructor(
    readonly problem: Problem,
    readonly waitSeconds = 0,
  ) {
    super(problem);
  }
}

export interface Connection {
  api: string;
  key: string;
}

// Asks one question. onToken gets the answer piece by piece; the result is the sources it cited.
export async function ask(
  { api, key }: Connection,
  question: string,
  onToken: (text: string) => void,
): Promise<Citation[]> {
  let response: Response;
  try {
    response = await fetch(`${api}/v1/chat`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${key}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ question }),
      credentials: 'omit',
    });
  } catch {
    // The browser hides a refusal (401, 403) from a page on another address, so it looks like a lost connection.
    // The visitor can't fix that, but whoever added the widget can.
    console.error(
      `[chat widget] No readable reply from ${api}. If the server is running, check that data-key is a valid ` +
        `public key and that ${location.origin} is one of its allowed websites.`,
    );
    throw new ChatError('unreachable');
  }
  if (response.status === 401 || response.status === 403) throw new ChatError('refused');
  if (response.status === 429) throw new ChatError('limited', Number(response.headers.get('Retry-After')) || 60);
  if (!response.ok || !response.body) throw new ChatError('unfinished');

  try {
    for await (const { event, data } of readEvents(response.body)) {
      if (event === 'token') onToken(JSON.parse(data).text);
      if (event === 'citations') {
        const { citations } = JSON.parse(data) as { citations: Citation[] };
        // Markdown files can give a heading an id, "Probes {#probes}", which means nothing to a reader
        return citations.map((c) => ({ ...c, heading: c.heading?.replace(/\s*\{#[^}]*}/g, '') ?? null }));
      }
      if (event === 'error') break;
    }
  } catch {
    // the connection broke in the middle
  }
  throw new ChatError('unfinished'); // the citations always come last: without them the answer isn't complete
}
