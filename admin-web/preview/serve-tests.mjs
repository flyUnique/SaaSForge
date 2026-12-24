import { resolve } from 'node:path';
import { build, preview } from 'vite';

// Keep test assets and mock sessions separate from both the admin build and the live prototype.
const outDir = 'node_modules/.cache/prototype-dist';
const input = ['prototype-hub', 'consent', 'attachment'].map((name) => resolve('preview', name + '.html'));
await build({
  logLevel: 'warn',
  build: { outDir, emptyOutDir: true, assetsInlineLimit: 0, rollupOptions: { input } }
});

// The prototype must never forward a missing mock handler to the development API proxy.
await preview({
  configFile: false,
  build: { outDir },
  preview: { host: '127.0.0.1', port: 15174, strictPort: true }
});
