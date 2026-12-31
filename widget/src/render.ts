// Turns an answer into page elements. The text comes from a model that read someone's documents, so it is never
// treated as HTML: every piece goes in as text, and only the few elements made here can appear.

const MARKUP = /\n*```[^\n`]*\n([\s\S]*?)(?:```\n*|$)|`([^`\n]+)`|\*\*(.+?)\*\*|\[(\d+(?:\s*,\s*\d+)*)\]/g;

// citation makes the button for a [n], or returns null when no source has that number; the text then stays as it is
export function renderAnswer(text: string, citation: (number: number) => HTMLElement | null): DocumentFragment {
  const out = document.createDocumentFragment();
  let end = 0;
  for (const match of text.matchAll(MARKUP)) {
    out.append(text.slice(end, match.index));
    end = match.index + match[0].length;
    const [whole, block, code, bold, numbers] = match;
    if (block !== undefined) {
      const pre = document.createElement('pre');
      pre.textContent = block.replace(/\n$/, '');
      out.append(pre);
    } else if (code !== undefined) {
      const element = document.createElement('code');
      element.textContent = code;
      out.append(element);
    } else if (bold !== undefined) {
      const element = document.createElement('strong');
      element.append(renderAnswer(bold, citation));
      out.append(element);
    } else {
      const buttons = (numbers ?? '').split(',').map((n) => citation(Number(n)));
      const known = buttons.filter((button) => button !== null);
      out.append(...(known.length > 0 ? known : [whole]));
    }
  }
  out.append(text.slice(end));
  return out;
}
