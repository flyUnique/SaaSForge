import { fireEvent, screen } from '@testing-library/react';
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

it('removes redundant collapse actions after a resize without losing the reading position', async () => {
  let height = 420;
  vi.spyOn(HTMLElement.prototype, 'clientHeight', 'get').mockImplementation(function (this: HTMLElement) {
    return this.classList.contains('is-expanded') ? height : Math.min(240, height);
  });
  vi.spyOn(HTMLElement.prototype, 'scrollHeight', 'get').mockImplementation(() => height);
  const user = userEvent.setup();
  const view = renderWithDesign(<DetailText label="事件" text="初始内容" />);
  const body = screen.getByRole('group', { name: '事件' });
  await user.click(screen.getByRole('button', { name: '展开全部事件' }));
  expect(screen.getByRole('button', { name: '收起事件' })).toHaveFocus();
  height = 180;
  fireEvent(window, new Event('resize'));
  expect(screen.queryByRole('button')).not.toBeInTheDocument();
  expect(body).toHaveFocus();
  expect(body).not.toHaveAttribute('tabindex','0');
  height = 420;
  fireEvent(window, new Event('resize'));
  expect(body).toHaveAttribute('tabindex','0');
  await user.click(screen.getByRole('button', { name: '展开全部事件' }));
  view.rerender(<DetailText label="事件" text="另一条内容" />);
  expect(screen.getByRole('button', { name: '展开全部事件' })).toHaveFocus();
  expect(body).toHaveTextContent('另一条内容');
});
