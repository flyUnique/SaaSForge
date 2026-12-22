import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, expect, it, vi } from 'vitest';
import * as api from '../../shared/api/identitySyncApi';
import { IdentitySyncPanel } from './IdentitySyncPanel';
vi.mock('../../shared/api/identitySyncApi', () => ({ listDirectorySources: vi.fn(), pageDirectorySyncRuns: vi.fn(), pageDirectoryIdentityCandidates: vi.fn(), startDirectorySync: vi.fn() }));
const page = { items: [], total: 0, totalPages: 0, hasNext: false, pageNo: 1, pageSize: 20 };
beforeEach(() => { vi.clearAllMocks(); vi.mocked(api.pageDirectorySyncRuns).mockResolvedValue(page); vi.mocked(api.pageDirectoryIdentityCandidates).mockResolvedValue(page); });
it('shows empty deployment configuration without an executable default source', async () => {
  vi.mocked(api.listDirectorySources).mockResolvedValue([]);
  render(<MemoryRouter><IdentitySyncPanel canRun canBind={false} canUnbind={false} /></MemoryRouter>);
  expect(await screen.findByText('尚未配置可用的内部员工来源')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '开始同步' })).toBeDisabled();
});
it('keeps load errors visible and retries source loading', async () => {
  vi.mocked(api.listDirectorySources).mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce([]);
  render(<MemoryRouter><IdentitySyncPanel canRun={false} canBind={false} canUnbind={false} /></MemoryRouter>);
  fireEvent.click(await screen.findByRole('button', { name: '重试来源' }));
  await waitFor(() => expect(api.listDirectorySources).toHaveBeenCalledTimes(2));
  expect(screen.queryByRole('button', { name: '开始同步' })).not.toBeInTheDocument();
});
it('ignores a source response arriving after the owner unmounts', async () => {
  let resolve!: (value: { sourceCode: string; displayName: string }[]) => void;
  vi.mocked(api.listDirectorySources).mockReturnValue(new Promise(r => { resolve = r; }));
  const owner = render(<MemoryRouter><IdentitySyncPanel canRun canBind={false} canUnbind={false} /></MemoryRouter>);
  owner.unmount(); resolve([{ sourceCode: 'old', displayName: '旧来源' }]);
  await Promise.resolve(); expect(api.pageDirectoryIdentityCandidates).not.toHaveBeenCalled();
});
it('locks duplicate sync submissions until the accepted run resolves', async () => {
  vi.mocked(api.listDirectorySources).mockResolvedValue([{ sourceCode: 'company', displayName: '公司员工' }]);
  let resolve!: (value: Awaited<ReturnType<typeof api.startDirectorySync>>) => void;
  vi.mocked(api.startDirectorySync).mockReturnValue(new Promise(r => { resolve = r; }));
  vi.stubGlobal('crypto', { randomUUID: () => 'request-1' });
  const owner = render(<MemoryRouter><IdentitySyncPanel canRun canBind={false} canUnbind={false} /></MemoryRouter>);
  const submit = screen.getByRole('button', { name: '开始同步' });
  await waitFor(() => expect(submit).not.toBeDisabled());
  fireEvent.click(submit); fireEvent.click(submit);
  await waitFor(() => expect(api.startDirectorySync).toHaveBeenCalledTimes(1));
  expect(api.startDirectorySync).toHaveBeenCalledWith('company', 'request-1');
  owner.unmount(); resolve({ runId: '91' } as Awaited<ReturnType<typeof api.startDirectorySync>>); vi.unstubAllGlobals();
});
