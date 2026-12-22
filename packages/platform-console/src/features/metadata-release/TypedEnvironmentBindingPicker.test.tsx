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
  await screen.findByRole('radio', { name: '目标执行器' });
  expect(api.listEnvironmentBindingCandidates).toHaveBeenLastCalledWith('1', 'executor', 20, 20, '');
});
