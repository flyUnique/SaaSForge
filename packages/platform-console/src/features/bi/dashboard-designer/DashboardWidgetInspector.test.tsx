import { act, render, renderHook, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { useBiFieldFeedback } from '../resource-editor/useBiFieldFeedback';
import { BiFieldError } from '../resource-editor/biEditorFields';
import { DashboardWidgetInspector } from './DashboardWidgetInspector';

describe('DashboardWidgetInspector', () => {
  it('keeps the current rejection visible and associated with the field across quick corrections', () => {
    const fields = renderHook(() => useBiFieldFeedback('sales', false));
    const inspector = () => <DashboardWidgetInspector fields={fields.result.current}
      widget={{ widgetKey: 'one', chartVersionId: '1', x: 0, y: 0, w: 4, h: 3, title: 'One' }}
      charts={[]} readonly={false} onKeyChange={vi.fn()} onChange={vi.fn()} />;
    const { rerender } = render(inspector());
    const key = screen.getByLabelText('Widget key');
    for (const message of ['Widget key 必须唯一', 'Widget key 不能超过 64 个字符']) {
      act(() => fields.result.current.report(new BiFieldError('widgetKey', message)));
      rerender(inspector());
      expect(key).toHaveAccessibleDescription(message);
      expect(screen.getByRole('alert')).toHaveTextContent(message);
      act(() => fields.result.current.clear('widgetKey'));
      rerender(inspector());
      expect(key).not.toHaveAttribute('aria-invalid');
      expect(key).not.toHaveAttribute('aria-describedby');
      expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    }
  });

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
