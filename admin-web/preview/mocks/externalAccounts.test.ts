import { expect, it, vi } from 'vitest';
import { createCredentialCatalog } from './credentials';
import { createExternalAccounts } from './externalAccounts';
import type { Fields } from './runtime';

function fixture() {
  const tenant = createCredentialCatalog(['10']).forApp('10').tenant();
  const id = (kind: string) => tenant.entries.find((item) => item.kind === kind)!.id;
  const requireConnection = vi.fn();
  const accounts = createExternalAccounts(
    tenant.entries,
    () => {
      throw new Error('无需派发任务');
    },
    requireConnection,
    tenant.bindings
  );
  function call(method: string, path: string, body: Fields = {}) {
    return accounts.handle({
      method,
      path: '/external-site-accounts' + path,
      body,
      headers: new Headers(),
      params: new URLSearchParams(),
      signal: new AbortController().signal
    });
  }
  const create = (authMode: string, kind: string, oauthConnectionId?: string) =>
    call('POST', '', {
      ownerType: 'SYS_USER',
      ownerId: '1001',
      siteCode: 'example',
      accountAlias: '站点',
      loginId: 'demo',
      siteProfile: {},
      authMode,
      credentialId: id(kind),
      oauthConnectionId
    });
  return { create, call, id, requireConnection, bindings: tenant.bindings };
}

it('创建外部账号前核对认证方式与凭据类型，仅 OAuth 客户端允许携带连接', () => {
  const { create, id, requireConnection, bindings } = fixture();
  for (const [mode, kind, connection] of [
    ['PASSWORD', 'BEARER_TOKEN'],
    ['MFA', 'USERNAME_PASSWORD', '1'],
    ['CERTIFICATE', 'USERNAME_PASSWORD'],
    ['CERTIFICATE', 'CLIENT_CERTIFICATE', '1'],
    ['OAUTH', 'BEARER_TOKEN', '1'],
    ['OAUTH', 'USERNAME_PASSWORD']
  ])
    expect(() => create(mode, kind, connection)).toThrow('认证方式');
  expect(bindings.forCredential(id('BEARER_TOKEN'))).toHaveLength(0);
  expect(create('OAUTH', 'BEARER_TOKEN')).toMatchObject({ accountId: '7001' });
  expect(create('CERTIFICATE', 'CLIENT_CERTIFICATE')).toMatchObject({ authMode: 'CERTIFICATE' });
  expect(requireConnection).not.toHaveBeenCalled();
  create('OAUTH', 'OAUTH2_CLIENT', '1');
  expect(requireConnection).toHaveBeenCalledWith(id('OAUTH2_CLIENT'), '1');
});

it('换密根据账号原有的认证方式校验，拒绝不匹配请求时保留绑定和验证记录', () => {
  const { call, id, bindings } = fixture();
  const before = call('GET', '/1');
  const initial = structuredClone(bindings.forCredential(id('USERNAME_PASSWORD')));
  const replace = (kind: string) =>
    call('PUT', '/1/credentials', { versionNo: '1', authMode: 'OAUTH', credentialId: id(kind) });
  expect(() => replace('BEARER_TOKEN')).toThrow('认证方式');
  expect(bindings.forCredential(id('USERNAME_PASSWORD'))).toEqual(initial);
  expect(call('GET', '/1')).toEqual(before);
  expect(replace('USERNAME_PASSWORD')).toMatchObject({
    authMode: 'PASSWORD',
    accountBindingGeneration: '2',
    currentIdentityVerified: false
  });
});
