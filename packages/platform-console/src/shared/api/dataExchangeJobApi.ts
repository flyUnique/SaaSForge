import { requestJson, requestMultipart } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery } from './pageTypes';
import { arrayValue, enumValue, integerValue, longString, objectValue, optionalText, textValue } from './strictValues';

export const exchangeJobStatuses = ['PENDING', 'RUNNING', 'WAITING_RETRY', 'WAITING_INPUT', 'WAITING_CALLBACK', 'SUCCEEDED', 'FAILED', 'CANCELLED', 'TIMEOUT'] as const;
export type ExchangeJobStatus = typeof exchangeJobStatuses[number];
export type ExchangeJob = {
  jobId: string; jobType: 'data_exchange_import' | 'data_exchange_export'; bizType: string; bizId: string;
  status: ExchangeJobStatus; progressPercent: number; progressDescription?: string; statistics: Record<string, unknown>; lastError?: string;
  steps: Array<{ stepName: string; status: 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED'; statistics: Record<string, unknown>; errorMessage?: string }>;
};
const path = (id: string) => `/data-exchange/jobs/${longString(id)}`;
const post = (url: string, body?: unknown) => requestJson(url, { method: 'POST', body: body === undefined ? undefined : JSON.stringify(body) });
export async function listExchangeJobs(query: PageQuery & { jobType?: ExchangeJob['jobType']; status?: ExchangeJobStatus }) {
  const params = toPageQuerySearchParams(query);
  if (query.jobType) params.set('jobType', query.jobType);
  if (query.status) params.set('status', query.status);
  return parsePageResult(await requestJson(`/data-exchange/jobs?${params}`), parseJob);
}
export async function getExchangeJob(id: string) { return parseJob(await requestJson(path(id))); }
export async function createExchangeImportJob(templateVersionId: string, idempotencyKey: string) {
  return parseJob(await post('/data-exchange/import-jobs', { templateVersionId: longString(templateVersionId), idempotencyKey }));
}
export async function uploadExchangeImportSource(id: string, file: File, signal?: AbortSignal) {
  if (!file.name.toLowerCase().endsWith('.xlsx')) throw new Error('请选择 .xlsx 工作簿');
  const data = new FormData(); data.set('file', file);
  await requestMultipart(`/data-exchange/import-jobs/${longString(id)}/source`, data, { signal });
}
export async function createExchangeExportJob(templateVersionId: string, outputFormat: 'XLSX' | 'CSV', parameters: Record<string, unknown>, idempotencyKey: string) {
  return parseJob(await post('/data-exchange/export-jobs', { templateVersionId: longString(templateVersionId), outputFormat, parameters, idempotencyKey }));
}
export async function startExchangeImportValidation(id: string) { return parseJob(await post(`/data-exchange/import-jobs/${longString(id)}/start-validation`)); }
export async function confirmExchangeImport(id: string) { return parseJob(await post(`/data-exchange/import-jobs/${longString(id)}/confirm`)); }
export async function retryExchangeJob(id: string) { return parseJob(await post(`${path(id)}/retry`)); }
export async function cancelExchangeJob(id: string) { return parseJob(await post(`${path(id)}/cancel`)); }
function parseJob(value: unknown): ExchangeJob {
  const raw = objectValue(value);
  const progressPercent = integerValue(raw.progressPercent);
  if (progressPercent > 100) throw new Error('Invalid exchange job progress');
  return { jobId: longString(raw.jobId), jobType: enumValue(raw.jobType, ['data_exchange_import', 'data_exchange_export']),
    bizType: textValue(raw.bizType), bizId: textValue(raw.bizId), status: enumValue(raw.status, exchangeJobStatuses), progressPercent,
    progressDescription: optionalText(raw.progressDescription), statistics: objectValue(raw.statistics), lastError: optionalText(raw.lastError),
    steps: arrayValue(raw.steps, value => { const step = objectValue(value); return { stepName: textValue(step.stepName),
      status: enumValue(step.status, ['PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED']), statistics: objectValue(step.statistics), errorMessage: optionalText(step.errorMessage) }; }) };
}
