import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import { MemoryRouter } from 'react-router-dom';
import * as api from '../../shared/api/identitySyncApi';
import { bindManagedTenantUsers } from '../../shared/api/iamApi';
import { IdentityBindingDialog } from './IdentityBindingDialog';
vi.mock('../../shared/api/identitySyncApi', () => ({ searchGlobalUserCandidates: vi.fn(), bindDirectoryIdentity: vi.fn() }));
vi.mock('../../shared/api/iamApi', () => ({ bindManagedTenantUsers: vi.fn() }));
beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(api.searchGlobalUserCandidates).mockResolvedValue({ items: [{ userId: '9007199254740993', username: 'employee', displayName: '测试员工' }], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
  vi.mocked(api.bindDirectoryIdentity).mockResolvedValue('91');
});
function openDialog() {
  render(<MemoryRouter><IdentityBindingDialog identity={{ identityId: '91', sourceCode: 'company', externalUuid: '-1', dingUserId: null, status: 'ACTIVE', bindingStatus: 'UNBOUND', maintenanceMode: 'AUTHENTICATION_ONLY', userId: null, username: null, displayName: null }} onClose={vi.fn()} onBound={vi.fn()} /></MemoryRouter>);
}

it('clears old paging, selection and errors when the user changes the search', async () => {
  const search = vi.mocked(api.searchGlobalUserCandidates);
  const first = { items: [{ userId: '91', username: 'employee', displayName: '员工' }], total: 21, pageNo: 1, pageSize: 20, totalPages: 2, hasNext: true };
  search.mockResolvedValueOnce(first).mockResolvedValueOnce({ ...first, pageNo: 2, hasNext: false })
    .mockRejectedValueOnce(new Error('offline'));
  openDialog();
  const keyword = screen.getByRole('textbox', { name: '搜索本地用户' });
  const find = screen.getByRole('button', { name: '搜索用户' });
  const next = screen.getByRole('button', { name: '下一页' });
  const previous = screen.getByRole('button', { name: '上一页' });
  fireEvent.click(find);
  await waitFor(() => expect(next).toBeEnabled());
  fireEvent.click(next);
  await waitFor(() => expect(previous).toBeEnabled());
  fireEvent.click(screen.getByRole('radio', { name: '员工（employee）' }));
  fireEvent.change(keyword, { target: { value: '其他' } });
  expect(previous).toBeDisabled();
  expect(next).toBeDisabled();
  expect(screen.getByRole('button', { name: '确认绑定' })).toBeDisabled();
  expect(screen.queryByRole('radio')).toBeNull();
  fireEvent.click(find);
  await screen.findByText('用户搜索失败，请重试');
  fireEvent.change(keyword, { target: { value: '测试' } });
  expect(screen.queryByText('用户搜索失败，请重试')).toBeNull();
  fireEvent.click(find);
  await screen.findByRole('radio', { name: '测试员工（employee）' });
  expect(search).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20, keyword: '测试' });
});

it('doesNotCreateTenantGrantWhenBindingIdentity', async () => {
  openDialog();
  fireEvent.change(screen.getByPlaceholderText('搜索本地用户名或姓名'), { target: { value: '测试' } });
  fireEvent.click(screen.getByRole('button', { name: '搜索用户' }));
  fireEvent.click(await screen.findByRole('radio', { name: '测试员工（employee）' }));
  fireEvent.click(screen.getByRole('button', { name: '确认绑定' }));
  await waitFor(() => expect(api.bindDirectoryIdentity).toHaveBeenCalledTimes(1));
  expect(api.bindDirectoryIdentity).toHaveBeenCalledWith('company', '-1', '9007199254740993');
  expect(bindManagedTenantUsers).not.toHaveBeenCalled();
});
