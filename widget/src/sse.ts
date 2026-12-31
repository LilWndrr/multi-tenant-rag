export interface ServerEvent {
  event: string;
  data: string;
}

// Reads server-sent events from a fetch response. The browser's own EventSource can't send a POST or a key.
// The network cuts the stream anywhere, even inside a letter, so an event is handed over only at its empty line.
export async function* readEvents(body: ReadableStream<Uint8Array>): AsyncGenerator<ServerEvent> {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  let event = '';
  let data: string[] = [];
  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) return; // an event without its empty line is incomplete and is dropped
      buffer += decoder.decode(value, { stream: true });
      // a \r at the very end may be the first half of \r\n: it waits for the next piece
      const lines = buffer.split(/\r\n|\n|\r(?!$)/);
      buffer = lines.pop() ?? '';
      for (const line of lines) {
        if (line === '') {
          if (data.length > 0) yield { event: event || 'message', data: data.join('\n') };
          event = '';
          data = [];
          continue;
        }
        const colon = line.indexOf(':');
        const field = colon < 0 ? line : line.slice(0, colon);
        const content = colon < 0 ? '' : line.slice(colon + 1).replace(/^ /, '');
        if (field === 'event') event = content;
        if (field === 'data') data.push(content);
      }
    }
  } finally {
    // also when the caller stops early: tells the server nobody is listening
    await reader.cancel().catch(() => {});
  }
}
