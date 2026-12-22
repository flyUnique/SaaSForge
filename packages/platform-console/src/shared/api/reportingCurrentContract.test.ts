import { afterEach, describe, expect, it, vi } from 'vitest';
import { reportingApi } from './reportingApi';
import { requestJson } from './httpClient';
vi.mock('./httpClient', () => ({ requestJson: vi.fn() }));
const invalidIds = [17, undefined, '0', '01', '-1', '1e3', ' 1', '9223372036854775808'];
const record = { id: '1', reportDefinitionId: '2', reportVersionId: '3', executionId: '4', snapshotId: '5', asyncJobId: '6', scheduledTaskScheduleId: '7', datasetId: '8', datasetVersionId: '9',
  currentDraftVersionId: null, currentPublishedVersionId: null, lastExecutionId: null, lastSnapshotId: null, routeBindingId: null,
  revisionNo: 1, status: 'DRAFT', triggerType: 'MANUAL', selectionMode: 'FIXED', versionNo: '0', enabled: true, code: 'report', name: 'Report',
  manifest: { executionId: '4', reportDefinitionId: '2', reportVersionId: '3', encodedPayloadBytes: '0', repeatRegionRowCounts: {} }, definition: { datasets: [] }, validation: null };
const cases = [
  ['report', () => reportingApi.getReport('1'), { ...record }, 'id'],
  ['version', () => reportingApi.getVersion('1', '2'), { ...record }, 'reportDefinitionId'],
  ['execution', () => reportingApi.getExecution('1'), { ...record, status: 'QUEUED' }, 'asyncJobId'],
  ['snapshot', () => reportingApi.getSnapshot('1'), { ...record }, 'executionId'],
  ['export', () => reportingApi.getSnapshotExport('1', '2'), { ...record, status: 'QUEUED', format: 'PDF' }, 'snapshotId'],
  ['share', () => reportingApi.createSnapshotShare('1', {}), { ...record, status: 'ACTIVE', allowedViewType: 'WORKBOOK' }, 'id'],
  ['schedule', () => reportingApi.enableReportSchedule('1', '2'), { ...record, status: 'ENABLED' }, 'scheduledTaskScheduleId']
] as const;
afterEach(() => { vi.resetAllMocks(); });
describe.each(cases)('%s current response', (_name, invoke, valid, field) => {
  it.each(invalidIds)('rejects invalid ID %s', async id => {
    vi.mocked(requestJson).mockResolvedValue({ ...valid, [field]: id });
    await expect(invoke()).rejects.toThrow();
  });
});
it('keeps the maximum ID and zero version lossless', async () => {
  vi.mocked(requestJson).mockResolvedValue({ ...record, id: '9223372036854775807' });
  await expect(reportingApi.getReport('1')).resolves.toMatchObject({ id: '9223372036854775807', versionNo: '0' });
});
it.each([undefined, 'UNKNOWN', 'FOLLOW_ROLLOUT'])('rejects unknown or missing schedule selection mode %s', async selectionMode => {
  vi.mocked(requestJson).mockResolvedValue({ ...record, status: 'ENABLED', selectionMode });
  await expect(reportingApi.enableReportSchedule('1', '2')).rejects.toThrow();
});
it('rejects unknown execution state', async () => {
  vi.mocked(requestJson).mockResolvedValue({ ...record, status: 'UNKNOWN' });
  await expect(reportingApi.getExecution('1')).rejects.toThrow();
});
it('validates IDs inside the snapshot manifest', async () => {
  vi.mocked(requestJson).mockResolvedValue({ ...record, manifest: { ...record.manifest, executionId: 1 } });
  await expect(reportingApi.getSnapshot('1')).rejects.toThrow();
});
it('validates catalog list item IDs', async () => {
  vi.mocked(requestJson).mockResolvedValue({ items: [{ ...record, datasetVersionId: '0' }], total: '1', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false });
  await expect(reportingApi.listCatalogDatasets()).rejects.toThrow();
});

it('validates referenced resources in preview dependencies', async () => {
  vi.mocked(requestJson).mockResolvedValue({ dependencies: [{ dependencyType: 'BI_DATASET_VERSION', resourceId: 1 }] });
  await expect(reportingApi.preview('1', { parameters: {} })).rejects.toThrow();
});
it('validates referenced resources in version validation', async () => {
  vi.mocked(requestJson).mockResolvedValue({ ...record, validation: { dependencies: [{ dependencyType: 'BI_DATASET_VERSION', resourceId: '0' }] } });
  await expect(reportingApi.getVersion('1', '2')).rejects.toThrow();
});
