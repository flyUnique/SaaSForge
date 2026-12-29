import type {
  ReportExportFormat,
  ReportExportView,
  ReportSnapshotListItem
} from '../../../packages/platform-console/src/entities/reporting/snapshotTypes';
import type { createFilesDemo } from './files';
import type { Enqueue } from './operations';
import { MockFailure, record, type Fields } from './runtime';

export type ReportRuntimeScope = { tenantId: string; sourceAppCode: string; enqueue: Enqueue };

// One instance per App and tenant. The same task drives the viewer, snapshot history and job center.
export function createReportExports(
  { enqueue, sourceAppCode }: ReportRuntimeScope,
  files: ReturnType<typeof createFilesDemo>,
  next: () => string
) {
  const requests = new Map<string, ReportExportView>();

  function submit(
    snapshot: ReportSnapshotListItem,
    actorId: string,
    { format, idempotencyKey }: Fields,
    render: (format: ReportExportFormat) => Promise<Blob>
  ) {
    if (
      typeof idempotencyKey !== 'string' ||
      !idempotencyKey.trim() ||
      (format !== 'PDF' && format !== 'XLSX' && format !== 'PNG')
    ) {
      throw new MockFailure('请选择导出格式并提供请求标识', 400, 'REPORT_INVALID_REQUEST');
    }
    const key = JSON.stringify([snapshot.id, actorId, idempotencyKey]);
    const existing = requests.get(key);
    if (existing) {
      if (existing.format !== format)
        throw new MockFailure('当前请求标识已用于其他导出格式', 409, 'REPORT_IDEMPOTENCY_CONFLICT');
      return existing;
    }

    const id = next();
    const job = enqueue(
      'REPORT_EXPORT',
      'report-export',
      id,
      {},
      'PENDING',
      { exportId: id, snapshotId: snapshot.id, sourceAppCode },
      {
        start() {
          value.status = 'RUNNING';
        },
        async finish(at) {
          try {
            const file = await render(format);
            const fileCode = 'report-demo-' + id;
            files.add(fileCode, snapshot.reportCode + '-' + snapshot.id + '.' + format.toLowerCase(), async () => file);
            Object.assign(value, { status: 'SUCCEEDED', fileCode, finishedAt: at });
            return { result: { exportId: id, fileCode } };
          } catch {
            const errorCode = 'REPORT_INTERNAL_FAILURE';
            Object.assign(value, { status: 'FAILED', errorCode, errorMessage: '导出文件生成失败', finishedAt: at });
            return { error: errorCode, result: { errorCode } };
          }
        }
      }
    );
    Object.assign(job, { triggerMode: 'THREAD', ownerManaged: true });
    const value: ReportExportView = {
      id,
      snapshotId: snapshot.id,
      format,
      status: 'QUEUED',
      createdAt: job.createdAt,
      asyncJobId: job.jobId
    };
    requests.set(key, value);
    snapshot.exports.unshift(value);
    return value;
  }
  return {
    submit,
    get: (snapshotId: string, exportId: string) =>
      record([...requests.values()], (row) => row.id === exportId && row.snapshotId === snapshotId),
    active: () => [...requests.values()].filter((row) => row.status === 'QUEUED' || row.status === 'RUNNING').length,
    get count() {
      return requests.size;
    }
  };
}
