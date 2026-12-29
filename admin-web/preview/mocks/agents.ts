import { createAgentCapabilities } from './agentCapabilities';
import { createAgentDirectory } from './agentDirectory';
import { createAgentCatalog, type AgentContext } from './agentCatalog';
import { createAgentPolicies } from './agentPolicies';
import { createAgentSkills } from './agentSkills';
import { createAgentStudio } from './agentStudio';
import type { McpCredentials } from './agentMcpCredentials';
import type { createAi } from './ai';
import type { createOperationsDemo } from './operations';
import { createAgentRuns } from './agentRuns';
import type { DemoRequest } from './runtime';
import type { SandboxConfig } from './sandboxConfig';

export function createAgents(
  context: AgentContext,
  ai: ReturnType<typeof createAi>,
  operations: ReturnType<typeof createOperationsDemo>,
  credentials: McpCredentials,
  sandboxConfig: SandboxConfig
) {
  const catalog = createAgentCatalog(context);
  const resources = createAgentCapabilities(catalog, credentials, sandboxConfig);
  const studio = createAgentStudio(catalog, ai, operations.schedules);
  const policies = createAgentPolicies(catalog);
  const runs = createAgentRuns(catalog, studio, ai, policies, operations);
  const skills = createAgentSkills(catalog, runs, policies);
  const directory = createAgentDirectory(catalog, resources, runs, policies, skills.blocks);
  function handle(request: DemoRequest) {
    for (const handle of [
      catalog.handle,
      studio.handle,
      skills.handle,
      resources.handle,
      directory,
      policies.handle,
      runs.handle
    ]) {
      const data = handle(request);
      if (data !== undefined) return data;
    }
  }
  return { handle, routes: catalog.routes, availableCapabilities: catalog.available, close: runs.close };
}
