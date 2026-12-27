import { cleanup, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it } from 'vitest';

import type { VersionLoader } from './ReportCatalog';
import { ReportSelect, useReportCatalog, useVersionCatalog, VersionSelect } from './ReportCatalog';

afterEach(cleanup);

function Fields() {
  const reports = useReportCatalog();
  const versions = useVersionCatalog(undefined);
  return <>
    <ReportSelect catalog={reports} placeholder="全部报表" />
    <VersionSelect catalog={versions} disabled placeholder="请先选择报表" />
    <ReportSelect catalog={reports} aria-label="目标报表" />
    <label htmlFor="pinned-version">固定版本</label>
    <VersionSelect catalog={versions} id="pinned-version" />
  </>;
}

it('names standalone catalog controls without overriding explicit or linked field labels', () => {
  render(<Fields />);
  expect(screen.getByRole('combobox', { name: '报表' })).toBeEnabled();
  expect(screen.getByRole('combobox', { name: '版本' })).toBeDisabled();
  expect(screen.getByRole('combobox', { name: '目标报表' })).toBeEnabled();
  expect(screen.getByRole('combobox', { name: '固定版本' })).toBeEnabled();
});

it('keeps the archived binding readable but offers only the published version for reassignment', async () => {
  const load: VersionLoader = async reportDefinitionId => ({
    items: [
      { id: '202', reportDefinitionId, revisionNo: 2, versionNo: '2', status: 'PUBLISHED' },
      { id: '201', reportDefinitionId, revisionNo: 1, versionNo: '3', status: 'ARCHIVED' }
    ],
    total: 2, pageNo: 1, pageSize: 100, totalPages: 1, hasNext: false
  });
  function BoundVersion() {
    const catalog = useVersionCatalog(load, '101');
    return <VersionSelect catalog={catalog} value="201" publishedOnly />;
  }
  render(<BoundVersion />);
  expect(await screen.findByText('版本 1（历史归档）')).toBeVisible();
  await userEvent.setup().click(screen.getByRole('combobox', { name: '版本' }));
  await waitFor(() => expect(screen.getByText('版本 2（已发布）')).toBeVisible());
  expect(screen.getAllByText('版本 1（历史归档）')).toHaveLength(1);
});
