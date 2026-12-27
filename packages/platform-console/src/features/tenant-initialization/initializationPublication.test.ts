import { afterEach, expect, it, vi } from 'vitest';

import { ApiError } from '../../shared/api/httpClient';
import * as api from '../../shared/api/iamApi';
import { publishOrVerifyInitialization } from './initializationPublication';

const template = { templateId: '20', appId: '10' };
const draft: api.PublishTenantAppInitializationVersionPayload = {
  description: '成员授权',
  roles: [{ roleCode: 'MEMBER', roleName: '成员', userType: 'INTERNAL', description: undefined }],
  dataScopes: [{ resourceCode: 'bi:dashboard', scopeType: 'SELF' }],
  rolePermissionGrants: [
    { roleCode: 'MEMBER', permissionCode: 'bi:dashboard:view' },
    { roleCode: 'MEMBER', permissionCode: 'bi:dashboard:export' }
  ],
  roleDataScopeGrants: [{ roleCode: 'MEMBER', resourceCode: 'bi:dashboard', scopeType: 'SELF' }]
};
const published: api.IamTenantAppInitializationTemplateVersion = {
  ...draft, ...template, versionId: '31', versionNo: 1, status: 'PUBLISHED',
  createdByType: 'SYS_USER', createdAt: '2026-12-27T00:00:00Z'
};
const next = { ...published, versionId: '32', versionNo: 2 };

afterEach(() => { vi.restoreAllMocks(); });

it('only reads after an uncertain receipt and accepts reordered grants from a new version', async () => {
  const publish = vi.spyOn(api, 'publishTenantAppInitializationVersion')
    .mockRejectedValue(new ApiError('network', '网络异常'));
  const list = vi.spyOn(api, 'listTenantAppInitializationTemplateVersions')
    .mockRejectedValueOnce(new Error('read unavailable'))
    .mockResolvedValueOnce([published, {
      ...next, roles: [{ userType: 'INTERNAL', roleName: '成员', roleCode: 'MEMBER' }],
      rolePermissionGrants: [...draft.rolePermissionGrants].reverse()
    }]);
  expect(await publishOrVerifyInitialization(template, [published], draft, false)).toMatchObject({ verifyOnly: true });
  expect(await publishOrVerifyInitialization(template, [published], draft, true))
    .toMatchObject({ message: expect.stringContaining('新版本 2') });
  expect(publish).toHaveBeenCalledTimes(1);
  expect(list).toHaveBeenCalledTimes(2);
});

it('rejects old matching versions and new versions with different grants, scope, description or lifecycle', async () => {
  const publish = vi.spyOn(api, 'publishTenantAppInitializationVersion');
  vi.spyOn(api, 'listTenantAppInitializationTemplateVersions').mockResolvedValue([
    published, { ...next, rolePermissionGrants: [] },
    { ...next, versionId: '33', roleDataScopeGrants: [] },
    { ...next, versionId: '34', dataScopes: [] },
    { ...next, versionId: '35', roles: [] },
    { ...next, versionId: '36', description: '其他变更' },
    { ...next, versionId: '37', status: 'DRAFT' }
  ]);
  expect(await publishOrVerifyInitialization(template, [published], draft, true))
    .toMatchObject({ verifyOnly: false, error: expect.stringContaining('未查到') });
  expect(publish).not.toHaveBeenCalled();
});

it('keeps explicit validation rejections in the editor without interpreting them as missing receipts', async () => {
  vi.spyOn(api, 'publishTenantAppInitializationVersion').mockRejectedValue(new ApiError('validation', '角色重复', 400));
  const list = vi.spyOn(api, 'listTenantAppInitializationTemplateVersions');
  expect(await publishOrVerifyInitialization(template, [published], draft, false))
    .toEqual({ error: '角色重复', verifyOnly: false });
  expect(list).not.toHaveBeenCalled();
});
