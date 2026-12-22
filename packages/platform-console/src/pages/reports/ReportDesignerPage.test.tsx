vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ isAuthenticated: true, rolesSet: new Set(['SUPER_ADMIN']), permissionsSet: new Set<string>() }) }));
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { cleanup, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { ReportDefinitionPayload, ReportVersionDetail } from '../../entities/reporting/definitionTypes';
import { reportingApi } from '../../shared/api/reportingApi';
import { ReportDesignerPage } from './ReportDesignerPage';

const routeParams = vi.hoisted(() => ({
  reportId: '101' as string | undefined,
  reportCode: undefined as string | undefined
}));
const navigateMock = vi.hoisted(() => vi.fn());

vi.mock('react-router-dom', async () => ({
  ...await vi.importActual<typeof import('react-router-dom')>('react-router-dom'),
  useNavigate: () => navigateMock,
  useLocation: () => ({ state: null }),
  useParams: () => routeParams
}));

// Keep the asynchronous adapter boundary while the host below simulates a cell selection.
vi.mock('../../features/reporting/spreadsheet-canvas/UniverSpreadsheetCanvasAdapter', () => ({
  UniverSpreadsheetCanvasAdapter: class { execute = vi.fn(); }
}));

vi.mock('../../features/reporting/spreadsheet-canvas/SpreadsheetCanvasHost', () => ({
  SpreadsheetCanvasHost: ({ onEvent }: { onEvent: (event: unknown) => void }) => (
    <button type="button" data-testid="cell-profit-rate" onClick={() => onEvent({
      type: 'SELECTION_CHANGED',
      selection: {
        sheetKey: 'summary',
        range: { startRowIndex: 3, startColumnIndex: 5, endRowIndex: 3, endColumnIndex: 5 },
        activeCellKey: 'profit_rate'
      }
    })}>利润率</button>
  )
}));

describe('ReportDesignerPage', () => {
  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
    navigateMock.mockReset();
    routeParams.reportId = '101';
    routeParams.reportCode = undefined;
  });

  it('loads a draft, edits a formula through the formula bar and saves the semantic expression', async () => {
    const user = userEvent.setup();
    vi.spyOn(reportingApi, 'getDraft').mockResolvedValue(draftVersionWithRevenueAndProfit());
    vi.spyOn(reportingApi, 'saveDraft').mockResolvedValue(savedDraftVersion());

    render(<ReportDesignerPage />);

    await screen.findByText('月度销售报表');
    await user.click(await screen.findByTestId('cell-profit-rate'));
    await user.clear(screen.getByLabelText('公式'));
    await user.type(screen.getByLabelText('公式'), '=D4/B4');
    await user.click(screen.getByRole('button', { name: '应用公式' }));
    await user.click(screen.getByRole('button', { name: '保存草稿' }));

    expect(reportingApi.saveDraft).toHaveBeenCalledWith('101', expect.objectContaining({
      expectedVersionNo: '7',
      definition: expect.objectContaining({ workbook: expect.any(Object) })
    }));
    const definition = vi.mocked(reportingApi.saveDraft).mock.calls[0][1].definition;
    expect(findCell(definition, 'profit_rate').expression).toEqual({
      type: 'BINARY',
      operator: 'DIVIDE',
      left: { type: 'CELL_REF', cellKey: 'profit' },
      right: { type: 'CELL_REF', cellKey: 'revenue' }
    });
  });

  it('loads the current published definition in readonly designer mode', async () => {
    routeParams.reportId = undefined;
    routeParams.reportCode = 'monthly-sales';
    vi.spyOn(reportingApi, 'getPublishedByCode').mockResolvedValue(publishedVersion());
    vi.spyOn(reportingApi, 'createDraft').mockResolvedValue(savedDraftVersion());

    render(<ReportDesignerPage />);

    expect(await screen.findByText('月度销售报表')).toBeInTheDocument();
    expect(screen.getByText('已发布只读')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '设计画布' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '预览结果' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '新增版本' })).toBeEnabled();
    expect(screen.queryByRole('button', { name: '保存草稿' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '发布' })).not.toBeInTheDocument();
    expect(reportingApi.getPublishedByCode).toHaveBeenCalledWith('monthly-sales');
    expect(reportingApi.createDraft).not.toHaveBeenCalled();
  });

  it('moves a published design page to the editable designer route after creating a draft version', async () => {
    const user = userEvent.setup();
    routeParams.reportId = undefined;
    routeParams.reportCode = 'monthly-sales';
    vi.spyOn(reportingApi, 'getPublishedByCode').mockResolvedValue(publishedVersion());
    vi.spyOn(reportingApi, 'getReport').mockResolvedValue({
      id: '101',
      code: 'monthly-sales',
      name: '月度销售报表',
      enabled: true,
      currentDraftVersionId: null,
      currentPublishedVersionId: '201',
      versionNo: '3',
      createdAt: '2026-08-22T00:00:00Z',
      updatedAt: '2026-08-23T00:00:00Z'
    });
    vi.spyOn(reportingApi, 'createDraft').mockResolvedValue(savedDraftVersion());

    render(<ReportDesignerPage />);

    await user.click(await screen.findByRole('button', { name: '新增版本' }));

    expect(navigateMock).toHaveBeenCalledWith('/platform/reports/101/designer', { replace: true });
  });
});

function draftVersionWithRevenueAndProfit(): ReportVersionDetail {
  return version('7');
}

function savedDraftVersion(): ReportVersionDetail {
  return version('8');
}

function publishedVersion(): ReportVersionDetail {
  return {
    ...version('9'),
    status: 'PUBLISHED',
    publishedAt: '2026-08-23T02:00:00Z'
  };
}

function version(versionNo: string): ReportVersionDetail {
  return {
    id: '201',
    reportDefinitionId: '101',
    revisionNo: Number(versionNo),
    status: 'DRAFT',
    definitionContentDigest: 'digest',
    validation: null,
    versionNo,
    createdAt: '2026-08-22T00:00:00Z',
    updatedAt: '2026-08-22T00:00:00Z',
    definition: definition()
  };
}

function definition(): ReportDefinitionPayload {
  return {
    schemaVersion: 1,
    title: '月度销售报表',
    parameters: [],
    datasets: [],
    workbook: {
      sheets: [{
        sheetKey: 'summary',
        title: '汇总',
        cells: [cell('revenue', 3, 1), cell('profit', 3, 3), cell('profit_rate', 3, 5)],
        mergedRanges: [],
        repeatRegions: []
      }]
    },
    resultSlots: [],
    presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
    zoneId: 'Asia/Shanghai',
    locale: 'zh-CN'
  };
}

function cell(cellKey: string, rowIndex: number, columnIndex: number) {
  return {
    cellKey,
    position: { sheetKey: 'summary', rowIndex, columnIndex },
    kind: 'FORMULA' as const,
    valueType: 'NUMBER' as const,
    style: {
      bold: false,
      italic: false,
      horizontalAlignment: 'LEFT' as const,
      verticalAlignment: 'TOP' as const,
      border: 'NONE' as const,
      fill: 'NONE' as const,
      visible: true
    }
  };
}

function findCell(definition: ReportDefinitionPayload, cellKey: string) {
  const cell = definition.workbook.sheets.flatMap((sheet) => sheet.cells).find((candidate) => candidate.cellKey === cellKey);
  if (cell === undefined) {
    throw new Error(`Missing cell ${cellKey}`);
  }
  return cell;
}
