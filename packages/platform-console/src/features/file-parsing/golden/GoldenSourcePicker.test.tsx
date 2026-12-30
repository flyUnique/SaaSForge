import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { GoldenSourcePicker } from './GoldenSourcePicker';
const hash = 'a'.repeat(64);
const root = { requestId: '11', rootUnitId: '12', rootCode: 'native:root', groupId: '13', groupCode: 'actual-group', groupType: 'DOCUMENT', groupOrder: 2, groupState: 'READY', profileId: '14', profileVersionId: '15', profileCode: 'documents', profileVersion: 1, profileContentHash: hash, businessHandlerCode: 'h', unitState: 'SUCCEEDED', generation: '1', attempt: 1, pageCount: 2, availability: 'METADATA_ONLY' };
const page = (id: string, order: number) => ({ artifactId: id, role: 'PDF_PAGE', inputItemId: '22', pageIndex: order, rootOrder: order, groupItemOrder: order, groupItemRole: 'PDF_RENDERED_PAGE', contentType: 'image/png', checksumSha256: hash, width: 100, height: 200, selectable: true, availability: 'REQUIRES_ADMISSION' });
const wire = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
it('selects only real ROOT/group/page pairs, continues empty replay pages and emits explicit partial selection', async () => {
  const changes = vi.fn();
  const urls: string[] = [];
  vi.stubGlobal('fetch', vi.fn((url: string) => {
    urls.push(url);
    return Promise.resolve(wire(url.includes('/items') ? {
      root, mode: 'RULE_REPLAY', pages: [page('21', 0)], nextPageOffset: 1, hasMorePages: true,
      replay: url.includes('replayAfterId=30') ? [{ artifactId: '31', role: 'OCR_RAW', pageIndex: 0, contentType: 'application/json', checksumSha256: hash, producerUnitId: '32', producerCode: 'extract', producerState: 'SUCCEEDED', pageArtifactIds: ['21'], coverageTruncated: false, selectable: true, availability: 'REQUIRES_ADMISSION' }] : [],
      nextReplayAfterId: url.includes('replayAfterId=30') ? null : '30', hasMoreReplay: !url.includes('replayAfterId=30'), requiresAdmission: true, availability: 'METADATA_ONLY'
    } : { requestId: '11', mode: 'RULE_REPLAY', entries: [root], nextAfterId: null, hasMore: false, requiresAdmission: true, availability: 'METADATA_ONLY' }));
  }));
  renderWithDesign(<GoldenSourcePicker requestId="11" mode="RULE_REPLAY" onChange={changes} />);
  fireEvent.click(await screen.findByRole('button', { name: /选择 ROOT native:root/ }));
  fireEvent.click(await screen.findByLabelText('页 21'));
  fireEvent.click(screen.getByRole('button', { name: '继续读取回放来源' }));
  fireEvent.click(await screen.findByLabelText('回放 31'));
  await waitFor(() => expect(changes).toHaveBeenLastCalledWith({ sourceRequestId: '11', roots: [{ groupId: '13', rootCode: 'native:root', pageArtifactIds: ['21'], replayArtifactIds: ['31'] }] }));
  expect(screen.getByText(/部分选择/)).toBeInTheDocument();
  expect(urls.some(url => url.includes('pageOffset=0&replayAfterId=30'))).toBe(true);
});
it('clears source when request identity changes and refuses a selectable page without actual group membership', async () => {
  const changes = vi.fn();
  vi.stubGlobal('fetch', vi.fn((url: string) => Promise.resolve(wire(url.includes('/items') ? { root, mode: 'PARSE_COMPARE', pages: [{ ...page('21', 0), selectable: false, groupItemOrder: -1, groupItemRole: null, availability: 'GROUP_MEMBERSHIP_CHANGED' }], nextPageOffset: null, hasMorePages: false, replay: [], nextReplayAfterId: null, hasMoreReplay: false, requiresAdmission: true, availability: 'METADATA_ONLY' } : { requestId: '11', mode: 'PARSE_COMPARE', entries: [root], nextAfterId: null, hasMore: false, requiresAdmission: true, availability: 'METADATA_ONLY' }))));
  const { rerender } = renderWithDesign(<GoldenSourcePicker requestId="11" mode="PARSE_COMPARE" onChange={changes} />);
  fireEvent.click(await screen.findByRole('button', { name: /选择 ROOT/ }));
  expect(await screen.findByLabelText('页 21')).toBeDisabled();
  rerender(<GoldenSourcePicker requestId="12" mode="PARSE_COMPARE" onChange={changes} />);
  expect(screen.queryByLabelText('页 21')).not.toBeInTheDocument();
  await waitFor(() => expect(changes).toHaveBeenLastCalledWith(null));
});
it('clears selected private source rows when a current paging request is forbidden', async () => {
  const changes = vi.fn(), forbidden = vi.fn();
  let denied = false;
  vi.stubGlobal('fetch', vi.fn((url: string) => Promise.resolve(denied ? new Response('{"success":false,"message":"source revoked"}', { status: 403 }) : wire(url.includes('/items') ? { root, mode: 'PARSE_COMPARE', pages: [page('21', 0)], nextPageOffset: 1, hasMorePages: true, replay: [], nextReplayAfterId: null, hasMoreReplay: false, requiresAdmission: true, availability: 'METADATA_ONLY' } : { requestId: '11', mode: 'PARSE_COMPARE', entries: [root], nextAfterId: null, hasMore: false, requiresAdmission: true, availability: 'METADATA_ONLY' }))));
  renderWithDesign(<GoldenSourcePicker requestId="11" mode="PARSE_COMPARE" onChange={changes} onForbidden={forbidden} />);
  fireEvent.click(await screen.findByRole('button', { name: /选择 ROOT/ }));
  fireEvent.click(await screen.findByLabelText('页 21'));
  await waitFor(() => expect(changes).toHaveBeenLastCalledWith(expect.objectContaining({ sourceRequestId: '11' })));
  denied = true; fireEvent.click(screen.getByRole('button', { name: '继续读取页' }));
  await screen.findByText('source revoked');
  await waitFor(() => expect(changes).toHaveBeenLastCalledWith(null));
  expect(screen.queryByLabelText('页 21')).not.toBeInTheDocument(); expect(forbidden).toHaveBeenCalledTimes(1);
});
it('locks source controls while the owning immutable write is pending', async () => {
  vi.stubGlobal('fetch', vi.fn((url: string) => Promise.resolve(wire(url.includes('/items') ? { root, mode: 'PARSE_COMPARE', pages: [page('21', 0)], nextPageOffset: null, hasMorePages: false, replay: [], nextReplayAfterId: null, hasMoreReplay: false, requiresAdmission: true, availability: 'METADATA_ONLY' } : { requestId: '11', mode: 'PARSE_COMPARE', entries: [root], nextAfterId: null, hasMore: false, requiresAdmission: true, availability: 'METADATA_ONLY' }))));
  const changes = vi.fn();
  const { rerender } = renderWithDesign(<GoldenSourcePicker requestId="11" mode="PARSE_COMPARE" onChange={changes} />);
  fireEvent.click(await screen.findByRole('button', { name: /选择 ROOT/ }));
  await screen.findByLabelText('页 21');
  rerender(<GoldenSourcePicker requestId="11" mode="PARSE_COMPARE" onChange={changes} disabled />);
  expect(screen.getByLabelText('页 21')).toBeDisabled();
});
it('refuses a changed ROOT/group mapping between the directory and item read', async () => {
  const changes = vi.fn();
  vi.stubGlobal('fetch', vi.fn((url: string) => Promise.resolve(wire(url.includes('/items') ? { root: { ...root, groupId: '999' }, mode: 'PARSE_COMPARE', pages: [page('21', 0)], nextPageOffset: null, hasMorePages: false, replay: [], nextReplayAfterId: null, hasMoreReplay: false, requiresAdmission: true, availability: 'METADATA_ONLY' } : { requestId: '11', mode: 'PARSE_COMPARE', entries: [root], nextAfterId: null, hasMore: false, requiresAdmission: true, availability: 'METADATA_ONLY' }))));
  renderWithDesign(<GoldenSourcePicker requestId="11" mode="PARSE_COMPARE" onChange={changes} />);
  fireEvent.click(await screen.findByRole('button', { name: /选择 ROOT/ }));
  await screen.findByText(/ROOT 来源映射已变化/);
  expect(screen.queryByLabelText('页 21')).not.toBeInTheDocument(); expect(changes).toHaveBeenLastCalledWith(null);
});
it('explains unavailable preprocessing proof and prevents selecting its page or derived replay', async () => {
  const changes = vi.fn();
  vi.stubGlobal('fetch', vi.fn((url: string) => Promise.resolve(wire(url.includes('/items') ? {
    root, mode: 'PARSE_COMPARE', pages: [{ ...page('21', 0), selectable: false, availability: 'PREPROCESS_PRODUCER_UNAVAILABLE' }],
    nextPageOffset: null, hasMorePages: false,
    replay: [{ artifactId: '31', role: 'EXTRACTED_JSON', pageIndex: 0, contentType: 'application/json', checksumSha256: hash, producerUnitId: '32', producerCode: 'extract', producerState: 'SUCCEEDED', pageArtifactIds: ['21'], coverageTruncated: false, selectable: false, availability: 'PREPROCESS_PRODUCER_UNAVAILABLE' }],
    nextReplayAfterId: null, hasMoreReplay: false, requiresAdmission: true, availability: 'METADATA_ONLY'
  } : { requestId: '11', mode: 'PARSE_COMPARE', entries: [root], nextAfterId: null, hasMore: false, requiresAdmission: true, availability: 'METADATA_ONLY' }))));
  renderWithDesign(<GoldenSourcePicker requestId="11" mode="PARSE_COMPARE" onChange={changes} />);
  fireEvent.click(await screen.findByRole('button', { name: /选择 ROOT/ }));
  expect(await screen.findByLabelText('页 21')).toBeDisabled();
  expect(screen.getByLabelText('回放 31')).toBeDisabled();
  expect(screen.getAllByText(/预处理来源证明缺失或不可用，请新建解析任务生成来源/)).toHaveLength(2);
  expect(changes).toHaveBeenLastCalledWith(null);
});

it('keeps partial choices for a temporary ROOT page error, then clears them and restarts from the beginning on denial', async () => {
  const changes = vi.fn(), forbidden = vi.fn();
  const reads: string[] = [];
  let status = 503;
  vi.stubGlobal('fetch', vi.fn((url: string) => {
    if (url.includes('/items')) return Promise.resolve(wire({
      root, mode: 'PARSE_COMPARE', pages: [page('21', 0)], nextPageOffset: null, hasMorePages: false,
      replay: [], nextReplayAfterId: null, hasMoreReplay: false, requiresAdmission: true, availability: 'METADATA_ONLY'
    }));
    reads.push(new URL(url, 'http://localhost').searchParams.get('afterId') ?? '');
    if (url.includes('afterId=12')) return Promise.resolve(new Response(JSON.stringify({
      success: false, message: status === 503 ? 'temporary outage' : 'catalog revoked'
    }), { status }));
    return Promise.resolve(wire({
      requestId: '11', mode: 'PARSE_COMPARE', entries: [root], nextAfterId: '12', hasMore: true,
      requiresAdmission: true, availability: 'METADATA_ONLY'
    }));
  }));
  renderWithDesign(<GoldenSourcePicker requestId="11" mode="PARSE_COMPARE" onChange={changes} onForbidden={forbidden} />);
  fireEvent.click(await screen.findByRole('button', { name: /选择 ROOT/ }));
  fireEvent.click(await screen.findByLabelText('页 21'));
  const retry = () => screen.getByRole('button', { name: '重试来源' });
  fireEvent.click(screen.getByRole('button', { name: '继续读取 ROOT' }));
  await screen.findByText('temporary outage');
  expect(screen.getByLabelText('页 21')).toBeChecked();
  expect(changes).toHaveBeenLastCalledWith(expect.objectContaining({ sourceRequestId: '11' }));
  status = 403;
  fireEvent.click(retry());
  await screen.findByText('catalog revoked');
  expect(screen.queryByLabelText('页 21')).not.toBeInTheDocument();
  expect(changes).toHaveBeenLastCalledWith(null);
  expect(forbidden).toHaveBeenCalledTimes(1);
  fireEvent.click(retry());
  fireEvent.click(await screen.findByRole('button', { name: /选择 ROOT/ }));
  expect(await screen.findByLabelText('页 21')).not.toBeChecked();
  expect(reads).toEqual(['0', '12', '12', '0']);
});
