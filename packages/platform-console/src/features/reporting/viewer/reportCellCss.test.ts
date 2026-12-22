import { describe, expect, it } from 'vitest';
import { defaultReportCellStyle } from '../spreadsheet-canvas/reportWorkbookModel';
import { reportCellCss } from './reportCellCss';

describe('reportCellCss', () => {
  it('hides gridlines while preserving explicit summary borders and safe typography', () => {
    expect(reportCellCss({ ...defaultReportCellStyle(), fontSize: 18, fontColor: '#123456', borderBottom: 'THIN' }, false))
      .toEqual({ fontSize: '18pt', color: '#123456', borderTop: '0 none', borderRight: '0 none', borderBottom: '1px solid #8c8c8c', borderLeft: '0 none' });
    expect(reportCellCss(defaultReportCellStyle())).toEqual({});
    expect(reportCellCss({ ...defaultReportCellStyle(), fontSize: 999, fontColor: 'url(evil)' })).toEqual({});
  });
});
