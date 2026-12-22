import { fireEvent, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import * as api from '../../../shared/api/dataExchangeApi';
import { ExchangeDataSourcePicker } from './ExchangeDataSourcePicker';

vi.mock('../../permissions/usePermission', () => ({ usePermission: () => true }));
describe('published data source selection', () => {
  it('reaches sources after page twenty and forwards their exact published version', async () => {
    const second = { id: '9007199254740993', dataSourceCode: 'later-source', metadataScope: 'APP' as const, enabled: true, currentPublishedVersionId: '9007199254740994' };
    vi.spyOn(api, 'listExchangeDataSources').mockImplementation(async query => ({
      items: query.pageNo === 1 ? [] : [second], total: 21, pageNo: query.pageNo, pageSize: 20, totalPages: 2, hasNext: query.pageNo === 1 }));
    const selected = vi.fn();
    render(<ExchangeDataSourcePicker initialItems={[]} onChange={selected} />);
    fireEvent.mouseDown(screen.getByRole('combobox', { name: 'Data Source' }));
    fireEvent.click(await screen.findByRole('button', { name: '加载更多数据源' }));
    fireEvent.click(await screen.findByText('later-source / Published 9007199254740994'));
    await waitFor(() => expect(selected).toHaveBeenCalledWith(second));
    expect(api.listExchangeDataSources).toHaveBeenCalledWith(expect.objectContaining({ pageNo: 2, enabled: true }));
  });
});
