import { cleanup, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { ReportDefinitionPayload } from '../../../entities/reporting/definitionTypes';
import type { ReportSnapshotView } from '../../../entities/reporting/snapshotTypes';
import { ReportRendererHost } from './ReportRendererHost';
import { ReportRendererRegistry, type ReportRendererProps } from './ReportRendererRegistry';

vi.mock('../viewer/SpreadsheetViewer', () => ({ SpreadsheetViewer: () => <div data-testid="workbook">workbook</div> }));

describe('ReportRendererHost', () => {
  afterEach(cleanup);
  it('passes immutable config, capabilities and all four slot families', () => {
    const captured: Array<ReportRendererProps & { config: Record<string, unknown>; capabilities: string[] }> = [];
    render(<ReportRendererHost snapshot={customSnapshot()} registry={registry((props) => { captured.push(props as typeof captured[number]); return <div>captured</div>; })} commands={snapshotCommands()} loadTablePage={vi.fn()} />);

    expect(captured[0].config).toEqual({ density: 'COMPACT' });
    expect(captured[0].capabilities).toEqual(['SCREEN']);
    expect(captured[0].slotAccessor.scalarSlots.amount).toEqual({ type: 'NUMBER', value: 7 });
    expect(captured[0].slotAccessor.tableSlots.lines).toBeDefined();
    expect(captured[0].slotAccessor.cellRangeSlots.range).toBeDefined();
    expect(captured[0].slotAccessor.chartSlots.trend).toBeDefined();
    expect(captured[0].commands.exportPdf).toBeUndefined();
  });

  it('filters PDF, PNG and print commands by renderer capability', () => {
    const captured: ReportRendererProps[] = [];
    render(<ReportRendererHost snapshot={customSnapshot()} registry={registry((props) => { captured.push(props); return <div />; }, ['SCREEN', 'PDF', 'IMAGE', 'PRINT'])} commands={snapshotCommands()} />);

    expect(captured[0].commands.exportPdf).toBeTypeOf('function');
    expect(captured[0].commands.exportPng).toBeTypeOf('function');
    expect(captured[0].commands.print).toBeTypeOf('function');
    expect(captured[0].commands.exportXlsx).toBeTypeOf('function');
  });

  it('binds the authenticated table-page loader and rejects precisely when unavailable', async () => {
    const loader = vi.fn().mockResolvedValue({ items: [], total: 0, pageNo: 1, pageSize: 9, totalPages: 0, hasNext: false });
    let captured: ReportRendererProps | undefined;
    const { rerender } = render(<ReportRendererHost snapshot={customSnapshot()} registry={registry((props) => { captured = props; return <div />; })} commands={snapshotCommands()} loadTablePage={loader} />);
    await captured!.slotAccessor.loadTablePage('lines', 2, 9);
    expect(loader).toHaveBeenCalledWith('lines', 2, 9);

    rerender(<ReportRendererHost snapshot={customSnapshot()} registry={registry((props) => { captured = props; return <div />; })} commands={snapshotCommands()} />);
    await expect(captured!.slotAccessor.loadTablePage('lines', 1, 1)).rejects.toThrow('结果分页不可用');
  });

  it('requires the user to choose workbook when registration is missing', async () => {
    const user = userEvent.setup();
    render(<ReportRendererHost snapshot={customSnapshot()} definition={definition()} registry={new ReportRendererRegistry()} commands={snapshotCommands()} />);
    expect(screen.getByRole('alert')).toHaveTextContent('operation_summary:v1');
    expect(screen.queryByTestId('workbook')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '查看工作簿' }));
    expect(screen.getByTestId('workbook')).toBeInTheDocument();
  });

  it.each([
    ['missing required Slot', customSnapshot({ slotResults: {} }), 'headline'],
    ['wrong required Slot type', customSnapshot({ slotResults: { headline: { slotKey: 'headline', type: 'TABLE', value: { columns: [], rows: [] } } } }), 'headline expected SCALAR but was TABLE']
  ])('does not mount for a %s and reports the mismatch', (_name, snapshot, mismatch) => {
    render(<ReportRendererHost snapshot={snapshot} definition={definition()} registry={registry(() => <div>unsafe renderer</div>, ['SCREEN'], [{ slotKey: 'headline', slotType: 'SCALAR' }])} commands={snapshotCommands()} />);
    expect(screen.getByRole('alert')).toHaveTextContent(mismatch);
    expect(screen.queryByText('unsafe renderer')).not.toBeInTheDocument();
    expect(screen.queryByTestId('workbook')).not.toBeInTheDocument();
  });

  it('catches a throwing renderer and keeps the workbook behind explicit consent', async () => {
    const consoleError = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    render(<ReportRendererHost snapshot={customSnapshot()} definition={definition()} registry={registry(() => { throw new Error('tenant-secret-boom'); })} commands={snapshotCommands()} />);
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('operation_summary:v1'));
    expect(screen.getByRole('alert')).toHaveTextContent('Renderer 执行失败，请稍后重试或查看工作簿。');
    expect(screen.getByRole('alert')).not.toHaveTextContent('tenant-secret-boom');
    expect(screen.queryByTestId('workbook')).not.toBeInTheDocument();
    consoleError.mockRestore();
  });

  it('resets a renderer error when the snapshot identity changes', async () => {
    const consoleError = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    const { rerender } = render(<ReportRendererHost
      snapshot={customSnapshot()}
      definition={definition()}
      registry={registry(() => { throw new Error('internal renderer failure'); })}
      commands={snapshotCommands()}
    />);
    await screen.findByRole('alert');

    rerender(<ReportRendererHost
      snapshot={customSnapshot({ id: '402' })}
      definition={definition()}
      registry={registry(() => <div>fresh renderer</div>)}
      commands={snapshotCommands()}
    />);

    expect(await screen.findByText('fresh renderer')).toBeInTheDocument();
    consoleError.mockRestore();
  });

  it('requires fresh workbook consent for a different snapshot and renderer identity', async () => {
    const user = userEvent.setup();
    const originalSnapshot = customSnapshot();
    const { rerender } = render(<ReportRendererHost snapshot={originalSnapshot} definition={definition()} registry={new ReportRendererRegistry()} commands={snapshotCommands()} />);
    await user.click(screen.getByRole('button', { name: '查看工作簿' }));
    expect(screen.getByTestId('workbook')).toBeInTheDocument();

    rerender(<ReportRendererHost
      snapshot={customSnapshot({
        id: '402',
        presentation: { viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v2', rendererConfig: {} }
      })}
      definition={definition()}
      registry={new ReportRendererRegistry()}
      commands={snapshotCommands()}
    />);

    expect(await screen.findByRole('alert')).toHaveTextContent('operation_summary:v2');
    expect(screen.queryByTestId('workbook')).not.toBeInTheDocument();

    rerender(<ReportRendererHost snapshot={originalSnapshot} definition={definition()} registry={new ReportRendererRegistry()} commands={snapshotCommands()} />);

    expect(await screen.findByRole('alert')).toHaveTextContent('operation_summary:v1');
    expect(screen.queryByTestId('workbook')).not.toBeInTheDocument();
  });
});

function registry(component: (props: ReportRendererProps) => JSX.Element, capabilities: string[] = ['SCREEN'], requiredSlots: Array<{ slotKey: string; slotType: 'SCALAR' | 'TABLE' | 'CELL_RANGE' | 'CHART' }> = []) {
  return new ReportRendererRegistry([{ rendererKey: 'operation_summary', contractVersion: 'v1', requiredSlots, optionalSlots: [], capabilities: capabilities as never, component }]);
}
function snapshotCommands() { return { exportPdf: vi.fn(), exportXlsx: vi.fn(), exportPng: vi.fn(), rerun: vi.fn(), print: vi.fn(), share: vi.fn() }; }
function definition(): ReportDefinitionPayload { return { schemaVersion: 1, title: 'report', parameters: [], datasets: [], workbook: { sheets: [] }, resultSlots: [], presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null }, zoneId: 'Asia/Hong_Kong', locale: 'en' }; }
function customSnapshot(overrides: Partial<ReportSnapshotView> = {}): ReportSnapshotView {
  return { id: '401', executionId: '301', reportDefinitionId: '101', reportVersionId: '201', createdAt: '2026-08-23T00:00:00Z', presentation: { viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v1', rendererConfig: { density: 'COMPACT' } }, manifest: { schemaVersion: 1, executionId: '301', reportDefinitionId: '101', reportVersionId: '201', definitionContentDigest: 'definition', compiledPlanDigest: 'plan', compilerVersion: '1', executedAt: '2026-08-23T00:00:00Z', zoneId: 'Asia/Hong_Kong', locale: 'en', datasetExecutionStamps: {}, slotSchemas: {}, repeatRegionRowCounts: {}, encodedPayloadBytes: '1' }, cellValues: { amount: { type: 'NUMBER', value: 7 } }, regionResults: {}, slotResults: { lines: { slotKey: 'lines', type: 'TABLE', value: { columns: [], rows: [] } }, range: { slotKey: 'range', type: 'CELL_RANGE', value: { startCellKey: 'a', endCellKey: 'b', values: {} } }, trend: { slotKey: 'trend', type: 'CHART', value: { chartSpec: { tableSlotKey: 'lines', dimensionColumnKey: 'day', measureColumnKeys: ['amount'] }, tableValue: { columns: [], rows: [] } } } }, ...overrides };
}
