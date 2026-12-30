import { isInternalId } from '../utils/internalId';
import { parseMetadataOwner, type MetadataOwner } from './metadataOwnerContract';

const codeKinds = ['MODEL_PROFILE', 'CODE_EXECUTOR', 'SANDBOX_PROVIDER', 'SANDBOX_ROUTE', 'AGENT_RELEASE', 'AGENT_CAPABILITY', 'MESSAGE_PROVIDER'] as const;
const mcpKinds = ['MCP_TOOL', 'MCP_RESOURCE', 'MCP_RESOURCE_TEMPLATE', 'MCP_PROMPT'] as const;
const signingKinds = ['SIGNING_ENTITY', 'SIGNING_SIGNER', 'SIGNING_SEAL'] as const;
export type EnvironmentBindingValue =
  | { kind: 'TENANT'; tenantId: string }
  | { kind: 'EXCHANGE_DATA_SOURCE'; versionId: string; configRevisionId: string }
  | { kind: typeof codeKinds[number]; owner: MetadataOwner; code: string; version: string }
  | { kind: typeof mcpKinds[number]; connectionId: string; discoveryRevision: string; memberCode: string; schemaDigest: string }
  | { kind: typeof signingKinds[number]; resourceId: string }
  | { kind: 'PERMISSION' | 'DATA_SCOPE'; owner: MetadataOwner; code: string }
  | { kind: 'BUSINESS_REFERENCE'; namespace: string; key: string; schemaDigest: string };

export function parseEnvironmentBindingValue(value: unknown): EnvironmentBindingValue {
  if (!value || typeof value !== 'object' || Array.isArray(value)) invalid();
  const raw = value as Record<string, unknown>;
  const kind = raw.kind;
  if (kind === 'TENANT') { fields(raw, ['kind', 'tenantId']); return { kind, tenantId: id(raw.tenantId) }; }
  if (kind === 'EXCHANGE_DATA_SOURCE') {
    fields(raw, ['kind', 'versionId', 'configRevisionId']); return { kind, versionId: id(raw.versionId), configRevisionId: id(raw.configRevisionId) };
  }
  if (isChoice(kind, codeKinds)) {
    fields(raw, ['kind', 'owner', 'code', 'version']); return { kind, owner: parseMetadataOwner(raw.owner), code: text(raw.code, 256), version: text(raw.version, 256) };
  }
  if (isChoice(kind, mcpKinds)) {
    fields(raw, ['kind', 'connectionId', 'discoveryRevision', 'memberCode', 'schemaDigest']);
    return { kind, connectionId: id(raw.connectionId), discoveryRevision: text(raw.discoveryRevision, 256),
      memberCode: text(raw.memberCode, kind === 'MCP_RESOURCE' || kind === 'MCP_RESOURCE_TEMPLATE' ? 2048 : 256), schemaDigest: digest(raw.schemaDigest) };
  }
  if (isChoice(kind, signingKinds)) { fields(raw, ['kind', 'resourceId']); return { kind, resourceId: id(raw.resourceId) }; }
  if (kind === 'PERMISSION' || kind === 'DATA_SCOPE') {
    fields(raw, ['kind', 'owner', 'code']); return { kind, owner: parseMetadataOwner(raw.owner), code: text(raw.code, 256) };
  }
  if (kind === 'BUSINESS_REFERENCE') {
    fields(raw, ['kind', 'namespace', 'key', 'schemaDigest']); return { kind, namespace: text(raw.namespace, 256), key: text(raw.key, 256), schemaDigest: digest(raw.schemaDigest) };
  }
  return invalid();
}

export function environmentBindingLabel(value: EnvironmentBindingValue): string {
  switch (value.kind) {
    case 'TENANT': return `租户 ${value.tenantId}`;
    case 'EXCHANGE_DATA_SOURCE': return `数据源版本 ${value.versionId}`;
    case 'SIGNING_ENTITY': case 'SIGNING_SIGNER': case 'SIGNING_SEAL': return `签署资源 ${value.resourceId}`;
    case 'MCP_TOOL': case 'MCP_RESOURCE': case 'MCP_RESOURCE_TEMPLATE': case 'MCP_PROMPT': return value.memberCode;
    case 'BUSINESS_REFERENCE': return `${value.namespace} / ${value.key}`;
    default: return 'version' in value ? `${value.code} / ${value.version}` : value.code;
  }
}

function fields(raw: Record<string, unknown>, allowed: string[]) {
  if (Object.keys(raw).length !== allowed.length || allowed.some((field) => !Object.prototype.hasOwnProperty.call(raw, field))) invalid();
}
function isChoice<T extends string>(value: unknown, options: readonly T[]): value is T { return typeof value === 'string' && options.includes(value as T); }
function id(value: unknown): string { if (!isInternalId(value)) invalid(); return value; }
function digest(value: unknown): string { if (typeof value !== 'string' || !/^[a-f0-9]{64}$/.test(value)) invalid(); return value; }
function text(value: unknown, maximum: number): string {
  if (typeof value !== 'string' || !value.trim() || value !== value.trim() || value.length > maximum
      || Array.from(value).some((character) => character.charCodeAt(0) < 32 || character.charCodeAt(0) === 127)) invalid();
  return value;
}
function invalid(): never { throw new Error('环境绑定契约无效'); }
