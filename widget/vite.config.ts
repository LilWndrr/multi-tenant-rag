import type { Plugin } from 'vite';
import { defineConfig } from 'vitest/config';

// A page that isn't UTF-8 reads our script in its own character set, which would garble "ı" and "ş".
const asciiOnly: Plugin = {
  name: 'ascii-only',
  generateBundle(_, bundle) {
    for (const file of Object.values(bundle)) {
      if (file.type !== 'chunk') continue;
      file.code = file.code.replace(/[^\x00-\x7f]/g, (c) => '\\u' + c.charCodeAt(0).toString(16).padStart(4, '0'));
    }
  },
};

// One classic script with everything in it, styles included, so a client's page needs a single <script> tag.
// public/index.html is the test page; it is copied next to widget.js as it is.
export default defineConfig({
  plugins: [asciiOnly],
  build: {
    target: 'es2022',
    lib: { entry: 'src/main.ts', formats: ['iife'], name: 'RagWidget', fileName: () => 'widget.js' },
  },
  test: { environment: 'jsdom', include: ['test/**/*.test.ts'] },
});
