import { cleanup, fireEvent, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { AnalyticsEditorShell } from './AnalyticsEditorShell';
import { BiEditorModal } from './BiEditorModal';
afterEach(cleanup);
it('uses the existing dirty confirmation when closing an embedded editor', async () => {
  const close=vi.fn();
  renderWithDesign(<BiEditorModal open title="编辑数据集" footer={null} onCancel={close}><AnalyticsEditorShell title="配置" dirty actions={null}>草稿</AnalyticsEditorShell></BiEditorModal>);
  await userEvent.click(within(screen.getByRole('dialog',{name:'编辑数据集'})).getByRole('button',{name:'关闭'}));
  await userEvent.click(await screen.findByRole('button',{name:'继续编辑'}));
  expect(close).not.toHaveBeenCalled();
  await userEvent.click(within(screen.getByRole('dialog',{name:'编辑数据集'})).getByRole('button',{name:'关闭'}));
  await userEvent.click(await screen.findByRole('button',{name:'放弃修改'}));
  expect(close).toHaveBeenCalledOnce();
});
it('blocks native close and Escape while the embedded operation is pending', async () => {
  const close=vi.fn();
  renderWithDesign(<BiEditorModal open title="提交中" footer={null} onCancel={close}><AnalyticsEditorShell title="配置" busy actions={null}>保存中</AnalyticsEditorShell></BiEditorModal>);
  const dialog=screen.getByRole('dialog',{name:'提交中'});
  expect(within(dialog).queryByRole('button',{name:'关闭'})).not.toBeInTheDocument();
  fireEvent.keyDown(dialog,{key:'Escape',keyCode:27});
  expect(close).not.toHaveBeenCalled();
});
