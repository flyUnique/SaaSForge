import { cleanup, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import { ReportParameterForm } from './ReportParameterForm';

const definition = (parameterKey: string, valueType: 'DATE' | 'NUMBER' | 'BOOLEAN') => ({ parameterKey, valueType, required: false, defaultValue: null });

describe('report parameter controls', () => {
  afterEach(cleanup);

  it('opens the standard calendar and emits the selected date string', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportParameterForm definitions={[definition('cutoff', 'DATE')]} values={{ cutoff: '2026-10-02' }} onChange={onChange} />);
    await user.click(screen.getByRole('textbox', { name: '截止日期' }));
    await user.click(await screen.findByTitle('2026-10-03'));
    expect(onChange).toHaveBeenLastCalledWith({ cutoff: '2026-10-03' });
  });

  it('uses a decimal string numeric control without rounding its displayed value', () => {
    render(<ReportParameterForm definitions={[definition('amount', 'NUMBER')]} values={{ amount: '9007199254740993.12' }} onChange={vi.fn()} />);
    expect(screen.getByRole('spinbutton', { name: 'amount' })).toHaveValue('9007199254740993.12');
  });

  it('retains invalid numeric input for the existing parameter validation', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportParameterForm definitions={[definition('amount', 'NUMBER')]} values={{ amount: '' }} onChange={onChange} />);
    await user.type(screen.getByRole('spinbutton', { name: 'amount' }), 'Infinity');
    expect(onChange).toHaveBeenLastCalledWith({ amount: 'Infinity' });
  });

  it('opens the boolean dropdown and emits false instead of an empty value', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportParameterForm definitions={[definition('flag', 'BOOLEAN')]} values={{ flag: '' }} onChange={onChange} />);
    await user.click(screen.getByRole('combobox', { name: 'flag' }));
    await user.click(await screen.findByText('否', { selector: '.ant-select-item-option-content' }));
    expect(onChange).toHaveBeenLastCalledWith({ flag: 'false' });
  });
});
