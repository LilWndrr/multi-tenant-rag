import { expect, test } from 'vitest';
import { renderAnswer } from '../src/render';

function html(text: string): string {
  const out = document.createElement('div');
  out.append(
    renderAnswer(text, (number) => {
      if (number > 2) return null;
      const button = document.createElement('button');
      button.textContent = String(number);
      return button;
    }),
  );
  return out.innerHTML;
}

test('markup in an answer is shown, never run', () => {
  expect(html('<img src=x onerror=alert(1)> **<b>x</b>** `<i>`')).toBe(
    '&lt;img src=x onerror=alert(1)&gt; <strong>&lt;b&gt;x&lt;/b&gt;</strong> <code>&lt;i&gt;</code>',
  );
});

test('numbers with a source become buttons, others stay text', () => {
  expect(html('a [1][2], b [1, 2], c [9].')).toBe(
    'a <button>1</button><button>2</button>, b <button>1</button><button>2</button>, c [9].',
  );
  expect(html('**a [1]**')).toBe('<strong>a <button>1</button></strong>');
});

test('code is kept as written, also while its end has not arrived', () => {
  expect(html('`a[1]`')).toBe('<code>a[1]</code>');
  expect(html('x\n```yaml\na: [1]\n```\ny')).toBe('x<pre>a: [1]</pre>y');
  expect(html('```yaml\na: **b')).toBe('<pre>a: **b</pre>');
  expect(html('half **bold')).toBe('half **bold');
});
