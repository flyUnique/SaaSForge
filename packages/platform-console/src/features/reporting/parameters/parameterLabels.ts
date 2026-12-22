import type { ReportScalar } from '../../../entities/reporting/formulaTypes';

export const valueTypeLabels: Record<ReportScalar['type'], string> = {
  NULL: '空值', NUMBER: '数字', TEXT: '文本', BOOLEAN: '布尔值', DATE: '日期', DATETIME: '日期时间', ERROR: '错误'
};

export function parameterLabel(key: string) {
  return key === 'cutoff' ? '截止日期' : key;
}
