import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { GoldenTargetPicker } from './GoldenTargetPicker';
const hash = 'a'.repeat(64);
export const profile = { profileId: '4', profileCode: 'actual', displayName: 'Actual', businessHandlerCode: 'h', status: 'ACTIVE', rowVersionNo: '1', summaryColumns: [] };
export const version = { ...profile, profileVersionId: '51', versionNo: 3, status: 'DRAFT', rowVersionNo: '9007199254740993', contentHash: hash, inputPolicy: { allowedContentTypes: ['image/png'], maxBytes: '100', maxPages: 1, maxPixelsPerPage: '100' }, stageConfig: [], outputSchema: {}, qualityPolicy: { minQualityScore: 0 }, reviewPolicy: { required: false }, retentionPolicy: { intermediateDays: 1 } };
const wire = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });
it('selects actual draft CAS/hash and clears it when the target identity changes; RULE_REPLAY makes no AI reads', async () => {
  const changed = vi.fn(); const urls: string[] = [];
  vi.stubGlobal('fetch', vi.fn((url: string) => { urls.push(url); return Promise.resolve(wire(url.endsWith('/profiles') ? [profile] : { ...profile, versions: [version], draftVersion: version })); }));
  renderWithDesign(<GoldenTargetPicker side="CANDIDATE" mode="RULE_REPLAY" onChange={changed} />);
  fireEvent.click(await screen.findByRole('button', { name: /候选 Profile Actual/ }));
  fireEvent.click(await screen.findByRole('button', { name: /DRAFT 3/ }));
  await waitFor(() => expect(changed).toHaveBeenLastCalledWith({ side: 'CANDIDATE', kind: 'DRAFT_SNAPSHOT', versionId: '51', rowVersion: '9007199254740993', contentHash: hash, templates: [] }));
  fireEvent.click(screen.getByRole('button', { name: '刷新候选版本' }));
  expect(changed).toHaveBeenLastCalledWith(null);
  expect(urls.every(url => !url.includes('/ai/') && !url.includes('metadata-changes'))).toBe(true);
});

it('uses native AI_PROMPT revision IDs and explicit scope, with the current server model association', async () => {
  const changed = vi.fn(); const urls: string[] = [];
  const snapshot = { useCaseCode: 'native-ai', executionMode: 'SYNC', allowRawInput: false, modelProfileCode: 'server-model', activeTemplateVersion: 21, enabled: true, versionNo: '1', createdAt: 'now', updatedAt: 'now' };
  vi.stubGlobal('fetch', vi.fn((url: string) => {
    urls.push(url);
    const second = url.includes('pageNo=2');
    const identity = { scope: 'APP', appId: '2', resourceType: 'AI_PROMPT', resourceKey: 'native-ai' };
    const items = Array.from({ length: second ? 1 : 20 }, (_, i) => ({
      id: second ? '9007199254740993' : String(100 + i), identity, versionNo: String(second ? 1 : 21 - i),
      current: !second && i === 0, canRestore: false, lifecycle: !second && i === 0 ? 'ACTIVE' : 'RETIRED'
    }));
    const data = url.includes('/metadata-changes/') ? { items, total: '21', pageNo: second ? 2 : 1, pageSize: 20, totalPages: '2', hasNext: !second }
      : url.endsWith('/ai/use-cases/native-ai') ? { useCaseCode: 'native-ai', sharedUseCase: snapshot, sharedTemplates: [], tenantTemplates: [] }
      : url.endsWith('/ai/use-cases') ? [{ ...snapshot, scope: 'APP_SHARED', hasTenantOverride: false }]
      : url.endsWith('/profiles') ? [profile] : { ...profile, versions: [{ ...version, status: 'PUBLISHED' }] };
    return Promise.resolve(wire(data));
  }));
  renderWithDesign(<GoldenTargetPicker side="CANDIDATE" mode="PARSE_COMPARE" onChange={changed} />);
  fireEvent.click(await screen.findByRole('button', { name: /候选 Profile Actual/ }));
  fireEvent.click(await screen.findByRole('button', { name: /PUBLISHED 3/ }));
  fireEvent.click(screen.getByRole('button', { name: '选择原生 AI 模板（可选）' }));
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '原生 AI 用例' }));
  fireEvent.click(await screen.findByText('native-ai · server-model'));
  const next = await screen.findByRole('button', { name: '下一页模板' });
  const prev = screen.getByRole('button', { name: '上一页模板' });
  await waitFor(() => expect(next).toBeEnabled());
  next.focus();
  fireEvent.click(next);
  const retired = await screen.findByRole('button', { name: /使用 APP 模板 9007199254740993/ });
  expect(prev).toHaveFocus();
  expect(next).toBeDisabled();
  fireEvent.click(retired);
  prev.focus();
  fireEvent.click(prev);
  await waitFor(() => expect(next).toHaveFocus());
  expect(prev).toBeDisabled();
  expect(changed).toHaveBeenLastCalledWith(expect.objectContaining({ templates: [{ useCaseCode: 'native-ai', templateId: '9007199254740993', metadataScope: 'APP' }] }));
  expect(screen.getByText('当前有效模型关联：server-model')).toBeVisible();
  expect(urls.some(url => url.includes('AI_PROMPT/native-ai/versions?') && url.includes('metadataScope=APP'))).toBe(true);
  expect(urls.every(url => !url.includes('tenantId=') && !url.includes('appId='))).toBe(true);
});
