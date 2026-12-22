import { afterEach, describe, expect, it, vi } from 'vitest';
import { clearAuthSession } from './authSessionStorage';
import { changeMetadataRoute, observeMetadataRoute, saveFullAudienceRoute } from './metadataRoutingApi';
const reply = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { status: 200 });
const identity = { scope: 'APP' as const, resourceType: 'REPORT_VERSION', resourceKey: 'sales' };
const candidate = {origin:'NATIVE' as const,version:'9223372036854775807',preparation:null};
const input = {stableVersion:null,candidate,dimension:'tenant',salt:'route-v1',health:null,reason:'验收通过'};
const state = {descriptor:{resourceType:'REPORT_VERSION',label:'Report',fixedSupported:true,scopes:['APP'],dimensions:[],bucketDimensions:['tenant']},policy:null};
afterEach(() => { clearAuthSession(); vi.unstubAllGlobals(); });
describe('canonical full audience and health commands', () => {
  it('submits the typed candidate and asks the server to freeze its current trusted audience', async () => {
    const fetcher=vi.fn().mockResolvedValueOnce(reply({})).mockResolvedValueOnce(reply(state));vi.stubGlobal('fetch',fetcher);
    expect(await saveFullAudienceRoute(identity,'0',input)).toEqual(state);
    expect(fetcher).toHaveBeenNthCalledWith(1,'/api/v1/metadata-version-routes/REPORT_VERSION/sales/full-audience?metadataScope=APP',expect.objectContaining({method:'POST',body:JSON.stringify({...input,expectedVersion:'0'})}));
    expect(JSON.parse(fetcher.mock.calls[0][1].body)).not.toHaveProperty('tenantIds');
  });
  it('requires a reason before sending a mutation', async () => {
    const fetcher=vi.fn();vi.stubGlobal('fetch',fetcher);
    await expect(saveFullAudienceRoute(identity,'0',{...input,reason:' '})).rejects.toThrow();expect(fetcher).not.toHaveBeenCalled();
  });
  it.each(['PAUSED','ROLLED_BACK','SUPERSEDED','INSUFFICIENT_SAMPLES'] as const)('preserves observation %s and Long counts without conversion',async(outcome)=>{
    vi.stubGlobal('fetch',vi.fn().mockResolvedValue(reply({sampleCount:'9223372036854775807',failureCount:'9007199254740993',windowComplete:true,outcome})));
    expect(await observeMetadataRoute(identity,'2')).toEqual({sampleCount:'9223372036854775807',failureCount:'9007199254740993',windowComplete:true,outcome});
  });
  it('rejects numeric counts and numeric CAS instead of truncating them',async()=>{
    const fetcher=vi.fn().mockResolvedValue(reply({sampleCount:12,failureCount:'0',windowComplete:true,outcome:'HEALTHY'}));vi.stubGlobal('fetch',fetcher);
    await expect(observeMetadataRoute(identity,'2')).rejects.toThrow();
    await expect(changeMetadataRoute(identity,'pause',0 as unknown as string,'stop')).rejects.toThrow();expect(fetcher).toHaveBeenCalledTimes(1);
  });
});
