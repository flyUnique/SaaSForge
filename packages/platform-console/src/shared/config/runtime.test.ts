import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

describe('platform console authentication entrance configuration', () => {
  beforeEach(() => {
    vi.resetModules();
    vi.stubEnv('VITE_AUTH_CLIENT_CODE', '');
    delete process.env.VITE_AUTH_CLIENT_CODE;
    vi.stubEnv('VITE_PLATFORM_CONSOLE_AUTH_CLIENT_CODE', '');
    delete process.env.VITE_PLATFORM_CONSOLE_AUTH_CLIENT_CODE;
  });

  afterEach(() => {
    vi.unstubAllEnvs();
  });

  it('uses the explicitly registered platform management client', async () => {
    const { authClientCode } = await import('./runtime');

    expect(authClientCode).toBe('platform-admin-web');
  });

  it('uses the host registered client when configured', async () => {
    vi.stubEnv('VITE_AUTH_CLIENT_CODE', 'app-a-admin-web');

    const { authClientCode } = await import('./runtime');

    expect(authClientCode).toBe('app-a-admin-web');
  });

  it('uses a console specific registered client before the host client', async () => {
    vi.stubEnv('VITE_AUTH_CLIENT_CODE', 'app-a-admin-web');
    vi.stubEnv('VITE_PLATFORM_CONSOLE_AUTH_CLIENT_CODE', 'app-b-console');

    const { authClientCode } = await import('./runtime');

    expect(authClientCode).toBe('app-b-console');
  });
});
