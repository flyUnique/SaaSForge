import type {
  ArtifactRef,
  EnvironmentBindingCandidate
} from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import {
  metadataOwnerIdentity,
  parseMetadataOwner
} from '../../../packages/platform-console/src/shared/api/metadataOwnerContract';
import type { PublicationAccess } from './intelligencePublication';
import { MockFailure, nextRevision, record, type Fields } from './runtime';

export const sandboxKinds = {
  SANDBOX_TEMPLATE: 'templates',
  SANDBOX_PROFILE: 'profiles',
  SANDBOX_PROVIDER_ROUTE: 'providerRoutes'
} as const;
type Kind = (typeof sandboxKinds)[keyof typeof sandboxKinds];
export function sandboxKind(type: string) {
  return Object.prototype.hasOwnProperty.call(sandboxKinds, type)
    ? sandboxKinds[type as keyof typeof sandboxKinds]
    : undefined;
}

// Both sides of a demonstration transfer use the same local store. The fixed version
// remains immutable, but its enabled flag and optimistic revision can change.
export function createSandboxReleases(
  appId: string,
  owner: (scope: unknown) => Record<Kind, Fields[]>,
  templateFor: (body: Fields) => Fields,
  checkRoute: (body: Fields, routeId?: unknown) => void,
  canPublish: PublicationAccess
) {
  const rows = (type: string, scope: unknown) => {
    const kind = sandboxKind(type);
    if (!kind) throw new MockFailure('未知沙箱资源类型');
    return owner(scope)[kind];
  };
  function sources(type: string, scope: string) {
    const entries = rows(type, scope);
    return [...new Set(entries.map((item) => String(item.code)))].map((code) => {
      const versions = entries
        .filter((item) => item.code === code)
        .sort((a, b) => Number(b.version) - Number(a.version))
        .map((item) => ({
          id: String(item.id),
          revision: String(item.version),
          lifecycle: item.enabled ? 'ENABLED' : 'DISABLED'
        }));
      return { id: versions[0].id, code, label: code, versions };
    });
  }
  function routeContract(row: Fields) {
    return JSON.stringify({
      schemaVersion: 1,
      routeScope: row.metadataScope,
      protocolVersion: row.protocolVersion,
      configurationFields: Object.keys(JSON.parse(String(row.routeSnapshot))).sort(),
      templateSpec: JSON.parse(String(templateFor(row).templateSnapshot))
    });
  }
  function exportVersion(type: string, scope: string, code: string, id: string) {
    const row = record(rows(type, scope), (item) => item.code === code && item.id === id);
    // Never serialize the address, credential or other environment-specific route values.
    const contractJson = type === 'SANDBOX_PROVIDER_ROUTE' ? routeContract(row) : undefined;
    const payloadJson = JSON.stringify({
      code,
      version: row.version,
      enabled: row.enabled,
      ...(contractJson
        ? {
            configurationLogicalKey: 'sandbox.route.configuration',
            requiredProtocolVersion: row.protocolVersion,
            configurationFields: JSON.parse(contractJson).configurationFields
          }
        : type === 'SANDBOX_TEMPLATE'
          ? { templateSpec: JSON.parse(String(row.templateSnapshot)) }
          : {
              ttlSeconds: row.ttlSeconds,
              networkAllowed: row.networkAllowed,
              backgroundProcessAllowed: row.backgroundProcessAllowed
            })
    });
    const requirements = contractJson
      ? [{ kind: 'SANDBOX_ROUTE', slot: 'sandbox.route.configuration', contract: JSON.parse(contractJson) }]
      : [];
    return { version: String(row.version), payloadJson, requirements };
  }
  function bindingCandidates(contractJson: string): EnvironmentBindingCandidate[] {
    const { routeScope } = JSON.parse(contractJson);
    const target = parseMetadataOwner({
      scope: routeScope,
      appId: routeScope === 'APP' ? appId : null,
      tenantId: null
    });
    return owner(routeScope)
      .providerRoutes.flatMap((row) => {
        if (!row.enabled || routeContract(row) !== contractJson) return [];
        try {
          checkRoute(row, row.id);
        } catch (error) {
          if (error instanceof MockFailure) return [];
          throw error;
        }
        const template = templateFor(row);
        const candidate: EnvironmentBindingCandidate = {
          value: { kind: 'SANDBOX_ROUTE', owner: target, code: String(row.code), version: String(row.version) },
          label: row.code + ' / ' + row.version,
          targetConfigRevision: [row.id, row.versionNo, template.id, template.versionNo].join(':')
        };
        return [candidate];
      })
      .sort((a, b) => a.label.localeCompare(b.label));
  }
  function entry({ key, version }: ArtifactRef) {
    return record(
      rows(key.resourceType, key.metadataScope),
      (row) => row.code === key.resourceCode && String(row.version) === version
    );
  }
  function local(ref: ArtifactRef) {
    const { id, versionNo, digest, enabled } = entry(ref);
    return { id: String(id), versionId: String(id), state: JSON.stringify({ versionNo, digest, enabled }) };
  }
  function publication(ref: ArtifactRef, inputJson: string, binding?: Fields) {
    if (!canPublish('sandbox:config:manage', false)) throw new MockFailure('缺少沙箱配置管理权限', 403);
    const row = entry(ref);
    const { enabled, code, version } = JSON.parse(inputJson);
    if (typeof enabled !== 'boolean' || code !== row.code || version !== row.version)
      throw new MockFailure('沙箱配置版本已变化', 409);
    if (ref.key.resourceType === 'SANDBOX_PROVIDER_ROUTE') {
      const ownerKey = parseMetadataOwner({
        scope: ref.key.metadataScope,
        appId: ref.key.metadataScope === 'APP' ? appId : null,
        tenantId: null
      });
      if (
        binding?.kind !== 'SANDBOX_ROUTE' ||
        metadataOwnerIdentity(parseMetadataOwner(binding.owner)) !== metadataOwnerIdentity(ownerKey)
      )
        throw new MockFailure('请先绑定相同作用域的执行路由', 409);
      const target = record(
        owner(ownerKey.scope).providerRoutes,
        (candidate) => candidate.code === binding.code && String(candidate.version) === binding.version
      );
      if (
        !target.enabled ||
        target.routeSnapshot !== row.routeSnapshot ||
        target.templateDigest !== row.templateDigest ||
        target.providerCode !== row.providerCode ||
        target.protocolVersion !== row.protocolVersion
      )
        throw new MockFailure('已发布的路由内容不可修改，请重新匹配目标路由', 409);
      checkRoute(target, target.id);
    }
    const before = Boolean(row.enabled);
    const change = (value: boolean) => {
      const now = new Date().toISOString();
      Object.assign(row, {
        enabled: value,
        versionNo: nextRevision(String(row.versionNo)),
        updatedAt: now,
        publishedAt: now
      });
    };
    return () => {
      change(enabled);
      return { versionId: String(row.id), restore: () => change(before) };
    };
  }
  return { sources, exportVersion, bindingCandidates, local, publication };
}
