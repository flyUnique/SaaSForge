import type { BiCsvExportRequest } from '../../../entities/bi/dashboardTypes';
import type { FileAccessUrl } from '../../../shared/api/fileApi';
import { authorizeDashboardPng, exportDashboardCsv } from '../../../shared/api/biApi';
import { createFileAccessUrl } from '../../../shared/api/fileApi';

type ExportCsvInput = {
  dashboardCode: string;
  request: BiCsvExportRequest;
};

type ExportPngInput = {
  dashboardCode: string;
  expectedRevision: number;
  widgetKey: string;
  exportPng: () => string;
};

export async function exportDashboardCsvFile({ dashboardCode, request }: ExportCsvInput) {
  const reference = await exportDashboardCsv(dashboardCode, request);
  const access = await createFileAccessUrl(reference.fileCode, {
    action: 'DOWNLOAD',
    bizType: reference.bizType,
    bizId: reference.bizId
  });
  await downloadAuthorizedFile(access);
}

export async function exportDashboardWidgetPng({
  dashboardCode,
  expectedRevision,
  widgetKey,
  exportPng
}: ExportPngInput) {
  await authorizeDashboardPng(dashboardCode, expectedRevision);
  const dataUrl = exportPng();
  if (!dataUrl.startsWith('data:image/png')) {
    throw new Error('Invalid dashboard PNG');
  }
  downloadDataUrl(`${dashboardCode}-${widgetKey}.png`, dataUrl);
}

export async function downloadAuthorizedFile(access: FileAccessUrl) {
  const response = await fetch(access.url, {
    method: access.method,
    headers: access.headers
  });
  if (!response.ok) {
    throw new Error('File download failed');
  }
  const blob = await response.blob();
  const url = URL.createObjectURL(blob);
  try {
    triggerDownload(access.filename, url);
  } finally {
    URL.revokeObjectURL(url);
  }
}

function downloadDataUrl(filename: string, dataUrl: string) {
  triggerDownload(filename, dataUrl);
}

function triggerDownload(filename: string, url: string) {
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = filename;
  anchor.rel = 'noopener';
  document.body.appendChild(anchor);
  anchor.click();
  anchor.remove();
}
