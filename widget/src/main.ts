import { textsFor } from './texts';
import { mount } from './widget';

// <script src="https://.../widget.js" data-key="pk_..."></script>
// data-api: the API's address, when it isn't the one this script came from
// data-lang: en or tr, when the page's own <html lang> isn't right
const tag = document.currentScript; // only set while the script first runs, so it is read here
const key = tag?.dataset.key?.trim() ?? '';

if (!(tag instanceof HTMLScriptElement) || !key.startsWith('pk_')) {
  // a secret key (rk_) would be readable by every visitor, so it is refused here too
  console.error('[chat widget] The script tag needs data-key with a public key (pk_...). The chat was not added.');
} else {
  const api = (tag.dataset.api ?? new URL(tag.src).origin).replace(/\/+$/, '');
  const start = () => mount({ api, key, texts: textsFor(tag.dataset.lang ?? document.documentElement.lang) });
  if (document.body) start();
  else document.addEventListener('DOMContentLoaded', start); // the tag is in <head>
}
