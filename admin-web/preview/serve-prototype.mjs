import { resolve } from 'node:path';
import { build, preview } from 'vite';

// A regression run must not replace assets being used by a manual session.
const testing = process.argv.includes('--test');
const port = testing ? 15174 : Number(process.env.PROTOTYPE_PORT || 15173);
const outDir = testing ? 'node_modules/.cache/prototype-dist' : 'node_modules/.cache/prototype-live';
const input = ['prototype-hub', 'consent', 'attachment', 'signing'].map((name) => resolve('preview', name + '.html'));
await build({
  logLevel: 'warn',
  build: { outDir, emptyOutDir: true, assetsInlineLimit: 0, rollupOptions: { input } }
});

// The prototype must never forward a missing mock handler to the development API proxy.
const entry = '/preview/prototype-hub.html';
await preview({
  configFile: false,
  plugins: [
    {
      name: 'prototype-entry',
      configurePreviewServer({ middlewares }) {
        middlewares.use((request, response, next) => {
          if (request.url !== '/') return next();
          response.writeHead(302, { Location: entry });
          response.end();
        });
      }
    }
  ],
  build: { outDir },
  preview: { host: '127.0.0.1', port, strictPort: true }
});
console.log(`SaaSForge   http://127.0.0.1:${port}${entry}`);
