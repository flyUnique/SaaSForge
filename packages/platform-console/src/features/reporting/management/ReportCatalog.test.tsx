import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, expect, it } from 'vitest';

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
