import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import { cleanup, screen } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';
import { AnalyticsEditorShell } from './AnalyticsEditorShell';
afterEach(cleanup);
it('keeps the named editor and its actions without duplicating the enclosing page title', () => {
  render(<AnalyticsEditorShell title="数据集编辑" showHeading={false} actions={<button>保存草稿</button>}><input aria-label="名称" /></AnalyticsEditorShell>);
  expect(screen.getByRole('region', { name: '数据集编辑' })).toBeInTheDocument();
  expect(screen.queryByRole('heading', { name: '数据集编辑' })).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: '保存草稿' })).toBeVisible();
});
