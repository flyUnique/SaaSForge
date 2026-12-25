import type { AgentMcpCredentialSelection } from '../../../packages/platform-console/src/entities/agent/types';
import type { createCredentialsDemo } from './credentials';
import { httpEndpoint, httpsOrigin } from './httpTarget';
import { contentDigest, MockFailure, type Fields } from './runtime';

export type McpCredentials = Pick<ReturnType<typeof createCredentialsDemo>, 'bindings' | 'requireTenant'>;
const type = 'AGENT_MCP_CONNECTION';
const reserved = new Set([
  'host',
  'content-type',
  'content-length',
  'accept',
  'connection',
  'transfer-encoding',
  'cookie',
  'mcp-session-id',
  'mcp-protocol-version',
  'proxy-authorization',
  'expect',
  'upgrade',
  'te',
  'trailer',
  'keep-alive'
]);

function allowedHosts(policy: Fields) {
  const invalid = () => new MockFailure('MCP 出站规则无效，请检查允许的主机和私网设置');
  if (
    Object.keys(policy).some((key) => !['allowHosts', 'allowedHosts', 'allowPrivateNetwork'].includes(key)) ||
    ('allowedHosts' in policy && 'allowHosts' in policy) ||
    ('allowPrivateNetwork' in policy && typeof policy.allowPrivateNetwork !== 'boolean')
  )
    throw invalid();
  const names =
    policy.allowedHosts ?? (typeof policy.allowHosts === 'string' ? [policy.allowHosts] : policy.allowHosts);
  if (names === undefined) return;
  if (!Array.isArray(names) || names.some((host) => typeof host !== 'string' || !/^[a-z0-9.[\]:-]+$/i.test(host)))
    throw invalid();
  return names.map((host: string) => host.toLowerCase());
}

function selections(row: Fields) {
  return (row.credentialBindings ?? []) as AgentMcpCredentialSelection[];
}

export function createMcpAccess({ bindings, requireTenant }: McpCredentials) {
  const revisions = new WeakMap<Fields, string>();
  async function configure(row: Fields, previous?: Fields) {
    const id = String(row.connectionId);
    const targetOrigin = httpsOrigin(httpEndpoint(String(row.endpointUri)));
    allowedHosts(row.egressPolicy as Fields);
    const selected = [...selections(row)].sort((a, b) => a.header.localeCompare(b.header));
    row.credentialBindings = selected;
    if (
      previous &&
      previous.endpointUri === row.endpointUri &&
      previous.transport === row.transport &&
      JSON.stringify(previous.egressPolicy) === JSON.stringify(row.egressPolicy) &&
      JSON.stringify(selections(previous)) === JSON.stringify(selected)
    )
      return;
    const next = await Promise.all(
      selected.map(async ({ credentialId, header, scheme }) => {
        if (reserved.has(header)) throw new MockFailure('该认证 Header 由 MCP 协议保留');
        const purpose = 'MCP_' + (await contentDigest(header)).slice(7, 35).toUpperCase();
        const { policyGeneration } = requireTenant(credentialId, scheme === 'API_KEY' ? 'API_KEY' : 'BEARER_TOKEN');
        return { credentialId, policyGeneration, consumer: { type, id }, purpose, targetOrigin };
      })
    );
    for (const old of bindings.forConsumer(type, id)) bindings.unbind(old.id);
    next.forEach(bindings.bind);
  }

  function revision(row: Fields) {
    try {
      return JSON.stringify(
        selections(row).map(({ credentialId, scheme }) => {
          const current = requireTenant(credentialId, scheme === 'API_KEY' ? 'API_KEY' : 'BEARER_TOKEN');
          return [credentialId, current.policyGeneration, current.currentVersion];
        })
      );
    } catch (error) {
      if (error instanceof MockFailure) return;
      throw error;
    }
  }

  function view(row: Fields) {
    const snapshot = row.recentDiscovery as Fields | undefined;
    const current = revision(row);
    const reason =
      row.status !== 'ACTIVE' ? 'MCP_CONNECTION_DISABLED' : !current ? 'MCP_CREDENTIAL_UNAVAILABLE' : undefined;
    const discoveryCurrent =
      !reason &&
      !!snapshot &&
      snapshot.connectionVersionNo === row.versionNo &&
      (snapshot.discoveryStatus === 'FAILED' || revisions.get(row) === current);
    return {
      ...row,
      discoveryCurrent,
      unavailableReason: reason ?? (discoveryCurrent ? snapshot?.failureCode : 'MCP_DISCOVERY_REQUIRED')
    };
  }
  function discover(row: Fields) {
    const current = revision(row);
    if (!current) return 'MCP_CREDENTIAL_UNAVAILABLE';
    const allowed = allowedHosts(row.egressPolicy as Fields);
    if (allowed && !allowed.includes(httpEndpoint(String(row.endpointUri)).hostname)) return 'MCP_EGRESS_HOST_DENIED';
    revisions.set(row, current);
  }
  return { configure, discover, view, remove: (id: string) => bindings.forgetConsumer(type, id) };
}
