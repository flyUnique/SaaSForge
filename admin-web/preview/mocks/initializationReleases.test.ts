import { webcrypto } from 'node:crypto';
import { afterEach, expect, it, vi } from 'vitest';
import { createInitializationReleases } from './initializationReleases';
import { releaseRuntimeImpact } from './releaseRuntimeImpact';
import { createPermissionCatalog } from './security';
import type { Fields } from './runtime';
import { consoleApp, createTenantCatalog } from './tenants';

afterEach(() => {
  vi.unstubAllGlobals();
});

const type = 'IAM_INITIALIZATION_TEMPLATE';
const key = { resourceType: type, metadataScope: 'APP' as const, appCode: 'demo', resourceCode: 'demo_base' };
const root = { ...key, localVersionId: '401', originDomain: 'metadata' };
const ref = { key, originDomain: root.originDomain, version: '1', portableDigest: 'demo' };
const permission = {
  kind: 'PERMISSION',
  code: 'bi:dashboard:view',
  owner: { scope: 'GLOBAL', appId: null, tenantId: null }
};

function setup() {
  const catalog = createTenantCatalog();
  const grants = createPermissionCatalog();
  const access = vi.fn((_permission: string, admin: boolean) => admin);
  const port = createInitializationReleases(catalog, consoleApp, grants, access);
  return { catalog, grants, access, port };
}

it('同编码的初始化模板只能从当前应用选取，发布权限与查看权限独立校验', async () => {
  const { catalog, access, port } = setup();
  const other: Fields = { ...catalog.templates[1], templateCode: key.resourceCode };
  catalog.templates[1] = other;
  const studio = createInitializationReleases(
    catalog,
    { appId: '20', appCode: 'studio' },
    createPermissionCatalog(),
    access
  );
  expect(studio.sources(type, 'APP')).toMatchObject([{ code: key.resourceCode, versions: [{ id: '402' }] }]);
  expect(port.sources(type, 'APP')).toMatchObject([{ code: key.resourceCode, versions: [{ id: '401' }] }]);
  expect(port.sources(type, 'TENANT')).toEqual([]);
  await expect(port.exportVersion({ ...root, appCode: 'studio' })).rejects.toThrow('当前应用');
  await expect(port.exportVersion({ ...root, localVersionId: '402' })).rejects.toThrow();
  const { payloadJson } = await port.exportVersion(root);
  expect(() => studio.publication(ref, payloadJson, [permission], false)).toThrow('当前应用');
  access.mockImplementation((name) => name.endsWith(':read'));
  expect(() => port.publication(ref, payloadJson, [permission], false)).toThrow('没有维护');
  access.mockReturnValue(false);
  expect(port.sources(type, 'APP')).toEqual([]);
  expect(other.activeVersionId).toBe('402');
});

it('多个角色共用一个权限槽，停用权限和错属应用均阻止替换', async () => {
  const { catalog, grants, port } = setup();
  const v = catalog.versions[0];
  v.roles.push({ roleCode: 'AUDITOR', roleName: '复核', userType: 'INTERNAL' });
  v.rolePermissionGrants.push({ roleCode: 'AUDITOR', permissionCode: permission.code });
  const { payloadJson, requirements } = await port.exportVersion(root);
  expect(requirements).toMatchObject([{ kind: 'PERMISSION', slot: 'iam.permission.0' }]);
  expect(payloadJson).not.toContain(permission.code);
  expect(
    JSON.parse(payloadJson).permissionGrants.map((g: { permissionLogicalKey: string }) => g.permissionLogicalKey)
  ).toEqual(['iam.permission.0', 'iam.permission.0']);
  expect(() => port.publication(ref, payloadJson, [], false)).toThrow('完整绑定');
  const wrong = { ...permission, owner: { scope: 'APP', appId: '20', tenantId: null } };
  expect(() => port.publication(ref, payloadJson, [wrong], false)).toThrow('不可用');
  const selected = grants('10').find((p) => p.permissionCode === permission.code)!;
  selected.status = 'DISABLED';
  expect(() => port.publication(ref, payloadJson, [permission], false)).toThrow('已停用');
  await expect(port.exportVersion(root)).rejects.toThrow('已停用');
  expect(catalog.templates[0].activeVersionId).toBe('401');
  expect(catalog.versions).toHaveLength(2);
});

it('还原先前处于生效状态的另一模板，新增版本继续可查，其他应用保持原指针', async () => {
  const { catalog, port, access } = setup();
  const [first, other] = catalog.templates;
  const { payloadJson } = await port.exportVersion(root);
  const peer: Fields = { ...first, templateCode: 'secondary', templateId: '600', templateName: '复核配置' };
  catalog.templates.push(peer);
  const base = catalog.versions[0];
  const next = catalog.publish(peer, { ...base, description: '复核操作' });
  const before = port.local(ref)?.state;
  expect(releaseRuntimeImpact(type, before, payloadJson).effects).toMatchObject([
    { field: 'ENABLED', before: { value: false }, proposed: { value: true } },
    { field: 'ACTIVE_INITIALIZATION_TEMPLATE', before: { value: 'secondary' }, proposed: { value: key.resourceCode } }
  ]);
  const write = port.publication(ref, payloadJson, [permission], false)!(() => {
    throw new Error('不依赖其他版本');
  });
  expect(first).toMatchObject({ status: 'ACTIVE', activeVersionId: write.versionId });
  expect(peer.status).toBe('DISABLED');
  expect(catalog.versions[0]).toMatchObject({
    versionNo: 2,
    rolePermissionGrants: base.rolePermissionGrants,
    roleDataScopeGrants: base.roleDataScopeGrants
  });
  expect(releaseRuntimeImpact(type, port.local(ref)?.state, before).effects[1]).toMatchObject({
    before: { value: key.resourceCode },
    proposed: { value: 'secondary' }
  });
  access.mockImplementation((name) => name.endsWith(':read'));
  expect(() => write.verifyRestore?.()).toThrow('没有维护');
  access.mockReturnValue(true);
  await write.verifyRestore?.();
  write.restore();
  expect(first).toMatchObject({ status: 'DISABLED', activeVersionId: '401' });
  expect(peer).toMatchObject({ status: 'ACTIVE', activeVersionId: next.versionId });
  expect(other).toMatchObject({ status: 'ACTIVE', activeVersionId: '402' });
  expect(port.sources(type, 'APP')[0].versions).toMatchObject([
    { id: write.versionId, revision: '2' },
    { id: '401', revision: '1' }
  ]);
});

it('撤回前重新校验原版本依赖，不能恢复已停用的权限', async () => {
  const { catalog, port, grants } = setup();
  const { payloadJson } = await port.exportVersion(root);
  const apply = port.publication(ref, payloadJson, [permission], false)!;
  const write = apply(() => {
    throw new Error('不依赖其他版本');
  });
  const selected = grants('10').find((p) => p.permissionCode === permission.code)!;
  selected.status = 'DISABLED';
  expect(() => write.verifyRestore?.()).toThrow('已停用');
  expect(catalog.templates[0].activeVersionId).toBe(write.versionId);
  selected.status = 'ACTIVE';
  await write.verifyRestore?.();
  write.restore();
  expect(catalog.templates[0].activeVersionId).toBe('401');
});

it('绑定型数据范围不携带源环境 ID，授权沿用正确的范围序号', async () => {
  vi.stubGlobal('crypto', webcrypto);
  const { catalog, port } = setup();
  const v = catalog.versions[0];
  const scope = { ...v.dataScopes[0], bindingType: 'DEPARTMENT', bindingId: 'source-unit-42' };
  v.dataScopes.push(scope);
  v.roleDataScopeGrants = [{ roleCode: 'MEMBER', ...scope }];
  const { payloadJson, requirements } = await port.exportVersion(root);
  expect(payloadJson).not.toContain(scope.bindingId);
  expect(JSON.parse(payloadJson).scopeGrants).toEqual([{ roleCode: 'MEMBER', scopeIndex: 1 }]);
  expect(requirements?.[1]).toMatchObject({
    kind: 'BUSINESS_REFERENCE',
    slot: 'iam.scope.binding.1',
    contract: { namespace: 'DEPARTMENT' }
  });
  const binding = {
    kind: 'BUSINESS_REFERENCE',
    namespace: 'DEPARTMENT',
    key: 'target-unit-6',
    schemaDigest: requirements![1].contract.schemaDigest
  };
  const write = port.publication(ref, payloadJson, [permission, binding], false)!;
  write(() => {
    throw new Error('不依赖其他版本');
  });
  expect(catalog.versions[0].roleDataScopeGrants).toMatchObject([{ roleCode: 'MEMBER', bindingId: binding.key }]);
  expect(v.roleDataScopeGrants[0].bindingId).toBe(scope.bindingId);
});
