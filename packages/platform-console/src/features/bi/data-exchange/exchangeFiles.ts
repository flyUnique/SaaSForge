import { createFileAccessUrl, directUploadFile } from '../../../shared/api/fileApi';
import { downloadUrl } from '../../../shared/utils/downloadBlob';

export function uploadExchangeWorkbook(file: File, bizType: 'async_job' | 'exchange_template_version', bizId: string,
  bizRole: 'IMPORT_SOURCE' | 'EXCHANGE_TEMPLATE_SOURCE', signal?: AbortSignal) {
  if (!file.name.toLowerCase().endsWith('.xlsx')) throw new Error('请选择 .xlsx 工作簿');
  return directUploadFile(file, { filePurpose: `DATA_EXCHANGE_${bizRole}`, bizType, bizId, bizRole,
    visibility: 'INTERNAL', sensitivityLevel: 'INTERNAL' }, signal);
}
export async function downloadExchangeFile(fileCode: string, bizType: 'async_job' | 'exchange_template_version', bizId: string, signal?: AbortSignal) {
  const access = await createFileAccessUrl(fileCode, { action: 'DOWNLOAD', bizType, bizId }, signal);
  if (!signal?.aborted) downloadUrl(access.url, access.filename);
}
