import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Button } from 'antd';
import { useState } from 'react';
import { expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { ActionPopconfirm } from './ActionPopconfirm';
import { DetailDrawer } from './DetailDrawer';

it('returns a cancelled confirmation to its opener and leaves deliberate focus changes alone', async () => {
  const user = userEvent.setup();
  const submit = vi.fn();
  renderWithDesign(<>
    <ActionPopconfirm title="停用此项？" cancelText="保持启用" onConfirm={submit}>
      <Button>停用操作</Button>
    </ActionPopconfirm>
    <Button>其他操作</Button>
  </>);
  const opener = screen.getByRole('button', { name: '停用操作' });
  await user.click(opener);
  await user.click(await screen.findByRole('button', { name: '保持启用' }));
  await waitFor(() => expect(opener).toHaveFocus());
  await user.click(opener);
  await screen.findByRole('button', { name: '保持启用' });
  const other = screen.getByRole('button', { name: '其他操作' });
  await user.click(other);
  await waitFor(() => expect(screen.queryByText('保持启用')).toBeNull());
  expect(other).toHaveFocus();
  expect(submit).not.toHaveBeenCalled();
});

it('returns cancellation inside a detail drawer to the triggering button instead of the title', async () => {
  const user = userEvent.setup();
  renderWithDesign(<DetailDrawer open title="服务配置" onClose={() => {}}>
    <ActionPopconfirm title="解除此项？" cancelText="保留绑定">
      <Button>解除绑定</Button>
    </ActionPopconfirm>
  </DetailDrawer>);
  const opener = screen.getByRole('button', { name: '解除绑定' });
  await user.click(opener);
  await user.click(await screen.findByRole('button', { name: '保留绑定' }));
  await waitFor(() => expect(opener).toHaveFocus());
});

it('starts at the safe action and dismisses only the confirmation when Escape is pressed on either button', async () => {
  const user = userEvent.setup();
  const submit = vi.fn();
  const parentEscape = vi.fn();
  renderWithDesign(<div role="dialog" onKeyDown={event => { if (event.key === 'Escape') parentEscape(); }}>
    <div className="ant-modal-content">
      <ActionPopconfirm title="解除此项？" okText="确认解除" cancelText="保留绑定" onConfirm={submit}>
        <Button>解除绑定</Button>
      </ActionPopconfirm>
    </div>
  </div>);
  const opener = screen.getByRole('button', { name: '解除绑定' });
  for (const goToConfirm of [false, true]) {
    opener.focus();
    await user.keyboard('{Enter}');
    await waitFor(() => expect(screen.getByRole('button', { name: '保留绑定' })).toHaveFocus());
    expect(opener.closest('.ant-modal-content')).toContainElement(screen.getByRole('tooltip'));
    if (goToConfirm) {
      await user.tab();
      expect(screen.getByRole('button', { name: '确认解除' })).toHaveFocus();
    }
    await user.keyboard('{Escape}');
    await waitFor(() => expect(opener).toHaveFocus());
    expect(parentEscape).not.toHaveBeenCalled();
    expect(submit).not.toHaveBeenCalled();
  }
});

it('returns to the list if confirmation removes the row with the opener', async () => {
  const user = userEvent.setup();
  function Table() {
    const [visible, setVisible] = useState(true);
    return <div className="data-table-shell" role="region" tabIndex={-1}>
      {visible && <ActionPopconfirm title="删除此项？" okText="确认删除" onConfirm={() => setVisible(false)}>
        <Button>删除操作</Button>
      </ActionPopconfirm>}
    </div>;
  }
  renderWithDesign(<Table />);
  await user.click(screen.getByRole('button', { name: '删除操作' }));
  await user.click(await screen.findByRole('button', { name: '确认删除' }));
  await waitFor(() => expect(screen.getByRole('region')).toHaveFocus());
  expect(screen.queryByText('删除操作')).toBeNull();
});
