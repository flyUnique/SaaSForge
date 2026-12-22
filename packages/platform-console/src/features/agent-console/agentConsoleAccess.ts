import type { PlatformConsoleAuthState } from '../../types';
import { agentRuntimeAccess, canReadAgentResource } from '../permissions/agentResourceAccess';

export function agentConsoleAccess(auth: PlatformConsoleAuthState) {
  return {
    ...agentRuntimeAccess(auth),
    canDefinitions: canReadAgentResource(auth, 'agent:definition'),
    canCapabilities: canReadAgentResource(auth, 'agent:capability'),
    canSkills: canReadAgentResource(auth, 'agent:skill'),
    canMcp: canReadAgentResource(auth, 'agent:mcp'),
    canPolicies: canReadAgentResource(auth, 'agent:policy'),
    canUsage: canReadAgentResource(auth, 'agent:usage')
  };
}

export type AgentConsoleAccess = ReturnType<typeof agentConsoleAccess>;

export function agentConsoleTabs(access: AgentConsoleAccess, showDirectories: boolean) {
  const visible: Record<string, boolean> = {
    definitions: access.canDefinitions,
    runs: access.canReadRun || access.canRun,
    approvals: access.canReadApproval,
    capabilities: access.canCapabilities,
    'skills-mcp': access.canSkills || access.canMcp,
    directories: showDirectories,
    'policies-usage': access.canPolicies || access.canUsage
  };
  return Object.keys(visible).filter(key => visible[key]);
}
