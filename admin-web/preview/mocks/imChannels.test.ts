import { webcrypto } from 'node:crypto';
import { expect, it, vi } from 'vitest';
import { createAgentApplication, createAgentCatalog } from './agentCatalog';
import { createAsyncJobs } from './asyncJobs';
import { createCredentialCatalog, createCredentialsDemo } from './credentials';
import { createDirectory } from './directory';
import { createPermissionCatalog } from './security';
import { createTenantCatalog } from './tenants';
import { createFilesDemo } from './files';
import { createIm } from './im';
import { createImChannels } from './imChannels';
import type { Fields } from './runtime';

it('scopes channels and conversations to the active app and tenant but reserves non-webhook receivers globally', () => {
  vi.stubGlobal('crypto', webcrypto);
  const upstreams = new Set<string>();
  const apps = createCredentialCatalog(['10', '20']);
  const permissions = createPermissionCatalog();
  const tenants = createTenantCatalog();
  const close: (() => void)[] = [];
  function open(sourceAppId: string, tenantId: string) {
    const app = createAgentApplication(sourceAppId);
    const agents = createAgentCatalog({ app, tenantId, canPublish: () => true, isPlatformAdmin: () => true });
    const { enqueue } = createAsyncJobs(tenantId, sourceAppId, () => '780');
    const credentials = createCredentialsDemo(enqueue, apps.forApp(sourceAppId));
    const channels = createImChannels(
      { sourceAppId, tenantId },
      upstreams,
      agents,
      createDirectory(tenantId, permissions, sourceAppId, tenants),
      credentials
    );
    const im = createIm(channels, createFilesDemo());
    close.push(im.close, credentials.close);
    const request = (resource: string, body?: Fields) =>
      im.handle({
        path: '/im/' + resource,
        body: body ?? {},
        method: body ? 'POST' : 'GET',
        params: new URLSearchParams({ limit: '100' }),
        headers: new Headers(),
        signal: new AbortController().signal
      });
    return {
      providers: () => request('provider-channels'),
      conversation: () => request('conversations', { channelId: '41' }),
      create: (mode: string, accountId: string, appId: string) =>
        request('provider-channels', {
          definitionId: '1',
          alias: 'main',
          provider: 'slack',
          mode,
          accountId,
          settings: { appId, botUserId: 'UBOT' },
          credentialIds: { botToken: '503', [mode === 'STREAM' ? 'appToken' : 'signingSecret']: '511' },
          allowedGroups: []
        })
    };
  }
  try {
    const first = open('10', '101'),
      otherApp = open('20', '101'),
      otherTenant = open('10', '102');
    for (const [session, sourceAppId, tenantId] of [
      [first, '10', '101'],
      [otherApp, '20', '101'],
      [otherTenant, '10', '102']
    ] as const) {
      const seeded = session.providers() as Fields[];
      expect(seeded).toHaveLength(tenantId === '102' ? 22 : 0);
      for (const channel of seeded) expect(channel).toMatchObject({ sourceAppId, tenantId, provider: 'qqbot' });
      expect(session.conversation()).toMatchObject({ sourceAppId, tenantId });
      expect(session.create('WEBHOOK', 'T1', 'A1')).toMatchObject({ sourceAppId, tenantId });
    }
    expect(first.create('STREAM', 'T2', 'A1')).toMatchObject({ sourceAppId: '10', tenantId: '101' });
    for (const session of [otherApp, otherTenant]) {
      expect(() => session.create('STREAM', 'T3', 'A1')).toThrow('已经接入');
      expect(session.providers()).toHaveLength(session === otherTenant ? 23 : 1);
    }
    expect(otherTenant.create('STREAM', 'T2', 'A2')).toMatchObject({ sourceAppId: '10', tenantId: '102' });
    expect(first.providers()).toHaveLength(2);
    expect(otherApp.providers()).toHaveLength(1);
  } finally {
    close.forEach((dispose) => dispose());
    vi.unstubAllGlobals();
  }
});
