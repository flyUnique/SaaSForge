import { fireEvent, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import * as api from '../../../shared/api/dataExchangeApi';
import { ExchangeDataSourcePicker } from './ExchangeDataSourcePicker';

vi.mock('../../permissions/usePermission', () => ({ usePermission: () => true }));
describe('published data source selection', () => {
  it.each([true, false])('only offers private published sources to tenant queries with appOnly=%s', async appOnly => {
    const shared = { id: '1', dataSourceCode: 'shared', metadataScope: 'APP' as const, enabled: true, currentPublishedVersionId: '91' };
    const local = { id: '2', dataSourceCode: 'local', metadataScope: 'TENANT' as const, enabled: true, currentPublishedVersionId: '92' };
    const unpublished = { ...shared, id: '3', dataSourceCode: 'draft', currentPublishedVersionId: undefined };
    vi.spyOn(api, 'listExchangeDataSources').mockResolvedValue({
      items: [shared, local, unpublished], pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false, total: 3
    });
    const selected = vi.fn();
    render(<ExchangeDataSourcePicker initialItems={[local]} appOnly={appOnly} onChange={selected} />);
    fireEvent.mouseDown(screen.getByRole('combobox', { name: 'Data Source' }));
    const published = await screen.findByText('shared / Published 91');
    expect(screen.queryByText(/draft \/ 未发布/)).not.toBeInTheDocument();
    const privateSource = screen.queryByText('local / Published 92');
    if (appOnly) expect(privateSource).not.toBeInTheDocument();
    else expect(privateSource).toBeInTheDocument();
    fireEvent.click(appOnly ? published : screen.getByText('local / Published 92'));
    expect(selected).toHaveBeenCalledWith(appOnly ? shared : local);
  });

  it('reaches sources after page twenty and forwards their exact published version', async () => {
    const second = { id: '9007199254740993', dataSourceCode: 'later-source', metadataScope: 'APP' as const, enabled: true, currentPublishedVersionId: '9007199254740994' };
    vi.spyOn(api, 'listExchangeDataSources').mockImplementation(async query => ({
      items: query.pageNo === 1 ? [] : [second], total: 21, pageNo: query.pageNo, pageSize: 20, totalPages: 2, hasNext: query.pageNo === 1 }));
    const selected = vi.fn();
    render(<ExchangeDataSourcePicker appOnly initialItems={[]} onChange={selected} />);
    fireEvent.mouseDown(screen.getByRole('combobox', { name: 'Data Source' }));
    fireEvent.click(await screen.findByRole('button', { name: '加载更多数据源' }));
    fireEvent.click(await screen.findByText('later-source / Published 9007199254740994'));
    await waitFor(() => expect(selected).toHaveBeenCalledWith(second));
    expect(api.listExchangeDataSources).toHaveBeenCalledWith(expect.objectContaining({ pageNo: 2, enabled: true }));
  });
});
