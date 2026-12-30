import { ApiError } from '../../shared/api/httpClient';
const messages: Record<string, string> = {
  WORKFLOW_TEMPLATE_IN_USE: '该版本仍有运行中的工作流，请先处理相关实例再撤回。',
  WORKFLOW_INSTALLATION_CHANGED: '工作流模板在安装后已变化，请重新推送发布包并安装。',
  AGENT_NATIVE_RESTORATION_REFERENCED: '该版本仍被别名、其他资源或运行记录引用，请先处理引用后再撤回。',
  METADATA_APPLICATION_HEAD_CHANGED: '本地版本或草稿已变化，请重新预览后确认。',
  METADATA_APPLICATION_ROLLOUT_CHANGED: '放量策略已变化，请重新预览后确认。',
  METADATA_APPLICATION_RUNTIME_IMPACT_CHANGED: '运行配置已变化，请重新预览后确认。',
  METADATA_APPLICATION_RUNTIME_IMPACT_UNAVAILABLE: '无法确认运行配置的变化，请检查目标资源后重新预览。',
  METADATA_APPLICATION_PREVIEW_EXPIRED: '预览已过期，请重新预览。',
  METADATA_APPLICATION_PREPARATION_NOT_READY: '安装准备已过期或失效，请重新推送发布包并完成目标环境的预检和安装后再预览。',
  METADATA_APPLICATION_INSTALLATION_NOT_READY: '安装尚未就绪，请先完成依赖配置、预检和安装，再预览正式应用。',
  METADATA_APPLICATION_REFERENCED: '版本仍被本地资源、运行任务或定时计划使用。请先处理引用后再撤回。',
  METADATA_APPLICATION_SUPERSEDED: '已有后续正式应用，请从最新记录处理。',
  METADATA_APPLICATION_ALREADY_REVERTED: '该次正式应用已经撤回。',
  METADATA_APPLICATION_IDEMPOTENCY_CONFLICT: '当前操作凭据不一致，请刷新应用历史。',
  QUERY_NATIVE_CODE_OWNERSHIP_CONFLICT: 'Query 由代码维护且内容不同，请先同步目标服务代码。',
  QUERY_NATIVE_PRIVILEGED_APPROVAL_REQUIRED: '应用 Query 需要具备审批权限的超级管理员。',
  METADATA_APPLICATION_FORBIDDEN: '缺少正式应用权限，请联系管理员。'
};
export function applicationErrorMessage(value: unknown): string {
  const code = value instanceof ApiError ? value.code : value instanceof Error ? value.message : undefined;
  return code && messages[code] || (value instanceof Error ? value.message : '操作失败，请重试');
}
export function applicationFindingMessage(code: string): string {
  return messages[code] ?? (code.includes('CONFIG') ? '数据源配置已变化或不可用，请检查目标配置。'
    : code.includes('DEPENDENCY') ? '依赖版本未就绪，请先处理依赖项。' : '该资源暂不能应用，请查看检查详情。');
}
