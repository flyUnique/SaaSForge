import type { ExchangeJobStatus } from '../../../shared/api/dataExchangeJobApi';

const statusLabels: Record<ExchangeJobStatus, string> = {
  PENDING: '等待执行',
  RUNNING: '执行中',
  WAITING_RETRY: '等待重试',
  WAITING_INPUT: '等待输入',
  WAITING_CALLBACK: '等待回调',
  SUCCEEDED: '已完成',
  FAILED: '执行失败',
  CANCELLED: '已取消',
  TIMEOUT: '已超时'
};
const outcomeLabels = new Map([
  ['EXPORTED', '已导出'],
  ['IMPORTED', '已导入'],
  ['PARTIAL', '部分导入成功'],
  ['VALIDATION_FAILED', '校验未通过']
]);

export function exchangeJobStatusLabel(status: ExchangeJobStatus) { return statusLabels[status]; }
export function exchangeJobOutcomeLabel(value: unknown) {
  return typeof value === 'string' && value ? outcomeLabels.get(value) ?? value : '尚无结果';
}
