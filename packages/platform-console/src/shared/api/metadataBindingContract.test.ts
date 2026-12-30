import { describe, expect, it } from 'vitest';
import { environmentBindingLabel, parseEnvironmentBindingValue } from './metadataBindingContract';

const owner = { scope: 'APP', appId: '9007199254740993', tenantId: null };
describe('typed environment binding values', () => {
  it.each(['MODEL_PROFILE', 'CODE_EXECUTOR', 'SANDBOX_PROVIDER', 'SANDBOX_ROUTE', 'AGENT_RELEASE', 'AGENT_CAPABILITY', 'MESSAGE_PROVIDER'])('preserves the exact owned %s deployment', (kind) => {
    const value = { kind, owner, code: 'current-target', version: 'a'.repeat(64) };
    const parsed = parseEnvironmentBindingValue(value);
    expect(parsed).toEqual(value);
    expect(environmentBindingLabel(parsed)).toBe('current-target / ' + value.version);
  });
  it.each(['MCP_TOOL', 'MCP_RESOURCE', 'MCP_RESOURCE_TEMPLATE', 'MCP_PROMPT'])('keeps the exact %s member discovery identity', (kind) => {
    const value = { kind, connectionId: '9007199254740993', discoveryRevision: '9007199254740995', memberCode: 'target-member', schemaDigest: 'a'.repeat(64) };
    expect(parseEnvironmentBindingValue(value)).toEqual(value);
  });
  it.each(['SIGNING_ENTITY', 'SIGNING_SIGNER', 'SIGNING_SEAL'])('preserves %s IDs as strings', (kind) => {
    const value = { kind, resourceId: '9007199254740993' }; expect(parseEnvironmentBindingValue(value)).toEqual(value);
  });
  it.each([
    { kind: 'TENANT', tenantId: '9007199254740993' },
    { kind: 'EXCHANGE_DATA_SOURCE', versionId: '9007199254740993', configRevisionId: '9007199254740995' },
    { kind: 'PERMISSION', owner, code: 'agent:execute' },
    { kind: 'DATA_SCOPE', owner, code: 'self' },
    { kind: 'BUSINESS_REFERENCE', namespace: 'external', key: 'target-reference', schemaDigest: 'a'.repeat(64) }
  ])('reads current typed %j values', (value) => expect(parseEnvironmentBindingValue(value)).toEqual(value));
  it.each([
    { kind: 'TENANT', tenantId: Number('9007199254740993') },
    { kind: 'TENANT', tenantId: '0' },
    { kind: 'TENANT', tenantId: '01' },
    { kind: 'CODE_EXECUTOR', owner, code: 'current', version: 'a'.repeat(64), token: 'secret' },
    { kind: 'CODE_EXECUTOR', owner, code: 'current' },
    { kind: 'UNKNOWN', resourceId: '1' },
    { targetResourceVersionId: '1', configRevisionId: '2' }
  ])('rejects incomplete, historical or untyped values %j', (value) => expect(() => parseEnvironmentBindingValue(value)).toThrow());
});
