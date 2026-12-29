import { expect, it } from 'vitest';
import {
  businessMenuDefinitions,
  platformMenuDefinitions,
  type MenuDefinition
} from '../../../packages/platform-console/src/iam/consoleMenuCatalog';
import { permissionSeeds } from './permissionSeeds';
import { createPermissionCatalog, createSecurity } from './security';
import { apps, consoleApp } from './tenants';
import type { Fields } from './runtime';

it('uses the registered platform actions and menus in code order, including actions not linked to a menu', () => {
  const registry = new Set(permissionSeeds.map(([code]) => code));
  expect(registry.size).toBe(permissionSeeds.length);
  const permissions = createPermissionCatalog()(consoleApp.appId);
  const codes = permissions.map((item) => item.permissionCode);
  expect(codes).toEqual([...new Set(codes)].sort());
  function verifyMenu(menu: MenuDefinition) {
    for (const code of [
      menu.permissionCode,
      ...(menu.requiredPermissions ?? []),
      ...(menu.actionPermissionCodes ?? [])
    ]) {
      if (code) expect(registry.has(code), code).toBe(true);
    }
    menu.children?.forEach(verifyMenu);
  }
  [...businessMenuDefinitions, ...platformMenuDefinitions].forEach(verifyMenu);
  expect(
    permissions.filter((item) => item.apiKeyEnabled).map((item) => [item.permissionCode, item.apiKeyRiskLevel])
  ).toEqual([
    ['mcp:tool:add', 'LOW'],
    ['metadata-release:receiver:attachment', 'HIGH'],
    ['metadata-release:receiver:read', 'LOW'],
    ['metadata-release:receiver:receive', 'HIGH']
  ]);
  expect(permissions.find((item) => item.permissionCode === 'iam:org:create')).toMatchObject({
    permissionName: '新建下级组织',
    permissionType: 'API',
    apiKeyEnabled: false
  });
});

function fixture() {
  const catalog = createPermissionCatalog();
  const { permissions, handle } = createSecurity('101', catalog, () => ['*']);
  const find = (code: string) => permissions.find((item) => item.permissionCode === code)!;
  function update(code: string, body: Fields) {
    return handle({
      path: '/iam/permissions/' + find(code).permissionId,
      method: 'PUT',
      params: new URLSearchParams(),
      body,
      headers: new Headers(),
      signal: new AbortController().signal
    });
  }
  return { catalog, find, update };
}

it('preserves registration ownership on edit, shares GLOBAL names across Apps and resets edits with the mock session', () => {
  const { catalog, find, update } = fixture();
  const code = 'metadata-release:receiver:receive';
  const original = { ...find(code) };
  expect(original.description).toBeTruthy();
  update(code, {
    permissionName: '演示接收',
    apiKeyEnabled: true,
    permissionId: '42',
    appId: consoleApp.appId,
    tenantId: '101',
    metadataScope: 'TENANT'
  });
  for (const { appId } of apps) {
    const item = catalog(appId).find((entry) => entry.permissionCode === code)!;
    expect(item).toMatchObject({
      permissionName: '演示接收',
      permissionId: original.permissionId,
      metadataScope: 'GLOBAL',
      apiKeyRiskLevel: 'HIGH'
    });
    expect(item.description).toBeUndefined();
    expect(item.appId).toBeUndefined();
    expect(item.tenantId).toBeUndefined();
  }
  expect(fixture().find(code)).toMatchObject({
    permissionName: original.permissionName,
    description: original.description
  });
});

it('keeps app registrations local and only permits API actions to be granted to an API key', () => {
  const { catalog, find, update } = fixture();
  const code = 'file-parsing:tool-debug:read';
  update(code, { permissionName: '演示调试', apiKeyEnabled: true });
  expect(find(code)).toMatchObject({ appId: consoleApp.appId, metadataScope: 'APP', apiKeyRiskLevel: 'LOW' });
  for (const app of apps.filter((app) => app.appId !== consoleApp.appId)) {
    expect(catalog(app.appId)).toEqual(catalog(consoleApp.appId).filter((entry) => entry.metadataScope === 'GLOBAL'));
  }
  expect(() => catalog('unknown')).toThrow();
  for (const item of catalog(consoleApp.appId).filter((entry) => entry.permissionType !== 'API')) {
    expect(() => update(item.permissionCode, { apiKeyEnabled: true })).toThrow(/只有 API 动作/);
    expect(item.apiKeyEnabled).toBe(false);
  }
});
