import { afterEach, describe, expect, it, vi } from 'vitest';

import { exportDashboardCsvFile, exportDashboardWidgetPng } from './dashboardExport';

const biApiMock = vi.hoisted(() => ({
  authorizeDashboardPng: vi.fn(),
  exportDashboardCsv: vi.fn()
}));

const fileApiMock = vi.hoisted(() => ({
  createFileAccessUrl: vi.fn()
}));

vi.mock('../../../shared/api/biApi', () => biApiMock);
vi.mock('../../../shared/api/fileApi', () => fileApiMock);

describe('dashboardExport', () => {
  afterEach(() => {
    vi.restoreAllMocks();
    vi.clearAllMocks();
  });

  it('exports CSV through BI authorization, file access URL, and authorized download', async () => {
    const fetchMock = vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response('csv', {
      status: 200,
      headers: { 'Content-Type': 'text/csv' }
    }));
    stubObjectUrl('blob:csv');
    const click = vi.fn();
    vi.spyOn(document, 'createElement').mockImplementation((tagName: string) => {
      const anchor = document.createElementNS('http://www.w3.org/1999/xhtml', tagName) as HTMLAnchorElement;
      if (tagName === 'a') {
        anchor.click = click;
      }
      return anchor;
    });
    biApiMock.exportDashboardCsv.mockResolvedValue({
      fileCode: 'file_csv',
      bizType: 'BI_DASHBOARD_EXPORT',
      bizId: 'ref'
    });
    fileApiMock.createFileAccessUrl.mockResolvedValue({
      fileCode: 'file_csv',
      action: 'DOWNLOAD',
      url: 'https://files.example/export.csv',
      method: 'GET',
      headers: { 'X-File-Token': 'download-token' },
      expiresAt: '2026-08-18T10:05:00Z',
      contentType: 'text/csv',
      filename: 'sales.csv'
    });

    await exportDashboardCsvFile({
      dashboardCode: 'SALES',
      request: { expectedRevision: 3, filters: {}, widgetKeys: ['table'] }
    });

    expect(biApiMock.exportDashboardCsv).toHaveBeenCalledWith('SALES', {
      expectedRevision: 3,
      filters: {},
      widgetKeys: ['table']
    });
    expect(fileApiMock.createFileAccessUrl).toHaveBeenCalledWith('file_csv', {
      action: 'DOWNLOAD',
      bizType: 'BI_DASHBOARD_EXPORT',
      bizId: 'ref'
    });
    expect(fetchMock).toHaveBeenCalledWith('https://files.example/export.csv', {
      method: 'GET',
      headers: { 'X-File-Token': 'download-token' }
    });
    expect(click).toHaveBeenCalledTimes(1);
  });

  it('authorizes before client-side PNG export', async () => {
    biApiMock.authorizeDashboardPng.mockResolvedValue({
      authorizationId: 'auth-png',
      expiresAt: '2026-08-18T10:05:00Z'
    });
    stubObjectUrl('blob:png');
    vi.spyOn(document, 'createElement').mockImplementation((tagName: string) => {
      const anchor = document.createElementNS('http://www.w3.org/1999/xhtml', tagName) as HTMLAnchorElement;
      anchor.click = vi.fn();
      return anchor;
    });
    const exportPng = vi.fn(() => 'data:image/png;base64,ZmFrZQ==');

    await exportDashboardWidgetPng({
      dashboardCode: 'SALES',
      expectedRevision: 3,
      widgetKey: 'w1',
      exportPng
    });

    expect(biApiMock.authorizeDashboardPng).toHaveBeenCalledWith('SALES', 3);
    expect(biApiMock.authorizeDashboardPng.mock.invocationCallOrder[0])
      .toBeLessThan(exportPng.mock.invocationCallOrder[0]);
  });
});

function stubObjectUrl(value: string) {
  Object.defineProperty(URL, 'createObjectURL', {
    value: vi.fn(() => value),
    configurable: true
  });
  Object.defineProperty(URL, 'revokeObjectURL', {
    value: vi.fn(),
    configurable: true
  });
}
