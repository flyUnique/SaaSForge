import { afterEach, describe, expect, it, vi } from 'vitest';

import { requestJson } from './httpClient';
import * as iamApi from './iamApi';

vi.mock('./httpClient', () => ({ requestJson: vi.fn() }));
afterEach(() => { vi.resetAllMocks(); });

describe('tenant candidate API', () => {
  it('sends paged keyword and exact string IDs without an App override', async () => {
    const candidate = { tenantId: '2098227000000000002', tenantCode: 'acme', tenantName: 'Acme', available: true };
    vi.mocked(requestJson).mockResolvedValue({ items: [candidate], total: '1', pageNo: 2, pageSize: 20,
      totalPages: "1", hasNext: false });

    const page = await iamApi.searchManagedTenantCandidates({ pageNo: 2, pageSize: 20, keyword: '  Acme & Co  ', ids: [candidate.tenantId] });

    expect(page.items).toEqual([candidate]);
    expect(requestJson).toHaveBeenCalledWith('/iam/tenants/candidates?pageNo=2&pageSize=20&keyword=Acme+%26+Co&ids=2098227000000000002');
  });

  it('rejects numeric tenant IDs before they can reach a selector', async () => {
    vi.mocked(requestJson).mockResolvedValue({ items: [{ tenantId: Number('2098227000000000002'), tenantCode: 'acme', tenantName: 'Acme', available: true }],
      total: "1", pageNo: 1, pageSize: 20, totalPages: "1", hasNext: false });
    await expect(iamApi.searchManagedTenantCandidates({ pageNo: 1, pageSize: 20 })).rejects.toThrow('Invalid tenant candidate');
  });
});
