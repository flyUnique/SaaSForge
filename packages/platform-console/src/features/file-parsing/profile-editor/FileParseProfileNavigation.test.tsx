import { cleanup, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { Input } from 'antd';
import { afterEach, expect, it } from 'vitest';
import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import { FileParseProfileSections, type FileParseProfileEditorPage } from './FileParseProfileNavigation';

afterEach(cleanup);
function Editor() {
  const [page, setPage] = useState<FileParseProfileEditorPage>('input');
  return <FileParseProfileSections page={page} onChange={setPage}>
    <Input aria-label="输入草稿" /><Input aria-label="阶段草稿" /><Input aria-label="输出草稿" /><Input aria-label="质量草稿" />
  </FileParseProfileSections>;
}
it('uses native tabs and retains unsaved input across arbitrary sections', async () => {
  render(<Editor />);
  await userEvent.type(screen.getByLabelText('输入草稿'), '未提交的输入');
  await userEvent.click(screen.getByRole('tab', { name: '输出结构' }));
  expect(screen.getByLabelText('输出草稿')).toBeVisible();
  expect(screen.getByLabelText('输入草稿')).not.toBeVisible();
  await userEvent.click(screen.getByRole('tab', { name: '输入策略' }));
  expect(screen.getByLabelText('输入草稿')).toHaveValue('未提交的输入');
  expect(screen.getByRole('tab', { name: '输入策略' })).toHaveAttribute('aria-selected', 'true');
});
