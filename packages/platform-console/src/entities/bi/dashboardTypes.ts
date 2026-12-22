import type {
  BiExpectedVersionPayload,
  BiId,
  BiMetadataPayload,
  BiResourceListQuery,
  BiScalar,
  BiValidationResult,
  BiVersionNo,
  BiVersionStatus
} from './commonTypes';
import type { BiChartData, BiChartStyle, BiChartType } from './visualizationTypes';

export const biWidgetStatuses = ['SUCCESS', 'EMPTY', 'WAITING_INPUT', 'ERROR'] as const;
export type BiWidgetStatus = (typeof biWidgetStatuses)[number];

export const biDashboardRendererTypes = ['GRID', 'CUSTOM'] as const;
export type BiDashboardRendererType = (typeof biDashboardRendererTypes)[number];

export type BiDashboardRendererSpec = {
  rendererType: BiDashboardRendererType;
  rendererKey?: string;
  rendererConfig: Record<string, unknown>;
};

export type BiDashboardSummary = {
  dashboardId: BiId;
  code: string;
  name: string;
  description?: string;
  currentPublishedVersionId?: BiId;
  enabled: boolean;
  isDefault: boolean;
  displayOrder: number;
  versionNo: BiVersionNo;
};

export type BiDashboardVersion = {
  versionId: BiId;
  dashboardId: BiId;
  revisionNo: number;
  status: BiVersionStatus;
  title: string;
  subtitle?: string;
  description?: string;
  viewPermissionCode?: string;
  gridColumns: number;
  rowHeight: number;
  gridGap: number;
  renderer: BiDashboardRendererSpec;
  widgets: BiDashboardWidget[];
  filters: BiDashboardFilter[];
  filterBindings: BiDashboardFilterBinding[];
  versionNo: BiVersionNo;
  validation?: BiValidationResult;
};

export type BiDashboardPreview = {
  definition: BiDashboardVersion;
  validation: BiValidationResult;
};

export type BiDashboardListQuery = BiResourceListQuery;

export type BiDashboardLayout = {
  gridColumns: number;
  rowHeight: number;
  gridGap: number;
};

export type BiDashboardWidget = {
  widgetKey: string;
  chartVersionId: BiId;
  x: number;
  y: number;
  w: number;
  h: number;
  minW?: number;
  minH?: number;
  titleOverride?: string;
  visible?: boolean;
  refreshSeconds?: number;
};

export type BiDashboardFilter = {
  filterKey: string;
  label: string;
  valueType: string;
  operator: string;
  required: boolean;
  defaultValue?: BiScalar;
};

export type BiDashboardFilterBinding = {
  filterKey: string;
  widgetKey: string;
  chartVersionId: BiId;
  dimensionVersionId?: BiId;
  queryParameterName?: string;
};

export type CreateDashboardPayload = {
  code: string;
  name: string;
  description?: string;
  title: string;
  subtitle?: string;
  versionDescription?: string;
  viewPermissionCode?: string;
  layout: BiDashboardLayout;
  renderer?: BiDashboardRendererSpec;
  widgets: BiDashboardWidget[];
  filters: BiDashboardFilter[];
  filterBindings: BiDashboardFilterBinding[];
};

export type UpdateDashboardDraftPayload = CreateDashboardPayload & BiExpectedVersionPayload;

export type UpdateDashboardNavigationPayload = BiExpectedVersionPayload & {
  isDefault: boolean;
  displayOrder: number;
};

export type BiDashboardDefinition = {
  dashboardId: BiId;
  dashboardCode: string;
  dashboardName: string;
  dashboardVersionId: BiId;
  revisionNo: number;
  title: string;
  subtitle?: string;
  description?: string;
  viewPermissionCode?: string;
  layout: BiDashboardLayout;
  renderer: BiDashboardRendererSpec;
  widgets: BiDashboardWidget[];
  filters: BiDashboardFilter[];
  filterBindings: BiDashboardFilterBinding[];
  chartsByWidgetKey: Record<string, BiDashboardChartView>;
  isDefault: boolean;
  displayOrder: number;
};

export type BiDashboardChartView = {
  chartId: BiId;
  chartVersionId: BiId;
  chartCode: string;
  chartName: string;
  chartType: BiChartType;
  style: BiChartStyle;
};

export type BiFilterValue = {
  value?: BiScalar;
  values?: BiScalar[];
  from?: BiScalar;
  to?: BiScalar;
};

export type BiDashboardQueryRequest = {
  expectedRevision?: number;
  filters: Record<string, BiFilterValue>;
  widgetKeys?: string[];
  forceRefresh?: boolean;
};

export type BiWidgetResult = {
  widgetKey: string;
  status: BiWidgetStatus;
  errorCode?: string;
  message?: string;
  data?: BiChartData;
  cacheHit: boolean;
  refreshedAt: string;
};

export type BiDashboardQueryResult = {
  dashboardVersionId: BiId;
  revisionNo: number;
  widgets: BiWidgetResult[];
  requestedAt: string;
  completedAt: string;
  traceId: string;
};

export type BiDashboardShareLink = {
  shareLinkId: BiId;
  shareToken: string;
  scenario: string;
  resourceType: string;
  resourceCode: string;
  resourceVersionId: BiId;
  resourceRevision: number;
  expiresAt?: string;
};

export type BiCsvExportRequest = BiDashboardQueryRequest & {
  expectedRevision: number;
};

export type BiExportFileReference = {
  fileCode: string;
  bizType: string;
  bizId: string;
};

export type BiPngAuthorization = {
  authorizationId: string;
  expiresAt: string;
};

export type {
  BiExpectedVersionPayload,
  BiMetadataPayload
};
