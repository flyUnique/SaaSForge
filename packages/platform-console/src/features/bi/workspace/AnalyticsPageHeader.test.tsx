import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import { cleanup, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { AnalyticsEditorShell } from './AnalyticsEditorShell';
import { AnalyticsPageHeader } from './AnalyticsPageHeader';
import { AnalyticsResourceState } from './AnalyticsResourceState';

describe('analytics workspace presentation', () => {
  afterEach(cleanup);

  it('shows exactly one caller-owned primary action without a next-step guide', () => {
    render(<AnalyticsPageHeader
      title="数据集"
      description="管理已发布查询的数据集"
      primaryAction={<button type="button">新增数据集</button>}
    />);

    expect(screen.getByRole('heading', { name: '数据集' })).toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: '新增数据集' })).toHaveLength(1);
    expect(screen.queryByRole('link')).not.toBeInTheDocument();
    expect(screen.queryByText(/下一步/)).not.toBeInTheDocument();
  });

  it('shows the published version rather than the optimistic row token', () => {
    render(<AnalyticsResourceState {...{
      enabled: true,
      publishedVersionId: '201',
      draftStatus: 'DRAFT',
      versionNo: '7'
    }} />);

    expect(screen.getByText('201')).toBeInTheDocument();
    expect(screen.queryByText('7')).not.toBeInTheDocument();
  });

  it('shows editor fields directly and saves only on the explicit action', async () => {
    const user = userEvent.setup();
    const save = vi.fn();
    render(<AnalyticsEditorShell
      title="数据集编辑"
      actions={<button type="button" onClick={save}>保存草稿</button>}
    ><label>名称<input aria-label="名称" /></label><label>绑定<input aria-label="绑定" /></label></AnalyticsEditorShell>);

    expect(screen.getByRole('textbox', { name: '名称' })).toBeVisible();
    expect(screen.getByRole('textbox', { name: '绑定' })).toBeVisible();
    expect(screen.queryByRole('navigation')).not.toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: '名称' }), '新名称');
    expect(save).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: '保存草稿' }));
    expect(save).toHaveBeenCalledOnce();
  });
});
