import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';

import { ReportPropertyPanel } from './ReportPropertyPanel';

describe('ReportPropertyPanel', () => {
  it('shows scalar result slots bound to the selected cell', () => {
    render(<ReportPropertyPanel cell={cell()} formula="=B4" resultSlots={[{ type: 'SCALAR', slotKey: 'profit_rate_value', cellKey: 'profit_rate' }]} />);

    expect(screen.getByText('profit_rate_value')).toBeInTheDocument();
  });

  it('lets users edit cell fill and border from the property panel', async () => {
    const user = userEvent.setup();
    const onStyleChange = vi.fn();
    render(<ReportPropertyPanel cell={cell()} formula="=B4" resultSlots={[]} onStyleChange={onStyleChange} />);

    await user.click(screen.getByRole('combobox', { name: '属性填充色' }));
    await user.click(await screen.findByTitle('黄色填充'));
    await user.click(screen.getByRole('combobox', { name: '属性边框' }));
    await user.click(await screen.findByTitle('粗边框'));

    expect(onStyleChange).toHaveBeenCalledWith({ fill: 'YELLOW' });
    expect(onStyleChange).toHaveBeenCalledWith({ border: 'THICK' });
  });

  it('keeps fractional font sizes out of the draft even before the input loses focus', async () => {
    const user = userEvent.setup();
    const onStyleChange = vi.fn();
    render(<ReportPropertyPanel cell={cell()} formula="=B4" resultSlots={[]} onStyleChange={onStyleChange} />);
    const size = screen.getByRole('spinbutton', { name: '字号' });
    await user.type(size, '12.7');
    expect(onStyleChange).toHaveBeenLastCalledWith({ fontSize: 13 });
    expect(onStyleChange).not.toHaveBeenCalledWith({ fontSize: 12.7 });
    await user.tab();
    expect(size).toHaveValue('13');
    await user.clear(size);
    expect(onStyleChange).toHaveBeenLastCalledWith({ fontSize: null });
  });

  it('opens the standard font color picker from the keyboard', async () => {
    const user = userEvent.setup();
    render(<ReportPropertyPanel cell={cell()} formula="=B4" resultSlots={[]} onStyleChange={vi.fn()} />);
    const trigger = screen.getByRole('button', { name: '字体颜色' });
    trigger.focus();
    await user.keyboard('{Enter}');
    expect(await screen.findByText('HEX')).toBeInTheDocument();
  });

  it('does not change the draft when tabbing through untouched formats', async () => {
    const user = userEvent.setup();
    const onStyleChange = vi.fn();
    const view = render(<ReportPropertyPanel cell={cell()} formula="" resultSlots={[]} onStyleChange={onStyleChange} />);
    await user.click(within(view.container).getByLabelText('数字格式'));
    await user.tab();
    await user.tab();
    expect(onStyleChange).not.toHaveBeenCalled();
  });

  it('edits number/date formats and visibility without changing other style fields', async () => {
    const user = userEvent.setup();
    const onStyleChange = vi.fn();
    const view = render(<ReportPropertyPanel cell={cell()} formula="=B4" resultSlots={[]} onStyleChange={onStyleChange} />);

    await user.type(within(view.container).getByLabelText('数字格式'), '#,##0.00');
    await user.tab();
    await user.type(within(view.container).getByLabelText('日期格式'), 'yyyy-MM-dd');
    await user.tab();
    await user.click(within(view.container).getByRole('switch', { name: '显示单元格' }));

    expect(onStyleChange).toHaveBeenCalledWith({ numberFormat: '#,##0.00' });
    expect(onStyleChange).toHaveBeenCalledWith({ dateFormat: 'yyyy-MM-dd' });
    expect(onStyleChange).toHaveBeenCalledWith({ visible: false });
  });

  it('rejects unsafe advanced formats without changing the style', async () => {
    const user = userEvent.setup();
    const onStyleChange = vi.fn();
    const view = render(<ReportPropertyPanel cell={cell()} formula="=B4" resultSlots={[]} onStyleChange={onStyleChange} />);

    await user.type(within(view.container).getByLabelText('数字格式'), 'url(https://example.invalid/format)');
    await user.tab();

    expect(onStyleChange).not.toHaveBeenCalled();
    expect(screen.getByRole('alert')).toHaveTextContent('格式不能包含危险标记');
  });

  it('trims an invalid advanced format locally without changing the style', async () => {
    const user = userEvent.setup();
    const onStyleChange = vi.fn();
    const view = render(<ReportPropertyPanel cell={cell()} formula="=B4" resultSlots={[]} onStyleChange={onStyleChange} />);
    const numberFormat = within(view.container).getByLabelText('数字格式');

    await user.type(numberFormat, '  url(https://example.invalid/format)  ');
    await user.tab();

    expect(numberFormat).toHaveValue('url(https://example.invalid/format)');
    expect(within(view.container).getByRole('alert')).toHaveTextContent('格式不能包含危险标记');
    expect(onStyleChange).not.toHaveBeenCalled();
  });

  it('trims valid advanced formats and clears empty formats to null', async () => {
    const user = userEvent.setup();
    const onStyleChange = vi.fn();
    const view = render(<ReportPropertyPanel cell={cell()} formula="=B4" resultSlots={[]} onStyleChange={onStyleChange} />);

    const numberFormat = within(view.container).getByLabelText('数字格式');
    await user.type(numberFormat, '  0.00%  ');
    await user.tab();
    await user.clear(numberFormat);
    await user.tab();

    expect(onStyleChange).toHaveBeenCalledWith({ numberFormat: '0.00%' });
    expect(onStyleChange).toHaveBeenCalledWith({ numberFormat: null });
  });
});

function cell() {
  return {
    cellKey: 'profit_rate', position: { sheetKey: 'summary', rowIndex: 3, columnIndex: 5 }, kind: 'FORMULA' as const, valueType: 'NUMBER' as const,
    style: { bold: false, italic: false, horizontalAlignment: 'LEFT' as const, verticalAlignment: 'TOP' as const, border: 'NONE' as const, fill: 'NONE' as const, visible: true }
  };
}
