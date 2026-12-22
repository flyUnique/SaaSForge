import type { AgentMcpConnection } from '../../entities/agent/types';

export function mcpAvailability(connection: AgentMcpConnection) {
  if (connection.status === 'DISABLED') return '连接已停用，启用后请重新发现并发布受影响的能力版本。';
  switch (connection.unavailableReason) {
    case 'MCP_CLIENT_UNAVAILABLE': return '当前服务无法访问 MCP 客户端，请联系管理员检查配置。';
    case 'MCP_DISCOVERY_STALE': return '发现结果已过期，请重新发现后再暂存。';
    case 'MCP_DISCOVERY_REQUIRED': return '请先执行发现，再暂存所需工具。';
    default: return connection.unavailableReason ?? (connection.discoveryCurrent ? '发现结果有效' : '尚需发现');
  }
}
