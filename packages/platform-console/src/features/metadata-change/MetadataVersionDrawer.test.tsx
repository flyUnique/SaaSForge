import { App } from 'antd';
import { act, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { getMetadataPublication, publishMetadata } from '../../shared/api/metadataPublicationApi';
import { nativeMetadataPresentations } from './nativeMetadataPresentation';
import { MetadataVersionDrawer } from './MetadataVersionDrawer';
import { compareMetadataVersions, getMetadataRevision, listMetadataVersions } from '../../shared/api/metadataChangeApi';
import type { MetadataRevision } from '../../entities/metadata-change/types';
vi.mock('../../shared/api/metadataPublicationApi', () => ({ getMetadataPublication: vi.fn(), publishMetadata: vi.fn() }));
vi.mock('../../shared/api/metadataChangeApi', () => ({ listMetadataVersions: vi.fn(), getMetadataRevision: vi.fn(), compareMetadataVersions: vi.fn() }));
const revision: MetadataRevision = { id: '101', identity: { scope: 'APP', resourceType: 'CUSTOM', resourceKey: 'one' }, versionNo: '1',
  operation: 'CREATE', snapshot: { schemaVersion: 1, canonicalJson: '{"mode":"LOCAL","settings":{"enabled":true}}', digest: 'a'.repeat(64) },
  changedBy: '42', entryAppId: '2', entryTenantId: '9', changedAt: '2026-09-26', current: false, canRestore: false };
const page = { items: [revision], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false };
const latest = { ...revision, id: '103', versionNo: '3', current: true, canRestore: false, operation: 'UPDATE' as const };
function deferred<T>() { let resolve!: (value: T) => void; const promise = new Promise<T>(finish => { resolve = finish; }); return { promise, resolve }; }
afterEach(() => { vi.resetAllMocks(); });
it.each([
  ['AGENT_RELEASE', 'Agent 发布版本 · one'],
  ['AGENT_SKILL_RELEASE', '技能版本 · one'],
  ['CONTRACT_TEMPLATE', '合同模板版本 · one']
])('names the %s history drawer with one version suffix', async (resourceType, title) => {
  vi.mocked(listMetadataVersions).mockResolvedValue(page);
  render(<MetadataVersionDrawer open identity={{ ...revision.identity, resourceType }} onClose={() => {}}
    presentation={nativeMetadataPresentations[resourceType]} />);
  expect(await screen.findByRole('button', { name: '查看版本 1' })).toBeVisible();
  expect(screen.getByRole('dialog')).toHaveAccessibleName(title);
});
it('renders injected field labels and nested unknown fields, with formatted raw JSON collapsed', async () => {
  vi.mocked(listMetadataVersions).mockResolvedValue(page);
  render(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} onRestore={vi.fn()}
    presentation={{ resourceLabel: '配置', fields: [{ path: '/mode', label: '缓存模式', formatValue: value => value === 'LOCAL' ? '本地缓存' : String(value) }] }} />);
  const content = await screen.findByRole('region', { name: '版本内容' });
  expect(within(content).getByText('缓存模式')).toBeInTheDocument();
  expect(within(content).getByText('本地缓存')).toBeInTheDocument();
  expect(within(content).getByText('settings / enabled')).toBeInTheDocument();
  expect(within(content).getByText('是')).toBeInTheDocument();
  const raw = screen.getByText('查看原始 JSON').closest('details');
  expect(raw).not.toHaveAttribute('open');
  expect(raw?.querySelector('pre')?.textContent).toBe('{\n  "mode": "LOCAL",\n  "settings": {\n    "enabled": true\n  }\n}');
  expect(screen.queryByRole('button', { name: '恢复为新版本' })).not.toBeInTheDocument();
});
it('ignores an old list after changing identity', async () => {
  const old = deferred<typeof page>();
  vi.mocked(listMetadataVersions).mockReturnValueOnce(old.promise).mockResolvedValueOnce({ ...page, items: [latest] });
  const view = render(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} />);
  view.rerender(<MetadataVersionDrawer open identity={{ ...revision.identity, resourceKey: 'two' }} onClose={() => {}} />);
  expect(await screen.findByRole('button', { name: '查看版本 3' })).toBeInTheDocument();
  await act(async () => { old.resolve(page); });
  expect(screen.queryByRole('button', { name: '查看版本 1' })).not.toBeInTheDocument();
});
it('separates latest edit from effective status and never restores current content', async () => {
  vi.mocked(listMetadataVersions).mockResolvedValue({ ...page, items: [{ ...latest, effective: false, lifecycle: 'DRAFT', canRestore: true }] });
  render(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} onRestore={vi.fn()} />);
  const content = await screen.findByRole('region', { name: '版本内容' });
  expect(content).toHaveTextContent('最新编辑');
  expect(content).toHaveTextContent('草稿');
  expect(content).not.toHaveTextContent('已发布');
  expect(screen.queryByRole('button', { name: '恢复为新版本' })).not.toBeInTheDocument();
});
it('keeps deleted tombstones visible and opens predecessor across pages without restoring tombstone', async () => {
  const deleted = { ...latest, predecessorId: '101', operation: 'DELETE' as const, snapshot: undefined, canRestore: true };
  vi.mocked(listMetadataVersions).mockResolvedValue({ ...page, items: [deleted], total: 2 });
  vi.mocked(getMetadataRevision).mockResolvedValue({ ...revision, canRestore: true });
  render(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} onRestore={vi.fn()} />);
  expect(await screen.findByText('配置已删除，历史内容仍保留')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '恢复为新版本' })).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: /查看删除前版本/ }));
  expect(await screen.findByRole('button', { name: '恢复为新版本' })).toBeInTheDocument();
  expect(screen.getByRole('region', { name: '版本内容' })).toHaveTextContent('LOCAL');
});
it('resolves restore provenance to a navigable version label and requires a content preview confirmation', async () => {
  const restored = { ...latest, operation: 'RESTORE' as const, restoredFromRevisionId: '101' };
  vi.mocked(listMetadataVersions).mockResolvedValue({ ...page, items: [restored] });
  vi.mocked(getMetadataRevision).mockResolvedValue({ ...revision, canRestore: true });
  const restore = vi.fn().mockResolvedValue(undefined);
  render(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} onRestore={restore} />);
  const link = await screen.findByRole('button', { name: '恢复来源：版本 1' });
  expect(screen.queryByText('恢复来源：101')).not.toBeInTheDocument();
  fireEvent.click(link);
  fireEvent.click(await screen.findByRole('button', { name: '恢复为新版本' }));
  expect(restore).not.toHaveBeenCalled();
  const dialog = await screen.findByRole('dialog', { name: '恢复版本 1 的内容' });
  expect(dialog).toHaveTextContent('LOCAL');
  expect(dialog).toHaveTextContent('不会删除现有历史');
  fireEvent.click(within(dialog).getByRole('button', { name: '确认恢复并创建新版本' }));
  await act(async () => {});
  expect(restore).toHaveBeenCalledWith('101');
});
it('discards an old detail request after selecting a newer visible version', async () => {
  const old = deferred<MetadataRevision>();
  const deleted = { ...latest, predecessorId: '101', operation: 'DELETE' as const, snapshot: undefined };
  vi.mocked(listMetadataVersions).mockResolvedValue({ ...page, items: [deleted, { ...revision, id: '102', versionNo: '2' }] });
  vi.mocked(getMetadataRevision).mockReturnValue(old.promise);
  render(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} />);
  fireEvent.click(await screen.findByRole('button', { name: /查看删除前版本/ }));
  fireEvent.click(screen.getByRole('button', { name: '查看版本 2' }));
  await act(async () => { old.resolve(revision); });
  expect(screen.getByRole('region', { name: '版本内容' })).toHaveTextContent('版本 2');
});
it('orders comparisons by version, presents direction and discards response when selection changes', async () => {
  const old = deferred<{ leftId: string; rightId: string; compatible: boolean; differences: { path: string; beforeJson: string; afterJson: string }[] }>();
  vi.mocked(listMetadataVersions).mockResolvedValue({ ...page, items: [latest, { ...revision, id: '102', versionNo: '2' }, revision] });
  vi.mocked(compareMetadataVersions).mockReturnValue(old.promise);
  render(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} />);
  fireEvent.click(await screen.findByRole('checkbox', { name: '选择版本 3 参与比较' }));
  fireEvent.click(screen.getByRole('checkbox', { name: '选择版本 1 参与比较' }));
  fireEvent.click(screen.getByRole('button', { name: '比较所选版本' }));
  expect(compareMetadataVersions).toHaveBeenCalledWith(revision.identity, '101', '103');
  fireEvent.click(screen.getByRole('checkbox', { name: '选择版本 1 参与比较' }));
  await act(async () => { old.resolve({ leftId: '101', rightId: '103', compatible: true, differences: [{ path: '/mode', beforeJson: '"LOCAL"', afterJson: '"STALE"' }] }); });
  expect(screen.queryByText('STALE')).not.toBeInTheDocument();
  vi.mocked(compareMetadataVersions).mockResolvedValue({ leftId: '102', rightId: '103', compatible: true, differences: [{ path: '/mode', beforeJson: '"LOCAL"', afterJson: '"REDIS"' }] });
  fireEvent.click(screen.getByRole('checkbox', { name: '选择版本 2 参与比较' }));
  fireEvent.click(screen.getByRole('button', { name: '比较所选版本' }));
  expect(await screen.findByText('版本 2 → 版本 3')).toBeInTheDocument();
  expect(screen.getByRole('columnheader', { name: '版本 2 · 原值' })).toBeInTheDocument();
  expect(screen.getByRole('columnheader', { name: '版本 3 · 新值' })).toBeInTheDocument();
});
it('can compare an older page with the initial selection and clears it on resource change', async () => {
  const first = { ...latest, id: '121', versionNo: '21' };
  vi.mocked(listMetadataVersions).mockResolvedValueOnce({ ...page, total: 21, items: [first] })
    .mockResolvedValueOnce({ ...page, pageNo: 2, total: 21 })
    .mockResolvedValueOnce({ ...page, total: 21, items: [first] });
  vi.mocked(compareMetadataVersions).mockResolvedValue({ leftId: '101', rightId: '121', compatible: true, differences: [] });
  const view = render(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} />);
  fireEvent.click(await screen.findByRole('checkbox', { name: '选择版本 21 参与比较' }));
  fireEvent.click(screen.getByTitle('2'));
  fireEvent.click(await screen.findByRole('checkbox', { name: '选择版本 1 参与比较' }));
  const compare = screen.getByRole('button', { name: '比较所选版本' });
  expect(compare).toBeEnabled();
  fireEvent.click(compare);
  expect(compareMetadataVersions).toHaveBeenCalledWith(revision.identity, '101', '121');
  expect(await screen.findByRole('region', { name: '版本差异' })).toHaveTextContent('版本 1 → 版本 21');
  view.rerender(<MetadataVersionDrawer open identity={{ ...revision.identity, resourceKey: 'two' }} onClose={() => {}} />);
  expect(await screen.findByRole('checkbox', { name: '选择版本 21 参与比较' })).not.toBeChecked();
  expect(screen.getByRole('button', { name: '比较所选版本' })).toBeDisabled();
});

it('discards detail and comparison results from an old page', async () => {
  const detail = deferred<MetadataRevision>();
  const comparison = deferred<{ leftId: string; rightId: string; compatible: boolean; differences: [] }>();
  vi.mocked(listMetadataVersions).mockResolvedValueOnce({ ...page, total: 21, items: [{ ...latest, predecessorId: '100', operation: 'DELETE', snapshot: undefined }, revision] })
    .mockResolvedValueOnce({ ...page, total: 21, pageNo: 2, items: [{ ...revision, id: '99', versionNo: '0' }] });
  vi.mocked(getMetadataRevision).mockReturnValue(detail.promise);
  vi.mocked(compareMetadataVersions).mockReturnValue(comparison.promise);
  render(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} />);
  fireEvent.click(await screen.findByRole('button', { name: /查看删除前版本/ }));
  fireEvent.click(screen.getByRole('checkbox', { name: '选择版本 3 参与比较' }));
  fireEvent.click(screen.getByRole('checkbox', { name: '选择版本 1 参与比较' }));
  fireEvent.click(screen.getByRole('button', { name: '比较所选版本' }));
  fireEvent.click(screen.getByTitle('2'));
  expect(await screen.findByRole('button', { name: '查看版本 0' })).toBeInTheDocument();
  await act(async () => { detail.resolve(revision); comparison.resolve({ leftId: '101', rightId: '103', compatible: true, differences: [] }); });
  expect(screen.getByRole('region', { name: '版本内容' })).toHaveTextContent('版本 0');
  expect(screen.queryByText('版本 1 → 版本 3')).not.toBeInTheDocument();
});
it('lets users leave a pending page and ignores its late list response', async () => {
  const old = deferred<typeof page>();
  vi.mocked(listMetadataVersions).mockResolvedValueOnce({ ...page, items: [latest], total: 21 })
    .mockReturnValueOnce(old.promise).mockResolvedValueOnce({ ...page, items: [latest], total: 21 });
  render(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} />);
  await screen.findByRole('button', { name: '查看版本 3' });
  fireEvent.click(screen.getByTitle('2'));
  fireEvent.click(screen.getByTitle('1'));
  expect(await screen.findByRole('button', { name: '查看版本 3' })).toBeInTheDocument();
  await act(async () => { old.resolve({ ...page, total: 21, pageNo: 2 }); });
  expect(screen.queryByRole('button', { name: '查看版本 1' })).not.toBeInTheDocument();
});
it('rejects old detail and comparison results after changing resource identity', async () => {
  const detail = deferred<MetadataRevision>();
  const comparison = deferred<{ leftId: string; rightId: string; compatible: boolean; differences: [] }>();
  vi.mocked(listMetadataVersions).mockResolvedValueOnce({ ...page, items: [{ ...latest, predecessorId: '100', operation: 'DELETE', snapshot: undefined }, revision] })
    .mockResolvedValueOnce({ ...page, items: [{ ...latest, id: '104', versionNo: '4' }] });
  vi.mocked(getMetadataRevision).mockReturnValue(detail.promise);
  vi.mocked(compareMetadataVersions).mockReturnValue(comparison.promise);
  const view = render(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} />);
  fireEvent.click(await screen.findByRole('button', { name: /查看删除前版本/ }));
  fireEvent.click(screen.getByRole('checkbox', { name: '选择版本 3 参与比较' }));
  fireEvent.click(screen.getByRole('checkbox', { name: '选择版本 1 参与比较' }));
  fireEvent.click(screen.getByRole('button', { name: '比较所选版本' }));
  view.rerender(<MetadataVersionDrawer open identity={{ ...revision.identity, resourceKey: 'two' }} onClose={() => {}} />);
  await screen.findByRole('button', { name: '查看版本 4' });
  await act(async () => { detail.resolve(revision); comparison.resolve({ leftId: '101', rightId: '103', compatible: true, differences: [] }); });
  expect(screen.getByRole('region', { name: '版本内容' })).toHaveTextContent('版本 4');
  expect(screen.queryByText('版本 1 → 版本 3')).not.toBeInTheDocument();
});
it('shows a native published version and the provider read-only reason without inventing an action', async () => {
  vi.mocked(listMetadataVersions).mockResolvedValue({ ...page, items: [{ ...revision, operation: undefined, effective: true, lifecycle: 'PUBLISHED',
    entryTenantId: undefined, entryAppId: undefined, restoreUnavailableReason: '请在报表编辑器创建新版本' }] });
  render(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} onRestore={vi.fn()} />);
  const content = await screen.findByRole('region', { name: '版本内容' });
  expect(content).toHaveTextContent('当前生效');
  expect(content).toHaveTextContent('已发布');
  expect(content).not.toHaveTextContent('已创建');
  expect(screen.getByText('请在报表编辑器创建新版本')).toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '恢复为新版本' })).not.toBeInTheDocument();
});
it('renders lossless historical content and differences without conflating large integers', async () => {
  const snapshot = { schemaVersion: 1, canonicalJson: '{"id":9007199254740993,"amount":0.123456789012345678901,"text":"9007199254740993"}', digest: 'a'.repeat(64) };
  vi.mocked(listMetadataVersions).mockResolvedValue({ ...page, items: [{ ...latest, snapshot }, revision] });
  vi.mocked(compareMetadataVersions).mockResolvedValue({ leftId: '101', rightId: '103', compatible: true, differences: [
    { path: '/id', beforeJson: '9007199254740992', afterJson: '9007199254740993' },
    { path: '/amount', beforeJson: '0.123456789012345678900', afterJson: '0.123456789012345678901' }
  ] });
  render(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} />);
  const content = await screen.findByRole('region', { name: '版本内容' });
  expect(within(content).getAllByText('9007199254740993')).toHaveLength(2);
  expect(within(content).getByText('0.123456789012345678901')).toBeInTheDocument();
  expect(content.querySelector('details pre')?.textContent).toBe('{\n  "id": 9007199254740993,\n  "amount": 0.123456789012345678901,\n  "text": "9007199254740993"\n}');
  fireEvent.click(screen.getByRole('checkbox', { name: '选择版本 3 参与比较' }));
  fireEvent.click(screen.getByRole('checkbox', { name: '选择版本 1 参与比较' }));
  fireEvent.click(screen.getByRole('button', { name: '比较所选版本' }));
  const diff = await screen.findByRole('region', { name: '版本差异' });
  expect(within(diff).getByRole('cell', { name: '9007199254740992' })).toBeInTheDocument();
  expect(within(diff).getByRole('cell', { name: '9007199254740993' })).toBeInTheDocument();
  expect(within(diff).getByRole('cell', { name: '0.123456789012345678900' })).toBeInTheDocument();
  expect(within(diff).getByRole('cell', { name: '0.123456789012345678901' })).toBeInTheDocument();
});

it('renders absent native audit facts and exact TENANT ownership without fabricating effective state', async () => {
  const native = { ...revision, identity: { scope: 'TENANT' as const, resourceType: 'MESSAGE_TEMPLATE', resourceKey: 'one', appId: '2', tenantId: '9' }, changedAt: undefined, changedBy: undefined, operation: undefined, effective: undefined, lifecycle: 'PUBLISHED' };
  vi.mocked(listMetadataVersions).mockResolvedValue({ ...page, items: [native] });
  render(<MetadataVersionDrawer open identity={native.identity} onClose={() => {}} />);
  expect(await screen.findByText('租户范围 · MESSAGE_TEMPLATE')).toBeInTheDocument();
  expect(screen.getByText('记录时间：未记录')).toBeInTheDocument();
  expect(screen.getByText('操作人：未记录')).toBeInTheDocument();
  expect(screen.queryByText('当前生效')).not.toBeInTheDocument();
  expect(document.querySelector('time')).toBeNull();
});
it('replaces a data source with a fresh page and drops late comparison from the previous target', async () => {
  const oldCompare = deferred<Awaited<ReturnType<typeof compareMetadataVersions>>>();
  const oldSource = { list: vi.fn().mockResolvedValue({ ...page, items: [revision, latest], total: 41 }), get: vi.fn(), compare: vi.fn().mockReturnValue(oldCompare.promise) };
  const newSource = { list: vi.fn().mockResolvedValue({ ...page, items: [{ ...latest, versionNo: '9' }] }), get: vi.fn(), compare: vi.fn() };
  const view = render(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} dataSource={oldSource} />);
  fireEvent.click(await screen.findByLabelText('选择版本 1 参与比较'));
  fireEvent.click(screen.getByLabelText('选择版本 3 参与比较'));
  fireEvent.click(screen.getByRole('button', { name: '比较所选版本' }));
  fireEvent.click(screen.getByTitle('2'));
  view.rerender(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} dataSource={newSource} />);
  expect(await screen.findByRole('button', { name: '查看版本 9' })).toBeInTheDocument();
  expect(newSource.list.mock.calls[0][1]).toEqual({ pageNo: 1, pageSize: 20 });
  await act(async () => oldCompare.resolve({ leftId: '101', rightId: '103', compatible: true, differences: [{ path: '/old', beforeJson: '"private-old"', afterJson: '"old"' }] }));
  expect(screen.queryByText('private-old')).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: '比较所选版本' })).toBeDisabled();
});

it('labels a migration baseline separately from an authenticated user edit', async () => {
  vi.mocked(listMetadataVersions).mockResolvedValue({ ...page, items: [{ ...revision, operation: 'BASELINE',
    changedBy: undefined, entryAppId: undefined, entryTenantId: undefined }] });
  render(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} />);
  const content = await screen.findByRole('region', { name: '版本内容' });
  expect(content).toHaveTextContent('系统迁移基线');
  expect(content).toHaveTextContent('操作人：系统迁移');
});

it('does not describe a pending deletion as an already deleted runtime configuration', async () => {
  vi.mocked(listMetadataVersions).mockResolvedValue({ ...page, items: [{ ...latest, operation: 'DELETE',
    snapshot: undefined, lifecycle: 'DRAFT', effective: false }] });
  render(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} />);
  expect(await screen.findByText('删除尚未发布，当前生效策略保持不变')).toBeInTheDocument();
  expect(screen.getByRole('region', { name: '版本内容' })).toHaveTextContent('待发布删除');
  expect(screen.queryByText('当前已删除')).not.toBeInTheDocument();
});

it('retries the exact published version outside the new first page without selecting another version or replaying publication', async () => {
  const published = { revisionId: revision.id, contentRevision: '101:2', actions: [] };
  vi.mocked(getMetadataPublication).mockResolvedValueOnce({
    revisionId: revision.id, contentRevision: '101:1', actions: [{ action: 'PUBLISH', available: true, label: '发布' }]
  }).mockResolvedValue(published);
  vi.mocked(publishMetadata).mockResolvedValue(published);
  vi.mocked(listMetadataVersions).mockResolvedValueOnce(page).mockResolvedValue({ ...page, items: [latest], total: 21 });
  vi.mocked(getMetadataRevision).mockRejectedValueOnce(new Error('interrupted')).mockResolvedValue({ ...revision, effective: true });
  render(<App><MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} publicationEnabled /></App>);
  fireEvent.click(await screen.findByRole('button', { name: /^发\s*布$/ }));
  fireEvent.change(screen.getByRole('textbox', { name: '操作原因' }), { target: { value: '测试发布' } });
  fireEvent.click(screen.getByRole('button', { name: '确认发布' }));
  const reload = await screen.findByRole('button', { name: '重新加载' });
  expect(screen.queryByRole('region', { name: '版本内容' })).not.toBeInTheDocument();
  fireEvent.click(reload);
  const details = await screen.findByRole('region', { name: '版本内容' });
  expect(within(details).getByRole('heading', { name: '版本 1' })).toBeVisible();
  expect(details).toHaveTextContent('当前生效');
  expect(getMetadataRevision).toHaveBeenCalledTimes(2);
  expect(getMetadataRevision).toHaveBeenLastCalledWith(revision.identity, revision.id);
  expect(publishMetadata).toHaveBeenCalledTimes(1);
});

it('keeps keyboard focus on the boundary page and respects a later focus change while versions are loading', async () => {
  const pending = deferred<typeof page>();
  vi.mocked(listMetadataVersions)
    .mockResolvedValueOnce({ ...page, items: [latest], total: 21 })
    .mockReturnValueOnce(pending.promise);
  render(<MetadataVersionDrawer open identity={revision.identity} onClose={() => {}} />);
  await screen.findByRole('button', { name: '查看版本 3' });
  const pager = screen.getByTitle('2').parentElement!;
  const next = pager.querySelector<HTMLElement>('.ant-pagination-next')!;
  next.focus();
  fireEvent.keyDown(next, { key: 'Enter', code: 'Enter', keyCode: 13 });
  expect(screen.getByTitle('2')).toHaveFocus();
  const first = screen.getByTitle('1');
  first.focus();
  await act(async () => pending.resolve({ ...page, pageNo: 2, total: 21 }));
  expect(await screen.findByRole('button', { name: '查看版本 1' })).toBeInTheDocument();
  expect(first).toHaveFocus();
});
