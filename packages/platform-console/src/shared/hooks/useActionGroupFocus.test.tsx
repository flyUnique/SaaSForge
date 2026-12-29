import { fireEvent, render, screen } from '@testing-library/react';
import { expect, it } from 'vitest';
import { useActionGroupFocus } from './useActionGroupFocus';

function Actions({ busy = false, ready = false }) {
  const actions = useActionGroupFocus(busy);
  return <>
    <div {...actions.group} role="group">
      <button disabled={busy} onClick={(event) => {
        actions.remember(event.currentTarget);
        actions.focusResult(() => screen.queryByRole('heading'));
      }}>预览</button>
    </div>
    <button>返回</button>
    {ready && <h2 tabIndex={-1}>预览结果</h2>}
  </>;
}

it('follows the completed result or restores the trigger if the request failed', () => {
  const view = render(<Actions />);
  const preview = screen.getByRole('button', { name: '预览' });
  preview.focus();
  fireEvent.click(preview);
  view.rerender(<Actions busy />);
  expect(screen.getByRole('group')).toHaveFocus();
  view.rerender(<Actions />);
  expect(preview).toHaveFocus();
  fireEvent.click(preview);
  view.rerender(<Actions busy />);
  view.rerender(<Actions ready />);
  expect(screen.getByRole('heading')).toHaveFocus();
});

it('leaves a new focus alone when a result arrives after the user moved on', () => {
  const view = render(<Actions />);
  const preview = screen.getByRole('button', { name: '预览' });
  preview.focus();
  fireEvent.click(preview);
  view.rerender(<Actions busy />);
  const back = screen.getByRole('button', { name: '返回' });
  back.focus();
  view.rerender(<Actions ready />);
  expect(back).toHaveFocus();
});
