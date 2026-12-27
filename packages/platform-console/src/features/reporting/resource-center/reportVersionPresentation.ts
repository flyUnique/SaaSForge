import type { MetadataVersionPresentation } from '../../../entities/metadata-change/types';
import { reportVersionStatuses } from '../../../entities/reporting/definitionTypes';
import { reportVersionStatusLabel } from '../designer/reportVersionPresentation';

function object(value: unknown): Record<string, unknown> {
  return value && typeof value === 'object' && !Array.isArray(value) ? value as Record<string, unknown> : {};
}
function items(value: unknown): unknown[] { return Array.isArray(value) ? value : []; }
function countSummary(value: unknown, unit: string, empty: string): string {
  const count = items(value).length;
  return count ? `${count} ${unit}` : empty;
}
function workbookSummary(value: unknown): string {
  const sheets = items(object(value).sheets).map(object);
  if (!sheets.length) return '未配置工作表';
  const cellCount = sheets.reduce((sum, sheet) => sum + items(sheet.cells).length, 0);
  const repeatCount = sheets.reduce((sum, sheet) => sum + items(sheet.repeatRegions).length, 0);
  const titles = sheets.slice(0, 8).map(sheet => typeof sheet.title === 'string' ? sheet.title : '未命名工作表').join('、');
  return `${sheets.length} 张工作表 · ${cellCount} 个单元格 · ${repeatCount} 个重复区域\n${titles}${sheets.length > 8 ? '…' : ''}`;
}

export const reportVersionPresentation: MetadataVersionPresentation = {
  resourceLabel: '报表',
  lifecycleLabels: Object.fromEntries(reportVersionStatuses.map(status => [status, reportVersionStatusLabel(status)])),
  fields: [
    { path: '/title', label: '标题' }, { path: '/schemaVersion', label: '内容格式版本' },
    { path: '/parameters', label: '输入参数', summarizeValue: value => countSummary(value, '个参数', '未配置参数') },
    { path: '/datasets', label: '数据集绑定', summarizeValue: value => countSummary(value, '个绑定', '未绑定数据集') },
    { path: '/workbook', label: '工作簿', summarizeValue: workbookSummary },
    { path: '/resultSlots', label: '结果槽位', summarizeValue: value => countSummary(value, '个结果槽位', '未配置结果槽位') },
    { path: '/presentation', label: '展示方式', summarizeValue: value => object(value).viewType === 'WORKBOOK' ? '工作簿视图' : '自定义视图' },
    { path: '/zoneId', label: '时区' }, { path: '/locale', label: '语言' }
  ],
  restoreUnavailableMessages: { REPORT_NATIVE_RESTORE_UNSUPPORTED: '请在报表设计器中创建草稿，并按报表校验和发布流程生效。' }
};
