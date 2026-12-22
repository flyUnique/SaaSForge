import { Alert } from 'antd';
import { useAuth } from '../../features/auth/AuthProvider';
import { McpServersWorkspace } from '../../features/mcp-servers/McpServersWorkspace';
import { hasAllDataScopes } from '../../features/permissions/dataScopeUtils';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';

export function McpServersPage() {
  const { me, rolesSet, sessionVersion } = useAuth();
  const hasScope = !!me && hasAllDataScopes(['mcp:server'], me.dataScopes, rolesSet);
  return <section>
    <ConsolePageHeader title="MCP Server" description="为内部 Agent 或客户端配置连接地址和要暴露的本地工具。" />
    {hasScope ? <McpServersWorkspace key={sessionVersion} /> : <Alert showIcon type="warning"
      message="查看 MCP Server 需要 mcp:server 的 ALL 数据范围。" />}
  </section>;
}
