import type { ReportId, ReportPresentation, ReportSnapshotId, ReportVersionId } from './definitionTypes';
import type { ReportExecutionId } from './definitionTypes';
import type { ReportScalar } from './formulaTypes';

export type ReportSnapshotView = {
  id: ReportSnapshotId;
  executionId: ReportExecutionId;
  reportDefinitionId: ReportId;
  reportVersionId: ReportVersionId;
  presentation?: ReportPresentation;
  manifest: ReportSnapshotManifestView;
  cellValues: Record<string, ReportScalar>;
  regionResults: Record<string, ReportRepeatRegionView>;
  slotResults: Record<string, ReportSlotView>;
  createdAt: string;
};

export type ReportSnapshotManifestView = {
  schemaVersion: number;
  executionId: ReportExecutionId;
  reportDefinitionId: ReportId;
  reportVersionId: ReportVersionId;
  definitionContentDigest: string;
  compiledPlanDigest: string;
  compilerVersion: string;
  executedAt: string;
  zoneId: string;
  locale: string;
  datasetExecutionStamps: Record<string, string>;
  slotSchemas: Record<string, string[]>;
  repeatRegionRowCounts: Record<string, string>;
  encodedPayloadBytes: string;
};

export type ReportTableRowView = {
  values: Record<string, ReportScalar>;
  rowIndex?: never;
  rowKey?: never;
  sourceValues?: never;
  calculatedCells?: never;
};

export type ReportRepeatRowView = {
  rowIndex: number;
  rowKey: ReportScalar;
  sourceValues: Record<string, ReportScalar>;
  calculatedCells: Record<string, ReportScalar>;
  groupValue?: ReportScalar | null;
  values?: never;
};

export type ReportTablePageRow = ReportTableRowView | ReportRepeatRowView;

export type ReportRepeatRegionView = {
  regionKey: string;
  rowCount?: string;
  rows: ReportRepeatRowView[];
  groups: Array<{
    groupValue: ReportScalar;
    rowCount?: string;
    rows: ReportRepeatRowView[];
    aggregates: Record<string, ReportScalar>;
  }>;
  regionAggregates: Record<string, ReportScalar>;
};

export type ReportSlotView =
  | { slotKey: string; type: 'SCALAR'; value: ReportScalar }
  | { slotKey: string; type: 'TABLE'; value: ReportTableView | ReportRepeatRegionView }
  | { slotKey: string; type: 'CELL_RANGE'; value: ReportCellRangeSlotView }
  | { slotKey: string; type: 'CHART'; value: ReportChartSlotView };

export type ReportTableView = {
  rowCount?: string;
  columns: Array<{ columnKey: string; valueType: string }>;
  rows: ReportTableRowView[];
};

export type ReportCellRangeSlotView = {
  startCellKey: string;
  endCellKey: string;
  values: Record<string, ReportScalar>;
};

export type ReportChartSlotView = {
  chartSpec: {
    tableSlotKey: string;
    dimensionColumnKey: string;
    measureColumnKeys: string[];
  };
  tableValue: ReportTableView | ReportRepeatRegionView;
};

export type ReportExportFormat = 'XLSX' | 'PDF' | 'PNG';

export type CreateReportExportPayload = {
  format: ReportExportFormat;
  idempotencyKey?: string;
};

export type ReportExportView = {
  id: string;
  snapshotId: ReportSnapshotId;
  status: 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED';
  format: CreateReportExportPayload['format'];
  asyncJobId: string;
  fileCode?: string | null;
  errorCode?: string | null;
  errorMessage?: string | null;
  createdAt: string;
  finishedAt?: string | null;
};

export type ReportSnapshotListItem = {
  id: ReportSnapshotId;
  executionId: ReportExecutionId;
  reportDefinitionId: ReportId;
  reportCode?: string | null;
  reportName?: string | null;
  reportVersionId: ReportVersionId;
  reportRevisionNo?: number | null;
  reportVersionStatus?: string | null;
  shared: boolean;
  createdAt: string;
  exports: Array<Pick<ReportExportView, 'id' | 'format' | 'status' | 'createdAt' | 'finishedAt'>>;
};
