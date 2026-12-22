import type { ReactElement } from 'react';
import { MemoryRouter } from 'react-router-dom';
import { DesignProvider } from '../shared/design/DesignProvider';
import { cleanup, render as renderView, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { BiDatasetEditorPage } from './bi-datasets/BiDatasetEditorPage';
import { BiDimensionEditorPage } from './bi-semantics/BiDimensionEditorPage';
import { BiMetricEditorPage } from './bi-semantics/BiMetricEditorPage';
import { BiChartEditorPage } from './bi-charts/BiChartEditorPage';
import { BiDashboardDesignerPage } from './bi-dashboard-designer/BiDashboardDesignerPage';
import { ReportDesignerPage } from './reports/ReportDesignerPage';

const identity = vi.hoisted(() => ({ permissionsSet: new Set<string>(), rolesSet: new Set<string>(), isAuthenticated: true }));
vi.mock('../features/auth/AuthProvider', () => ({ useAuth: () => identity }));
vi.mock('react-router-dom', async () => ({ ...await vi.importActual<typeof import('react-router-dom')>('react-router-dom'),
  useNavigate: () => vi.fn(), useParams: () => ({ datasetId: '201', dimensionId: '301', metricId: '401', chartId: '501', dashboardId: '601', reportId: '701' }),
  useSearchParams: () => [new URLSearchParams()] }));

vi.mock('../features/bi/dataset-editor/DatasetEditor', () => ({ DatasetEditor: Probe }));
vi.mock('../features/bi/semantic-editor/DimensionEditor', () => ({ DimensionEditor: Probe }));
vi.mock('../features/bi/semantic-editor/MetricEditor', () => ({ MetricEditor: Probe }));
vi.mock('../features/bi/chart-editor/ChartEditor', () => ({ ChartEditor: Probe }));
vi.mock('../features/bi/dashboard-designer/DashboardDesigner', () => ({ DashboardDesigner: Probe }));
vi.mock('../features/reporting/designer/ReportDesigner', () => ({ ReportDesigner: ({ canWrite = true, canPublish = true }: { canWrite?: boolean; canPublish?: boolean }) => <Probe permissions={{ canRead: true, canWrite, canPublish }} /> }));

function render(element: ReactElement) { return renderView(<DesignProvider><MemoryRouter>{element}</MemoryRouter></DesignProvider>); }

function Probe({ permissions = { canRead: true, canWrite: true, canPublish: true } }: { permissions?: { canRead: boolean; canWrite: boolean; canPublish: boolean } }) {
  return <><button disabled={!permissions.canWrite}>保存草稿</button><button disabled={!permissions.canPublish}>发布</button></>;
}
afterEach(() => { cleanup(); identity.rolesSet.clear(); identity.permissionsSet.clear(); });

describe.each([
  ['dataset', BiDatasetEditorPage], ['semantic', BiDimensionEditorPage], ['semantic', BiMetricEditorPage],
  ['chart', BiChartEditorPage], ['dashboard', BiDashboardDesignerPage], ['report', ReportDesignerPage]
] as const)('%s editor route permission composition', (kind, Page) => {
  const prefix = kind === 'report' ? 'report:definition' : `bi:${kind}`;
  it.each(['read', 'write', 'publish'] as const)('preserves %s authorization independently', (capability) => {
    identity.permissionsSet = new Set([`${prefix}:read`, ...(capability === 'read' ? [] : [`${prefix}:${capability}`])]);
    render(<Page />);
    expect(screen.getByRole('button', { name: '保存草稿' })).toHaveProperty('disabled', capability !== 'write');
    expect(screen.getByRole('button', { name: '发布' })).toHaveProperty('disabled', capability !== 'publish');
  });
  it('applies revoked permissions without retaining the old editor capabilities', () => {
    identity.permissionsSet = new Set([`${prefix}:read`, `${prefix}:write`, `${prefix}:publish`]);
    const view = render(<Page />);
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeEnabled();
    identity.permissionsSet = new Set([`${prefix}:read`]);
    view.rerender(<DesignProvider><MemoryRouter><Page /></MemoryRouter></DesignProvider>);
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
  });
});
