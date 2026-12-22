import type { PlatformConsoleMenuItem } from '../../types';
import type { NavigationShortcut } from '../../shared/design/ConsoleNavigation';
import { isAgentWorkspaceMenu } from '../agent-workspace/agentWorkspaceNavigation';
import { hasPermission } from '../permissions/permissionUtils';

export function platformSearchShortcuts(
  visible: PlatformConsoleMenuItem[], accountPath: string, permissions: Set<string>, roles: Set<string>
): NavigationShortcut[] {
  const result = [{ path: accountPath, label: '账号安全 · API Key' }];
  for (const menu of visible) {
    const { path, label } = menu;
    const include = (task: string, read?: string, tab?: string) => {
      if (read && !hasPermission({ permissions: [read] }, permissions, roles)) return;
      result.push({ path: tab ? path + '?tab=' + tab : path, label: label + ' · ' + task });
    };
    if (isAgentWorkspaceMenu(menu)) result.push({ path, label });
    switch (menu.key) {
      case 'async-jobs': include('异步任务'); break;
      case 'todos': include('我的待办'); break;
      case 'compliance': include('审计日志'); include('操作记录'); break;
      case 'workflow-runs': include('运行记录'); break;
      case 'metadata-releases': include('跨环境元数据发布'); break;
      case 'agent-console':
        include('智能体');
        include('定义与发布', undefined, 'definitions');
        include('运行调试', undefined, 'runs');
        include('审批', undefined, 'approvals');
        include('能力与模型', undefined, 'capabilities');
        include('Skill 与 MCP', undefined, 'skills-mcp');
        include('策略与用量', undefined, 'policies-usage');
        break;
      case 'scheduled-tasks':
        include('任务模板', undefined, 'definitions');
        include('运行计划', undefined, 'schedules');
        include('触发记录', undefined, 'triggers');
        break;
      case 'rbac-permissions':
        include('权限管理');
        include('权限目录');
        for (const type of ['API', 'MENU', 'BUTTON', 'DATA', 'FILE']) {
          include(type + ' 权限', undefined, type);
        }
        break;
      case 'rbac': include('角色管理', undefined, 'roles'); include('组织架构', undefined, 'organization'); break;
      case 'contracts':
        include('合同模板', 'contract:template:read', 'template');
        include('签署身份', 'contract:signing-identity:read', 'identity');
        include('合同实例', 'contract:instance:read', 'instance');
        break;
      case 'bi-data-exchange':
        include('导入导出任务', 'data-exchange:job:read', 'jobs');
        include('导入导出模板', 'data-exchange:template:read', 'templates');
        include('数据源管理', 'data-exchange:data-source:read', 'data-sources');
        include('查询指标管理', 'data-exchange:query:read', 'queries');
        break;
      case 'messages':
        include('消息模板', undefined, 'templates');
        include('事件规则', undefined, 'rules');
        include('通道账号', undefined, 'channel-accounts');
        include('邮件设置', undefined, 'email-settings');
        include('发送消息记录', undefined, 'send-records');
        break;
      case 'message-records': include('发送消息记录'); break;
    }
  }
  return result;
}
