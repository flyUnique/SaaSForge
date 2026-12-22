import { afterEach, expect, it, vi } from 'vitest';
import * as api from './fileParsingApi';
const hash = 'a'.repeat(64);
const root = { requestId: '11', rootUnitId: '12', rootCode: 'root:actual', groupId: '13', groupCode: 'g', groupType: 'DOCUMENT', groupOrder: 2, groupState: 'READY', profileId: '14', profileVersionId: '15', profileCode: 'p', profileVersion: 1, profileContentHash: hash, businessHandlerCode: 'h', unitState: 'SUCCEEDED', generation: '1', attempt: 1, pageCount: 2, availability: 'METADATA_ONLY' };
const wire = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
afterEach(() => { vi.unstubAllGlobals(); });
it('reads paired source IDs and independent empty replay cursors without inferring end', async () => {
  const fetcher = vi.fn().mockImplementation((url: string) => Promise.resolve(wire(url.includes('/items') ? {
    root, mode: 'RULE_REPLAY', pages: [{ artifactId: '21', role: 'PDF_PAGE', inputItemId: '22', pageIndex: 3, rootOrder: 0, groupItemOrder: 4, groupItemRole: 'PDF_RENDERED_PAGE', contentType: 'image/png', checksumSha256: hash, width: 100, height: 200, selectable: true, availability: 'REQUIRES_ADMISSION' }],
    nextPageOffset: 1, hasMorePages: true, replay: [], nextReplayAfterId: '9007199254740993', hasMoreReplay: true, requiresAdmission: true, availability: 'METADATA_ONLY'
  } : { requestId: '11', mode: 'RULE_REPLAY', entries: [root], nextAfterId: null, hasMore: false, requiresAdmission: true, availability: 'METADATA_ONLY' })));
  vi.stubGlobal('fetch', fetcher);
  const roots = await api.listFileParseDebugSourceRoots('11', { mode: 'RULE_REPLAY' });
  const items = await api.listFileParseDebugSourceItems('11', roots.entries[0].rootCode, { mode: 'RULE_REPLAY', pageOffset: 1, replayAfterId: '20', limit: 20 });
  expect(roots.entries[0].groupId).toBe('13');
  expect(items.replay).toEqual([]); expect(items.hasMoreReplay).toBe(true);
  expect(items.nextReplayAfterId).toBe('9007199254740993'); expect(items.pages[0].pageIndex).toBe(3);
  expect(fetcher.mock.calls[1][0]).toBe('/api/v1/file-parsing/debug/sources/11/roots/root%3Aactual/items?mode=RULE_REPLAY&pageOffset=1&replayAfterId=20&limit=20');
  expect(fetcher.mock.calls[0][1].cache).toBe('no-store');
});
it('reads lifecycle current Case CAS independently of retired/current state', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(wire({ revisionId: '31', caseId: '32', isRetired: true, retiredAt: '2026-10-28T01:00:00Z', caseVersion: '9007199254740993', caseArchived: false, currentRevisionId: '33', isCurrent: false })));
  expect(await api.getFileParseDebugRevisionLifecycle('31')).toMatchObject({ isRetired: true, caseVersion: '9007199254740993', isCurrent: false });
});
it('rejects foreign root identity and invalid pagination', async () => {
  const fetcher = vi.fn().mockImplementation(() => Promise.resolve(wire({ requestId: '11', mode: 'RULE_REPLAY', entries: [{ ...root, requestId: '99' }], nextAfterId: null, hasMore: false, requiresAdmission: true, availability: 'METADATA_ONLY' })));
  vi.stubGlobal('fetch', fetcher);
  await expect(api.listFileParseDebugSourceRoots('11', { mode: 'RULE_REPLAY' })).rejects.toThrow();
  await expect(api.listFileParseDebugSourceItems('11', 'root:actual', { mode: 'RULE_REPLAY', pageOffset: 20001 })).rejects.toThrow();
  await expect(api.listFileParseDebugSourceRoots('11', { mode: 'RULE_REPLAY', limit: 101 })).rejects.toThrow();
  expect(fetcher).toHaveBeenCalledTimes(1);
});
it.each([
  { ...root, groupId: 13 },
  { ...root, profileVersionId: 15 }
])('rejects numeric source identity fields without coercing them', async invalidRoot => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(wire({ requestId: '11', mode: 'RULE_REPLAY', entries: [invalidRoot], nextAfterId: null, hasMore: false, requiresAdmission: true, availability: 'METADATA_ONLY' })));
  await expect(api.listFileParseDebugSourceRoots('11', { mode: 'RULE_REPLAY' })).rejects.toThrow();
});
it('rejects selectable truncated replay coverage and a response claiming admission is unnecessary', async () => {
  const items = { root, mode: 'RULE_REPLAY', pages: [], nextPageOffset: null, hasMorePages: false, replay: [{ artifactId: '31', role: 'OCR_RAW', pageIndex: 0, contentType: 'application/json', checksumSha256: hash, producerUnitId: '32', producerCode: 'extract', producerState: 'SUCCEEDED', pageArtifactIds: ['21'], coverageTruncated: true, selectable: true, availability: 'REPLAY_COVERAGE_LIMIT' }], nextReplayAfterId: null, hasMoreReplay: false, requiresAdmission: true, availability: 'METADATA_ONLY' };
  const fetcher = vi.fn().mockImplementationOnce(() => Promise.resolve(wire(items))).mockImplementationOnce(() => Promise.resolve(wire({ ...items, replay: [], requiresAdmission: false })));
  vi.stubGlobal('fetch', fetcher);
  await expect(api.listFileParseDebugSourceItems('11', 'root:actual', { mode: 'RULE_REPLAY' })).rejects.toThrow('incomplete replay coverage');
  await expect(api.listFileParseDebugSourceItems('11', 'root:actual', { mode: 'RULE_REPLAY' })).rejects.toThrow('source requires admission');
});
it('rejects a foreign lifecycle revision rather than retiring it with another Case CAS', async () => {
  vi.stubGlobal('fetch', vi.fn().mockResolvedValue(wire({ revisionId: '999', caseId: '32', isRetired: false, retiredAt: null, caseVersion: '9', caseArchived: false, currentRevisionId: '999', isCurrent: true })));
  await expect(api.getFileParseDebugRevisionLifecycle('31')).rejects.toThrow('different selection');
});
