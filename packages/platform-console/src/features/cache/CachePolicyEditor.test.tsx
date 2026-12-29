import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { fireEvent, screen, waitFor } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import { CachePolicyEditor } from './CachePolicyEditor';
import type { CacheScene } from '../../entities/cache/types';
const scene: CacheScene = { code: 'content', displayName: '内容正文', resourceType: 'TEST_CONTENT', exactReadOnlyContent: true, allowedModes: ['OFF', 'LOCAL', 'REDIS', 'TIERED'], maximumTtlSeconds: 300,
  maximumEntries: 1000, maximumWeightBytes: '1048576', maximumEntryBytes: 1024, allowNegative: false, redisAvailable: false, defaultPolicy: { mode: 'OFF', localTtlSeconds: 10, redisTtlSeconds: 30, negativeTtlSeconds: 0, maximumEntries: 1000, maximumWeightBytes: '1048576', maximumEntryBytes: 1024, allowSourceFallback: true } };
it('initializes an unconfigured scene using its declared metadata default', async () => {
  const defaultPolicy = { mode: 'LOCAL' as const, localTtlSeconds: 60, redisTtlSeconds: 300, negativeTtlSeconds: 0,
    maximumEntries: 1000, maximumWeightBytes: '1048576', maximumEntryBytes: 1024, allowSourceFallback: true };
  const declaredScene = { ...scene, defaultPolicy };
  const save = vi.fn().mockResolvedValue({ configurationStatus: 'DRAFT' });
  render(<CachePolicyEditor scene={declaredScene} canWrite onSave={save} />);
  expect(screen.getByRole('radio', { name: 'LOCAL' })).toBeChecked();
  expect(screen.getByLabelText('L1 TTL（秒）')).toHaveValue('60');
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
  await waitFor(() => expect(save).toHaveBeenCalledWith(defaultPolicy, '0'));
});
it('restricts unavailable modes and keeps edits after conflict', async () => {
  const save = vi.fn().mockRejectedValue(new Error('版本冲突，请刷新后重试'));
  render(<CachePolicyEditor scene={scene} canWrite onSave={save} />);
  expect(screen.getByRole('radio', { name: 'REDIS' })).toBeDisabled();
  fireEvent.change(screen.getByLabelText('L1 TTL（秒）'), { target: { value: '20' } });
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
  expect(await screen.findByText('版本冲突，请刷新后重试')).toBeInTheDocument();
  expect(screen.getByLabelText('L1 TTL（秒）')).toHaveValue('20');
  await waitFor(() => expect(save).toHaveBeenCalledTimes(1));
});
it('shows durable save separately from pending application without resubmitting', async () => {
  const save = vi.fn().mockResolvedValue({ savedRevision: '4', appliedRevision: '3', configurationStatus: 'PENDING' });
  render(<CachePolicyEditor scene={scene} canWrite onSave={save} />);
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
  expect(await screen.findByText(/已保存修订 4，当前节点待生效/)).toBeInTheDocument();
  expect(save).toHaveBeenCalledTimes(1);
});

it('saves a draft with the retained publication CAS without claiming runtime activation', async () => {
  const save = vi.fn().mockResolvedValue({ savedRevision: '5', appliedRevision: '0', configurationStatus: 'DRAFT' });
  render(<CachePolicyEditor scene={scene} canWrite expectedVersion="8" onSave={save} />);
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
  expect(await screen.findByText('草稿已保存，发布后生效')).toBeInTheDocument();
  expect(save).toHaveBeenCalledWith(expect.any(Object), '8');
  expect(screen.queryByText(/当前节点已生效/)).not.toBeInTheDocument();
});

it('rechecks the entry limit when the local capacity changes', async () => {
  const save = vi.fn().mockResolvedValue({ configurationStatus: 'DRAFT' });
  render(<CachePolicyEditor scene={scene} canWrite onSave={save} />);
  const capacity = screen.getByLabelText('本地容量（字节）');
  fireEvent.change(capacity, { target: { value: '512' } });
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
  expect(await screen.findByText('单条上限不能超过本地容量')).toBeInTheDocument();
  expect(save).not.toHaveBeenCalled();
  fireEvent.change(capacity, { target: { value: '1024' } });
  await waitFor(() => expect(screen.queryByText('单条上限不能超过本地容量')).not.toBeInTheDocument());
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
  await waitFor(() => expect(save).toHaveBeenCalledWith(
    expect.objectContaining({ maximumWeightBytes: '1024', maximumEntryBytes: 1024 }), '0'
  ));
});

it('honors the scene flag for negative entries and leaves invalid TTLs editable until corrected', async () => {
  const save = vi.fn().mockResolvedValue({ configurationStatus: 'DRAFT' });
  const { rerender } = render(<CachePolicyEditor scene={scene} canWrite onSave={save} />);
  const negative = () => screen.getByRole('spinbutton', { name: /空结果 TTL/ });
  expect(negative()).toBeDisabled();
  expect(negative()).toHaveValue('0');
  const optional = { ...scene, exactReadOnlyContent: false, allowNegative: true };
  rerender(<CachePolicyEditor scene={optional} canWrite onSave={save} />);
  expect(negative()).toBeEnabled();
  for (const invalid of ['-1', '0.5', '301']) {
    fireEvent.change(negative(), { target: { value: invalid } });
    fireEvent.blur(negative());
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    expect(await screen.findByText('请输入 0 至 300 的整数')).toBeVisible();
    expect(negative()).toHaveValue(invalid);
    expect(save).not.toHaveBeenCalled();
  }
  fireEvent.change(negative(), { target: { value: '300' } });
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
  await waitFor(() => expect(save).toHaveBeenCalledWith(expect.objectContaining({ negativeTtlSeconds: 300 }), '0'));
});
