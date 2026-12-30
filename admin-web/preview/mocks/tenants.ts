import { historyResult } from './history';
import type { Directory } from './directory';
import { createTenantAccounts, searchAccounts } from './tenantAccounts';
import { parseTenantContext } from '../../../packages/platform-console/src/shared/api/authContract';
import type { TenantContext } from '../../../packages/platform-console/src/shared/api/authTypes';
import { keywordMatches, matchesFields, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';
import type {
  IamTenantAppInitializationTemplateVersion as Version,
  PublishTenantAppInitializationVersionPayload
} from '../../../packages/platform-console/src/shared/api/iamApi';
import type { PermissionCatalog } from './security';
import type { TenantExecutions } from './tenantInitialization';

export const demoAdminUserId = '1001';
export const demoTenantId = '101';
export const demoTenants: TenantContext[] = [
  { tenantId: demoTenantId, tenantCode: 'demo', tenantType: 'ADMIN', tenantName: '演示租户', tenantVersion: '1' },
  { tenantId: '102', tenantCode: 'dev', tenantType: 'ADMIN', tenantName: '研发租户', tenantVersion: '1' },
  { tenantId: '103', tenantCode: 'team', tenantType: 'ORGANIZATION', tenantName: '协作组织', tenantVersion: '1' }
];
export const consoleApp = { appId: '10', appCode: 'demo', appName: '管理后台', appVersion: '1' };
const configuredApps = [
  { ...consoleApp, status: 'ACTIVE' },
  { appId: '20', appCode: 'studio', appName: '协作中心', status: 'ACTIVE' }
];
export const apps = [...configuredApps, { appId: '30', appCode: 'trial', appName: '演练应用', status: 'ACTIVE' }];
const now = () => new Date().toISOString();

export function isDevelopmentTenant(tenantId: string) {
  return demoTenants.some((tenant) => tenant.tenantId === tenantId && tenant.tenantCode === 'dev');
}

export function createTenantCatalog() {
  let sequence = 1500;
  const next = () => String(++sequence);
  const builtin = { createdAt: now(), updatedAt: now(), isolationMode: 'SHARED_SCHEMA', status: 'ACTIVE' };
  const tenants: Fields[] = demoTenants.map((owner) => ({
    ...owner,
    ...builtin,
    builtin: owner.tenantType === 'ADMIN',
    apps
  }));
  const accounts = createTenantAccounts(demoTenants);
  const audit = {
    createdByType: 'SYS_USER',
    createdById: demoAdminUserId,
    updatedByType: 'SYS_USER',
    updatedById: demoAdminUserId
  } as const;
  const templates: Fields[] = configuredApps.map((app, index) => ({
    ...audit,
    appId: app.appId,
    templateCode: app.appCode + '_base',
    templateName: app.appName + '初始权限',
    templateId: String(301 + index),
    status: 'ACTIVE',
    activeVersionId: String(401 + index),
    createdAt: now(),
    updatedAt: now(),
    versionNo: 1
  }));
  const versions: Version[] = templates.map((template) => ({
    ...audit,
    templateId: String(template.templateId),
    appId: String(template.appId),
    versionId: String(template.activeVersionId),
    versionNo: 1,
    status: 'PUBLISHED',
    description: '成员默认可查看看板',
    publishedAt: now(),
    createdAt: now(),
    roles: [{ roleCode: 'MEMBER', roleName: '成员', userType: 'INTERNAL' }],
    dataScopes: [{ resourceCode: 'bi:dashboard', scopeType: 'SELF' }],
    roleDataScopeGrants: [{ roleCode: 'MEMBER', resourceCode: 'bi:dashboard', scopeType: 'SELF' }],
    rolePermissionGrants: [{ roleCode: 'MEMBER', permissionCode: 'bi:dashboard:view' }]
  }));
  function context(tenantId: string) {
    return parseTenantContext(record(tenants, (row) => row.tenantId === tenantId));
  }
  function activeForApp(appId: string) {
    return tenants.filter(
      (tenant) =>
        tenant.status === 'ACTIVE' &&
        (tenant.apps as typeof apps).some((app) => app.appId === appId && app.status === 'ACTIVE')
    );
  }
  function available(userId: string, appId: string) {
    return activeForApp(appId)
      .filter((tenant) => accounts.members.get(String(tenant.tenantId))?.get(userId))
      .map(parseTenantContext)
      .sort((a, b) => a.tenantId.localeCompare(b.tenantId, 'en', { numeric: true }));
  }
  function activate(template: Fields, selectedId: string) {
    for (const item of templates) {
      if (item.appId !== template.appId || (item !== template && item.status !== 'ACTIVE')) continue;
      item.status = item === template ? 'ACTIVE' : 'DISABLED';
      if (item === template) item.activeVersionId = selectedId;
      item.versionNo = Number(item.versionNo) + 1;
      item.updatedAt = now();
    }
  }
  function publish(template: Fields, body: PublishTenantAppInitializationVersionPayload) {
    const version: Version = {
      ...body,
      ...audit,
      versionId: next(),
      templateId: String(template.templateId),
      appId: String(template.appId),
      status: 'PUBLISHED',
      versionNo: versions.filter((row) => row.templateId === template.templateId).length + 1,
      createdAt: now(),
      publishedAt: now()
    };
    versions.unshift(version);
    activate(template, version.versionId);
    return version;
  }
  return {
    tenants,
    ...accounts,
    templates,
    versions,
    next,
    builtin,
    audit,
    context,
    available,
    activeForApp,
    activate,
    publish
  };
}

export function createTenants(
  activeTenantId: string,
  permissionsFor: PermissionCatalog,
  executions: TenantExecutions,
  directoryFor: (tenantId: string) => Directory,
  {
    tenants,
    members,
    accounts,
    templates,
    versions,
    next,
    builtin,
    audit,
    activate,
    publish
  }: ReturnType<typeof createTenantCatalog>
) {
  function submit(tenant: Fields, appId: string, mode: 'MANUAL' | 'TENANT_CREATED' | 'TENANT_APP_CHANGED') {
    const tenantId = String(tenant.tenantId);
    if (tenantId === activeTenantId && appId === consoleApp.appId) {
      if (mode !== 'MANUAL') return;
      throw new MockFailure('当前租户当前应用不允许初始化', 400, 'IAM_TENANT_APP_INIT_CURRENT_TENANT_APP_NOT_ALLOWED');
    }
    if (
      tenant.status !== 'ACTIVE' ||
      !(tenant.apps as typeof apps).some((app) => app.appId === appId && app.status === 'ACTIVE')
    ) {
      if (mode !== 'MANUAL') return;
      throw new MockFailure('租户尚未开通此应用', 409, 'IAM_TENANT_APP_INIT_TENANT_APP_NOT_ACTIVE');
    }
    const selected = templates.find((item) => item.appId === appId && item.status === 'ACTIVE' && item.activeVersionId);
    const version = versions.find(
      (item) =>
        item.appId === appId &&
        item.templateId === selected?.templateId &&
        item.versionId === selected.activeVersionId &&
        item.status === 'PUBLISHED'
    );
    if (!version) {
      if (mode !== 'MANUAL') return;
      throw new MockFailure('应用没有生效的初始化版本', 409, 'IAM_TENANT_APP_INIT_ACTIVE_TEMPLATE_NOT_FOUND');
    }
    return executions.submit(tenantId, version, mode, demoAdminUserId);
  }
  function initialization(request: DemoRequest) {
    const { path, method, body, params } = request;
    const [, , , kind, id, operation, versionId, action] = path.split('/');
    if (kind === 'permissions' && method === 'GET') {
      const app = record(apps, (row) => row.appId === params.get('appId'));
      return permissionsFor(app.appId).filter((item) => matchesFields(params, item, ['permissionType']));
    }
    if (kind === 'executions') {
      if (method === 'GET' && id) return executions.get(id);
      if (method !== 'POST' || id || typeof body.appId !== 'string') return;
      const tenant = record(tenants, (row) => row.tenantId === body.tenantId);
      return submit(tenant, body.appId, 'MANUAL');
    }
    if (kind !== 'templates') return;
    if (!id && method === 'GET') return templates.filter((item) => item.appId === params.get('appId'));
    if (!id && method === 'POST') {
      record(apps, (item) => item.appId === body.appId);
      if (templates.some((row) => row.appId === body.appId && row.templateCode === body.templateCode))
        throw new MockFailure('当前应用下模板编码已存在');
      const item = {
        ...body,
        ...audit,
        templateId: next(),
        status: 'ACTIVE',
        createdAt: now(),
        updatedAt: now(),
        versionNo: 1
      };
      templates.unshift(item);
      return item;
    }
    const template = record(templates, (row) => row.templateId === id);
    const history = versions.filter((row) => row.templateId === id);
    if (operation === 'history') {
      const suffix = versionId ? '/' + versionId + (action ? '/' + action : '') : '';
      return historyResult(
        { ...request, path: '/metadata-changes/IAM_INITIALIZATION_TEMPLATE/' + id + '/versions' + suffix },
        () =>
          history.map((row) => {
            const published = row.status === 'PUBLISHED';
            const effective = published && template.status === 'ACTIVE' && row.versionId === template.activeVersionId;
            const { description, roles, dataScopes, rolePermissionGrants, roleDataScopeGrants } = row;
            const available = published && !effective;
            return {
              id: row.versionId,
              revisionNo: row.versionNo,
              versionNo: row.versionId + ':demo-' + row.versionId,
              status: row.status,
              native: true,
              changedAt: row.createdAt,
              changedBy: row.createdByType === 'SYS_USER' ? (row.createdById ?? null) : null,
              effective,
              snapshot: { description, roles, dataScopes, rolePermissionGrants, roleDataScopeGrants },
              actions: [
                {
                  action: 'ACTIVATE',
                  label: '设为当前版本',
                  available,
                  reason: available ? undefined : '仅未生效的已发布版本可激活'
                }
              ],
              apply: () => activate(template, row.versionId)
            };
          }),
        { scope: 'APP', appId: String(template.appId) }
      );
    }
    if (operation !== 'versions') return;
    if (method === 'GET') return history;
    if (method !== 'POST') return;
    if (action === 'activate') {
      const version = record(history, (row) => row.versionId === versionId);
      activate(template, versionId);
      return version;
    }
    return publish(template, body as PublishTenantAppInitializationVersionPayload);
  }
  return (request: DemoRequest) => {
    const { path, body, method, params } = request;
    const [, area, resource, id, operation, userId] = path.split('/');
    if (area === 'metadata-changes' && resource === 'IAM_INITIALIZATION_TEMPLATE')
      return initialization({
        ...request,
        path: path.replace(
          '/metadata-changes/IAM_INITIALIZATION_TEMPLATE/' + id + '/versions',
          '/iam/tenant-app-initialization/templates/' + id + '/history'
        )
      });
    if (area !== 'iam') return;
    if (resource === 'apps' && method === 'GET') return apps;
    if (resource === 'tenant-app-initialization') return initialization(request);
    if (resource !== 'tenants') return;
    if (id === 'candidates') {
      const ids = params.get('ids')?.split(',');
      return pageOf(
        tenants
          .filter(
            (row) =>
              (!ids || ids.includes(String(row.tenantId))) &&
              keywordMatches(params, [String(row.tenantName), String(row.tenantCode)])
          )
          .map((row) => ({ ...row, available: row.status === 'ACTIVE' })),
        params
      );
    }
    if (!id && method === 'GET') return tenants;
    if ((!id && method === 'POST') || (id && !operation && method === 'PUT')) {
      const assigned = apps.filter((app) => (body.appIds as string[]).includes(app.appId));
      if (id) {
        const item = record(tenants, (row) => row.tenantId === id);
        if (item.builtin && (item.tenantType !== body.tenantType || body.status !== 'ACTIVE'))
          throw new MockFailure('内置管理租户受保护', 409, 'IAM_BUILTIN_TENANT_PROTECTED');
        if (id === activeTenantId) {
          if (body.status !== 'ACTIVE') throw new MockFailure('不能停用当前租户', 409, 'IAM_CURRENT_TENANT_PROTECTED');
          if (!assigned.some((app) => app.appId === consoleApp.appId))
            throw new MockFailure('不能解绑当前应用', 409, 'IAM_TENANT_CURRENT_APP_UNBIND');
        }
        const previousApps = new Set((item.apps as typeof apps).map((app) => app.appId));
        Object.assign(item, body, { apps: assigned, updatedAt: now() });
        for (const app of assigned) if (!previousApps.has(app.appId)) submit(item, app.appId, 'TENANT_APP_CHANGED');
        return item;
      }
      if (tenants.some((row) => row.tenantCode === body.tenantCode))
        throw new MockFailure('租户编码重复', 409, 'IAM_TENANT_CODE_DUPLICATE');
      const item = {
        ...builtin,
        ...body,
        apps: assigned,
        tenantId: next(),
        tenantVersion: '1',
        builtin: false,
        createdAt: now(),
        updatedAt: now()
      };
      tenants.unshift(item);
      members.set(item.tenantId, new Map([[demoAdminUserId, item.createdAt]]));
      for (const app of assigned) submit(item, app.appId, 'TENANT_CREATED');
      return item;
    }
    const tenant = record(tenants, (row) => row.tenantId === id);
    const bound = members.get(id)!;
    const isBound = (userId: string) => !!bound.get(userId);
    if (!operation && method === 'DELETE') {
      if (tenant.builtin) throw new MockFailure('内置租户不能删除', 409, 'IAM_BUILTIN_TENANT_PROTECTED');
      if (id === activeTenantId) throw new MockFailure('不能删除当前租户', 409, 'IAM_CURRENT_TENANT_PROTECTED');
      if (directoryFor(id).hasTenantDependencies()) throw new MockFailure('租户仍有关联数据', 409, 'IAM_TENANT_IN_USE');
      tenants.splice(tenants.indexOf(tenant), 1);
      members.delete(id);
      return null;
    }
    if (operation === 'user-candidates')
      return pageOf(
        searchAccounts(accounts, params).map((user) => ({
          ...user,
          bound: isBound(user.userId),
          boundAt: bound.get(user.userId) ?? undefined
        })),
        params
      );
    if (operation !== 'users') return;
    const users = accounts.filter((user) => user.status === 'ACTIVE');
    if (method === 'GET')
      return users
        .filter((user) => isBound(user.userId))
        .map((user) => ({ ...user, boundAt: bound.get(user.userId) ?? undefined }));
    if (method === 'DELETE') {
      if (id === activeTenantId && userId === demoAdminUserId)
        throw new MockFailure('不能解绑当前用户', 409, 'IAM_TENANT_USER_SELF_UNBIND');
      if (!isBound(userId)) throw new MockFailure('用户未绑定', 409, 'IAM_TENANT_USER_NOT_BOUND');
      directoryFor(id).unbind(userId);
    } else if (method === 'POST') {
      const ids = body.userIds as string[];
      if (ids.some(isBound)) throw new MockFailure('用户已绑定', 409, 'IAM_TENANT_USER_ALREADY_BOUND');
      const selected = users.filter((user) => ids.includes(user.userId));
      if (selected.length !== ids.length) throw new MockFailure('用户不存在或已停用', 409, 'IAM_USER_NOT_FOUND');
      directoryFor(id).bind(selected, body.grantSuperAdmin === true);
    } else return;
    return null;
  };
}
