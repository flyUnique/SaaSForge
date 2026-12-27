import { formatDateTime as formatLocalDateTime } from '../../shared/utils/dateTime';
import type { WorkflowNodeRun, WorkflowOwnerType } from '../../entities/workflow/types';

export type WorkflowWorkCategory = 'human' | 'system' | 'waiting' | 'exception';

export const workflowWorkCategories: Array<{ key: WorkflowWorkCategory; label: string }> = [
  { key: 'human', label: '人工待处理' },
  { key: 'system', label: '系统处理' },
  { key: 'waiting', label: '等待' },
  { key: 'exception', label: '异常' }
];

export function isOpenWorkflowNode(node: WorkflowNodeRun) {
  return !['SUCCEEDED', 'SKIPPED', 'CANCELLED', 'HANDLED_FAILURE'].includes(node.status);
}

export function workflowWorkCategory(node: WorkflowNodeRun): WorkflowWorkCategory {
  if (['FAILED', 'RECONCILIATION_REQUIRED'].includes(node.status)) return 'exception';
  if ((node.nodeType === 'APPROVAL' && node.status === 'WAITING_APPROVAL')
    || (node.nodeType === 'FORM' && ['READY', 'WAITING_SIGNAL'].includes(node.status))) return 'human';
  if (['BLOCKED', 'WAITING_SIGNAL', 'WAITING_TIMER', 'WAITING_APPROVAL', 'RETRY_SCHEDULED'].includes(node.status)
    || ['WAIT', 'JOIN'].includes(node.nodeType)) return 'waiting';
  return 'system';
}

export function workflowOwnerLabel(owner?: WorkflowOwnerType) {
  if (!owner) return '未提供';
  return ({ CUSTOMER: '客户', PLATFORM: '平台人员', EXTERNAL: '外部责任方' } as Record<string, string>)[owner] ?? owner;
}

export function nodeIterationLabel(node: WorkflowNodeRun) {
  return `第 ${node.iterationNo + 1} 次`;
}

export function nodeRunOptionLabel(node: WorkflowNodeRun) {
  return `${nodeIterationLabel(node)} · ${node.iterationPath} · ${nodeStatusLabel(node.status)}`;
}

export function nodeStatusLabel(status: WorkflowNodeRun['status']) {
  const labels: Record<WorkflowNodeRun['status'], string> = {
    READY: '等待处理', RUNNING: '正在处理', BLOCKED: '等待前置步骤', WAITING_SIGNAL: '等待表单提交或外部回执',
    WAITING_TIMER: '等待设定时间', WAITING_APPROVAL: '等待审批', RETRY_SCHEDULED: '已安排自动重试', FAILED: '处理失败，请联系管理员',
    RECONCILIATION_REQUIRED: '需要人工核对', SUCCEEDED: '已完成', SKIPPED: '已跳过',
    CANCELLED: '已取消', HANDLED_FAILURE: '异常已处理'
  };
  return labels[status];
}

export function waitReasonLabel(reason?: string) {
  const labels: Record<string, string> = {
    WAITING_FORM: '等待填写表单', WAITING_BRANCH: '等待分支汇聚',
    WAITING_TIMER: '等待设定时间到达', WAITING_APPROVAL: '等待审批人处理', WAITING_SIGNAL: '等待外部回执或表单提交', RETRY_SCHEDULED: '已安排自动重试',
    READY: '等待系统继续处理', RUNNING: '系统正在处理', RECONCILIATION_REQUIRED: '需要人工核对执行结果',
    BLOCKED: '等待前置步骤', FAILED: '处理失败，请查看异常环节'
  };
  return reason ? labels[reason] ?? reason : '未提供';
}

export function nodeRunStatusTone(status: WorkflowNodeRun['status']) {
  if (status === 'SUCCEEDED') return 'success' as const;
  if (status === 'READY' || status === 'RUNNING') return 'processing' as const;
  if (['WAITING_SIGNAL', 'WAITING_TIMER', 'WAITING_APPROVAL', 'RETRY_SCHEDULED'].includes(status)) return 'warning' as const;
  if (status === 'FAILED' || status === 'RECONCILIATION_REQUIRED') return 'error' as const;
  return 'default' as const;
}

export function formatDateTime(value?: string) {
  if (!value) return '未设置';
  return formatLocalDateTime(value);
}
