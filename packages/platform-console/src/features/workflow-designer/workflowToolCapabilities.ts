import type { AgentCapability } from '../../entities/agent/types';

/** Match runtime code/version lookup: tenant overrides App even when retired. */
export function availableWorkflowToolCapabilities(capabilities: AgentCapability[]): AgentCapability[] {
  const visible = new Map<string, AgentCapability>();
  for (const capability of capabilities) {
    const key = JSON.stringify([capability.capabilityCode, capability.capabilityVersion]);
    if (!visible.has(key) || capability.metadataScope === 'TENANT') {
      visible.set(key, capability);
    }
  }
  return [...visible.values()].filter((capability) => capability.status === 'ACTIVE');
}
