import { cleanup, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign as render } from '../test-support/renderWithDesign';
import * as biApi from '../shared/api/biApi';
import * as installedApi from '../shared/api/installedResourceApi';
import { BiDatasetsPage } from './bi-datasets/BiDatasetsPage';
import { BiChartsPage } from './bi-charts/BiChartsPage';
import { BiDashboardsPage } from './bi-dashboards/BiDashboardsPage';
import { BiSemanticsPage } from './bi-semantics/BiSemanticsPage';

const identity = vi.hoisted(() => ({ me: null, sessionVersion: 'reader', isAuthenticated: true, rolesSet: new Set<string>(), permissionsSet: new Set(['bi:dataset:read', 'bi:semantic:read', 'bi:chart:read', 'bi:dashboard:read']) }));
vi.mock('../features/auth/AuthProvider', () => ({ useAuth: () => identity }));
afterEach(() => { cleanup(); vi.restoreAllMocks(); });

it.each([
  [BiDatasetsPage, '编辑草稿', 'createDatasetDraft'], [BiChartsPage, '编辑草稿', 'createChartDraft'],
  [BiDashboardsPage, '设计草稿', 'createDashboardDraft'], [BiSemanticsPage, '编辑草稿', 'createDimensionDraft']
] as const)('does not create an editor draft for read-only resource viewers', async (Page, action, mutation) => {
  const item = { datasetId: '101', chartId: '101', dashboardId: '101', dimensionId: '101', metricId: '101', code: 'fixture', name: '受限资源', enabled: false, versionNo: '3' };
  const page = { items: [item], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false };
  for (const list of ['listDatasets', 'listCharts', 'listDashboards', 'listDimensions', 'listMetrics'] as const) vi.spyOn(biApi, list).mockResolvedValue(page);
  vi.spyOn(installedApi, 'listInstalledResources').mockResolvedValue([]);
  const createDraft = vi.spyOn(biApi, mutation);
  render(<MemoryRouter><Page /></MemoryRouter>);
  await screen.findByText('受限资源');
  const button = screen.getByRole('button', { name: action });
  expect(button).toBeDisabled();
  await userEvent.click(button);
  expect(createDraft).not.toHaveBeenCalled();
});
