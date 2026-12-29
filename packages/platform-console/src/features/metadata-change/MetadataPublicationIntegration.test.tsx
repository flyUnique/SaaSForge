import { App } from 'antd';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import { MetadataVersionDrawer } from './MetadataVersionDrawer';
import type { MetadataRevision } from '../../entities/metadata-change/types';
import { getMetadataPublication, publishMetadata } from '../../shared/api/metadataPublicationApi';

vi.mock('../../shared/api/metadataPublicationApi', () => ({ getMetadataPublication: vi.fn(), publishMetadata: vi.fn() }));

it('publishes selected history and refreshes both authoritative history and owning resource', async () => {
  const revision: MetadataRevision = { id: '81', identity: { scope: 'APP', resourceType: 'REPORT', resourceKey: 'sample' },
    versionNo: '1', current: true, canRestore: false, lifecycle: 'DRAFT', effective: false, contentRevision: 'r:1' };
  const list = vi.fn().mockResolvedValue({ items: [revision], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
  const source = { list, get: vi.fn(), compare: vi.fn() };
  const onPublished = vi.fn();
  const state = { revisionId: '81', contentRevision: 'r:1', actions: [{ action: 'PUBLISH' as const, label: '发布', available: true }] };
  vi.mocked(getMetadataPublication).mockResolvedValue(state);
  vi.mocked(publishMetadata).mockImplementation(async () => {
    list.mockResolvedValue({ items: [{ ...revision, lifecycle: 'PUBLISHED', effective: true, contentRevision: 'r:2' }], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
    return { ...state, contentRevision: 'r:2', actions: [] };
  });
  render(<App><MetadataVersionDrawer open identity={revision.identity} onClose={vi.fn()} dataSource={source}
    publicationEnabled onPublished={onPublished} /></App>);
  const publish = await screen.findByRole('button', { name: /^发\s*布$/ });
  publish.focus();
  fireEvent.click(publish);
  fireEvent.change(screen.getByRole('textbox', { name: '操作原因' }), { target: { value: '依赖检查完成' } });
  const confirm = screen.getByRole('button', { name: '确认发布' });
  confirm.focus();
  fireEvent.click(confirm);
  await waitFor(() => expect(onPublished).toHaveBeenCalledWith('81'));
  await waitFor(() => expect(list).toHaveBeenCalledTimes(2));
  expect(await screen.findAllByText('当前生效')).not.toHaveLength(0);
  const current = await screen.findByRole('button', { name: '查看版本 1' });
  expect(current).toHaveAttribute('aria-current', 'true');
  await waitFor(() => expect(current).toHaveFocus());
});
