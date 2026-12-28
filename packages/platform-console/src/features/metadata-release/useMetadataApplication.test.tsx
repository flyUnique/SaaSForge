import { act, renderHook, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as api from '../../shared/api/metadataApplicationApi';
import { useMetadataApplication } from './useMetadataApplication';

vi.mock('../../shared/api/metadataApplicationApi');
const empty: api.ApplicationHistoryPage = { items: [], total: '0', pageNo: 1, pageSize: 10 };
beforeEach(() => { vi.resetAllMocks(); vi.mocked(api.listMetadataApplications).mockResolvedValue(empty); });

describe('metadata application history request ownership', () => {
  it('ignores an earlier page failure after a newer page succeeds', async () => {
    let reject!: (error: Error) => void;
    vi.mocked(api.listMetadataApplications).mockReturnValueOnce(new Promise((_resolve, failure) => { reject = failure; }));
    const { result } = renderHook(() => useMetadataApplication('700'));
    act(() => result.current.setPageNo(2));
    await waitFor(() => expect(result.current.history).toEqual(empty));
    await act(async () => { reject(new Error('obsolete page failure')); });
    expect(result.current.error).toBeUndefined();
  });

  it('refreshes the first history page after confirmation from another page', async () => {
    const preview = { schemaVersion: 2, reverts: [], previewId: '800', installationId: '700', operation: 'APPLY', digest: 'a'.repeat(64),
      expiresAt: '2099-01-01T00:00:00Z', items: [], routeVersions: [] } as api.ApplicationPreviewView;
    const receipt = { applicationId: '900', installationId: '700', operation: 'APPLY', requestDigest: 'a'.repeat(64),
      appliedAt: '2026-10-02T00:00:00Z', appliedBy: '1', reason: '通过', items: [] } as api.ApplicationReceiptView;
    vi.mocked(api.previewMetadataApplication).mockResolvedValue(preview);
    vi.mocked(api.applyMetadataApplication).mockResolvedValue(receipt);
    vi.mocked(api.listMetadataApplications).mockResolvedValueOnce(empty).mockResolvedValueOnce({ ...empty, pageNo: 2 });
    const { result } = renderHook(() => useMetadataApplication('700'));
    act(() => result.current.setPageNo(2));
    await waitFor(() => expect(result.current.pageNo).toBe(2));
    expect(result.current.historyUnavailable).toBe(false);
    await act(async () => { await result.current.openPreview(); });
    expect(result.current.preview).toEqual(preview);
    vi.mocked(api.listMetadataApplications).mockClear();
    await act(async () => { await result.current.confirm('通过', []); });
    expect(api.listMetadataApplications).not.toHaveBeenCalledWith('700', 2, 10);
    expect(api.listMetadataApplications).toHaveBeenCalledWith('700', 1, 10);
    expect(result.current.pageNo).toBe(1);
    expect(result.current.latest).toEqual(receipt);
  });
});
