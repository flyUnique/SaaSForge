import { render, renderHook, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { useBiFieldFeedback } from '../resource-editor/useBiFieldFeedback';
import { DashboardWidgetInspector } from './DashboardWidgetInspector';

describe('DashboardWidgetInspector', () => {
  it('lets keyboard users move a widget without dragging the canvas', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    const fields = renderHook(() => useBiFieldFeedback(undefined, false));
    render(<DashboardWidgetInspector fields={fields.result.current} onKeyChange={vi.fn()} widget={{ widgetKey: 'one', chartVersionId: '9007199254740993', x: 0, y: 0, w: 4, h: 3, title: 'One' }} charts={[]} readonly={false} onChange={onChange} />);
    const column = screen.getByRole('spinbutton', { name: '起始列' });
    column.focus();
    await user.keyboard('{ArrowUp}');
    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({ x: 1, chartVersionId: '9007199254740993' }));
    const row = screen.getByRole('spinbutton', { name: '起始行' });
    row.focus();
    await user.keyboard('{ArrowUp}');
    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({ y: 1 }));
  });
});
