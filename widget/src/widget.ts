import { ask, ChatError, type Citation, type Connection } from './chat';
import { renderAnswer } from './render';
import type { Texts } from './texts';
import css from './widget.css?inline';

const HOST = 'rag-chat-widget';
const MAX_QUESTION_LENGTH = 2000; // the API refuses longer ones
const LONGEST_SHORT_WAIT = 120; // seconds

type Options = Connection & { texts: Texts & { language: string } };

function element<K extends keyof HTMLElementTagNameMap>(
  tag: K,
  className = '',
  text = '',
): HTMLElementTagNameMap[K] {
  const created = document.createElement(tag);
  created.className = className;
  created.textContent = text;
  return created;
}

function button(className: string, text: string, onClick: () => void): HTMLButtonElement {
  const created = element('button', className, text);
  created.type = 'button';
  created.addEventListener('click', onClick);
  return created;
}

// Adds the chat to the page. It lives in a Shadow DOM: the page's styles don't reach in and ours don't leak out.
export function mount(options: Options): void {
  if (document.querySelector(HOST)) return; // the tag is on the page twice
  const { texts } = options;

  const host = document.createElement(HOST);
  host.lang = texts.language;
  const root = host.attachShadow({ mode: 'open' });
  // unlike a <style> element, this also works on sites whose security policy forbids inline styles
  const sheet = new CSSStyleSheet();
  sheet.replaceSync(css);
  root.adoptedStyleSheets = [sheet];

  const launcher = button('launcher', texts.title, () => setOpen(true));
  launcher.setAttribute('aria-label', texts.open);

  const panel = element('section', 'panel');
  panel.hidden = true;
  panel.setAttribute('role', 'dialog');
  panel.setAttribute('aria-label', texts.title);

  const header = element('header');
  const close = button('close', '×', () => setOpen(false));
  close.setAttribute('aria-label', texts.close);
  header.append(element('h2', '', texts.title), close);

  const messages = element('div', 'messages');
  messages.setAttribute('role', 'log');
  messages.tabIndex = 0; // scrolls with the keyboard
  messages.append(element('p', 'welcome', texts.welcome));

  // One passage at a time, between the messages and the input: opening it doesn't move the text being read
  const passage = element('div', 'passage');
  passage.hidden = true;
  const passageText = element('div', 'passage-text');
  passageText.setAttribute('aria-live', 'polite');
  const closeSource = button('close', '×', closePassage);
  closeSource.setAttribute('aria-label', texts.closeSource);
  passage.append(passageText, closeSource);

  const form = element('form');
  const input = element('textarea');
  input.rows = 2;
  input.maxLength = MAX_QUESTION_LENGTH;
  input.placeholder = texts.placeholder;
  input.setAttribute('aria-label', texts.placeholder);
  const send = element('button', 'send', texts.send);
  send.type = 'submit';
  form.append(input, send);

  panel.append(header, messages, passage, form, element('p', 'notice', texts.notice));
  root.append(panel, launcher);

  function setOpen(open: boolean): void {
    panel.hidden = !open;
    launcher.hidden = open;
    (open ? input : launcher).focus();
  }

  form.addEventListener('submit', (event) => {
    event.preventDefault();
    const question = input.value.trim();
    if (question === '' || send.disabled) return;
    input.value = '';
    closePassage();
    messages.append(element('p', 'question', question));
    void answer(question);
  });

  input.addEventListener('keydown', (event) => {
    // isComposing: Enter is choosing a suggestion of an input method, not sending
    if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
      event.preventDefault();
      form.requestSubmit();
    }
  });
  panel.addEventListener('keydown', (event) => {
    if (event.key === 'Escape') setOpen(false);
  });
  // the page can't see that typing happens in a text field here, so its own shortcuts ("/" for search) would fire
  for (const type of ['keydown', 'keypress', 'keyup']) {
    root.addEventListener(type, (event) => event.stopPropagation());
  }

  async function answer(question: string): Promise<void> {
    const message = element('div', 'answer');
    const body = element('div', 'text searching', texts.searching);
    message.append(body);
    message.setAttribute('aria-busy', 'true'); // screen readers wait for the whole answer
    messages.append(message);
    messages.scrollTop = messages.scrollHeight;
    send.disabled = true;

    let text = '';
    try {
      const citations = await ask(options, question, (token) => {
        text += token;
        keepAtBottom(() => {
          body.classList.remove('searching');
          body.replaceChildren(renderAnswer(text, () => null));
        });
      });
      keepAtBottom(() => showSources(message, body, text, citations));
    } catch (error) {
      const problem = error instanceof ChatError ? error.problem : 'unfinished';
      keepAtBottom(() => {
        if (text === '') body.remove(); // what has arrived stays readable
        const wait = error instanceof ChatError ? error.waitSeconds : 0;
        const forToday = wait > LONGEST_SHORT_WAIT; // the daily limit, not too many questions at once
        const explanation =
          problem !== 'limited' ? texts[problem]
          : forToday ? texts.limitedToday(Math.ceil(wait / 3600))
          : texts.limited(wait);
        const line = element('p', 'problem', explanation);
        if (problem !== 'refused' && !forToday) {
          line.append(
            ' ',
            button('retry', texts.retry, () => {
              if (send.disabled) return; // another question is being answered
              message.remove();
              input.focus();
              void answer(question);
            }),
          );
        }
        message.append(line);
      });
    } finally {
      message.removeAttribute('aria-busy');
      send.disabled = false;
    }
  }

  // follows the answer as it grows, unless the visitor scrolled up to read something
  function keepAtBottom(change: () => void): void {
    const atBottom = messages.scrollHeight - messages.scrollTop - messages.clientHeight < 40;
    change();
    if (atBottom) messages.scrollTop = messages.scrollHeight;
  }

  // The [n] in the text and the list under it open the same passage
  function showSources(message: HTMLElement, body: HTMLElement, text: string, citations: Citation[]): void {
    const buttons = new Map<HTMLButtonElement, Citation>();

    function sourceButton(className: string, label: string, citation: Citation): HTMLButtonElement {
      const created = button(className, label, () => {
        const opening = created.getAttribute('aria-expanded') === 'false';
        closePassage();
        if (!opening) return;
        for (const [other, its] of buttons) other.setAttribute('aria-expanded', String(its === citation));
        passageText.replaceChildren(
          element('strong', '', citation.document),
          ...(citation.heading ? [element('span', 'heading', citation.heading)] : []),
          element('p', '', citation.snippet),
        );
        passage.hidden = false;
        created.scrollIntoView?.({ block: 'nearest' }); // the passage takes some of the space the messages had
      });
      created.setAttribute('aria-expanded', 'false');
      buttons.set(created, citation);
      return created;
    }

    body.replaceChildren(
      renderAnswer(text, (number) => {
        const citation = citations.find((c) => c.number === number);
        if (!citation) return null;
        const marker = sourceButton('marker', String(number), citation);
        marker.setAttribute('aria-label', texts.source(number));
        return marker;
      }),
    );
    if (citations.length === 0) return;

    const list = element('ul', 'sources');
    list.setAttribute('aria-label', texts.sources);
    for (const citation of [...citations].sort((a, b) => a.number - b.number)) {
      // several passages often come from one document; the innermost heading tells them apart
      const section = citation.heading?.split(' > ').at(-1);
      const label = `${citation.number}. ${citation.document}${section ? ` (${section})` : ''}`;
      const item = element('li');
      item.append(sourceButton('source', label, citation));
      list.append(item);
    }
    message.append(list);
  }

  function closePassage(): void {
    passage.hidden = true;
    for (const open of messages.querySelectorAll('[aria-expanded="true"]')) open.setAttribute('aria-expanded', 'false');
  }

  document.body.append(host);
}
