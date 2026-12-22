import { afterEach, describe, expect, it, vi } from 'vitest';
import * as http from './httpClient';
import { listCredentialBindings, parseCredential, parseCredentialConnection } from './credentialApi';
const row = { id:'9007199254740993', code:'shared', name:'共享凭据', kind:'API_KEY', status:'ACTIVE', currentVersion:'7', policyGeneration:'2', versionNo:'4', expiresAt:null, createdAt:'2026-11-06T00:00:00Z', updatedAt:'2026-11-06T00:00:00Z' };
describe('credential safe API', () => {
  it('keeps exact string identities and only exposes approved metadata', () => {
    expect(parseCredential({...row, key:'synthetic-secret', ciphertext:'never-render'})).toEqual({...row, expiresAt:undefined});
    expect(()=>parseCredential({...row,id:Number(row.id)})).toThrow();
    expect(()=>parseCredential({...row,currentVersion:7})).toThrow();
  });
  it('retains durable connection status without any token or refresh material', () => {
    const connection=parseCredentialConnection({id:'41',credentialId:row.id,code:'primary',status:'REAUTH_REQUIRED',generation:'3',versionNo:'2',consentScopes:['read'],consentAudiences:[],primaryAudience:null,accessToken:'synthetic-secret'});
    expect(connection.status).toBe('REAUTH_REQUIRED');
    expect(JSON.stringify(connection)).not.toContain('synthetic-secret');
  });
});

describe('release target binding references', () => {
  const resource = { id: '9007199254740993', code: 'staging' };
  const binding = {
    id: '21', consumer: { id: '22', type: 'METADATA_RELEASE_TARGET' },
    versionNo: '1', status: 'ACTIVE', purpose: 'DEMO'
  };
  afterEach(() => { vi.restoreAllMocks(); });

  it('keeps only the authorized resource reference for the app binding, independently of the slot ID', async () => {
    const read = vi.spyOn(http, 'requestJson').mockResolvedValue([
      { ...binding, resource: { ...resource, privateField: 'not-for-display' } },
      { ...binding, id: '23', resource: null }
    ]);
    const [target, hidden] = await listCredentialBindings('11', 'app');
    expect(read).toHaveBeenCalledWith('/app-credentials/11/bindings');
    expect(target.resource).toEqual(resource);
    expect(target.consumer.id).toBe('22');
    expect(hidden.resource).toBeNull();
    for (const scope of ['tenant', 'platform'] as const) {
      const [other] = await listCredentialBindings('11', scope);
      expect(other.resource).toBeUndefined();
    }
  });

  it('rejects an imprecise target identifier without substituting a consumer ID', async () => {
    vi.spyOn(http, 'requestJson').mockResolvedValue([{ ...binding, resource: { ...resource, id: Number(resource.id) } }]);
    await expect(listCredentialBindings('11', 'app')).rejects.toThrow();
  });
});
