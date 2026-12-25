import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { GoldenProductionPicker } from './GoldenProductionPicker';
const wire = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
it('lists actual profiles and pages production requests without manufacturing a source selection', async () => {
  const selected = vi.fn(); const urls: string[] = [];
  vi.stubGlobal('fetch', vi.fn((url: string) => { urls.push(url); return Promise.resolve(wire(url.includes('/profiles') ? [{ profileId: '4', profileCode: 'actual', displayName: 'Actual', businessHandlerCode: 'h', status: 'ACTIVE', rowVersionNo: '1', summaryColumns: [] }] : { items: [], total: '21', pageNo: url.includes('pageNo=2') ? 2 : 1, pageSize: 20, totalPages: '2', hasNext: !url.includes('pageNo=2') })); }));
  renderWithDesign(<GoldenProductionPicker onChange={selected} />);
  fireEvent.click(await screen.findByRole('button', { name: /选择 Profile Actual/ }));
  await screen.findByText('当前页没有可见生产请求');
  fireEvent.click(screen.getByRole('button', { name: '下一页生产请求' }));
  await waitFor(() => expect(urls.some(url => url.includes('pageNo=2') && url.includes('profileCode=actual'))).toBe(true));
  expect(selected).not.toHaveBeenCalledWith(expect.objectContaining({ requestId: expect.anything() }));
});

it('returns the actual selected request metadata and clears selection before switching profiles', async () => {
  const selected = vi.fn();
  const request = { requestId: '9007199254740993', profileCode: 'actual', bizType: 'DOCUMENT', bizId: 'one', status: 'FAILED', inputItemCount: 2, artifactCount: 0, groupCount: 1, candidateItemCount: 0, blockingIssueCount: 1, warningIssueCount: 0, safeSummary: {}, artifacts: [], groups: [], issues: [], stageTimeline: [], retryEligible: false, cancelEligible: false, detailStatusRevealed: true, asyncJobId: '9', createdAt: 'now', versionNo: '1' };
  vi.stubGlobal('fetch', vi.fn((url: string) => Promise.resolve(wire(url.endsWith('/profiles') ? [{ profileId: '4', profileCode: 'actual', displayName: 'Actual', businessHandlerCode: 'h', status: 'ACTIVE', rowVersionNo: '1', summaryColumns: [] }] : { items: [request], total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false }))));
  renderWithDesign(<GoldenProductionPicker onChange={selected} />);
  fireEvent.click(await screen.findByRole('button', { name: /选择 Profile Actual/ }));
  const row = await screen.findByRole('button', { name: '选择请求 9007199254740993' });
  fireEvent.click(row);
  expect(selected).toHaveBeenLastCalledWith(expect.objectContaining({ requestId: '9007199254740993', profileCode: 'actual', status: 'FAILED' }), row);
  fireEvent.click(screen.getByRole('button', { name: /选择 Profile Actual/ })); expect(selected).toHaveBeenLastCalledWith(null);
});
