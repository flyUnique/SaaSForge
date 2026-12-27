import type { ExchangeVersionStatus } from '../../../shared/api/dataExchangeApi';

const versionStatuses: Record<ExchangeVersionStatus, { label: string; color: string }> = {
  DRAFT: { label: '草稿', color: 'blue' },
  PENDING_REVIEW: { label: '待审核', color: 'gold' },
  PUBLISHED: { label: '已发布', color: 'green' },
  REJECTED: { label: '已驳回', color: 'red' },
  ARCHIVED: { label: '已归档', color: 'default' }
};

export const exchangeLifecycleLabels = Object.fromEntries(
  Object.entries(versionStatuses).map(([status, presentation]) => [status, presentation.label])
);

export function versionStatusLabel(status: ExchangeVersionStatus): string {
  return versionStatuses[status]?.label ?? status;
}

export function versionStatusColor(status: ExchangeVersionStatus): string {
  return versionStatuses[status]?.color ?? 'default';
}
