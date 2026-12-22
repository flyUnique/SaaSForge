import type { PageQuery } from '../../shared/api/pageTypes';
import type { ReportExpression, ReportScalar } from './formulaTypes';

export type WorkbookReportPresentation = {
  viewType: 'WORKBOOK';
  rendererKey: null;
  rendererContractVersion: null;
  rendererConfig: null;
};

export type CustomReportPresentation = {
  viewType: 'CUSTOM';
  rendererKey: string;
  rendererContractVersion: string;
  rendererConfig: Record<string, unknown>;
};

export type ReportPresentation = WorkbookReportPresentation | CustomReportPresentation;

export type ReportId = string;
export type ReportVersionId = string;
export type ReportExecutionId = string;
export type ReportSnapshotId = string;
export type ReportVersionNo = string;

export const reportVersionStatuses = ['DRAFT', 'PUBLISHED', 'ARCHIVED', 'SEALED', 'WITHDRAWN'] as const;
export type ReportVersionStatus = typeof reportVersionStatuses[number];

export type ReportCellPosition = {
  sheetKey: string;
  rowIndex: number;
  columnIndex: number;
};

export type ReportCellStyle = {
  fontSize?: number | null;
  fontColor?: string | null;
  borderTop?: 'NONE' | 'THIN' | 'MEDIUM' | 'THICK' | null;
  borderRight?: 'NONE' | 'THIN' | 'MEDIUM' | 'THICK' | null;
  borderBottom?: 'NONE' | 'THIN' | 'MEDIUM' | 'THICK' | null;
  borderLeft?: 'NONE' | 'THIN' | 'MEDIUM' | 'THICK' | null;
  numberFormat?: string | null;
  dateFormat?: string | null;
  bold: boolean;
  italic: boolean;
  horizontalAlignment: 'LEFT' | 'CENTER' | 'RIGHT';
  verticalAlignment: 'TOP' | 'MIDDLE' | 'BOTTOM';
  border: 'NONE' | 'THIN' | 'MEDIUM' | 'THICK';
  fill: 'NONE' | 'GRAY' | 'BLUE' | 'GREEN' | 'YELLOW' | 'RED';
  visible: boolean;
};

export type ReportCellDefinition = {
  cellKey: string;
  position: ReportCellPosition;
  kind: 'LABEL' | 'VALUE' | 'BINDING' | 'FORMULA' | 'PLACEHOLDER';
  valueType: ReportScalar['type'] | 'TABLE';
  label?: string | null;
  literal?: ReportScalar | null;
  expression?: ReportExpression | null;
  style: ReportCellStyle;
};

export type ReportRepeatBand = {
  startRowIndex: number;
  endRowIndex: number;
};

export type ReportRepeatRegionLayout = {
  startColumnIndex: number;
  endColumnIndex: number;
};

export type ReportRepeatRegionDefinition = {
  regionKey: string;
  datasetKey: string;
  rowAlias: string;
  rowKeyField?: string | null;
  headerBand?: ReportRepeatBand | null;
  itemBand: ReportRepeatBand;
  groupByField?: string | null;
  groupHeaderBand?: ReportRepeatBand | null;
  groupFooterBand?: ReportRepeatBand | null;
  footerBand?: ReportRepeatBand | null;
  layout?: ReportRepeatRegionLayout | null;
  maximumRows: number;
  overflowPolicy: 'SHIFT_DOWN';
  rowFilter?: ReportExpression | null;
  groupByExpression?: ReportExpression | null;
};

export type ReportPairedRegionDefinition = { pairKey: string; leftRegionKey: string; rightRegionKey: string };

export type ReportSheetDefinition = {
  pairedRegions?: ReportPairedRegionDefinition[];
  sheetKey: string;
  title: string;
  cells: ReportCellDefinition[];
  columnWidths?: Record<number, number>;
  rowHeights?: Record<number, number>;
  freeze?: { startRow: number; startColumn: number; ySplit: number; xSplit: number };
  mergedRanges: Array<{ startCellKey: string; endCellKey: string }>;
  repeatRegions: ReportRepeatRegionDefinition[];
};

export type ReportWorkbookDocument = {
  sheets: ReportSheetDefinition[];
};

export type ReportDefinitionPayload = {
  schemaVersion: number;
  title: string;
  parameters: Array<{
    parameterKey: string;
    valueType: ReportScalar['type'];
    required: boolean;
    defaultValue?: ReportScalar | null;
  }>;
  datasets: Array<{
    datasetKey: string;
    datasetVersionId: string;
    parameterBindings: Record<string, ReportExpression>;
    selectedFields: string[];
    orderBy: Array<{ fieldKey: string; direction: 'ASC' | 'DESC' }>;
    uniqueLookupFields: string[];
    maximumRows: number;
  }>;
  workbook: ReportWorkbookDocument;
  resultSlots: ReportResultSlotDefinition[];
  presentation: ReportPresentation;
  zoneId: string;
  locale: string;
};

export type ReportWorkbookViewDefinition = Pick<
  ReportDefinitionPayload,
  'title' | 'workbook' | 'resultSlots'
>;

type ReportResultSlotBase = {
  slotKey: string;
};

export type ReportResultSlotDefinition =
  | (ReportResultSlotBase & {
    type: 'SCALAR';
    cellKey: string;
    datasetKey?: never;
    regionKey?: never;
    sourceSlotKey?: never;
    startCellKey?: never;
    endCellKey?: never;
    chartSpec?: never;
  })
  | (ReportResultSlotBase & {
    type: 'TABLE';
    datasetKey: string;
    regionKey?: never;
    sourceSlotKey?: never;
    cellKey?: never;
    startCellKey?: never;
    endCellKey?: never;
    chartSpec?: never;
  })
  | (ReportResultSlotBase & {
    type: 'TABLE';
    regionKey: string;
    datasetKey?: never;
    sourceSlotKey?: never;
    cellKey?: never;
    startCellKey?: never;
    endCellKey?: never;
    chartSpec?: never;
  })
  | (ReportResultSlotBase & {
    type: 'TABLE';
    sourceSlotKey: string;
    datasetKey?: never;
    regionKey?: never;
    cellKey?: never;
    startCellKey?: never;
    endCellKey?: never;
    chartSpec?: never;
  })
  | (ReportResultSlotBase & {
    type: 'CELL_RANGE';
    startCellKey: string;
    endCellKey: string;
    datasetKey?: never;
    regionKey?: never;
    sourceSlotKey?: never;
    cellKey?: never;
    chartSpec?: never;
  })
  | (ReportResultSlotBase & {
    type: 'CHART';
    chartSpec: ReportChartSpec;
    datasetKey?: never;
    regionKey?: never;
    sourceSlotKey?: never;
    cellKey?: never;
    startCellKey?: never;
    endCellKey?: never;
  });

export type ReportChartSpec = {
  tableSlotKey: string;
  dimensionColumnKey: string;
  measureColumnKeys: string[];
};

export type ReportDefinitionSummary = {
  id: ReportId;
  code: string;
  name: string;
  description?: string | null;
  enabled: boolean;
  currentDraftVersionId?: ReportVersionId | null;
  currentPublishedVersionId?: ReportVersionId | null;
  versionNo: ReportVersionNo;
  createdAt: string;
  updatedAt: string;
  archivedAt?: string | null;
};

export type ReportVersionDetail = {
  id: ReportVersionId;
  reportDefinitionId: ReportId;
  revisionNo: number;
  status: ReportVersionStatus;
  definitionContentDigest: string;
  validation: ReportValidationResult | null;
  versionNo: ReportVersionNo;
  createdAt: string;
  updatedAt: string;
  publishedAt?: string | null;
  archivedAt?: string | null;
  definition: ReportDefinitionPayload;
};

export type ReportRuntimeDefinition = {
  version: ReportVersionDetail;
  managed: boolean;
};

export type ReportValidationResult = {
  successful: boolean;
  definitionContentDigest: string;
  compiledPlanDigest: string;
  dependencies: ReportDependencyView[];
  issues: ReportValidationIssueView[];
  validatedAt: string;
};

export type ReportDependencyView = {
  dependencyType: string;
  resourceKey: string;
  resourceId: string | null;
  version: string;
  contentDigest: string;
};

export type ReportValidationIssueView = {
  code: string;
  message: string;
  location: string;
  logicalPath: string[];
};

export type ReportListQuery = PageQuery & {
  keyword?: string;
  enabled?: boolean;
};

export type SaveReportDraftPayload = {
  draftVersionId: ReportVersionId;
  expectedVersionNo: ReportVersionNo;
  definition: ReportDefinitionPayload;
};
