import { dataScopeKey } from '../../../packages/platform-console/src/features/tenant-initialization/initializationModel';
import type { ArtifactKey } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import { parseEnvironmentBindingValue } from '../../../packages/platform-console/src/shared/api/metadataBindingContract';
import type { PublishTenantAppInitializationVersionPayload as Payload } from '../../../packages/platform-console/src/shared/api/iamApi';
import type { PublicationAccess } from './intelligencePublication';
import type { ReleasePort, ReleaseSnapshot } from './portableResources';
import { releasePermissions } from './releasePermissions';
import { canonicalChecksum, MockFailure, record, type Fields } from './runtime';
import type { PermissionCatalog } from './security';
import type { createTenantCatalog } from './tenants';

const type = 'IAM_INITIALIZATION_TEMPLATE';
type Content = {
  templateCode: string;
  templateName: string;
  description?: string;
  versionDescription?: string;
  roles: Payload['roles'];
  dataScopes: (Omit<Payload['dataScopes'][number], 'bindingId'> & { bindingLogicalKey?: string })[];
  permissionGrants: { roleCode: string; permissionLogicalKey: string }[];
  scopeGrants: { roleCode: string; scopeIndex: number }[];
};

export function createInitializationReleases(
  catalog: ReturnType<typeof createTenantCatalog>,
  app: { appId: string; appCode: string },
  grants: PermissionCatalog,
  canPublish: PublicationAccess
): ReleasePort {
  const iam = releasePermissions(grants, app.appId);
  const canRead = (scope: string) => scope === 'APP' && canPublish('iam:tenant-initialization:read', true);
  const templates = () => catalog.templates.filter((t) => t.appId === app.appId);
  const versions = (template: Fields) =>
    catalog.versions.filter(
      (v) => v.appId === app.appId && v.templateId === template.templateId && v.status === 'PUBLISHED' && v.publishedAt
    );
  function find(key: ArtifactKey) {
    if (key.resourceType !== type || key.appCode !== app.appCode || key.tenantCode || !canRead(key.metadataScope))
      throw new MockFailure('初始化模板不属于当前应用或没有查看权限', 403);
    return record(templates(), (t) => t.templateCode === key.resourceCode);
  }
  const sources: ReleasePort['sources'] = (_, scope) =>
    !canRead(scope)
      ? []
      : templates().map((t) => ({
          id: String(t.templateId),
          code: String(t.templateCode),
          label: String(t.templateName),
          versions: versions(t).map((v) => ({ id: v.versionId, revision: String(v.versionNo), lifecycle: v.status }))
        }));
  const exportVersion: ReleasePort['exportVersion'] = async (root) => {
    const template = find(root);
    const version = record(versions(template), (v) => v.versionId === root.localVersionId);
    const codes = [...new Set(version.rolePermissionGrants.map((g) => g.permissionCode))];
    const slot = (code: string) => 'iam.permission.' + codes.indexOf(code);
    const requirements: NonNullable<ReleaseSnapshot['requirements']> = codes.map((code) =>
      iam.requirement(code, slot(code))
    );
    const dataScopes: Content['dataScopes'] = [];
    for (const { resourceCode, scopeType, bindingType, bindingId, description } of version.dataScopes) {
      const bindingLogicalKey = bindingId ? 'iam.scope.binding.' + dataScopes.length : undefined;
      if (bindingLogicalKey) {
        if (!bindingType) throw new MockFailure('数据范围缺少绑定类型', 409);
        const schemaDigest = await canonicalChecksum({ schemaVersion: 1, resourceCode, scopeType, bindingType });
        requirements.push({
          kind: 'BUSINESS_REFERENCE',
          slot: bindingLogicalKey,
          contract: { schemaVersion: 1, namespace: bindingType, schemaDigest }
        });
      }
      dataScopes.push({ resourceCode, scopeType, bindingType, bindingLogicalKey, description });
    }
    const content: Content = {
      templateCode: root.resourceCode,
      templateName: String(template.templateName),
      description: typeof template.description === 'string' ? template.description : undefined,
      versionDescription: version.description,
      roles: version.roles,
      dataScopes,
      permissionGrants: version.rolePermissionGrants.map((g) => ({
        roleCode: g.roleCode,
        permissionLogicalKey: slot(g.permissionCode)
      })),
      scopeGrants: version.roleDataScopeGrants.map((g) => {
        const scopeIndex = version.dataScopes.findIndex((s) => dataScopeKey(g) === dataScopeKey(s));
        if (scopeIndex < 0) throw new MockFailure('初始化配置引用的数据范围未定义', 409);
        return { roleCode: g.roleCode, scopeIndex };
      })
    };
    return { version: String(version.versionNo), requirements, payloadJson: JSON.stringify(content) };
  };
  function resolve(content: Content, bindings: Fields[]): Payload {
    // Binding order follows the distinct permission slots and then the bound data scopes in the export.
    const slots = [...new Set(content.permissionGrants.map((g) => g.permissionLogicalKey))];
    for (const scope of content.dataScopes) if (scope.bindingLogicalKey) slots.push(scope.bindingLogicalKey);
    if (slots.length !== bindings.length) throw new MockFailure('请完整绑定初始化模板的所有依赖', 409);
    const target = (slot: string) => parseEnvironmentBindingValue(bindings[slots.indexOf(slot)]);
    const rolePermissionGrants = content.permissionGrants.map(({ roleCode, permissionLogicalKey }) => {
      const value = target(permissionLogicalKey);
      if (value.kind !== 'PERMISSION') throw new MockFailure('请绑定初始化权限', 409);
      const permission = iam.requireActive(value.code);
      if (
        permission.metadataScope !== value.owner.scope ||
        (value.owner.scope === 'APP' && value.owner.appId !== app.appId)
      )
        throw new MockFailure('所选权限已不可用，请重新绑定', 409);
      return { roleCode, permissionCode: value.code };
    });
    const dataScopes = content.dataScopes.map(({ bindingLogicalKey, ...scope }) => {
      if (!bindingLogicalKey) return scope;
      const value = target(bindingLogicalKey);
      if (value.kind !== 'BUSINESS_REFERENCE' || value.namespace !== scope.bindingType)
        throw new MockFailure('数据范围引用与绑定类型不匹配', 409);
      return { ...scope, bindingId: value.key };
    });
    const roleDataScopeGrants = content.scopeGrants.map(({ roleCode, scopeIndex }) => {
      const { resourceCode, scopeType, bindingType, bindingId }: Payload['dataScopes'][number] = dataScopes[scopeIndex];
      return { roleCode, resourceCode, scopeType, bindingType, bindingId };
    });
    return {
      description: content.versionDescription,
      roles: content.roles,
      dataScopes,
      rolePermissionGrants,
      roleDataScopeGrants
    };
  }
  const local: ReleasePort['local'] = ({ key }) => {
    const template = find(key);
    const active = templates().find((t) => t.status === 'ACTIVE' && t.activeVersionId);
    const project = (item: Fields) => ({ ...item, versions: versions(item) });
    return {
      id: String(template.templateId),
      versionId: typeof template.activeVersionId === 'string' ? template.activeVersionId : undefined,
      state: JSON.stringify({
        enabled: active === template,
        activeTemplate: active?.templateCode ?? null,
        template: project(template),
        otherActive: active && active !== template ? project(active) : undefined
      })
    };
  };
  const publication: ReleasePort['publication'] = ({ key }, inputJson, bindings) => {
    const template = find(key);
    function requireWrite() {
      if (!canPublish('iam:tenant-initialization:write', true)) throw new MockFailure('没有维护初始化配置的权限', 403);
    }
    requireWrite();
    const content: Content = JSON.parse(inputJson);
    if (content.templateCode !== key.resourceCode) throw new MockFailure('初始化模板编码不匹配', 409);
    const payload = resolve(content, bindings);
    return () => {
      const before = templates()
        .filter((t) => t === template || t.status === 'ACTIVE')
        .map((item) => {
          const { templateName, description, status, activeVersionId } = item;
          return { item, fields: { templateName, description, status, activeVersionId } };
        });
      Object.assign(template, { templateName: content.templateName, description: content.description });
      const { versionId } = catalog.publish(template, payload);
      return {
        versionId,
        verifyRestore() {
          requireWrite();
          if (find(key).activeVersionId !== versionId) throw new MockFailure('初始化配置已变化，请重新预览', 409);
          for (const { item, fields } of before) {
            if (!fields.activeVersionId) continue;
            const selected = record(versions(item), (v) => v.versionId === fields.activeVersionId);
            for (const grant of selected.rolePermissionGrants) iam.requireActive(grant.permissionCode);
          }
        },
        restore() {
          // Published versions (including versions pinned by submitted tasks) remain in history.
          for (const { item, fields } of before)
            Object.assign(item, fields, { updatedAt: new Date().toISOString(), versionNo: Number(item.versionNo) + 1 });
        }
      };
    };
  };
  return { types: [type], canRead, sources, exportVersion, bindingCandidates: iam.candidates, local, publication };
}
