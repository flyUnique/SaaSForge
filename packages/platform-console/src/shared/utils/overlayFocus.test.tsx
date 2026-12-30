import { cleanup, render, screen, waitFor } from '@testing-library/react';
import { Modal } from 'antd';
import { afterEach, expect, it } from 'vitest';
import { focusDrawerResult } from './overlayFocus';

afterEach(cleanup);

it('moves initial dialog focus to a result without taking it from a field or another control', async () => {
  render(<>
    <Modal open title="编辑配置" footer={null}>
      <input aria-label="配置名称" />
      <button type="button">保存草稿</button>
    </Modal>
    <button type="button">其他操作</button>
  </>);

  const dialog = screen.getByRole('dialog');
  const save = screen.getByRole('button', { name: '保存草稿' });
  const name = screen.getByLabelText('配置名称');
  const other = screen.getByRole('button', { name: '其他操作' });
  await waitFor(() => expect(dialog.contains(document.activeElement)).toBe(true));
  focusDrawerResult(other);
  expect(dialog.contains(document.activeElement)).toBe(true);
  focusDrawerResult(save);
  expect(save).toHaveFocus();

  name.focus();
  focusDrawerResult(save);
  expect(name).toHaveFocus();
  other.focus();
  focusDrawerResult(save);
  expect(other).toHaveFocus();
});
