import { cleanup, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Link, MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, expect, it, vi } from 'vitest';

import { reportingApi } from '../../shared/api/reportingApi';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { ReportsPage } from './ReportsPage';
import { ReportViewerPage } from './ReportViewerPage';

vi.mock('../../features/reporting/runtime/ReportRuntime', () => ({ ReportRuntime: () => <p>快照查看器</p> }));
vi.mock('../../features/auth/AuthProvider', () => ({
  useAuth: () => ({ permissionsSet: new Set(['report:definition:read', 'report:snapshot:view']), rolesSet: new Set<string>(), isAuthenticated: true })
}));

afterEach(() => { cleanup(); vi.restoreAllMocks(); });

it('returns from the snapshot viewer to the snapshot tab, applied filters and page', async () => {
  const listSnapshots = vi.spyOn(reportingApi, 'listSnapshots').mockImplementation(async ({ pageNo, pageSize }) => ({
    items: [{
      id: '401', executionId: '300', reportDefinitionId: '100', reportVersionId: '201',
      reportName: '月度销售报表', shared: false, createdAt: '2026-08-23T01:00:00Z', exports: []
    }],
    total: 45, pageNo, pageSize, totalPages: 3, hasNext: true
  }));
  vi.spyOn(reportingApi, 'listReports').mockResolvedValue({ items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false });
  vi.spyOn(window, 'scrollY', 'get').mockReturnValue(640);
  vi.spyOn(document.documentElement, 'scrollHeight', 'get').mockReturnValue(window.innerHeight + 1000);
  const restoredScroll = vi.spyOn(window, 'scrollTo').mockImplementation(() => {});
  const user = userEvent.setup();
  renderWithDesign(
    <MemoryRouter initialEntries={['/platform/reports?bookmark=1#catalog']}>
      <Routes>
        <Route path="/platform/reports" element={<><ReportsPage /><ListLocation /></>} />
        <Route path="/platform/reports/snapshots/:snapshotId/viewer" element={<ReportViewerPage />} />
      </Routes>
    </MemoryRouter>
  );

  await user.click(screen.getByRole('tab', { name: '快照记录' }));
  await user.click(await screen.findByLabelText('共享状态'));
  await user.click(await screen.findByText('未共享', { selector: '.ant-select-item-option-content' }));
  await user.click(screen.getByTitle('2'));
  await waitFor(() => expect(listSnapshots).toHaveBeenLastCalledWith({ pageNo: 2, pageSize: 20 }));
  expect(screen.getByText('未共享', { selector: '.ant-select-selection-item' })).toBeInTheDocument();
  await user.click(screen.getByRole('button', { name: /筛\s*选/ }));
  await waitFor(() => expect(listSnapshots).toHaveBeenLastCalledWith(expect.objectContaining({ shared: false, pageNo: 1 })));
  await user.click(screen.getByTitle('2'));
  await waitFor(() => expect(listSnapshots).toHaveBeenLastCalledWith(expect.objectContaining({ shared: false, pageNo: 2 })));
  await user.click(await screen.findByRole('button', { name: '查看结果' }));
  expect(screen.getByText('快照查看器')).toBeInTheDocument();
  listSnapshots.mockClear();
  await user.click(screen.getByRole('button', { name: '返回报表列表' }));

  expect(screen.getByRole('tab', { name: '快照记录' })).toHaveAttribute('aria-selected', 'true');
  await waitFor(() => expect(listSnapshots).toHaveBeenCalledWith(expect.objectContaining({ shared: false, pageNo: 2 })));
  expect(screen.getByLabelText('当前地址')).toHaveTextContent(/bookmark=1.*#catalog/);
  await waitFor(() => expect(restoredScroll).toHaveBeenCalledWith(0, 640));
});

it('synchronizes the mounted list with sidebar and external snapshot URLs', async () => {
  const listSnapshots = vi.spyOn(reportingApi, 'listSnapshots').mockImplementation(async ({ pageNo, pageSize }) => ({
    items: [], total: 0, pageNo, pageSize, totalPages: 0, hasNext: false
  }));
  vi.spyOn(reportingApi, 'listReports').mockResolvedValue({
    items: [], total: 0, pageNo: 1, pageSize: 20, totalPages: 0, hasNext: false
  });
  const user = userEvent.setup();
  renderWithDesign(
    <MemoryRouter initialEntries={['/platform/reports?tab=snapshots&snapshotShared=false&snapshotPageNo=2']}>
      <Link to="/platform/reports">报表侧栏</Link>
      <Link to="/platform/reports?tab=snapshots&snapshotShared=true&snapshotPageNo=3">共享快照书签</Link>
      <ReportsPage />
    </MemoryRouter>
  );

  await waitFor(() => expect(listSnapshots).toHaveBeenLastCalledWith({ shared: false, pageNo: 2, pageSize: 20 }));
  expect(screen.getByText('未共享', { selector: '.ant-select-selection-item' })).toBeInTheDocument();
  await user.click(screen.getByRole('link', { name: '报表侧栏' }));
  expect(screen.getByRole('tab', { name: '报表资源' })).toHaveAttribute('aria-selected', 'true');

  await user.click(screen.getByRole('tab', { name: '快照记录' }));
  await waitFor(() => expect(listSnapshots).toHaveBeenLastCalledWith({ pageNo: 1, pageSize: 20 }));
  expect(screen.queryByText('未共享', { selector: '.ant-select-selection-item' })).not.toBeInTheDocument();

  await user.click(screen.getByRole('link', { name: '共享快照书签' }));
  expect(screen.getByRole('tab', { name: '快照记录' })).toHaveAttribute('aria-selected', 'true');
  await waitFor(() => expect(listSnapshots).toHaveBeenLastCalledWith({ shared: true, pageNo: 3, pageSize: 20 }));
  expect(screen.getByText('已共享', { selector: '.ant-select-selection-item' })).toBeInTheDocument();
});

function ListLocation() {
  const { search, hash } = useLocation();
  return <output aria-label="当前地址">{search}{hash}</output>;
}
