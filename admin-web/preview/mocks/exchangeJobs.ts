import { matchesFields, MockFailure, pageOf, record, type DemoRequest, type Fields } from './runtime';
import type { createFilesDemo } from './files';
import { exportSheet, validateSource } from './exchangeWorkbook';
import { csvFile, workbook } from './workbook';
import type { ExchangeJob } from '../../../packages/platform-console/src/shared/api/dataExchangeJobApi';

// Mirrors the default DataExchangeProperties.Limits.fetchSize used by SpreadsheetReadRequest.
const importBatchSize = 1000;
const waitingSource = 'waiting for import source';
const waitingConfirmation = 'waiting for import confirmation';

function step(stepName: string, statistics: Fields = {}, status: 'SUCCEEDED' | 'FAILED' = 'SUCCEEDED') {
  return { stepName, statistics, status };
}
function load(job: ExchangeJob) {
  return step('load:config', { templateVersionId: job.bizId });
}

export function createExchangeJobs(
  files: ReturnType<typeof createFilesDemo>,
  templates: { items: Fields[]; versions: Fields[] },
  exportQuery: (versionId: unknown) => Fields,
  development: boolean
) {
  let sequence = 9100;
  const jobs: ExchangeJob[] = [];
  const operations = new Map<string, { job: ExchangeJob; command: string }>();
  const uploaded = new Map<string, File>();
  const pending = new Map<string, { started: number; phase: string; finish: () => void }>();
  const exportsById = new Map<string, { format: unknown; parameters: Fields }>();
  const versionFor = (id: unknown) => record(templates.versions, (v) => v.versionId === id);
  const owner = (version: Fields) => record(templates.items, (t) => t.id === version.resourceId);

  // Drive the same detail polling and cancellation controls as the task service, without background timers.
  function schedule(job: ExchangeJob, finish: () => void) {
    const phase =
      job.jobType === 'data_exchange_export'
        ? '正在导出'
        : job.progressDescription === waitingSource
          ? '正在校验'
          : '正在导入';
    pending.set(job.jobId, { started: Date.now(), phase, finish });
    job.status = 'PENDING';
    job.progressDescription = '等待执行';
    return job;
  }
  function advance(job: ExchangeJob) {
    const action = pending.get(job.jobId);
    if (!action) return;
    const elapsed = Date.now() - action.started;
    if (elapsed >= 3500) {
      pending.delete(job.jobId);
      action.finish();
    } else if (elapsed >= 500) {
      job.status = 'RUNNING';
      job.progressDescription = action.phase;
      job.progressPercent = Math.max(job.progressPercent, 1);
      if (!job.steps.length) job.steps = [load(job)];
    }
  }

  function finishExport(job: ExchangeJob) {
    const version = versionFor(job.bizId);
    const input = exportsById.get(job.jobId);
    const fileCode = 'export-' + job.jobId;
    const prefix = (version.definition as Fields).filenamePrefix;
    const name = typeof prefix === 'string' && prefix.trim() ? prefix : 'data-exchange-export';
    let rowCount = 0;
    try {
      const query = exportQuery(version.queryVersionId);
      if (version.processingMode === 'TEMPLATE_FILL') {
        // The current Fesod adapter copies the sealed workbook without consuming the query rows.
        const source = String(version.templateFileCode);
        files.add(fileCode, name + '.xlsx', () => files.templateSource(source, String(version.versionId)));
      } else {
        const sheet = exportSheet(version, query, input?.parameters ?? {});
        const csv = input?.format === 'CSV';
        rowCount = sheet.rows.length - 1;
        files.add(fileCode, name + (csv ? '.csv' : '.xlsx'), async () => (csv ? csvFile(sheet) : workbook([sheet])));
      }
    } catch (error) {
      if (!(error instanceof MockFailure)) throw error;
      job.status = 'FAILED';
      job.lastError = error.code ?? 'EXCHANGE_EXPORT_EXECUTION_FAILED';
      job.progressDescription = error.message;
      job.steps = [load(job), step('generate:result', {}, 'FAILED')];
      return;
    }
    job.status = 'SUCCEEDED';
    job.progressPercent = 100;
    job.progressDescription = '导出完成';
    job.statistics = {
      businessOutcome: 'EXPORTED',
      resultFileCode: fileCode,
      templateVersionId: job.bizId,
      rowCount
    };
    job.steps = [load(job), step('generate:result', job.statistics)];
  }
  function finishImport(job: ExchangeJob, version: Fields) {
    const count = Number(job.statistics.rowCount);
    job.status = 'SUCCEEDED';
    job.progressPercent = 100;
    job.progressDescription = '导入完成';
    if (version.importCommitMode === 'PARTIAL') {
      for (let offset = 0; offset < count; offset += importBatchSize) {
        const batch = String(offset / importBatchSize + 1).padStart(6, '0');
        job.steps.push(
          step('apply:batch:' + batch, {
            succeeded: Math.min(importBatchSize, count - offset),
            failed: 0,
            skipped: 0,
            errorCount: 0
          })
        );
      }
    }
    job.statistics = {
      businessOutcome: 'IMPORTED',
      templateVersionId: job.bizId,
      validatedRows: count,
      succeededRows: count,
      failedRows: 0,
      skippedRows: 0,
      errorCount: 0
    };
  }

  function finishValidation(job: ExchangeJob, version: Fields, rowCount: number, error?: MockFailure) {
    const errorCount = error ? 1 : 0;
    const statistics: Fields = { rowCount, validRows: rowCount, errorCount };
    if (error) {
      const code = 'import-errors-' + job.jobId;
      statistics.errorReportFileCode = code;
      files.add(code, code + '.xlsx', async () =>
        workbook([
          {
            title: 'Import Errors',
            rows: [
              ['rowNumber', 'columnName', 'errorCode', 'message'],
              [1, '', error.code ?? 'EXCHANGE_IMPORT_CONFIGURATION_INVALID', error.message]
            ]
          }
        ])
      );
    }
    job.steps = [
      load(job),
      step('validate:template', { errorCount }, error ? 'FAILED' : 'SUCCEEDED'),
      step('validate:rows', statistics)
    ];
    job.statistics = { ...statistics, templateVersionId: job.bizId };
    if (error) {
      job.status = 'SUCCEEDED';
      job.progressDescription = '导入校验未通过';
      job.progressPercent = 100;
      job.statistics.businessOutcome = 'VALIDATION_FAILED';
    } else if (version.importExecutionMode === 'AUTO_EXECUTE') {
      job.steps.push(step('await:confirmation', { mode: 'AUTO_EXECUTE' }));
      finishImport(job, version);
    } else {
      job.status = 'WAITING_INPUT';
      job.progressDescription = waitingConfirmation;
      job.progressPercent = 40;
    }
  }

  async function validate(job: ExchangeJob, version: Fields, file: File) {
    let rowCount = 0;
    let failure: MockFailure | undefined;
    try {
      rowCount = await validateSource(file, String(owner(version).templateCode), version);
    } catch (error) {
      if (!(error instanceof MockFailure)) throw error;
      failure = error;
    }
    if (uploaded.get(job.jobId) !== file || job.status !== 'WAITING_INPUT')
      throw new MockFailure('任务已变更，请刷新后重试', 409);
    uploaded.delete(job.jobId);
    return schedule(job, () => finishValidation(job, version, rowCount, failure));
  }

  function start(bizId: string, importing: boolean): ExchangeJob {
    const job: ExchangeJob = {
      jobId: String(++sequence),
      bizId,
      bizType: 'data_exchange_template_version',
      jobType: importing ? 'data_exchange_import' : 'data_exchange_export',
      status: 'WAITING_INPUT',
      progressPercent: 0,
      steps: [],
      statistics: {},
      progressDescription: waitingSource
    };
    jobs.unshift(job);
    return job;
  }
  function failedExport(status: 'FAILED' | 'TIMEOUT') {
    const job = start('701', false);
    job.status = status;
    job.progressDescription = status === 'FAILED' ? '读取失败' : '导出超时';
    job.steps = [load(job), step('generate:result', {}, 'FAILED')];
  }
  start('702', true);
  finishExport(start('701', false));
  failedExport('FAILED');
  if (development) {
    failedExport('TIMEOUT');
    for (let i = 0; i < 18; i++) {
      if (i % 2) finishExport(start('701', false));
      else start('702', true);
    }
  }

  return ({ path, params, method, body }: DemoRequest) => {
    const [, , kind, id, action] = path.split('/');
    if (kind === 'jobs' && method === 'GET' && !id) {
      jobs.forEach(advance);
      return pageOf(
        jobs.filter((item) => matchesFields(params, item, ['jobType', 'status'])),
        params
      );
    }
    if (!id && method === 'POST' && (kind === 'import-jobs' || kind === 'export-jobs')) {
      const key = String(body.idempotencyKey);
      const command = JSON.stringify([kind, body.templateVersionId, body.outputFormat, body.parameters]);
      const previous = operations.get(key);
      if (previous) {
        if (command !== previous.command) throw new MockFailure('请求标识已用于其他交换任务', 409);
        return previous.job;
      }
      const version = versionFor(body.templateVersionId);
      const template = owner(version);
      const importing = kind === 'import-jobs';
      if (
        !template.enabled ||
        template.direction !== (importing ? 'IMPORT' : 'EXPORT') ||
        template.currentPublishedVersionId !== version.versionId ||
        version.status !== 'PUBLISHED'
      )
        throw new MockFailure('请先选择已启用的发布模板');
      if (!importing) exportQuery(version.queryVersionId);
      const job = start(String(version.versionId), importing);
      operations.set(key, { job, command });
      if (importing) return job;
      exportsById.set(job.jobId, { format: body.outputFormat, parameters: (body.parameters ?? {}) as Fields });
      return schedule(job, () => finishExport(job));
    }
    const job = record(jobs, (item) => item.jobId === id);
    advance(job);
    if (method === 'GET' && !action) return job;
    if (method !== 'POST') return;
    if (action === 'retry' && ['FAILED', 'TIMEOUT'].includes(job.status) && job.jobType === 'data_exchange_export') {
      job.steps = [];
      delete job.lastError;
      job.progressPercent = 0;
      return schedule(job, () => finishExport(job));
    }
    if (
      action === 'cancel' &&
      ['PENDING', 'RUNNING', 'WAITING_INPUT', 'WAITING_RETRY', 'WAITING_CALLBACK'].includes(job.status)
    ) {
      uploaded.delete(id);
      pending.delete(id);
      return Object.assign(job, { status: 'CANCELLED', progressDescription: '任务已取消' });
    }
    if (job.status !== 'WAITING_INPUT') throw new MockFailure('当前任务状态不支持该操作');
    const version = versionFor(job.bizId);
    if (job.progressDescription === waitingSource) {
      if (action === 'source') {
        if (!(body.file instanceof File) || !body.file.size || !/\.xlsx$/i.test(body.file.name))
          throw new MockFailure('请选择非空的 .xlsx 工作簿');
        uploaded.set(id, body.file);
        return null;
      }
      if (action === 'start-validation') {
        const file = uploaded.get(id);
        if (!file) throw new MockFailure('请先上传导入源文件');
        return validate(job, version, file);
      }
    }
    if (action === 'confirm' && job.progressDescription === waitingConfirmation) {
      job.steps.push(step('await:confirmation', { mode: 'USER_CONFIRMED' }));
      return schedule(job, () => finishImport(job, version));
    }
    throw new MockFailure('请先上传工作簿并完成校验');
  };
}
