import type {
  AgentApprovalMode,
  AgentCapabilityRiskLevel,
  AgentDataClassification,
  AgentMcpTransport,
  AgentMetadataScope
} from '../../entities/agent/types';

export const scopeLabels: Record<AgentMetadataScope, string> = {
  TENANT: '租户',
  APP: '应用'
};

export const classificationLabels: Record<AgentDataClassification, string> = {
  PUBLIC: '公开',
  INTERNAL: '内部',
  CONFIDENTIAL: '机密',
  RESTRICTED: '受限'
};

export const riskLabels: Record<AgentCapabilityRiskLevel, string> = {
  READ_ONLY: '只读',
  REVERSIBLE_WRITE: '可逆写入',
  BUSINESS_MUTATION: '业务变更',
  IRREVERSIBLE_HIGH_RISK: '不可逆高风险'
};

export const approvalModeLabels: Record<AgentApprovalMode, string> = {
  NONE: '无需审批',
  SINGLE: '单人审批',
  DUAL: '双人审批'
};

export const transportLabels: Record<AgentMcpTransport, string> = {
  STREAMABLE_HTTP: 'Streamable HTTP'
};

export const stateLabels: Record<string, string> = {
  ACTIVE: '已启用', DISABLED: '已停用', RETIRED: '已退役', ABANDONED: '已废弃', STAGED: '已暂存',
  BOUND: '已绑定', RETAINED: '已保留', DRAFT: '草稿', RUNNING: '运行中', SUCCEEDED: '已成功', FAILED: '已失败',
  PENDING: '等待中', WAITING_APPROVAL: '等待审批', APPROVED: '已批准', PUBLISHED: '已发布'
};

export function releaseStatusLabel(status: string) {
  return status === 'ACTIVE' ? '已发布' : stateLabels[status] ?? status;
}

export function enumOptions<T extends string>(labels: Record<T, string>) {
  return (Object.entries(labels) as Array<[T, string]>).map(([value, label]) => ({ value, label }));
}
