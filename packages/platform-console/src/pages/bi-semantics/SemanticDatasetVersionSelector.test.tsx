import { cleanup, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';

import { renderWithDesign } from '../../test-support/renderWithDesign';
import * as bi from '../../shared/api/biApi';
import { SemanticDatasetVersionSelector } from './SemanticDatasetVersionSelector';

afterEach(() => { cleanup(); vi.restoreAllMocks(); });

it('finds semantic datasets beyond the first page, then loads the exact selected version', async () => {
  const user = userEvent.setup();
  vi.spyOn(bi, 'listDatasets').mockImplementation(async query => ({
    items: query.keyword ? [{ datasetId: '21', code: 'late', name: '第二页目标', currentPublishedVersionId: '201', enabled: true, versionNo: '1' }] : [],
    pageNo: query.pageNo, pageSize: 50, total: query.keyword ? 1 : 51, totalPages: query.keyword ? 1 : 2, hasNext: !query.keyword
  }));
  vi.spyOn(bi, 'getDatasetVersion').mockResolvedValue({
    versionId: '201', datasetId: '21', revisionNo: 1, status: 'PUBLISHED',
    queryVersionId: '401', outputSchemaSnapshot: '[]', maxRows: 100, queryTimeoutSeconds: 15, cacheTtlSeconds: 0, versionNo: '1'
  });
  const onLoaded = vi.fn();
  renderWithDesign(<SemanticDatasetVersionSelector onLoaded={onLoaded} />);
  await screen.findByRole('button', { name: '加载更多数据集' });
  await user.type(screen.getByRole('combobox', { name: 'Dataset' }), '第二页');
  await user.click(await screen.findByText('第二页目标 (late)', { selector: '.ant-select-item-option-content' }));
  expect(bi.getDatasetVersion).toHaveBeenCalledWith('201');
  expect(onLoaded).toHaveBeenCalledWith(expect.objectContaining({ versionId: '201' }));
});
