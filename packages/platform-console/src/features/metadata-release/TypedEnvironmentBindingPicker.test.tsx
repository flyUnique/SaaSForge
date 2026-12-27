import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import { TypedEnvironmentBindingPicker } from './TypedEnvironmentBindingPicker';
import * as api from '../../shared/api/metadataReleaseApi';
vi.mock('../../shared/api/metadataReleaseApi', () => ({ listEnvironmentBindingCandidates: vi.fn() }));
const value = { kind: 'CODE_EXECUTOR' as const, owner: { scope: 'GLOBAL' as const, appId: null, tenantId: null }, code: 'target-executor', version: 'a'.repeat(64) };
const candidate = { value, label: '目标执行器', targetConfigRevision: 'b'.repeat(64) };
beforeEach(() => { vi.resetAllMocks(); vi.mocked(api.listEnvironmentBindingCandidates).mockResolvedValue({ items: [candidate], nextOffset: null }); });
it('selects the authorized typed target without numeric ID inputs', async () => {
  const change = vi.fn(); render(<TypedEnvironmentBindingPicker installationId="9007199254740993" logicalKey="executor" kind="CODE_EXECUTOR" onChange={change} />);
  fireEvent.click(await screen.findByRole('radio', { name: '目标执行器' }));
  expect(change).toHaveBeenCalledWith(value);
  expect(screen.queryByLabelText('目标资源版本 ID')).not.toBeInTheDocument();
  expect(api.listEnvironmentBindingCandidates).toHaveBeenCalledWith('9007199254740993', 'executor', 0, 20, '');
});
it('ignores stale candidates after the installation changes', async () => {
  let resolve!: (page: api.EnvironmentBindingCandidatePage) => void;
  vi.mocked(api.listEnvironmentBindingCandidates).mockReturnValueOnce(new Promise((done) => { resolve = done; }));
  const change = vi.fn(); const view = render(<TypedEnvironmentBindingPicker installationId="1" logicalKey="executor" kind="CODE_EXECUTOR" onChange={change} />);
  view.rerender(<TypedEnvironmentBindingPicker installationId="2" logicalKey="executor" kind="CODE_EXECUTOR" onChange={change} />);
  await screen.findByRole('radio', { name: '目标执行器' });
  await act(async () => { resolve({ items: [{ ...candidate, label: '旧环境执行器' }], nextOffset: null }); });
  expect(screen.queryByText('旧环境执行器')).not.toBeInTheDocument();
});
it('shows retry after candidate loading fails and keeps selection disabled during submission', async () => {
  vi.mocked(api.listEnvironmentBindingCandidates).mockRejectedValueOnce(new Error('候选服务不可用'));
  const change = vi.fn(); render(<TypedEnvironmentBindingPicker installationId="1" logicalKey="executor" kind="CODE_EXECUTOR" disabled onChange={change} />);
  await screen.findByText('候选服务不可用');
  expect(screen.getByRole('button', { name: '刷新候选' })).toBeDisabled();
  expect(change).not.toHaveBeenCalled();
});
it('can fetch the next native page when the previous page contains no compatible values', async () => {
  vi.mocked(api.listEnvironmentBindingCandidates).mockResolvedValueOnce({ items: [], nextOffset: 20 });
  render(<TypedEnvironmentBindingPicker installationId="1" logicalKey="executor" kind="CODE_EXECUTOR" onChange={vi.fn()} />);
  await waitFor(() => expect(screen.getByRole('button', { name: '加载更多候选' })).toBeEnabled());
  fireEvent.click(screen.getByRole('button', { name: '加载更多候选' }));
  expect(await screen.findByRole('radio', { name: '目标执行器' })).toHaveFocus();
  expect(api.listEnvironmentBindingCandidates).toHaveBeenLastCalledWith('1', 'executor', 20, 20, '');
});

it('keeps the search editable and discards the late initial list after a more specific search', async () => {
  let finish!: (data: api.EnvironmentBindingCandidatePage) => void;
  vi.mocked(api.listEnvironmentBindingCandidates).mockReturnValueOnce(new Promise(resolve => { finish = resolve; }));
  render(<TypedEnvironmentBindingPicker installationId="1" logicalKey="executor" kind="CODE_EXECUTOR" />);
  const input = screen.getByLabelText('搜索目标候选');
  expect(input).toBeEnabled();
  fireEvent.change(input, { target: { value: '目标' } });
  fireEvent.keyDown(input, { key: 'Enter', keyCode: 13 });
  await screen.findByRole('radio', { name: '目标执行器' });
  expect(api.listEnvironmentBindingCandidates).toHaveBeenLastCalledWith('1', 'executor', 0, 20, '目标');
  await act(async () => { finish({ items: [{ ...candidate, label: '旧结果' }], nextOffset: 20 }); });
  expect(screen.queryByText('旧结果')).not.toBeInTheDocument();
  expect(screen.queryByText('加载更多候选')).not.toBeInTheDocument();
  expect(screen.getByRole('radio', { name: '目标执行器' })).toBeEnabled();
});

it('paginates the submitted filter and removes stale choices on a failed replacement search', async () => {
  const list = vi.mocked(api.listEnvironmentBindingCandidates);
  list.mockResolvedValueOnce({ items: [candidate], nextOffset: 20 });
  render(<TypedEnvironmentBindingPicker installationId="1" logicalKey="executor" kind="CODE_EXECUTOR" />);
  await screen.findByRole('radio');
  const input = screen.getByLabelText('搜索目标候选');
  fireEvent.change(input, { target: { value: '未提交' } });
  fireEvent.click(screen.getByRole('button', { name: '加载更多候选' }));
  await waitFor(() => expect(screen.queryByText('加载更多候选')).not.toBeInTheDocument());
  expect(list).toHaveBeenLastCalledWith('1', 'executor', 20, 20, '');
  expect(screen.getAllByRole('radio')).toHaveLength(1);
  list.mockRejectedValueOnce(new Error('查询暂不可用'));
  fireEvent.keyDown(input, { key: 'Enter', keyCode: 13 });
  await screen.findByText('查询暂不可用');
  expect(screen.queryByRole('radio')).not.toBeInTheDocument();
  expect(input).toHaveValue('未提交');
  fireEvent.click(screen.getByRole('button', { name: '刷新候选' }));
  await screen.findByRole('radio');
  expect(screen.getByRole('button', { name: '刷新候选' })).toHaveFocus();
  expect(list).toHaveBeenLastCalledWith('1', 'executor', 0, 20, '未提交');
});
