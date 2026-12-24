import { matchesFields, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';
import type { createFilesDemo } from './files';
import { sales } from './biFixtures';
import type { ExchangeJob } from '../../../packages/platform-console/src/shared/api/dataExchangeJobApi';

export function createExchangeJobs(files: ReturnType<typeof createFilesDemo>, versions: Fields[]) {
  let sequence = 9100;
  const jobs: ExchangeJob[] = [];
  const operations = new Map<string, ExchangeJob>();
  const uploaded = new Set<string>();
  const step = (stepName: string) => ({ stepName, status: 'SUCCEEDED' as const, statistics: {} });

  function finish(job: ExchangeJob, format: unknown = 'XLSX') {
    const exporting = job.jobType === 'data_exchange_export';
    job.status = 'SUCCEEDED';
    job.progressPercent = 100;
    job.progressDescription = exporting ? '导出完成' : '导入完成';
    job.steps.push(step(exporting ? 'export:write' : 'import:commit'));
    job.statistics = { businessOutcome: exporting ? 'EXPORTED' : 'IMPORTED' };
    if (exporting) {
      const fileCode = 'export-' + job.jobId;
      const rows = [Object.keys(sales[0]), ...sales.map((row) => Object.values(row))];
      files.add(fileCode, fileCode + (format === 'CSV' ? '.csv' : '.xlsx'), async () =>
        format === 'CSV'
          ? new Blob(['\uFEFF', rows.map((row) => row.join(',')).join('\r\n')], { type: 'text/csv;charset=utf-8' })
          : (await import('./reportExport')).workbook([{ title: '地区销售', rows }])
      );
      job.statistics.resultFileCode = fileCode;
      job.statistics.rows = sales.length;
    }
    return job;
  }

  function start(bizId: string, importing: boolean): ExchangeJob {
    const job: ExchangeJob = {
      jobId: String(++sequence),
      bizId,
      bizType: 'exchange_template_version',
      jobType: importing ? 'data_exchange_import' : 'data_exchange_export',
      status: 'WAITING_INPUT',
      progressPercent: 0,
      steps: [],
      statistics: {},
      progressDescription: 'waiting for import source'
    };
    jobs.unshift(job);
    return job;
  }

  start('702', true);
  finish(start('701', false));
  const failed = start('701', false);
  Object.assign(failed, { status: 'FAILED', progressDescription: '读取失败', lastError: '数据源临时不可用' });

  return ({ path, params, method, body }: DemoRequest) => {
    const [, , kind, id, action] = path.split('/');
    if (kind === 'jobs' && method === 'GET' && !id)
      return pageOf(
        jobs.filter((item) => matchesFields(params, item, ['jobType', 'status'])),
        params
      );
    if (!id && method === 'POST' && (kind === 'import-jobs' || kind === 'export-jobs')) {
      const key = String(body.idempotencyKey);
      const previous = operations.get(key);
      if (previous) return previous;
      const version = record(versions, (item) => item.versionId === body.templateVersionId);
      if (version.status !== 'PUBLISHED') throw new MockFailure('请先发布模板');
      const job = start(String(version.versionId), kind === 'import-jobs');
      operations.set(key, job);
      return kind === 'import-jobs' ? job : finish(job, body.outputFormat);
    }
    const job = record(jobs, (item) => item.jobId === id);
    if (method === 'GET' && !action) return job;
    if (method !== 'POST') return;
    if (action === 'retry' && job.status === 'FAILED') {
      delete job.lastError;
      return finish(job);
    }
    if (action === 'cancel' && job.status === 'WAITING_INPUT') {
      uploaded.delete(id);
      return Object.assign(job, { status: 'CANCELLED', progressDescription: '任务已取消' });
    }
    if (job.status !== 'WAITING_INPUT') throw new MockFailure('当前任务状态不支持该操作');
    if (action === 'source') {
      if (!(body.file instanceof File) || !body.file.size || !/\.xlsx$/i.test(body.file.name))
        throw new MockFailure('请选择非空的 .xlsx 工作簿');
      uploaded.add(id);
      return null;
    }
    if (action === 'start-validation' && uploaded.delete(id)) {
      job.steps = [step('validate:template'), step('validate:rows')];
      job.progressPercent = 65;
      job.progressDescription = 'waiting for import confirmation';
      const version = record(versions, (item) => item.versionId === job.bizId);
      return version.importExecutionMode === 'AUTO_EXECUTE' ? finish(job) : job;
    }
    if (action === 'confirm' && job.steps.length === 2) return finish(job);
    throw new MockFailure('请先上传工作簿并完成校验');
  };
}
