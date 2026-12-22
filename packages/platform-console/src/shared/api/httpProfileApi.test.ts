import { afterEach, describe, expect, it, vi } from 'vitest';
import { getHttpEndpointProfile, listHttpEndpointProfiles, updateHttpEndpointProfile, disableHttpEndpointProfile } from './httpProfileApi';
const request = vi.hoisted(() => vi.fn());
vi.mock('./httpClient', () => ({ requestJson: request }));
const profile = { id: '301', profileCode: 'crm', profileName: 'CRM', baseUrl: 'https://example.com', allowedMethods: ['POST'], allowedPathPatterns: ['/*'], allowedHeaderNames: [], allowPrivateNetwork: false, authType: 'NONE', enabled: true, timeoutSeconds: '20', versionNo: '3' };
afterEach(() => { vi.clearAllMocks(); });
describe('httpProfileApi', () => {
  it('cancels replaced reads and rejects details for an unrelated profile', async () => {
    const { signal } = new AbortController();
    request.mockResolvedValueOnce(profile).mockResolvedValueOnce(profile);
    await expect(getHttpEndpointProfile('301', signal)).resolves.toMatchObject({ id: '301' });
    expect(request).toHaveBeenCalledWith('/http-endpoint-profiles/301', { signal, cache: 'no-store' });
    await expect(getHttpEndpointProfile('302')).rejects.toThrow('与当前选择不一致');
  });
  it('uses independent paginated API and keeps string versions', async () => {
    request.mockResolvedValue({ items: [profile], total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false });
    const result = await listHttpEndpointProfiles({ pageNo: 1, pageSize: 20 });
    expect(request.mock.calls[0][0]).toContain('/http-endpoint-profiles?');
    expect(result.items[0].versionNo).toBe('3');
  });
  it('carries CAS on updates and status changes', async () => {
    request.mockResolvedValue(profile);
    const payload = { profileCode: 'crm', profileName: 'CRM', baseUrl: profile.baseUrl, allowedMethods: ['POST'] as const, allowedPathPatterns: ['/*'], allowedHeaderNames: [], allowPrivateNetwork: false, authType: 'NONE' as const, timeoutSeconds: 20, versionNo: '3' };
    await updateHttpEndpointProfile('301', { ...payload, allowedMethods: ['POST'] });
    expect(JSON.parse(request.mock.calls[0][1].body).versionNo).toBe('3');
    await disableHttpEndpointProfile('301', '3');
    expect(JSON.parse(request.mock.calls[1][1].body)).toEqual({ versionNo: '3' });
  });
  it.each(['id', 'versionNo', 'authType', 'allowPrivateNetwork'])('rejects missing or invalid %s', async (field) => {
    const raw: Record<string, unknown> = { ...profile }; delete raw[field];
    request.mockResolvedValue({ items: [raw], total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false });
    await expect(listHttpEndpointProfiles({ pageNo: 1, pageSize: 20 })).rejects.toThrow();
  });
});
