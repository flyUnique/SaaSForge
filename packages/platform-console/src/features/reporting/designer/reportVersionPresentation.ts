import type { ReportVersionStatus } from '../../../entities/reporting/definitionTypes';

const presentations: Record<ReportVersionStatus, { label: string; color: string; action: string }> = {
  DRAFT: { label: '草稿', color: 'gold', action: '继续编辑' },
  PUBLISHED: { label: '已发布', color: 'green', action: '查看设计' },
  ARCHIVED: { label: '历史归档', color: 'default', action: '查看历史设计' },
  SEALED: { label: '已封存', color: 'default', action: '查看封存设计' },
  WITHDRAWN: { label: '已撤销', color: 'error', action: '查看撤销版本' }
};

export function reportVersionStatusLabel(status: ReportVersionStatus) { return presentations[status].label; }
export function reportVersionStatusColor(status: ReportVersionStatus) { return presentations[status].color; }
export function reportVersionActionLabel(status: ReportVersionStatus) { return presentations[status].action; }
