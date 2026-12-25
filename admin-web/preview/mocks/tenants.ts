import { historyResult } from './history';
import type { Directory } from './directory';
import type { TenantContext } from '../../../packages/platform-console/src/shared/api/authTypes';
import { keywordMatches, matchesFields, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';
import type { Enqueue } from './operations';

export const demoAdminUserId = '1001';
export const demoTenants: TenantContext[] = [
  { tenantId: '101', tenantCode: 'demo', tenantType: 'ADMIN', tenantName: '演示租户', tenantVersion: '1' },
  { tenantId: '102', tenantCode: 'dev', tenantType: 'ADMIN', tenantName: '研发租户', tenantVersion: '1' },
  { tenantId: '103', tenantCode: 'team', tenantType: 'ORGANIZATION', tenantName: '协作组织', tenantVersion: '1' }
];
export const apps = [
  { appId: '10', appCode: 'demo', appName: '管理后台', status: 'ACTIVE' },
  { appId: '20', appCode: 'studio', appName: '协作中心', status: 'ACTIVE' }
];
const now = () => new Date().toISOString();

export function isDevelopmentTenant(tenantId: string) {
  return demoTenants.some((tenant) => tenant.tenantId === tenantId && tenant.tenantCode === 'dev');
}

export function createTenants(activeTenantId: string, permissions: Fields[], enqueue: Enqueue, { users }: Directory) {
  let sequence = 1500;
  const next = () => String(++sequence);
  const builtin = { createdAt: now(), updatedAt: now(), isolationMode: 'SHARED_SCHEMA', status: 'ACTIVE' };
  const tenants: Fields[] = demoTenants.map((owner) => ({
    ...owner,
    ...builtin,
    builtin: owner.tenantType === 'ADMIN',
    apps
  }));
  const members = new Map(
    tenants.map((tenant) => [tenant.tenantId, new Map(users.slice(0, 2).map((user) => [user.userId, now()]))])
  );
  const audit = {
    createdByType: 'SYS_USER',
    createdById: demoAdminUserId,
    updatedByType: 'SYS_USER',
    updatedById: demoAdminUserId
  };
  const templates: Fields[] = apps.map((app, index) => ({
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
  const versions: Fields[] = templates.map((template) => ({
    ...audit,
    templateId: template.templateId,
    appId: template.appId,
    versionId: template.activeVersionId,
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
  const executions: Fields[] = [];
  function initialization(request: DemoRequest) {
    const { path, method, body, params } = request;
    const [, , , kind, id, operation, versionId, action] = path.split('/');
    if (kind === 'permissions' && method === 'GET') {
      const app = record(apps, (row) => row.appId === params.get('appId'));
      return permissions
        .filter((item) => matchesFields(params, item, ['permissionType']))
        .map((item) => ({ ...item, appId: app.appId }));
    }
    if (kind === 'executions') {
      if (method === 'GET') return record(executions, (item) => item.executionId === id);
      const { tenantId, appId } = body;
      const tenant = record(tenants, (row) => row.tenantId === tenantId);
      if (!(tenant.apps as typeof apps).some((row) => row.appId === appId)) throw new MockFailure('租户尚未开通此应用');
      const selected = record(templates, (row) => row.appId === appId && !!row.activeVersionId);
      const executionId = next();
      const job = enqueue('tenant-app-initialization', 'tenant', String(tenantId), { executionId });
      const result = {
        executionId,
        tenantId,
        appId,
        templateId: selected.templateId,
        templateVersionId: selected.activeVersionId,
        triggerMode: 'MANUAL',
        triggeredByType: 'SYS_USER',
        triggeredById: demoAdminUserId,
        asyncJobId: job.jobId,
        idempotencyKey: 'init-' + executionId,
        status: 'SUCCEEDED',
        createdAt: now(),
        updatedAt: now(),
        startedAt: now(),
        finishedAt: now(),
        summary: { templateCode: selected.templateCode },
        versionNo: 1
      };
      executions.unshift(result);
      return result;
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
          history.map((row) => ({
            id: String(row.versionId),
            revisionNo: Number(row.versionNo),
            versionNo: String(row.versionNo),
            status: String(row.status),
            effective: row.versionId === template.activeVersionId,
            snapshot: row,
            actions: [
              {
                action: 'ACTIVATE',
                label: '设为当前版本',
                available: row.versionId !== template.activeVersionId,
                reason: row.versionId === template.activeVersionId ? '仅未生效的已发布版本可激活' : undefined
              }
            ],
            apply: () => activate(String(row.versionId))
          })),
        { scope: 'APP', appId: String(template.appId) }
      );
    }
    if (operation !== 'versions') return;
    if (method === 'GET') return history;
    if (method !== 'POST') return;
    function activate(selectedId: string) {
      for (const item of templates) if (item.appId === template.appId) item.activeVersionId = null;
      template.activeVersionId = selectedId;
      template.updatedAt = now();
    }
    if (action === 'activate') {
      const version = record(history, (row) => row.versionId === versionId);
      activate(versionId);
      return version;
    }
    const version = {
      ...body,
      ...audit,
      versionId: next(),
      templateId: id,
      appId: template.appId,
      status: 'PUBLISHED',
      versionNo: history.length + 1,
      createdAt: now(),
      publishedAt: now()
    };
    versions.unshift(version);
    activate(version.versionId);
    return version;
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
          if (!assigned.some((app) => app.appId === '10'))
            throw new MockFailure('不能解绑当前应用', 409, 'IAM_TENANT_CURRENT_APP_UNBIND');
        }
        return Object.assign(item, body, { apps: assigned, updatedAt: now() });
      }
      if (tenants.some((row) => row.tenantCode === body.tenantCode))
        throw new MockFailure('租户编码重复', 409, 'IAM_TENANT_CODE_DUPLICATE');
      const item = {
        ...builtin,
        ...body,
        apps: assigned,
        tenantId: next(),
        builtin: false,
        createdAt: now(),
        updatedAt: now()
      };
      tenants.unshift(item);
      members.set(item.tenantId, new Map([[demoAdminUserId, item.createdAt]]));
      return item;
    }
    const tenant = record(tenants, (row) => row.tenantId === id);
    const bound = members.get(id)!;
    if (!operation && method === 'DELETE') {
      if (tenant.builtin) throw new MockFailure('内置租户不能删除', 409, 'IAM_BUILTIN_TENANT_PROTECTED');
      if (id === activeTenantId) throw new MockFailure('不能删除当前租户', 409, 'IAM_CURRENT_TENANT_PROTECTED');
      if (bound.size > 1) throw new MockFailure('租户仍有关联数据', 409, 'IAM_TENANT_IN_USE');
      tenants.splice(tenants.indexOf(tenant), 1);
      members.delete(id);
      return null;
    }
    if (operation === 'user-candidates')
      return pageOf(
        users
          .filter((user) => keywordMatches(params, [user.displayName, user.username, user.userId]))
          .map((user) => ({ ...user, bound: bound.has(user.userId), boundAt: bound.get(user.userId) })),
        params
      );
    if (operation !== 'users') return;
    if (method === 'GET')
      return users
        .filter((user) => bound.has(user.userId))
        .map((user) => ({ ...user, boundAt: bound.get(user.userId) }));
    if (method === 'DELETE') {
      if (id === activeTenantId && userId === demoAdminUserId)
        throw new MockFailure('不能解绑当前用户', 409, 'IAM_TENANT_USER_SELF_UNBIND');
      if (!bound.delete(userId)) throw new MockFailure('用户未绑定', 409, 'IAM_TENANT_USER_NOT_BOUND');
    } else if (method === 'POST') {
      const ids = body.userIds as string[];
      if (ids.some((key) => bound.has(key))) throw new MockFailure('用户已绑定', 409, 'IAM_TENANT_USER_ALREADY_BOUND');
      ids.forEach((key) => bound.set(key, now()));
    } else return;
    return null;
  };
}
