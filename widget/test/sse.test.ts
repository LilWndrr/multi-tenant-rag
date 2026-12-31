import { expect, test } from 'vitest';
import { readEvents, type ServerEvent } from '../src/sse';

async function read(pieces: Uint8Array[]): Promise<ServerEvent[]> {
  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      for (const piece of pieces) controller.enqueue(piece);
      controller.close();
    },
  });
  const events: ServerEvent[] = [];
  for await (const event of readEvents(stream)) events.push(event);
  return events;
}

const EXPECTED = [
  { event: 'token', data: '{"text":" yağmur"}' },
  { event: 'citations', data: '{}' },
];

test.each(['\n', '\r\n', '\r'])('reads events cut at any byte, lines ending in %j', async (newline) => {
  const text = 'event:token\ndata:{"text":" yağmur"}\n\nevent:citations\ndata:{}\n\n'.replaceAll('\n', newline);
  const bytes = new TextEncoder().encode(text + ':end\n');
  expect(await read([...bytes].map((byte) => Uint8Array.of(byte)))).toEqual(EXPECTED);
  for (let cut = 0; cut <= bytes.length; cut++) {
    expect(await read([bytes.slice(0, cut), bytes.slice(cut)])).toEqual(EXPECTED);
  }
});

test('drops an event that was cut off, joins data lines, ignores comments', async () => {
  const bytes = new TextEncoder().encode(':hi\ndata: a\ndata:b\n\nevent:token\ndata:{"te');
  expect(await read([bytes])).toEqual([{ event: 'message', data: 'a\nb' }]);
});
