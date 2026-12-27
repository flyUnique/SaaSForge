import type { IamPermission } from '../../../packages/platform-console/src/shared/api/iamApi';
import {
  isApiKeyEnabledPermission,
  normalizePermissionCodes,
  selectAllowedPermissionCodes
} from '../../../packages/platform-console/src/features/permissions/apiKeyPermissions';
import { apps, consoleApp } from './tenants';
import {
  businessMenuDefinitions,
  platformMenuDefinitions,
  type MenuDefinition
} from '../../../packages/platform-console/src/iam/consoleMenuCatalog';
import { matchesFields, MockFailure, pageOf, record, withinRange, type DemoRequest, type Fields } from './runtime';

const now = () => new Date().toISOString();
const ago = (hours: number) => new Date(Date.now() - hours * 3600000).toISOString();

function permissionDirectory(appId: string, nextId: () => string) {
  const entries: IamPermission[] = [];
  function add(permissionType: IamPermission['permissionType'], permissionCode: string, permissionName: string) {
    if (entries.some((entry) => entry.permissionCode === permissionCode)) return;
    const parts = permissionCode.split(':');
    const actionCode = parts.pop() ?? '';
    const apiKeyEnabled = permissionType === 'API' && ['view', 'read', 'list', 'export'].includes(actionCode);
    entries.push({
      appId,
      metadataScope: 'APP',
      permissionType,
      permissionName,
      permissionCode,
      actionCode,
      permissionId: nextId(),
      resourceCode: parts.join(':'),
      status: 'ACTIVE',
      createdAt: ago(48),
      updatedAt: ago(6),
      apiKeyEnabled,
      apiKeyRiskLevel: apiKeyEnabled ? 'LOW' : 'FORBIDDEN'
    });
  }
  add('API', 'bi:dashboard:view', '查看数据驾驶舱');
  add('API', 'bi:dashboard:export', '导出看板');
  add('API', 'bi:dataset:read', '读取数据集');
  add('DATA', 'iam:organization:scope', '组织数据范围');
  add('FILE', 'file:asset:preview', '预览文件');
  function visit(item: MenuDefinition) {
    for (const code of item.requiredPermissions ?? (item.permissionCode ? [item.permissionCode] : [])) {
      add('MENU', code.replace(/:[^:]+$/, ':*'), item.label);
      if (!code.endsWith(':*')) add('API', code, item.label);
    }
    for (const code of item.actionPermissionCodes ?? [])
      add('BUTTON', code, item.label + ' · ' + code.split(':').pop());
    item.children?.forEach(visit);
  }
  [...businessMenuDefinitions, ...platformMenuDefinitions].forEach(visit);
  return entries;
}

function event(action: string, resourceType: string, id: string, index: number, hours: number) {
  const failure = index % 5 === 0;
  return {
    eventId: 'evt-' + index,
    eventType: 'operation',
    schemaVersion: 1,
    actorType: 'SYS_USER',
    actorId: '1001',
    actorName: '常飞',
    action,
    resourceType,
    resourceId: id,
    resourceCode: resourceType + '-' + id,
    outcome: failure ? 'FAILURE' : 'SUCCESS',
    failureReason: failure ? '资源版本已变化' : undefined,
    occurredAt: ago(hours),
    createdAt: ago(hours),
    traceId: 'tr_' + String(index).padStart(3, '0'),
    payloadSensitivity: 'INTERNAL',
    payloadPersistencePolicy: 'SUMMARY_ONLY',
    payload: JSON.stringify({ resourceId: id, action })
  };
}

export function createPermissionCatalog() {
  let sequence = 310;
  const catalogs = apps.map(({ appId }) => ({
    appId,
    entries: permissionDirectory(appId, () => String(sequence++))
  }));
  return (appId: string) => record(catalogs, (catalog) => catalog.appId === appId).entries;
}

export type PermissionCatalog = ReturnType<typeof createPermissionCatalog>;

// Match IamAccessManagementService when the editor submits only the API Key toggle.
function updatePermission(item: Fields, body: Fields) {
  const enabled =
    body.apiKeyEnabled ?? (body.apiKeyRiskLevel == null ? item.apiKeyEnabled : body.apiKeyRiskLevel !== 'FORBIDDEN');
  const previousRisk = item.apiKeyEnabled && item.apiKeyRiskLevel !== 'FORBIDDEN' ? item.apiKeyRiskLevel : undefined;
  const risk = body.apiKeyRiskLevel ?? (enabled ? (previousRisk ?? 'LOW') : 'FORBIDDEN');
  if (enabled && (body.permissionType ?? item.permissionType) !== 'API')
    throw new MockFailure('只有 API 动作允许 API Key 授权');
  if (enabled === (risk === 'FORBIDDEN')) throw new MockFailure('API Key 授权与风险等级不一致');
  return Object.assign(item, body, { apiKeyEnabled: enabled, apiKeyRiskLevel: risk, updatedAt: now() });
}

export function createSecurity(tenantId: string, permissionsFor: PermissionCatalog, currentGrants: () => string[]) {
  const permissions = permissionsFor(consoleApp.appId);
  const logs = Array.from({ length: 36 }, (_, index) => {
    const type = ['workflow.run.start', 'report.snapshot.create', 'iam.role.update'][index % 3];
    return event(type, type.split('.')[0], String(101 + index), index + 1, index);
  });
  const keys: Fields[] = ['报表只读', '临时同步', '过期调试'].map((keyName, i) => ({
    keyName,
    tenantId,
    apiKeyId: String(i + 1),
    userId: '1001',
    keyPrefix: 'demo',
    keyLast4: '000' + i,
    keyType: 'SHORT_TERM',
    status: ['ACTIVE', 'DISABLED', 'EXPIRED'][i],
    permissionCodes: ['bi:dashboard:view'],
    allowedIpCidrs: [],
    riskLevel: 'LOW',
    expiresAt: ago(i === 2 ? 1 : -168),
    createdAt: ago(72),
    updatedAt: ago(48),
    failureCount: 0,
    resetCount: 0
  }));
  function effectiveCodes(body: Fields, existing?: Fields) {
    const values = body.permissionCodes ?? existing?.permissionCodes ?? [];
    if (!Array.isArray(values) || values.some((code) => typeof code !== 'string'))
      throw new MockFailure('权限列表无效');
    const requested = normalizePermissionCodes(values);
    const allowed = permissions.filter(isApiKeyEnabledPermission).map((item) => item.permissionCode);
    const effective = selectAllowedPermissionCodes(selectAllowedPermissionCodes(requested, currentGrants()), allowed);
    // Explicit grants must all be valid. An ordinary settings edit drops obsolete grants.
    if (body.permissionCodes != null && effective.length !== requested.length)
      throw new MockFailure('包含当前不可授予的权限，请重新选择', 400, 'API_KEY_PERMISSION_NOT_ALLOWED');
    return effective;
  }
  function issue(apiKey: Fields) {
    const rawApiKey = 'demo_' + crypto.randomUUID();
    apiKey.keyPrefix = 'demo';
    apiKey.keyLast4 = rawApiKey.slice(-4);
    return { apiKey, rawApiKey };
  }
  function handle({ path, params, body, method }: DemoRequest) {
    if (path === '/audit/logs' && method === 'GET')
      return pageOf(
        logs.filter(
          (item) =>
            matchesFields(params, item, ['action', 'resourceType', 'resourceId', 'traceId']) &&
            withinRange(params, item.occurredAt, 'occurredFrom', 'occurredTo')
        ),
        params
      );
    const [, , resource, id, action] = path.split('/');
    if (path.startsWith('/iam/permissions')) {
      if (method === 'GET') return permissions.filter((item) => matchesFields(params, item, ['permissionType']));
      if (method === 'PUT') {
        const item = record(permissions, (entry) => entry.permissionId === id);
        return updatePermission(item, body);
      }
    }
    if (resource !== 'api-keys' || !path.startsWith('/security/')) return;
    if (!id && method === 'GET') return keys;
    if (!id && method === 'POST') {
      const key = {
        ...body,
        permissionCodes: effectiveCodes(body),
        tenantId,
        userId: '1001',
        apiKeyId: String(keys.length + 1),
        failureCount: 0,
        resetCount: 0,
        createdAt: now(),
        updatedAt: now(),
        status: 'ACTIVE',
        riskLevel: 'LOW'
      };
      keys.unshift(key);
      return issue(key);
    }
    const key = record(keys, (item) => item.apiKeyId === id);
    if (key.status === 'REVOKED') throw new MockFailure('已撤销的 API Key 不可修改');
    if (action === 'reset' && method === 'POST') {
      Object.assign(key, body, {
        resetCount: Number(key.resetCount) + 1,
        lastResetAt: now(),
        updatedAt: now(),
        status: 'ACTIVE'
      });
      return issue(key);
    }
    if (method !== 'PATCH') return;
    if (!action) return Object.assign(key, body, { permissionCodes: effectiveCodes(body, key), updatedAt: now() });
    key.updatedAt = now();
    if (action === 'revoke') Object.assign(key, { status: 'REVOKED', revokedAt: now(), revokedBy: '1001' });
    else if (action === 'enable' || action === 'disable') key.status = action === 'enable' ? 'ACTIVE' : 'DISABLED';
    else return;
    return null;
  }
  return { permissions, handle };
}
