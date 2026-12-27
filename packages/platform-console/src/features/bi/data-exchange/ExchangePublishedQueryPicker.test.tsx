import { fireEvent, screen } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import * as api from '../../../shared/api/dataExchangeApi';
import { ExchangePublishedQueryPicker } from './ExchangePublishedQueryPicker';

vi.mock('../../permissions/usePermission', () => ({ usePermission: () => true }));
afterEach(() => { vi.restoreAllMocks(); vi.unstubAllGlobals(); });

const reply = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { status: 200 });
function catalogHttp(revokedShared = false) {
  const fetcher = vi.fn(async (input: RequestInfo | URL) => {
    const path = String(input);
    if (path.includes('/queries?')) return reply({ items: [
      { id: '1', queryCode: 'shared-granted', metadataScope: 'APP', enabled: true, currentPublishedVersionId: '11' },
      { id: '2', queryCode: 'own-private', metadataScope: 'TENANT', tenantId: '41', enabled: true, currentPublishedVersionId: '12' },
      { id: '3', queryCode: 'platform-data', metadataScope: 'APP', enabled: true, currentPublishedVersionId: '13' }
    ], total: '3', pageNo: 1, pageSize: 20, totalPages: '1', hasNext: false });
    // Ordinary tenant users cannot read the shared administrative SQL body.
    if (path.endsWith('/query-versions/11') || (revokedShared && path.endsWith('/11/selection'))) {
      return new Response(JSON.stringify({ success: false, message: 'query unavailable' }), { status: 404 });
    }
    if (path.endsWith('/selection')) {
      const versionId = path.split('/').at(-2)!;
      return reply({ queryId: versionId === '11' ? '1' : versionId === '12' ? '2' : '3', versionId,
        metadataScope: versionId === '12' ? 'TENANT' : 'APP', dataScope: versionId === '13' ? 'PLATFORM' : 'TENANT' });
    }
    return reply({ resourceType: 'QUERY', resourceId: '2', versionId: '12', versionNo: 1,
      source: 'ONLINE', status: 'PUBLISHED', contentDigest: 'digest', sql: 'select 1', dataScope: 'TENANT',
      dataSourceId: '3', dataSourceVersionId: '4', parameterSchema: {}, outputSchema: [], maxRows: 10,
      queryTimeoutSeconds: 5, securityScopeContract: null });
  });
  vi.stubGlobal('fetch', fetcher);
  return fetcher;
}

it('selects granted APP and private queries without requesting the forbidden management body', async () => {
  const fetcher = catalogHttp();
  render(<ExchangePublishedQueryPicker metadataScope="TENANT" onChange={vi.fn()} />);
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '已发布查询' }));
  expect(await screen.findByText('shared-granted · 11')).toBeInTheDocument();
  expect(await screen.findByText('own-private · 12')).toBeInTheDocument();
  expect(screen.queryByText('platform-data · 13')).not.toBeInTheDocument();
  expect(fetcher.mock.calls.some(([path]) => String(path).endsWith('/query-versions/11'))).toBe(false);
});

it('excludes a revoked shared selection while keeping an available private query', async () => {
  catalogHttp(true);
  render(<ExchangePublishedQueryPicker metadataScope="TENANT" onChange={vi.fn()} />);
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '已发布查询' }));
  expect(await screen.findByText('own-private · 12')).toBeInTheDocument();
  expect(screen.queryByText('shared-granted · 11')).not.toBeInTheDocument();
  expect(screen.queryByText('platform-data · 13')).not.toBeInTheDocument();
});

it('offers published tenant data contracts and filters owner scope independently', async () => {
  vi.spyOn(api, 'listExchangeQueries').mockResolvedValue({ items: [
    { id: '1', queryCode: 'app-tenant-data', metadataScope: 'APP', enabled: true, currentPublishedVersionId: '11' },
    { id: '2', queryCode: 'tenant-owned', metadataScope: 'TENANT', tenantId: '1', enabled: true, currentPublishedVersionId: '12' },
    { id: '3', queryCode: 'app-platform-data', metadataScope: 'APP', enabled: true, currentPublishedVersionId: '13' },
    { id: '4', queryCode: 'moved-version', metadataScope: 'APP', enabled: true, currentPublishedVersionId: '14' }
  ], total: 4, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
  vi.spyOn(api, 'getExchangePublishedQuerySelection').mockImplementation(async id => ({
    queryId: id.slice(1), versionId: id === '14' ? '15' : id, metadataScope: 'APP', dataScope: id === '13' ? 'PLATFORM' : 'TENANT'
  }));
  render(<ExchangePublishedQueryPicker metadataScope="APP" onChange={vi.fn()} />);
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '已发布查询' }));
  expect(await screen.findByText('app-tenant-data · 11')).toBeInTheDocument();
  expect(screen.queryByText('tenant-owned · 12')).not.toBeInTheDocument();
  expect(screen.queryByText('moved-version · 14')).not.toBeInTheDocument();
  expect(screen.queryByText('app-platform-data · 13')).not.toBeInTheDocument();
});
