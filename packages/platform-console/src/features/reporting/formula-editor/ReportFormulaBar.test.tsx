import { cleanup, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { ReportFormulaBar } from './ReportFormulaBar';

describe('ReportFormulaBar', () => {
  afterEach(() => {
    cleanup();
  });

  it('commits a formula only when the user saves it', async () => {
    const user = userEvent.setup();
    const onCommit = vi.fn();

    render(<ReportFormulaBar value="=D4/B4" disabled={false} onCommit={onCommit} />);

    await user.clear(screen.getByLabelText('公式'));
    await user.type(screen.getByLabelText('公式'), '=B4');
    expect(onCommit).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: '应用公式' }));

    expect(onCommit).toHaveBeenCalledWith('=B4');
  });

  it('inserts a selected reference at the current formula cursor', async () => {
    const user = userEvent.setup();
    const onCommit = vi.fn();

    const { rerender } = render(<ReportFormulaBar value="=" disabled={false} onCommit={onCommit} />);
    const input = screen.getByLabelText('公式') as HTMLInputElement;
    await user.click(input);
    await user.type(input, 'B4+');

    rerender(<ReportFormulaBar
      value="="
      disabled={false}
      onCommit={onCommit}
      referenceInsertion={{ id: 1, text: 'D4' }}
    />);

    expect(input).toHaveValue('=B4+D4');
    expect(onCommit).not.toHaveBeenCalled();

    await user.click(screen.getByRole('button', { name: '应用公式' }));

    expect(onCommit).toHaveBeenCalledWith('=B4+D4');
  });
});
