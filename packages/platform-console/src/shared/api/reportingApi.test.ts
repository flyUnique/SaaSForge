import { beforeEach, describe, expect, it, vi } from 'vitest';

import type { ReportDefinitionPayload } from '../../entities/reporting/definitionTypes';
import type { SubmitReportExecutionPayload } from '../../entities/reporting/executionTypes';
import type { ReportTablePageRow } from '../../entities/reporting/snapshotTypes';
import { reportingApi } from './reportingApi';
import type { ReportCatalogDataset } from './reportingApi';
import { requestJson } from './httpClient';

// @ts-expect-error Catalog Dataset contracts must require revisionNo.
const catalogDatasetWithoutRevisionNo: ReportCatalogDataset = {
  datasetId: '101',
  datasetCode: 'sales',
  datasetName: 'Sales',
  datasetVersionId: '201',
  contentDigest: 'a'.repeat(64),
  maximumRows: 100,
  outputFields: [{ fieldKey: 'amount', valueType: 'NUMBER' }],
  inputParameters: []
};

// @ts-expect-error Catalog Dataset contracts must require contentDigest.
const catalogDatasetWithoutContentDigest: ReportCatalogDataset = {
  datasetId: '101',
  datasetCode: 'sales',
  datasetName: 'Sales',
  datasetVersionId: '201',
  revisionNo: 1,
  maximumRows: 100,
  outputFields: [{ fieldKey: 'amount', valueType: 'NUMBER' }],
  inputParameters: []
};

// @ts-expect-error Catalog Dataset contracts must require inputParameters.
const catalogDatasetWithoutInputParameters: ReportCatalogDataset = {
  datasetId: '101',
  datasetCode: 'sales',
  datasetName: 'Sales',
  datasetVersionId: '201',
  revisionNo: 1,
  contentDigest: 'a'.repeat(64),
  maximumRows: 100,
  outputFields: [{ fieldKey: 'amount', valueType: 'NUMBER' }]
};

void catalogDatasetWithoutRevisionNo;
void catalogDatasetWithoutContentDigest;
void catalogDatasetWithoutInputParameters;

const nativeExecutionPayload: SubmitReportExecutionPayload = {
  parameters: {}, idempotencyKey: 'native-run',
  // @ts-expect-error Formal execution versions are selected by the server; previews have a separate payload.
  reportVersionId: '301'
};
const nativeParameter: ReportDefinitionPayload['parameters'][number] = {
  parameterKey: 'cutoff', valueType: 'DATE', required: false,
  // @ts-expect-error Native report parameters have no sensitive-field semantics.
  sensitive: false
};
void nativeExecutionPayload;
void nativeParameter;

vi.mock('./httpClient', () => ({
  requestJson: vi.fn(async (path: string, init?: RequestInit) => ({ path, init, items: [], total: '0' }))
}));

describe('reportingApi', () => {
  beforeEach(() => {
    vi.mocked(requestJson).mockReset();
    vi.mocked(requestJson).mockImplementation(async path => currentResponse(path));
  });

  it('uses additive lightweight and region-page APIs without changing full snapshot reads', async () => {
    await reportingApi.getSnapshotForViewer('401');
    expect(requestJson).toHaveBeenLastCalledWith('/report-snapshots/401/viewer');
    await reportingApi.getSnapshot('401');
    expect(requestJson).toHaveBeenLastCalledWith('/report-snapshots/401');
    vi.mocked(requestJson).mockResolvedValueOnce({ items: [], total: '0', pageNo: 2, pageSize: 100, totalPages: '0', hasNext: false });
    await reportingApi.getSnapshotRegion('401', 'sales/detail', 2, 100);
    expect(requestJson).toHaveBeenLastCalledWith('/report-snapshots/401/regions/sales%2Fdetail?pageNo=2&pageSize=100');
    await reportingApi.getPublicShareForViewer('share/token');
    expect(requestJson).toHaveBeenLastCalledWith('/report-shares/share%2Ftoken/viewer');
    vi.mocked(requestJson).mockResolvedValueOnce({ items: [], total: '0', pageNo: 1, pageSize: 100, totalPages: '0', hasNext: false });
    await reportingApi.getPublicShareRegion('share/token', 'lines', 1, 100);
    expect(requestJson).toHaveBeenLastCalledWith('/report-shares/share%2Ftoken/regions/lines?pageNo=1&pageSize=100');
  });

  it('uses reporting endpoints without app, tenant, or user override fields', async () => {
    await reportingApi.saveDraft('101', {
      draftVersionId: '201',
      expectedVersionNo: '7',
      definition: draftDefinition()
    });

    expect(requestJson).toHaveBeenCalledWith('/reports/101/draft', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        draftVersionId: '201',
        expectedVersionNo: '7',
        definition: draftDefinition()
      })
    });
    const body = JSON.parse(String(vi.mocked(requestJson).mock.calls[0]?.[1]?.body));
    expect(body).not.toHaveProperty('tenantId');
    expect(body).not.toHaveProperty('appId');
    expect(body).not.toHaveProperty('userId');
  });

  it('submits formal execution with an Idempotency-Key header', async () => {
    await reportingApi.submitExecution('monthly-sales', {
      parameters: { dt: { type: 'DATE', value: '2026-08-22' } },
      idempotencyKey: 'report-monthly-sales-20260822'
    });

    expect(requestJson).toHaveBeenCalledWith('/reports/monthly-sales/executions', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'Idempotency-Key': 'report-monthly-sales-20260822'
      },
      body: JSON.stringify({
        parameters: { dt: { type: 'DATE', value: '2026-08-22' } }
      })
    });
  });

  it('preserves all native parameter fields and typed defaults across draft save and read', async () => {
    const definition = {
      ...draftDefinition(),
      parameters: [{
        parameterKey: 'cutoff', valueType: 'DATE' as const, required: true,
        defaultValue: { type: 'DATE' as const, value: '2026-11-08' }
      }]
    };
    vi.mocked(requestJson).mockResolvedValue({ ...currentResponse('/reports/101/draft') as object, definition });

    const saved = await reportingApi.saveDraft('101', {
      draftVersionId: '201', expectedVersionNo: '7', definition
    });

    const body = JSON.parse(String(vi.mocked(requestJson).mock.calls[0][1]?.body));
    expect(body.definition.parameters).toEqual([{
      parameterKey: 'cutoff', valueType: 'DATE', required: true,
      defaultValue: { type: 'DATE', value: '2026-11-08' }
    }]);
    expect(saved.definition.parameters).toEqual(body.definition.parameters);
  });

  it('previews the selected report design version without using formal snapshot endpoints', async () => {
    await reportingApi.preview('101', {
      reportVersionId: '301',
      expectedVersionNo: '2',
      parameters: { dt: { type: 'DATE', value: '2026-08-24' } }
    });

    expect(requestJson).toHaveBeenCalledWith('/reports/101/preview', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        reportVersionId: '301',
        expectedVersionNo: '2',
        parameters: { dt: { type: 'DATE', value: '2026-08-24' } }
      })
    });
  });

  it('uses relative execution status and cancellation endpoints', async () => {
    await reportingApi.getExecution('301');
    await reportingApi.cancelExecution('301');

    expect(requestJson).toHaveBeenNthCalledWith(1, '/report-executions/301');
    expect(requestJson).toHaveBeenNthCalledWith(2, '/report-executions/301/cancel', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({})
    });
  });

  it('passes opaque trace IDs through the execution filter and validates internal IDs separately', async () => {
    const query = {
      pageNo: 1, pageSize: 20, reportDefinitionId: '101', requesterId: '1001', traceId: 'daily-qa/34+ab&cd'
    };
    vi.mocked(requestJson).mockResolvedValueOnce({
      items: [], total: '0', pageNo: 1, pageSize: 20, totalPages: '0', hasNext: false
    });

    await reportingApi.listExecutions(query);
    expect(requestJson).toHaveBeenCalledWith(
      '/report-executions?pageNo=1&pageSize=20&reportDefinitionId=101&requesterId=1001&traceId=daily-qa%2F34%2Bab%26cd'
    );
    for (const id of ['reportDefinitionId', 'requesterId']) {
      await expect(reportingApi.listExecutions({ ...query, [id]: 'invalid' })).rejects.toThrow(/Long string/);
    }
    await expect(reportingApi.listSnapshots({ pageNo: 1, pageSize: 20, reportVersionId: 'invalid' }))
      .rejects.toThrow(/Long string/);
    expect(requestJson).toHaveBeenCalledTimes(1);
  });

  it('loads execution requester dropdown options with keyword filtering', async () => {
    await reportingApi.listExecutionRequesterOptions({ keyword: ' zhang ' });

    expect(requestJson).toHaveBeenCalledWith('/report-executions/requesters?keyword=zhang');
  });

  it('loads the server-registered renderer catalog', async () => {
    await reportingApi.listRendererCatalog();

    expect(requestJson).toHaveBeenCalledWith('/reports/catalog/renderers');
  });

  it('retains the safe Dataset revision, digest, and input parameter catalog fields', async () => {
    vi.mocked(requestJson).mockResolvedValue({
      items: [{
        datasetId: '101',
        datasetCode: 'sales',
        datasetName: 'Sales',
        datasetVersionId: '201',
        revisionNo: 3,
        contentDigest: 'a'.repeat(64),
        maximumRows: 100,
        outputFields: [{ fieldKey: 'amount', valueType: 'NUMBER' }],
        inputParameters: [{ parameterKey: 'cutoff', valueType: 'DATE', required: true }]
      } satisfies ReportCatalogDataset],
      total: '1',
      pageNo: 1,
      pageSize: 100,
      totalPages: '1',
      hasNext: false
    });

    const result = await reportingApi.listCatalogDatasets();

    expect(result.items).toEqual([{
      datasetId: '101',
      datasetCode: 'sales',
      datasetName: 'Sales',
      datasetVersionId: '201',
      revisionNo: 3,
      contentDigest: 'a'.repeat(64),
      maximumRows: 100,
      outputFields: [{ fieldKey: 'amount', valueType: 'NUMBER' }],
      inputParameters: [{ parameterKey: 'cutoff', valueType: 'DATE', required: true }]
    }]);
    expect(typeof result.items[0]?.datasetId).toBe('string');
    expect(typeof result.items[0]?.datasetVersionId).toBe('string');
    vi.mocked(requestJson).mockResolvedValue(result.items[0]);
    await expect(reportingApi.getCatalogDataset('201')).resolves.toEqual(result.items[0]);
    expect(requestJson).toHaveBeenLastCalledWith('/reports/catalog/datasets/201');
    await expect(reportingApi.getBoundCatalogDataset('501', '502', '201')).resolves.toEqual({ ...result.items[0], boundOnly: true });
    expect(requestJson).toHaveBeenLastCalledWith('/reports/catalog/datasets/201/binding?reportId=501&reportVersionId=502');
    await expect(reportingApi.getBoundCatalogDataset('501', '502', '202')).rejects.toThrow();
    await expect(reportingApi.getCatalogDataset('202')).rejects.toThrow();
    await expect(reportingApi.getCatalogDataset('invalid')).rejects.toThrow();
  });

  it('loads schedule records from the global list endpoint with optional report filter', async () => {
    vi.mocked(requestJson).mockResolvedValue({
      items: [],
      total: '0',
      pageNo: 1,
      pageSize: 20,
      totalPages: '0',
      hasNext: false
    });

    await reportingApi.listReportSchedules({ pageNo: 1, pageSize: 20 });
    await reportingApi.listReportSchedules({ pageNo: 2, pageSize: 10, reportDefinitionId: '101' });

    expect(requestJson).toHaveBeenNthCalledWith(1, '/report-schedules?pageNo=1&pageSize=20');
    expect(requestJson).toHaveBeenNthCalledWith(2, '/report-schedules?pageNo=2&pageSize=10&reportDefinitionId=101');
  });

  it('loads the published viewer schema by report code without client-owned context', async () => {
    await reportingApi.getPublishedByCode('monthly-sales');

    expect(requestJson).toHaveBeenCalledWith('/reports/by-code/monthly-sales/published');
  });

  it('loads a historical report version detail for saved snapshot viewing', async () => {
    await reportingApi.getVersion('101', '201');

    expect(requestJson).toHaveBeenCalledWith('/reports/101/versions/201');
  });

  it('creates an XLSX export task from a snapshot', async () => {
    await reportingApi.createSnapshotExport('401', { format: 'XLSX' });
    await reportingApi.getSnapshotExport('401', '801');

    expect(requestJson).toHaveBeenNthCalledWith(1, '/report-snapshots/401/exports', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ format: 'XLSX' })
    });
    expect(requestJson).toHaveBeenNthCalledWith(2, '/report-snapshots/401/exports/801');
  });

  it('serializes the presentation view type when creating a snapshot share', async () => {
    await reportingApi.createSnapshotShare('401', { allowedViewType: 'CUSTOM' });

    expect(requestJson).toHaveBeenCalledWith('/report-snapshots/401/shares', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ allowedViewType: 'CUSTOM' })
    });
  });

  it('uses the anonymous share slot endpoint for public table pagination', async () => {
    vi.mocked(requestJson).mockResolvedValue({
      items: [], total: '0', pageNo: 1, pageSize: 50, totalPages: '0', hasNext: false
    });

    await reportingApi.getPublicShareSlot('public token', 'details/rows', 1, 50);

    expect(requestJson).toHaveBeenCalledWith(
      '/report-shares/public%20token/slots/details%2Frows?pageNo=1&pageSize=50'
    );
  });

  it('serializes non-empty report list filters', async () => {
    vi.mocked(requestJson).mockResolvedValueOnce({
      items: [],
      total: '0',
      pageNo: 2,
      pageSize: 10,
      totalPages: '0',
      hasNext: false
    });

    await reportingApi.listReports({
      pageNo: 2,
      pageSize: 10,
      keyword: 'sales',
      enabled: false
    });

    expect(requestJson).toHaveBeenCalledWith('/reports?pageNo=2&pageSize=10&keyword=sales&enabled=false');
  });

  it('uses definition lifecycle endpoints for the report resource center', async () => {
    await reportingApi.createReport({
      code: 'monthly-sales',
      name: '月度销售报表',
      definition: draftDefinition()
    });
    await reportingApi.getReport('101');
    await reportingApi.listVersions('101', { pageNo: 1, pageSize: 20 });
    await reportingApi.archiveReport('101', '7');
    await reportingApi.enableReport('101', '8');

    expect(requestJson).toHaveBeenNthCalledWith(1, '/reports', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        code: 'monthly-sales',
        name: '月度销售报表',
        definition: draftDefinition()
      })
    });
    expect(requestJson).toHaveBeenNthCalledWith(2, '/reports/101');
    expect(requestJson).toHaveBeenNthCalledWith(3, '/reports/101/versions?pageNo=1&pageSize=20');
    expect(requestJson).toHaveBeenNthCalledWith(4, '/reports/101/archive', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ expectedDefinitionVersionNo: '7' })
    });
    expect(requestJson).toHaveBeenNthCalledWith(5, '/reports/101/enable', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ expectedDefinitionVersionNo: '8' })
    });
  });

  it('uses draft lifecycle endpoints without client-owned context fields', async () => {
    await reportingApi.getDraft('101');
    await reportingApi.createDraft('101', { expectedDefinitionVersionNo: '3', sourceVersionId: '201' });
    await reportingApi.validate('101', { draftVersionId: '201', expectedVersionNo: '7' });
    await reportingApi.publish('101', { expectedDraftVersionNo: '7' });

    expect(requestJson).toHaveBeenNthCalledWith(1, '/reports/101/draft');
    expect(requestJson).toHaveBeenNthCalledWith(2, '/reports/101/drafts', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ expectedDefinitionVersionNo: '3', sourceVersionId: '201' })
    });
    expect(requestJson).toHaveBeenNthCalledWith(3, '/reports/101/validate', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ draftVersionId: '201', expectedVersionNo: '7' })
    });
    expect(requestJson).toHaveBeenNthCalledWith(4, '/reports/101/publish', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ expectedDraftVersionNo: '7' })
    });
    const body = JSON.parse(String(vi.mocked(requestJson).mock.calls[1]?.[1]?.body));
    expect(body).not.toHaveProperty('tenantId');
    expect(body).not.toHaveProperty('appId');
    expect(body).not.toHaveProperty('userId');
  });

  it('uses operations endpoints without client-owned context fields', async () => {
    await reportingApi.getReportOperationsOverview();
    await reportingApi.getReportOperationsQuotas();
    await reportingApi.getReportOperationsTrends();
    await reportingApi.invalidateReportPlanCache({ reportVersionId: '202' });

    expect(requestJson).toHaveBeenNthCalledWith(1, '/reports/operations/overview');
    expect(requestJson).toHaveBeenNthCalledWith(2, '/reports/operations/quotas');
    expect(requestJson).toHaveBeenNthCalledWith(3, '/reports/operations/trends');
    expect(requestJson).toHaveBeenNthCalledWith(4, '/reports/operations/cache/invalidate', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ reportVersionId: '202' })
    });
    const body = JSON.parse(String(vi.mocked(requestJson).mock.calls[3]?.[1]?.body));
    expect(body).not.toHaveProperty('tenantId');
    expect(body).not.toHaveProperty('appId');
    expect(body).not.toHaveProperty('userId');
  });

  it('models table and repeat-region slot-page row variants', () => {
    const rows: ReportTablePageRow[] = [
      { values: { total: { type: 'NUMBER', value: 42 } } },
      {
        rowIndex: 0,
        rowKey: { type: 'TEXT', value: 'north' },
        sourceValues: { region: { type: 'TEXT', value: 'North' } },
        calculatedCells: { total: { type: 'NUMBER', value: 42 } }
      }
    ];

    expect(rows).toHaveLength(2);
  });
});

function draftDefinition(): ReportDefinitionPayload {
  return {
    schemaVersion: 1,
    title: 'Monthly sales',
    parameters: [],
    datasets: [],
    workbook: { sheets: [] },
    resultSlots: [],
    presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
    zoneId: 'Asia/Shanghai',
    locale: 'zh-CN'
  };
}

function currentResponse(path: string): unknown {
  if (path.includes('?pageNo=')) return { items: [], total: '0', pageNo: 1, pageSize: 20, totalPages: '0', hasNext: false };
  if (path.includes('/requesters') || path.includes('/catalog/renderers') || path.includes('/operations/quotas')) return [];
  const cache = { hits: '0', misses: '0', puts: '0', invalidations: '0', degraded: '0', estimatedSize: '0', hitRate: 0 };
  if (path.includes('/operations/overview')) return { activeExecutions: '0', activeExports: '0', recentFailures: '0', cache, storage: [], failures: [] };
  if (path.includes('/operations/trends')) return { buckets: [] };
  if (path.includes('/operations/cache/')) return cache;
  return { id: '101', reportDefinitionId: '101', reportVersionId: '201', executionId: '301', snapshotId: '401', asyncJobId: '501',
    revisionNo: 1, versionNo: '0', code: 'report', name: 'Report', enabled: true, currentDraftVersionId: null, currentPublishedVersionId: null,
    triggerType: 'MANUAL', status: path.includes('/exports') || path.includes('/executions') || path.includes('/report-executions') ? 'QUEUED' : path.includes('/shares') ? 'ACTIVE' : 'DRAFT',
    format: 'XLSX', allowedViewType: 'WORKBOOK', definition: draftDefinition(), validation: null, dependencies: [],
    manifest: { executionId: '301', reportDefinitionId: '101', reportVersionId: '201', encodedPayloadBytes: '0', repeatRegionRowCounts: {} } };
}
