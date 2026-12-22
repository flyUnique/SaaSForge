import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import { MemoryRouter } from 'react-router-dom';
import * as api from '../../shared/api/identitySyncApi';
import { bindManagedTenantUsers } from '../../shared/api/iamApi';
import { IdentityBindingDialog } from './IdentityBindingDialog';
vi.mock('../../shared/api/identitySyncApi', () => ({ searchGlobalUserCandidates: vi.fn(), bindDirectoryIdentity: vi.fn() }));
vi.mock('../../shared/api/iamApi', () => ({ bindManagedTenantUsers: vi.fn() }));
beforeEach(() => {
  vi.clearAllMocks();
  vi.mocked(api.searchGlobalUserCandidates).mockResolvedValue({ items: [{ userId: '9007199254740993', username: 'employee', displayName: '测试员工' }], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
  vi.mocked(api.bindDirectoryIdentity).mockResolvedValue('91');
});
it('doesNotCreateTenantGrantWhenBindingIdentity', async () => {
  render(<MemoryRouter><IdentityBindingDialog identity={{ identityId: '91', sourceCode: 'company', externalUuid: '-1', dingUserId: null, status: 'ACTIVE', bindingStatus: 'UNBOUND', maintenanceMode: 'AUTHENTICATION_ONLY', userId: null, username: null, displayName: null }} onClose={vi.fn()} onBound={vi.fn()} /></MemoryRouter>);
  fireEvent.change(screen.getByPlaceholderText('搜索本地用户名或姓名'), { target: { value: '测试' } });
  fireEvent.click(screen.getByRole('button', { name: '搜索用户' }));
  fireEvent.click(await screen.findByRole('radio', { name: '测试员工（employee）' }));
  fireEvent.click(screen.getByRole('button', { name: '确认绑定' }));
  await waitFor(() => expect(api.bindDirectoryIdentity).toHaveBeenCalledTimes(1));
  expect(api.bindDirectoryIdentity).toHaveBeenCalledWith('company', '-1', '9007199254740993');
  expect(bindManagedTenantUsers).not.toHaveBeenCalled();
});
