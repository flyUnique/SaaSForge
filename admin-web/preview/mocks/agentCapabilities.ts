import { capabilityBindingsAvailable } from './agentDependencies';
import {
  governanceList,
  nativeSpecification,
  stageTargets,
  validateCapability,
  validateMcpToolLimits
} from './agentCapabilityValidation';
import type { SandboxConfig } from './sandboxConfig';
import { createMcpAccess, type McpCredentials } from './agentMcpCredentials';
import { cursorPage, now, type AgentCatalog } from './agentCatalog';
import { capabilityHistory } from './agentHistory';
import {
  advance,
  canonicalChecksum,
  contentDigest,
  MockFailure,
  record,
  rowsAfterId,
  type DemoRequest,
  type Fields
} from './runtime';

export function createAgentCapabilities(catalog: AgentCatalog, credentials: McpCredentials, sandbox: SandboxConfig) {
  const access = createMcpAccess(credentials);
  const { next, owned, tenantId } = catalog;
  const { connections } = catalog;
  function group(scope: unknown, code: unknown, name: unknown) {
    const { groups } = owned(scope);
    let entry = groups.find((r) => r.code === code);
    if (!entry) {
      entry = { resourceId: next(), metadataScope: scope, name, code, versionNo: '1', status: 'ACTIVE' };
      groups.push(entry);
    }
    return entry;
  }
  for (const row of catalog.capabilities)
    row.capabilityId ??= group(row.metadataScope, row.capabilityCode, row.name).resourceId;
  function validate(metadataScope: unknown, code: unknown, spec: Fields) {
    validateCapability(code, spec, sandbox);
    const id = spec.compensationCapabilityVersionId;
    if (id == null) return;
    if (!capabilityBindingsAvailable(catalog, metadataScope, [{ capabilityVersionId: id }]))
      throw new MockFailure('补偿能力版本不可用，请重新选择', 409);
  }

  async function stage(metadataScope: unknown, code: unknown, name: unknown, version: unknown, specification: Fields) {
    const contentHash = (await contentDigest(specification)).slice(7);
    const entry = group(metadataScope, code, name);
    if (entry.status !== 'ACTIVE') throw new MockFailure('能力目录已停用');
    const { capabilities } = owned(metadataScope);
    const existing = capabilities.find((c) => c.capabilityId === entry.resourceId && c.capabilityVersion === version);
    if (existing) {
      // Only MCP retries with the original discovery and governance rules can
      // recover an already staged version after a lost response.
      if (
        specification.executionTarget === 'MCP' &&
        existing.status === 'STAGED' &&
        existing.contentHash === contentHash
      )
        return existing;
      throw new MockFailure('版本号已存在，请选择新版本', 409);
    }
    const row = {
      audiences: ['platform'],
      allowedPrincipalTypes: ['SYS_USER'],
      allowedAuthenticationMethods: ['BEARER'],
      ...specification,
      kind: 'TOOL',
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
      appId: catalog.app.appId,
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
  const toolDigests = new WeakMap<Fields, string>();
  async function discover(connection: Fields) {
    if (connection.status !== 'ACTIVE') throw new MockFailure('请先启用连接');
    const failureCode = access.discover(connection);
    const previous = connection.recentDiscovery as Fields | undefined;
    const snapshot = {
      snapshotId: next(),
      tenantId,
      appId: catalog.app.appId,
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
    const schemaDigest = failureCode
      ? undefined
      : await canonicalChecksum({
          tools: snapshot.toolsPayload,
          resources: snapshot.resourcesPayload,
          prompts: snapshot.promptsPayload,
          resourceTemplates: snapshot.resourceTemplatesPayload
        });
    for (const tool of snapshot.toolsPayload as Fields[]) {
      toolDigests.set(
        tool,
        await canonicalChecksum({ inputSchema: tool.inputSchema, outputSchema: tool.outputSchema ?? {} })
      );
    }
    const result = { ...snapshot, schemaDigest };
    connection.recentDiscovery = result;
    return result;
  }
  function currentTool(connection: Fields | undefined, request: Fields) {
    const snapshot = connection?.recentDiscovery as Fields | undefined;
    if (
      connection &&
      access.view(connection).discoveryCurrent &&
      snapshot?.discoveryStatus === 'SUCCEEDED' &&
      snapshot.snapshotId === request.snapshotId
    ) {
      const tool = (snapshot.toolsPayload as Fields[]).find((item) => item.name === request.toolName);
      if (tool) return { tool, snapshot };
    }
    throw new MockFailure(
      'MCP 连接或工具发现结果已变化，请重新发现并暂存新版本',
      409,
      'AGENT_MCP_SNAPSHOT_NOT_CURRENT'
    );
  }

  function toolBinding(connection: Fields, snapshot: Fields, tool: Fields) {
    const toolSchemaDigest = toolDigests.get(tool);
    if (!toolSchemaDigest) throw new MockFailure('MCP 工具发现结果不可用，请重新发现', 409);
    // Keep the immutable discovery coordinates in the input schema, as in AgentMcpCapabilitySchemas.
    return {
      connectionCode: connection.connectionCode,
      connectionId: connection.connectionId,
      connectionVersionNo: Number(snapshot.connectionVersionNo),
      snapshotId: snapshot.snapshotId,
      schemaDigest: snapshot.schemaDigest,
      toolName: tool.name,
      toolSchemaDigest
    };
  }
  function toolCandidates(digest: string) {
    return connections.flatMap((connection) => {
      if (!access.view(connection).discoveryCurrent) return [];
      const snapshot = connection.recentDiscovery as Fields;
      return (snapshot.toolsPayload as Fields[])
        .filter((tool) => toolDigests.get(tool) === digest)
        .map((tool) => toolBinding(connection, snapshot, tool));
    });
  }
  async function stageTool(connection: Fields, body: Fields) {
    const { tool, snapshot } = currentTool(connection, body);
    validateMcpToolLimits(body);
    const { capabilityCode, capabilityName, capabilityVersion, requiredPermissions, ...specification } = body;
    const binding = toolBinding(connection, snapshot, tool);
    return stage('TENANT', capabilityCode, capabilityName, capabilityVersion, {
      ...specification,
      requiredPermissions: governanceList(requiredPermissions, '所需权限'),
      executionTarget: 'MCP',
      connectionId: connection.connectionId,
      audiences: ['ADMIN'],
      inputSchema: { ...(tool.inputSchema as Fields), 'x-saasforge-mcp': binding },
      outputSchema: {
        type: 'object',
        properties: {
          content: { type: 'array' },
          isError: { type: 'boolean' },
          structuredContent: tool.outputSchema ?? {}
        }
      },
      costModelPayload: {},
      retryPolicyPayload: {}
    });
  }
  function handle(request: DemoRequest) {
    const { method, path, params, body } = request;
    const [, resource, id, action] = path.split('/');
    if (resource === 'metadata-changes' && id === 'AGENT_CAPABILITY') {
      const key = decodeURIComponent(action);
      const versions = catalog.capabilities.filter(
        (c) => c.metadataScope === params.get('metadataScope') && c.capabilityCode === key
      );
      return capabilityHistory(request, catalog, versions, (item) => {
        if (!owned(item.metadataScope).groups.some((g) => g.resourceId === item.capabilityId && g.status === 'ACTIVE'))
          throw new MockFailure('能力目录已停用', 409);
        if (item.executionTarget === 'MCP')
          currentTool(
            connections.find((connection) => connection.connectionId === item.connectionId),
            item
          );
        else validate(item.metadataScope, item.capabilityCode, item);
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
        const spec = nativeSpecification(body.version, body.specification);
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
    if (action === 'stage-tool') return stageTool(item, body);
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
  function activeDiscoveries() {
    return connections
      .filter((connection) => access.view(connection).discoveryCurrent)
      .map((connection) => ({ connection, snapshot: connection.recentDiscovery as Fields }));
  }
  return { handle, connections, removeConnection, toolCandidates, activeDiscoveries, validate };
}
