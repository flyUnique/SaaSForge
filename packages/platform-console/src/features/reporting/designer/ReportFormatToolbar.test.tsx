import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';

import type { ReportCellStyle } from '../../../entities/reporting/definitionTypes';
import { defaultReportCellStyle } from '../spreadsheet-canvas/reportWorkbookModel';
import { ReportFormatToolbar } from './ReportFormatToolbar';

describe('ReportFormatToolbar', () => {
  it('applies a number format preset and clears every style field with the shared default', async () => {
    const user = userEvent.setup();
    const onStyleChange = vi.fn();
    const onClearFormat = vi.fn(() => onStyleChange(defaultReportCellStyle()));
    render(<ReportFormatToolbar
      style={formattedStyle()}
      disabled={false}
      hasSelection
      canMerge={false}
      canCopyFormat
      canPasteFormat={false}
      onStyleChange={onStyleChange}
      onCopyFormat={vi.fn()}
      onPasteFormat={vi.fn()}
      onClearFormat={onClearFormat}
      onMerge={vi.fn()}
      onUnmerge={vi.fn()}
    />);

    await user.click(screen.getByRole('button', { name: '数字格式' }));
    await user.click(await screen.findByText('#,##0.00'));
    await user.click(screen.getByRole('button', { name: '清除格式' }));

    expect(onStyleChange).toHaveBeenCalledWith({ numberFormat: '#,##0.00' });
    expect(onClearFormat).toHaveBeenCalledOnce();
    expect(onStyleChange).toHaveBeenLastCalledWith(defaultReportCellStyle());
  });
});

function formattedStyle(): ReportCellStyle {
  return {
    numberFormat: '#,##0.00',
    dateFormat: 'yyyy-MM-dd',
    bold: true,
    italic: true,
    horizontalAlignment: 'CENTER',
    verticalAlignment: 'MIDDLE',
    border: 'THICK',
    fill: 'YELLOW',
    visible: false
  };
}
