import { stageTargets, validateCapability } from './agentCapabilityValidation';
import type { SandboxConfig } from './sandboxConfig';
import { createMcpAccess, type McpCredentials } from './agentMcpCredentials';
import { cursorPage, now, releaseHistory, type AgentCatalog } from './agentCatalog';
import { advance, contentDigest, MockFailure, record, rowsAfterId, type DemoRequest, type Fields } from './runtime';

export function createAgentCapabilities(catalog: AgentCatalog, credentials: McpCredentials, sandbox: SandboxConfig) {
  const access = createMcpAccess(credentials);
  const { next, capabilities, tenantId } = catalog;
  const connections: Fields[] = [];
  const groups: Fields[] = [];
  function group(scope: unknown, code: unknown, name: unknown) {
    let entry = groups.find((r) => r.metadataScope === scope && r.code === code);
    if (!entry) {
      entry = { resourceId: next(), metadataScope: scope, name, code, versionNo: '1', status: 'ACTIVE' };
      groups.push(entry);
    }
    return entry;
  }
  for (const row of capabilities) row.capabilityId = group(row.metadataScope, row.capabilityCode, row.name).resourceId;
  function validate(metadataScope: unknown, code: unknown, spec: Fields) {
    validateCapability(code, spec, sandbox);
    const id = spec.compensationCapabilityVersionId;
    if (id == null) return;
    const target = capabilities.find(
      (c) =>
        c.capabilityVersionId === id &&
        c.status === 'ACTIVE' &&
        (c.metadataScope === metadataScope || c.metadataScope === 'APP')
    );
    if (!target || !groups.some((g) => g.resourceId === target.capabilityId && g.status === 'ACTIVE'))
      throw new MockFailure('补偿能力版本不可用，请重新选择', 409);
  }

  async function stage(metadataScope: unknown, code: unknown, name: unknown, version: unknown, specification: Fields) {
    const contentHash = (await contentDigest(specification)).slice(7);
    const entry = group(metadataScope, code, name);
    if (entry.status !== 'ACTIVE') throw new MockFailure('能力目录已停用');
    if (capabilities.some((c) => c.capabilityId === entry.resourceId && c.capabilityVersion === version))
      throw new MockFailure('版本号已存在，请选择新版本', 409);
    const row = {
      audiences: ['platform'],
      allowedPrincipalTypes: ['SYS_USER'],
      allowedAuthenticationMethods: ['BEARER'],
      ...specification,
      capabilityCode: code,
      capabilityVersion: version,
      capabilityVersionId: next(),
      name,
      metadataScope,
      contentHash,
      capabilityId: entry.resourceId,
      status: 'STAGED',
      versionNo: '0',
      createdAt: now()
    };
    capabilities.unshift(row);
    return row;
  }
  function connection({ code, name, description, transport, endpointUri, credentialBindings, egressPolicy }: Fields) {
    if (connections.some((c) => c.connectionCode === code)) throw new MockFailure('连接编码重复', 409);
    return {
      connectionId: next(),
      connectionCode: code,
      connectionName: name,
      description,
      transport,
      endpointUri,
      credentialBindings,
      egressPolicy,
      tenantId,
      appId: '10',
      discoveryCurrent: false,
      status: 'ACTIVE',
      createdByType: 'SYS_USER',
      createdById: '1001',
      createdAt: now(),
      versionNo: '1'
    };
  }
  async function create(input: Fields) {
    const item = connection(input);
    await access.configure(item);
    connections.push(item);
    return access.view(item);
  }
  connections.push(
    connection({
      code: 'review-tools',
      name: '资料查询工具',
      transport: 'STREAMABLE_HTTP',
      endpointUri: 'https://review.example.invalid/mcp',
      description: '演示资料查询与清单核对',
      credentialBindings: [],
      egressPolicy: {}
    })
  );
  function discover(connection: Fields) {
    if (connection.status !== 'ACTIVE') throw new MockFailure('请先启用连接');
    const failureCode = access.discover(connection);
    const previous = connection.recentDiscovery as Fields | undefined;
    const snapshot = {
      snapshotId: next(),
      tenantId,
      appId: '10',
      connectionId: connection.connectionId,
      snapshotNo: Number(previous?.snapshotNo ?? 0) + 1,
      connectionVersionNo: connection.versionNo,
      discoveryStatus: 'SUCCEEDED',
      discoveredAt: now(),
      discoveredByType: 'SYS_USER',
      discoveredById: '1001',
      toolsPayload: [
        {
          name: 'lookup_document',
          description: '查询资料摘要',
          inputSchema: { type: 'object', properties: { code: { type: 'string' } }, required: ['code'] }
        },
        {
          name: 'list_revisions',
          description: '查看版本清单',
          inputSchema: { type: 'object', properties: { limit: { type: 'integer' } } }
        }
      ],
      resourcesPayload: [{ name: '资料提交清单', uri: 'demo://checklists/submission' }],
      promptsPayload: [{ name: 'review', description: '检查提交资料的完整性' }],
      resourceTemplatesPayload: []
    };
    if (failureCode)
      Object.assign(snapshot, {
        discoveryStatus: 'FAILED',
        failureCode,
        failureMessage: 'MCP discovery failed',
        toolsPayload: [],
        resourcesPayload: [],
        promptsPayload: []
      });
    connection.recentDiscovery = snapshot;
    return snapshot;
  }
  function handle(request: DemoRequest) {
    const { method, path, params, body } = request;
    const [, resource, id, action] = path.split('/');
    if (resource === 'metadata-changes' && id === 'AGENT_CAPABILITY') {
      const key = decodeURIComponent(action);
      const versions = capabilities.filter(
        (c) => c.metadataScope === params.get('metadataScope') && (c.capabilityCode === key || c.capabilityId === key)
      );
      return releaseHistory(request, tenantId, params.get('metadataScope'), versions, (item) => {
        if (!groups.some((g) => g.resourceId === item.capabilityId && g.status === 'ACTIVE'))
          throw new MockFailure('能力目录已停用', 409);
        if (item.executionTarget !== 'MCP') validate(item.metadataScope, item.capabilityCode, item);
        catalog.publish(item);
      });
    }
    if (resource === 'agent-capabilities') {
      if (!id) {
        const limit = Number(params.get('pageSize') ?? 20);
        const visible = rowsAfterId(
          catalog.available(params.get('metadataScope')),
          'capabilityVersionId',
          params.get('afterCapabilityVersionId')
        );
        return {
          items: visible.slice(0, limit),
          nextCapabilityVersionId: visible.length > limit ? visible[limit - 1].capabilityVersionId : null
        };
      }
      if (id === 'publication-targets') return stageTargets;
      if (id === 'versions' && action === 'stage') {
        const spec = body.specification as Fields;
        validate(body.metadataScope, body.code, spec);
        return stage(body.metadataScope, body.code, body.name, body.version, spec).then((row) => ({
          ...row,
          versionId: row.capabilityVersionId,
          lifecycle: row.status
        }));
      }
    }
    if (resource !== 'agent-mcp-connections') return;
    if (!id) return method === 'GET' ? cursorPage(connections.map(access.view), params, 'connectionId') : create(body);
    const item = record(connections, (c) => c.connectionId === id);
    if (action === 'discover') return discover(item);
    if (action === 'stage-tool') {
      const snapshot = item.recentDiscovery as Fields;
      if (
        !access.view(item).discoveryCurrent ||
        snapshot?.discoveryStatus !== 'SUCCEEDED' ||
        body.snapshotId !== snapshot.snapshotId ||
        item.status !== 'ACTIVE'
      )
        throw new MockFailure('请重新执行发现', 409);
      const tool = record(snapshot.toolsPayload as Fields[], (t) => t.name === body.toolName);
      const { capabilityCode, capabilityName, capabilityVersion, ...specification } = body;
      return stage('TENANT', capabilityCode, capabilityName, capabilityVersion, {
        ...specification,
        executionTarget: 'MCP',
        connectionId: id,
        inputSchema: tool.inputSchema
      });
    }
    if (method === 'GET') return access.view(item);
    if (method === 'PUT') {
      const { name, description, transport, endpointUri } = body;
      const updated = {
        ...item,
        connectionName: name,
        description,
        transport,
        endpointUri,
        discoveryCurrent: false,
        credentialBindings: body.credentialBindings ?? item.credentialBindings,
        egressPolicy: body.egressPolicy ?? item.egressPolicy,
        versionNo: advance(String(item.versionNo), body.expectedVersionNo),
        updatedAt: now(),
        updatedByType: 'SYS_USER',
        updatedById: '1001'
      };
      return access.configure(updated, item).then(() => {
        Object.assign(item, updated);
        return access.view(item);
      });
    }
  }
  function removeConnection(item: Fields) {
    access.remove(String(item.connectionId));
    connections.splice(connections.indexOf(item), 1);
  }
  return { handle, connections, groups, removeConnection };
}
