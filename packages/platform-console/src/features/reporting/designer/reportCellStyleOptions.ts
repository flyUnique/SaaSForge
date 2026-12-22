import type { ReportCellStyle } from '../../../entities/reporting/definitionTypes';

export const reportCellFillOptions: Array<{ value: ReportCellStyle['fill']; label: string; color: string }> = [
  { value: 'NONE', label: '无填充', color: '#ffffff' },
  { value: 'GRAY', label: '灰色填充', color: '#d9d9d9' },
  { value: 'BLUE', label: '蓝色填充', color: '#91caff' },
  { value: 'GREEN', label: '绿色填充', color: '#b7eb8f' },
  { value: 'YELLOW', label: '黄色填充', color: '#fff1b8' },
  { value: 'RED', label: '红色填充', color: '#ffccc7' }
];

export const reportCellBorderOptions: Array<{ value: ReportCellStyle['border']; label: string }> = [
  { value: 'NONE', label: '无边框' },
  { value: 'THIN', label: '细边框' },
  { value: 'MEDIUM', label: '中等边框' },
  { value: 'THICK', label: '粗边框' }
];
