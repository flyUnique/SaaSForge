import { screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { DetailText } from './DetailText';

afterEach(() => { vi.restoreAllMocks(); });

it('adds keyboard scrolling and expansion only when the presented text overflows', async () => {
  const user = userEvent.setup();
  vi.spyOn(HTMLElement.prototype, 'clientHeight', 'get').mockReturnValue(256);
  vi.spyOn(HTMLElement.prototype, 'scrollHeight', 'get').mockImplementation(function (this: HTMLElement) {
    return this.textContent?.includes('完整内容') ? 400 : 128;
  });
  const view = renderWithDesign(<DetailText label="步骤" text="简短" />);
  expect(screen.queryByRole('button')).not.toBeInTheDocument();
  const text = screen.getByRole('group', { name: '步骤' });
  expect(text).not.toHaveAttribute('tabindex');
  view.rerender(<DetailText label="步骤" text="完整内容" />);
  expect(text).toHaveAttribute('tabindex', '0');
  await user.click(screen.getByRole('button', { name: '展开全部步骤' }));
  const collapse = screen.getByRole('button', { name: '收起步骤' });
  expect(collapse).toHaveAttribute('aria-expanded', 'true');
  expect(text).not.toHaveAttribute('tabindex');
  await user.click(collapse);
  expect(text).toHaveAttribute('tabindex', '0');
  expect(text).toHaveTextContent('完整内容');
});
