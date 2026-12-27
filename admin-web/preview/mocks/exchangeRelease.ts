import type { ArtifactRef } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import { canonicalJsonSource } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import { current, handler, type Entry, type Version, type exchangeDefinitions } from './exchangeCatalog';
import { canonicalChecksum, checksum, MockFailure, record, type Fields } from './runtime';

type Definitions = ReturnType<typeof exchangeDefinitions>;
type Group = Definitions[keyof Definitions];

function json(value: unknown) {
  return canonicalJsonSource(JSON.stringify(value));
}

function select(group: Group, versionId: unknown) {
  const version = record(group.versions, (row) => row.versionId === versionId);
  const item = record(group.items, (row) => row.id === version.resourceId);
  return { item, version };
}

// ExchangePortableContent contains the definition, never a source connection or credential.
export function exchangeRelease(definitions: Definitions, appId: string, tenantId: string) {
  const { sources, queries, templates } = definitions;

  function reference(group: Group, versionId: unknown, tenantCode?: string) {
    const { item, version } = select(group, versionId);
    if (item.metadataScope === 'TENANT' && !tenantCode) throw new MockFailure('共享资源不能引用租户资源');
    return {
      resourceType: group === sources ? 'EXCHANGE_DATA_SOURCE' : 'EXCHANGE_QUERY_VERSION',
      scope: item.metadataScope,
      tenantCode: item.metadataScope === 'TENANT' ? tenantCode : null,
      resourceCode: item[group.code],
      revisionNo: version.versionNo
    };
  }

  function groupFor(type: string) {
    if (type === 'EXCHANGE_DATA_SOURCE') return sources;
    if (type === 'EXCHANGE_QUERY_VERSION') return queries;
    if (type === 'EXCHANGE_TEMPLATE') return templates;
    throw new MockFailure('不支持的数据接入资源类型');
  }

  function content(ref: ArtifactRef) {
    const { resourceType, resourceCode, metadataScope } = ref.key;
    const group = groupFor(resourceType);
    const { item, version } = select(group, ref.version);
    if (item.metadataScope !== metadataScope || item[group.code] !== resourceCode)
      throw new MockFailure('发布版本与资源不匹配');
    const tenantCode = metadataScope === 'TENANT' ? ref.key.tenantCode : undefined;
    const base = {
      parent: { resourceCode: item[group.code], enabled: item.enabled },
      sourceRevision: version.versionNo,
      source: version.source
    };
    if (group === sources)
      return json({
        ...base,
        databaseType: version.databaseType,
        tenantIsolationMode: version.tenantIsolationMode,
        resourcePolicyJson: json(version.resourcePolicy)
      });
    if (group === queries)
      return json({
        ...base,
        sql: version.sql,
        dataScope: version.dataScope,
        parameterSchemaJson: json(version.parameterSchema),
        outputSchemaJson: json(version.outputSchema),
        securityContract: version.securityScopeContract ?? null,
        dataSource: reference(sources, version.dataSourceVersionId, tenantCode),
        maxRows: version.maxRows,
        timeoutSeconds: version.queryTimeoutSeconds
      });
    return json({
      ...base,
      direction: item.direction,
      processingMode: version.processingMode,
      attachmentLogicalKey: version.templateFileCode ? 'workbook' : null,
      query: version.queryVersionId ? reference(queries, version.queryVersionId, tenantCode) : null,
      importHandlerCode: version.importHandlerCode ?? null,
      importCommitMode: version.importCommitMode ?? null,
      importExecutionMode: version.importExecutionMode ?? null,
      definitionJson: json(version.definition),
      maxRows: version.maxRows,
      timeoutSeconds: version.timeoutSeconds
    });
  }

  function targetIdentity(item: Entry, version: Version) {
    return {
      owner: { scope: item.metadataScope, appId, tenantId: item.metadataScope === 'TENANT' ? tenantId : null },
      resourceId: item.id,
      versionId: version.versionId,
      contentDigest: version.contentDigest,
      candidate: null
    };
  }

  async function sourceTarget(binding?: Fields) {
    if (!binding?.versionId || !binding.configRevisionId) throw new MockFailure('请先选择目标数据源及配置修订');
    const { item, version } = select(sources, binding.versionId);
    return {
      ...targetIdentity(item, version),
      configurationRevisionId: binding.configRevisionId,
      configurationIdentityDigest: await canonicalChecksum(binding),
      connectionSnapshotDigest: await canonicalChecksum(version.connectionConfig),
      currentReference: version.configRef === current
    };
  }

  async function templateTarget(versionId: string, binding?: Fields) {
    const { item, version } = select(templates, versionId);
    const file = templates.store(item).workbooks.get(versionId);
    const blob = await file?.create();
    if (version.templateFileCode && !blob) throw new MockFailure('模板工作簿不可用');
    const query = version.queryVersionId ? select(queries, version.queryVersionId) : null;
    return {
      query: query
        ? {
            ...targetIdentity(query.item, query.version),
            bindingDigest: await canonicalChecksum(await sourceTarget(binding))
          }
        : null,
      workbook: blob
        ? {
            appId,
            tenantId,
            logicalKey: 'workbook',
            fileCode: version.templateFileCode,
            filename: file?.name,
            contentType: blob.type,
            sizeBytes: blob.size,
            checksumSha256: await checksum(await blob.arrayBuffer())
          }
        : null,
      handler: version.importHandlerCode
        ? { code: version.importHandlerCode, contractDigest: await canonicalChecksum(handler) }
        : null
    };
  }

  async function review(resourceType: string, versionId: string, payloadJson: string, binding?: Fields) {
    const target =
      resourceType === 'EXCHANGE_TEMPLATE' ? await templateTarget(versionId, binding) : await sourceTarget(binding);
    return json({ content: JSON.parse(payloadJson), target });
  }
  return { groupFor, content, review };
}
