import { cleanup, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { fixtureEntry } from '../diagnostics/diagnosticFixtures';
import { GoldenRulePanel } from './GoldenRulePanel';
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
const target = { side: 'CANDIDATE' as const, kind: 'DRAFT_SNAPSHOT' as const, profileId: '4', versionId: '51', rowVersion: '1', contentHash: 'b'.repeat(64), planDigest: 'c'.repeat(64) };
it('keeps actual diagnostic facts readable without fetching Profile metadata when permission is absent', () => {
  const fetcher = vi.fn(); vi.stubGlobal('fetch', fetcher);
  renderWithDesign(<GoldenRulePanel entry={fixtureEntry()} target={target} canReadProfile={false} canWriteProfile={false} />);
  expect(screen.getByText('/fields/0')).toBeVisible();
  expect(screen.getByText(/需要配置读取权限/)).toBeVisible();
  expect(fetcher).not.toHaveBeenCalled();
});
it('does not substitute a changed current draft for historical frozen rules', async () => {
  const profile = { profileId: '4', profileCode: 'test', displayName: 'Test', businessHandlerCode: 'handler', status: 'ACTIVE', rowVersionNo: '1', summaryColumns: [] };
  const version = { ...profile, profileVersionId: '51', versionNo: 2, status: 'DRAFT', contentHash: 'd'.repeat(64), rowVersionNo: '2', inputPolicy: { allowedContentTypes: ['image/png'], maxBytes: '1000', maxPages: 1, maxPixelsPerPage: '1000' }, stageConfig: [], outputSchema: {}, qualityPolicy: { minQualityScore: 0 }, reviewPolicy: { required: true }, retentionPolicy: { intermediateDays: 1 } };
  vi.stubGlobal('fetch', vi.fn((url: string) => Promise.resolve(new Response(JSON.stringify({ success: true, data: url.endsWith('/profiles') ? [profile] : { ...profile, versions: [version], draftVersion: version } })))));
  renderWithDesign(<GoldenRulePanel entry={fixtureEntry()} target={target} canReadProfile canWriteProfile={false} />);
  expect(await screen.findByText(/无法还原该运行的冻结配置/)).toBeVisible();
  expect(screen.queryByText('原运行规则内容')).not.toBeInTheDocument();
});
