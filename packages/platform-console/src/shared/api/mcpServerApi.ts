import { requestJson } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery } from './pageTypes';
import * as wire from './wire';

const serverPath = '/mcp-servers';
const server = wire.record({
  id: wire.id,
  code: wire.text,
  name: wire.text,
  description: wire.string,
  enabled: wire.boolean,
  toolNames: wire.list(wire.text),
  endpointPath: wire.text,
  version: wire.long,
  updatedAt: wire.webTime
});
const tool = wire.record({
  name: wire.text,
  title: wire.nullable(wire.string),
  description: wire.nullable(wire.string),
  inputSchema: wire.object,
  outputSchema: wire.object,
  permissionCode: wire.text,
  authenticationMethods: wire.list(wire.oneOf(['BEARER', 'API_KEY'] as const))
});

export type McpServer = ReturnType<typeof server>;
export type McpRegisteredTool = ReturnType<typeof tool>;
export type McpServerSettings = Pick<McpServer, 'name' | 'description' | 'enabled' | 'toolNames'>;

export async function listMcpServers(query: PageQuery & { toolName?: string }, signal: AbortSignal) {
  const params = toPageQuerySearchParams(query);
  if (query.toolName) params.set('toolName', query.toolName);
  return parsePageResult(await requestJson<unknown>(`${serverPath}?${params}`, { signal }), server);
}

export async function listMcpTools(signal: AbortSignal) {
  return wire.list(tool)(await requestJson<unknown>(`${serverPath}/tools`, { signal }));
}

export async function createMcpServer(input: McpServerSettings & { code: string }) {
  return server(await requestJson<unknown>(serverPath, { method: 'POST', body: JSON.stringify(input) }));
}

export async function updateMcpServer(id: string, input: McpServerSettings & { version: string }) {
  return server(await requestJson<unknown>(`${serverPath}/${wire.id(id)}`, {
    method: 'PUT', body: JSON.stringify(input)
  }));
}

export async function deleteMcpServer(id: string, version: string) {
  const params = new URLSearchParams({ version: wire.long(version) });
  await requestJson<null>(`${serverPath}/${wire.id(id)}?${params}`, { method: 'DELETE' });
}

export function mcpServerUrl(server: McpServer) {
  return new URL(server.endpointPath, window.location.origin).toString();
}
