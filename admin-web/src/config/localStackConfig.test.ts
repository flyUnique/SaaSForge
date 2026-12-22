import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, describe, expect, it } from 'vitest';
import { UserConfig, UserConfigExport } from 'vite';
import viteConfig from '../../vite.config';

async function resolveConfig() {
  const exported: UserConfigExport = viteConfig;
  const config: UserConfig = typeof exported === 'function'
    ? await exported({ command: 'serve', mode: 'development' })
    : await exported;
  return { config };
}

const originalEnvironment = { ...process.env };
const directories: string[] = [];
afterEach(() => {
  for (const key of Object.keys(process.env)) {
    if (!(key in originalEnvironment)) delete process.env[key];
  }
  Object.assign(process.env, originalEnvironment);
  for (const directory of directories.splice(0)) rmSync(directory, { recursive: true, force: true });
});

async function config(fileContent = '') {
  const directory = mkdtempSync(join(tmpdir(), 'saasforge-vite-'));
  directories.push(directory);
  const file = join(directory, 'local.env');
  writeFileSync(file, fileContent);
  process.env.APP_ENV_FILE = file;
  delete process.env.ADMIN_WEB_PORT;
  delete process.env.SERVER_PORT;
  delete process.env.ADMIN_WEB_HOST;
  delete process.env.ADMIN_WEB_BACKEND_URL;
  return resolveConfig();
}

describe('local stack Vite configuration', () => {
  it('binds the isolated localhost port and refuses fallback ports', async () => {
    const loaded = await config();
    expect(loaded?.config.server?.host).toBe('127.0.0.1');
    expect(loaded?.config.server?.port).toBe(15173);
    expect(loaded?.config.server?.strictPort).toBe(true);
    expect(loaded?.config.server?.proxy?.['/api/v1']).toMatchObject({ target: 'http://127.0.0.1:19080' });
  });
  it('optimizes deferred IM dependencies before the first development navigation', async () => {
    const loaded = await config();
    expect(loaded.config.optimizeDeps?.include).toEqual(expect.arrayContaining([
      '@ag-ui/core', '@ag-ui/core/schemas', '@assistant-ui/react', 'react-markdown', 'remark-gfm'
    ]));
  });
  it('uses the explicitly selected file for frontend and backend ports', async () => {
    const loaded = await config('SERVER_PORT=19280\nADMIN_WEB_PORT=15373\n');
    expect(loaded?.config.server?.port).toBe(15373);
    expect(loaded?.config.server?.proxy?.['/api/v1']).toMatchObject({ target: 'http://127.0.0.1:19280' });
  });
  it('lets explicit environment values override the file', async () => {
    await config('SERVER_PORT=19280\nADMIN_WEB_PORT=15373\n');
    process.env.SERVER_PORT = '19380';
    process.env.ADMIN_WEB_PORT = '15473';
    const loaded = await resolveConfig();
    expect(loaded?.config.server?.port).toBe(15473);
    expect(loaded?.config.server?.proxy?.['/api/v1']).toMatchObject({ target: 'http://127.0.0.1:19380' });
  });
  it('keeps the backend runtime snapshot separate from the selected configuration file', async () => {
    await config('SERVER_PORT=19280\nADMIN_WEB_PORT=15373\n');
    process.env.ENV_FILE = '/missing/backend-runtime-snapshot.env';
    const loaded = await resolveConfig();
    expect(loaded.config.server?.port).toBe(15373);
    expect(loaded.config.server?.proxy?.['/api/v1']).toMatchObject({ target: 'http://127.0.0.1:19280' });
  });
  it('rejects a missing explicitly selected configuration file', async () => {
    await config();
    process.env.APP_ENV_FILE = '/missing/selected-config.env';
    await expect(resolveConfig()).rejects.toThrow('Explicit environment file not found');
  });
  it('requires explicit ports outside the local environment', async () => {
    await config();
    process.env.APP_ENV = 'test';
    await expect(resolveConfig()).rejects.toThrow('SERVER_PORT');
  });
  it('uses an explicitly configured backend URL', async () => {
    const loaded = await config('ADMIN_WEB_BACKEND_URL=https://backend.example.test\n');
    expect(loaded?.config.server?.proxy?.['/api/v1']).toMatchObject({ target: 'https://backend.example.test' });
  });
  it('rejects invalid ports instead of starting elsewhere', async () => {
    await expect(config('ADMIN_WEB_PORT=invalid\n')).rejects.toThrow('ADMIN_WEB_PORT');
  });
});
