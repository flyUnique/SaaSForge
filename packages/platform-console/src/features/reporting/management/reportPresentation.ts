import type { ReportExecutionView } from '../../../entities/reporting/executionTypes';
import { reportVersionStatuses } from '../../../entities/reporting/definitionTypes';
import { reportVersionStatusLabel } from '../designer/reportVersionPresentation';

export const executionStatuses = {
  QUEUED: { label: '排队中', color: 'default' },
  RUNNING: { label: '执行中', color: 'processing' },
  SUCCEEDED: { label: '执行成功', color: 'success' },
  FAILED: { label: '执行失败', color: 'error' },
  CANCELLED: { label: '已取消', color: 'warning' }
} satisfies Record<ReportExecutionView['status'], { label: string; color: string }>;

export const triggerLabels: Record<ReportExecutionView['triggerType'], string> = {
  MANUAL: '手动触发',
  API: '页面/API 提交',
  SCHEDULED: '定时计划'
};

export const exportStatusLabels = {
  QUEUED: '排队中',
  RUNNING: '执行中',
  SUCCEEDED: '已完成',
  FAILED: '失败',
  CANCELLED: '已取消'
} as const;

export function reportLabel(item: { reportName?: string | null; reportCode?: string | null; reportDefinitionId: string }) {
  return item.reportName || item.reportCode || `报表 ${item.reportDefinitionId}`;
}

export function versionLabel(revision?: number | null, status?: string | null, id?: string) {
  if (revision == null) return id ? `版本 ID ${id}` : '—';
  const known = reportVersionStatuses.find(item => item === status);
  const label = known && reportVersionStatusLabel(known);
  return `版本 ${revision}（${label || status || '未知'}）`;
}
