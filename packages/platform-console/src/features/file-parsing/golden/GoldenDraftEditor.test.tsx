import { webcrypto, createHash } from 'node:crypto';
import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { fixtureEntry } from '../diagnostics/diagnosticFixtures';
import { GoldenDraftEditor } from './GoldenDraftEditor';
import { DraftRouteGuard } from '../../../shared/hooks/useDraftNavigationGuard';
const rule = { target: '/amount', anchor: { text: '金额' }, direction: 'RIGHT', future: { keep: true } };
const ruleDigest = createHash('sha256').update('{"anchor":{"text":"金额"},"direction":"RIGHT","future":{"keep":true},"target":"/amount"}').digest('hex');
const profile = { profileId: '4', profileCode: 'test', displayName: 'Test', businessHandlerCode: 'handler', status: 'ACTIVE', rowVersionNo: '1', summaryColumns: [] };
const version = { ...profile, profileVersionId: '51', versionNo: 2, status: 'DRAFT', contentHash: 'b'.repeat(64), rowVersionNo: '9007199254740993123', inputPolicy: { allowedContentTypes: ['image/png'], maxBytes: '1048576', maxPages: 1, maxPixelsPerPage: '1000' }, stageConfig: ['INPUT_VALIDATE', 'EXTRACT', 'BUSINESS_VALIDATE', 'BUILD_CANDIDATE'].map(stageCode => ({ stageCode, processorCode: stageCode === 'EXTRACT' ? 'document.layout-extract' : 'registered.'+stageCode, processorVersion: '2', routePolicyCode: 'local', weight: 25, skipped: false, safeParameters: stageCode === 'EXTRACT' ? { layoutRules: { version: 'v2', fields: [rule] }, keep: 'untouched' } : {} })), outputSchema: {}, qualityPolicy: { minQualityScore: 0 }, reviewPolicy: { required: true }, retentionPolicy: { intermediateDays: 1 } };
const detail = { ...profile, versions: [version], draftVersion: version };
const request = { profileCode: 'test', entry: { ...fixtureEntry(), ruleDigest } };
const wire = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
beforeEach(() => { vi.stubGlobal('crypto', webcrypto); });
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
it('retains an edited anchor after a CAS conflict and saves using the original exact row version', async () => {
  const writes: Record<string, unknown>[] = [];
  vi.stubGlobal('fetch', vi.fn((url: string, init?: RequestInit) => {
    if (init?.method === 'PUT') { writes.push(JSON.parse(String(init.body))); return Promise.resolve(new Response('{"success":false,"code":"CONFLICT","message":"draft stale"}', { status: 409 })); }
    return Promise.resolve(wire(detail));
  }));
  renderWithDesign(<GoldenDraftEditor request={request} open canWriteProfile onClose={vi.fn()} onSaved={vi.fn()} />);
  fireEvent.change(await screen.findByRole('textbox', { name: '搜索锚点' }), { target: { value: '总计金额' } });
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
  expect(await screen.findByText(/draft stale/)).toBeVisible();
  expect(screen.getByRole('textbox', { name: '搜索锚点' })).toHaveValue('总计金额');
  expect(writes).toHaveLength(1);
  expect(writes[0].expectedVersionNo).toBe('9007199254740993123');
  expect(writes[0].stageConfig).toEqual(version.stageConfig.map(stage => stage.stageCode === 'EXTRACT' ? { ...stage, safeParameters: { ...stage.safeParameters, layoutRules: { version: 'v2', fields: [{ ...rule, anchor: { text: '总计金额' } }] } } } : stage));
});
it('publishes the returned draft identity to the next-run selection without publishing or running', async () => {
  const saved = vi.fn(); const writes: string[] = [];
  vi.stubGlobal('fetch', vi.fn((url: string, init?: RequestInit) => {
    if (init?.method === 'PUT') { writes.push(url); return Promise.resolve(wire({ ...version, rowVersionNo: '9007199254740993124', contentHash: 'd'.repeat(64) })); }
    return Promise.resolve(wire(detail));
  }));
  renderWithDesign(<GoldenDraftEditor request={request} open canWriteProfile onClose={vi.fn()} onSaved={saved} />);
  fireEvent.change(await screen.findByRole('textbox', { name: '搜索锚点' }), { target: { value: '总计' } });
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
  expect(await screen.findByText('已保存草稿，尚未运行')).toBeVisible();
  expect(within(screen.getByRole('dialog')).queryByText('已保存草稿，尚未运行')).not.toBeInTheDocument();
  await waitFor(() => expect(saved).toHaveBeenCalledWith(expect.objectContaining({ kind: 'DRAFT_SNAPSHOT', versionId: '51', rowVersion: '9007199254740993124', contentHash: 'd'.repeat(64) }), 'test'));
  expect(writes).toEqual(['/api/v1/file-parsing/profiles/test/draft']);
});

it('leaves route blocking to its parent when a clean editor shares an unknown-submit owner', async () => {
  // Router-only Request: match existing tests for Node/jsdom AbortSignal realms.
  const NativeRequest = Request;
  vi.stubGlobal('Request', class extends NativeRequest { constructor(input: RequestInfo | URL, init?: RequestInit) { super(input, { ...init, signal: undefined }); } });
  vi.stubGlobal('fetch', vi.fn(() => Promise.resolve(wire(detail))));
  const router = createMemoryRouter([{ path: '/', element: <><DraftRouteGuard blocked /><GoldenDraftEditor request={request} open canWriteProfile guardNavigation={false} onClose={vi.fn()} onSaved={vi.fn()} /></> }, { path: '/other', element: <div>other-route</div> }]);
  renderWithDesign(<RouterProvider router={router} />);
  await screen.findByRole('textbox', { name: '搜索锚点' });
  act(() => { void router.navigate('/other'); });
  expect(await screen.findByRole('button', { name: '继续编辑' })).toBeInTheDocument();
  expect(router.state.location.pathname).toBe('/');
  fireEvent.click(screen.getByRole('button', { name: '继续编辑' }));
  await waitFor(() => expect(router.state.blockers.size).toBe(1));
  expect(router.state.location.pathname).toBe('/');
  router.dispose();
});
