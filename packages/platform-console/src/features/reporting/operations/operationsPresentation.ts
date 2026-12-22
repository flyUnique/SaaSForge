import type { ReportOperationsTrendBucket } from '../../../entities/reporting/operationsTypes';

export const trendMetrics = {
  executions: { label: '执行', color: '#916604' },
  failedExecutions: { label: '失败', color: '#bc3c35' },
  exports: { label: '导出', color: '#2e639d' },
  snapshots: { label: '快照', color: '#147668' }
} satisfies Partial<Record<keyof ReportOperationsTrendBucket, { label: string; color: string }>>;

export type TrendMetric = keyof typeof trendMetrics;

export const quotaOperations: Record<string, string> = { PREVIEW: '预览', EXECUTION: '执行', EXPORT: '导出' };
export const quotaScopes: Record<string, string> = { TENANT: '租户', APP: '应用', USER: '用户' };

export function formatReportBytes(value: string) {
  const bytes = Number(value);
  if (!Number.isFinite(bytes) || bytes < 0) return '—';
  if (bytes < 1024) return `${value} B`;
  const power = Math.min(4, Math.floor(Math.log2(bytes) / 10));
  return `${(bytes / 1024 ** power).toFixed(1)} ${['B', 'KB', 'MB', 'GB', 'TB'][power]}`;
}
