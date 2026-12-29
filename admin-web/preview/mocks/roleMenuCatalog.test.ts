import { expect, it } from 'vitest';
import type {
  IamPermissionArea,
  IamRoleMenuPermissionView
} from '../../../packages/platform-console/src/shared/api/iamApi';
import { createDirectory } from './directory';
import { createPermissionCatalog } from './security';
import { consoleApp, createTenantCatalog } from './tenants';
import type { Fields } from './runtime';

function editor(
  tenantId = '101',
  appId = consoleApp.appId,
  tenants = createTenantCatalog(),
  permissions = createPermissionCatalog()
) {
  const directory = createDirectory(tenantId, permissions, appId, tenants);
  function request(action: string, method: string, params: URLSearchParams, body: Fields) {
    return directory.handle({
      path: '/iam/roles/102/' + action,
      method,
      params,
      body,
      headers: new Headers(),
      signal: new AbortController().signal
    });
  }
  const read = (area: IamPermissionArea) =>
    request('menu-permissions', 'GET', new URLSearchParams({ area }), {}) as IamRoleMenuPermissionView;
  const id = (code: string) => permissions(appId).find((item) => item.permissionCode === code)!.permissionId;
  const save = ({ area, revision }: IamRoleMenuPermissionView, ...codes: string[]) =>
    request('permissions', 'POST', new URLSearchParams(), {
      area,
      expectedRevision: revision,
      permissionIds: codes.map(id)
    });
  return { read, save, id };
}

it('keeps unrelated grants through a parallel save and detects changes to a shared account action', () => {
  const { read, save, id } = editor();
  const business = read('BUSINESS');
  const platform = read('PLATFORM_CONFIG');
  const job = 'scheduled-task:schedule:read';
  const dashboard = 'bi:dashboard:view';
  const account = 'iam:api-key:self-read';
  expect(() => save(business, job)).toThrow(/不在当前授权目录/);
  save(platform, job);
  expect(read('BUSINESS').revision).toBe(business.revision);
  save(business, dashboard);
  expect(read('BUSINESS').permissionIds).toEqual([id(dashboard)]);
  const next = read('PLATFORM_CONFIG');
  expect(next.permissionIds.sort()).toEqual([id(dashboard), id(job)].sort());
  save(read('BUSINESS'), dashboard, account);
  expect(() => save(next, dashboard, job)).toThrow(
    expect.objectContaining({ status: 409, code: 'IAM_ROLE_PERMISSIONS_CHANGED' })
  );
  expect(read('PLATFORM_CONFIG').permissionIds.sort()).toEqual([id(account), id(dashboard), id(job)].sort());
  save(read('PLATFORM_CONFIG'), dashboard, job);
  expect(read('BUSINESS').permissionIds).toEqual([id(dashboard)]);
});

it('uses the tenant type and the target app for each area, even with a shared tenant roster', () => {
  const tenants = createTenantCatalog();
  const permissions = createPermissionCatalog();
  const team = editor('103', consoleApp.appId, tenants, permissions);
  expect(() => team.read('PLATFORM_CONFIG')).toThrow(
    expect.objectContaining({ status: 403, code: 'IAM_MENU_AREA_FORBIDDEN' })
  );
  const current = team.read('BUSINESS');
  team.save(current, 'scheduled-task:schedule:read', 'iam:api-key:self-read');
  const studio = editor('103', '20', tenants, permissions).read('BUSINESS');
  expect(studio.permissionIds).toEqual([]);
  const codes = (view: IamRoleMenuPermissionView) => view.permissions.map((p) => p.permissionCode);
  expect(codes(current)).toContain('iam:api-key:*');
  expect(codes(studio)).not.toContain('iam:api-key:*');
  expect(codes(studio)).toContain('iam:api-key:self-read');
});
