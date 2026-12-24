import {
  credentialKindsFor,
  type CredentialRecordScope,
  type Credential
} from '../../../packages/platform-console/src/entities/credential/types';
import { MockFailure, pageOf, type DemoRequest } from './runtime';

const scopes: Record<string, CredentialRecordScope> = {
  credentials: 'tenant',
  'app-credentials': 'app',
  'platform-credentials': 'platform'
};

function catalog(scope: CredentialRecordScope, start: number): Credential[] {
  const instant = new Date().toISOString();
  return credentialKindsFor(scope).map((kind, index) => ({
    id: String(start + index),
    code: scope + '-' + kind.toLowerCase().replace(/_/g, '-'),
    name: kind === 'USERNAME_PASSWORD' ? '演示服务账号' : '演示 ' + kind,
    kind,
    ...(kind === 'CLOUD_ACCESS_KEY' ? { cloudVendor: 'ALIYUN' as const } : {}),
    status: 'ACTIVE',
    currentVersion: '1',
    policyGeneration: '1',
    versionNo: '1',
    createdAt: instant,
    updatedAt: instant
  }));
}

export function createCredentialsDemo() {
  const catalogs = { tenant: catalog('tenant', 501), app: catalog('app', 601), platform: catalog('platform', 701) };
  return ({ path, params, method }: DemoRequest) => {
    const [, segment, id, action] = path.split('/');
    const scope = scopes[segment];
    if (!scope || method !== 'GET') return undefined;
    const entries = catalogs[scope];
    if (!id) {
      const keyword = params.get('keyword')?.toLowerCase();
      return pageOf(
        entries.filter(
          (item) =>
            (['status', 'kind', 'cloudVendor'] as const).every(
              (key) => !params.get(key) || item[key] === params.get(key)
            ) &&
            (!keyword || [item.code, item.name].some((value) => value.toLowerCase().includes(keyword)))
        ),
        params
      );
    }
    const item = entries.find((row) => row.id === id);
    if (!item) throw new MockFailure('找不到当前作用域下的凭据', 404);
    if (!action) return item;
    if (action === 'oauth-connections' && item.kind === 'OAUTH2_CLIENT')
      return [
        {
          id: '1',
          credentialId: id,
          code: 'demo-authorization',
          status: 'READY',
          generation: '1',
          versionNo: '1',
          consentScopes: ['read'],
          consentAudiences: ['demo'],
          primaryAudience: 'demo'
        }
      ];
    return undefined;
  };
}
