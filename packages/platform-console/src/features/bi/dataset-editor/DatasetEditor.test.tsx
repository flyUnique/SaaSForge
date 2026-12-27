import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import { act, cleanup, fireEvent, screen, waitFor} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { BiDatasetSummary, BiDatasetVersion, BiPublishedQuery } from '../../../entities/bi/catalogTypes';
import { ApiError } from '../../../shared/api/httpClient';
import * as biApi from '../../../shared/api/biApi';
import { DatasetEditor } from './DatasetEditor';

const publishedQuery: BiPublishedQuery = {
  queryId: '301',
  queryCode: 'sales_query',
  queryVersionId: '401',
  queryVersionDigest: 'query-digest',
  dataSourceId: '501',
  dataSourceVersionId: '601',
  dataScopeResourceCode: 'reporting:sales',
  dataScopeEnforcement: 'SQL_GUARD',
  parameterSchemaSnapshot: '{"type":"object","properties":{}}',
  outputSchemaSnapshot: '[]',
  maxRows: 500,
  queryTimeoutSeconds: 15
};

const dataset: BiDatasetSummary = {
  datasetId: '101',
  code: 'sales_dataset',
  name: '销售数据集',
  enabled: false,
  versionNo: '7'
};

const draftVersion: BiDatasetVersion = {
  versionId: '201',
  datasetId: '101',
  revisionNo: 1,
  status: 'DRAFT',
  queryVersionId: '401',
  parameterSchemaSnapshot: '{"type":"object","properties":{}}',
  outputSchemaSnapshot: '[]',
  bindings: [],
  maxRows: 500,
  queryTimeoutSeconds: 15,
  cacheTtlSeconds: 60,
  versionNo: '3',
  validation: {
    valid: true,
    contentDigest: 'digest',
    issues: [],
    validatedAt: '2026-08-26T08:00:00Z'
  }
};

describe('DatasetEditor', () => {
  it('checkpoints a successful draft while retaining metadata failure and retries with separate CAS values', async () => {
    vi.spyOn(biApi, 'listPublishedQueryCatalog').mockResolvedValue([publishedQuery]);
    vi.spyOn(biApi, 'getDatasetVersion').mockResolvedValue(draftVersion);
    vi.spyOn(biApi, 'getDataset').mockResolvedValue(dataset);
    const update = vi.spyOn(biApi, 'updateDatasetDraft').mockResolvedValueOnce({ ...draftVersion, versionNo: '4' }).mockResolvedValueOnce({ ...draftVersion, versionNo: '5' });
    const metadata = vi.spyOn(biApi, 'updateDatasetMetadata').mockRejectedValueOnce(new Error('metadata CAS conflict')).mockResolvedValue(undefined);
    const onSaved = vi.fn();
    render(<DatasetEditor embedded versionId="201" onSaved={onSaved} />);
    await screen.findByDisplayValue('销售数据集');
    expect(screen.getByLabelText('编码')).toBeDisabled();
    fireEvent.change(screen.getByLabelText('名称'), { target: { value: '新名称' } });
    fireEvent.change(screen.getByLabelText('描述'), { target: { value: '新描述' } });
    fireEvent.click(screen.getByText('高级设置'));
    fireEvent.change(screen.getByLabelText('最大行数'), { target: { value: '400' } });
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('metadata CAS conflict');
    expect(onSaved).not.toHaveBeenCalled();
    expect(screen.getByLabelText('描述')).toHaveValue('新描述');
    expect(screen.getByRole('button', { name: '校验' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(onSaved).toHaveBeenCalledOnce());
    expect(update).toHaveBeenCalledOnce();
    expect(update).toHaveBeenLastCalledWith('201', expect.objectContaining({ expectedVersionNo: '3' }));
    expect(metadata).toHaveBeenLastCalledWith('101', { name: '新名称', description: '新描述', expectedVersionNo: '7' });
    expect(screen.getByRole('button', { name: '发布' })).toBeEnabled();
  });

  it('serializes save and validation from the synchronous user-action entry', async () => {
    vi.spyOn(biApi, 'listPublishedQueryCatalog').mockResolvedValue([publishedQuery]);
    vi.spyOn(biApi, 'getDatasetVersion').mockResolvedValue(draftVersion);
    vi.spyOn(biApi, 'getDataset').mockResolvedValue(dataset);
    let finish!: (version: BiDatasetVersion) => void;
    const update = vi.spyOn(biApi, 'updateDatasetDraft').mockImplementation(() => new Promise<BiDatasetVersion>(resolve => { finish = resolve; }));
    const validate = vi.spyOn(biApi, 'validateDatasetVersion');
    render(<DatasetEditor embedded versionId="201" />);
    await screen.findByDisplayValue('销售数据集');
    fireEvent.click(screen.getByText('高级设置'));
    fireEvent.change(screen.getByLabelText('最大行数'), { target: { value: '400' } });
    // AntD keeps its loading click guard until its effect settles after the data render.
    await waitFor(() => expect(screen.getByRole('button', { name: '保存草稿' })).not.toHaveClass('ant-btn-loading'));
    act(() => {
      fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
      fireEvent.click(screen.getByRole('button', { name: '校验' }));
    });
    await waitFor(() => expect(update).toHaveBeenCalledOnce());
    expect(validate).not.toHaveBeenCalled();
    expect(screen.getByRole('button', { name: '校验' })).toBeDisabled();
    await act(async () => finish({ ...draftVersion, versionNo: '4' }));
  });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
  });

  it('publishes with the dataset resource version number', async () => {
    const user = userEvent.setup();
    const publishDatasetVersion = vi.spyOn(biApi, 'publishDatasetVersion').mockResolvedValue({
      ...draftVersion,
      status: 'PUBLISHED',
      versionNo: '4'
    });
    vi.spyOn(biApi, 'listPublishedQueryCatalog').mockResolvedValue([publishedQuery]);
    vi.spyOn(biApi, 'getDatasetVersion').mockResolvedValue(draftVersion);
    vi.spyOn(biApi, 'getDataset').mockResolvedValue(dataset);

    render(<DatasetEditor embedded versionId="201" />);

    await screen.findByDisplayValue('销售数据集');
    await user.click(screen.getByRole('button', { name: '发布' }));

    expect(publishDatasetVersion).toHaveBeenCalledWith('201', {
      expectedVersionNo: '3',
      expectedDatasetVersionNo: '7'
    });
  });

  it('shows publish failures instead of leaving the action silent', async () => {
    const user = userEvent.setup();
    vi.spyOn(biApi, 'listPublishedQueryCatalog').mockResolvedValue([publishedQuery]);
    vi.spyOn(biApi, 'getDatasetVersion').mockResolvedValue(draftVersion);
    vi.spyOn(biApi, 'getDataset').mockResolvedValue(dataset);
    vi.spyOn(biApi, 'publishDatasetVersion').mockRejectedValue(new ApiError(
      'validation',
      'BI version conflict',
      409,
      'BI_VERSION_CONFLICT'
    ));

    render(<DatasetEditor embedded versionId="201" />);

    await screen.findByDisplayValue('销售数据集');
    await user.click(screen.getByRole('button', { name: '发布' }));

    expect(await screen.findByText('版本已变化，请重新加载后再操作')).toBeInTheDocument();
  });

  it('publishes with the refreshed draft version after validation', async () => {
    const user = userEvent.setup();
    const refreshedVersion: BiDatasetVersion = {
      ...draftVersion,
      versionNo: '4',
      validation: {
        valid: true,
        contentDigest: 'validated-digest',
        issues: [],
        validatedAt: '2026-08-26T08:10:00Z'
      }
    };
    const getDatasetVersion = vi.spyOn(biApi, 'getDatasetVersion')
      .mockResolvedValueOnce(draftVersion)
      .mockResolvedValueOnce(refreshedVersion);
    const publishDatasetVersion = vi.spyOn(biApi, 'publishDatasetVersion').mockResolvedValue({
      ...refreshedVersion,
      status: 'PUBLISHED',
      versionNo: '5'
    });
    vi.spyOn(biApi, 'listPublishedQueryCatalog').mockResolvedValue([publishedQuery]);
    vi.spyOn(biApi, 'getDataset').mockResolvedValue(dataset);
    vi.spyOn(biApi, 'validateDatasetVersion').mockResolvedValue(refreshedVersion.validation!);

    render(<DatasetEditor embedded versionId="201" />);

    await screen.findByDisplayValue('销售数据集');
    await user.click(screen.getByRole('button', { name: '校验' }));
    await waitFor(() => expect(getDatasetVersion).toHaveBeenCalledTimes(2));
    await user.click(screen.getByRole('button', { name: '发布' }));

    expect(publishDatasetVersion).toHaveBeenCalledWith('201', {
      expectedVersionNo: '4',
      expectedDatasetVersionNo: '7'
    });
  });

  it('explains missing published Queries without redirecting or saving', async () => {
    vi.spyOn(biApi, 'listPublishedQueryCatalog').mockResolvedValue([]);
    const updateDraft = vi.spyOn(biApi, 'updateDatasetDraft');

    render(<DatasetEditor embedded />);

    expect(await screen.findByText('还没有可用的已发布查询')).toBeVisible();
    expect(screen.queryByRole('link', { name: '去配置 Query / Data Source' })).not.toBeInTheDocument();
    expect(updateDraft).not.toHaveBeenCalled();
    expect(screen.getByText('参数绑定')).toBeVisible();
    expect(screen.queryByRole('navigation', { name: /步骤/ })).not.toBeInTheDocument();
  });

  it('invalidates a preview and its size warning on filter edits without modifying the published definition', async () => {
    const user = userEvent.setup();
    const parameterSchemaSnapshot = '{"type":"object","properties":{"region":{"type":"string"}}}';
    vi.spyOn(biApi, 'listPublishedQueryCatalog').mockResolvedValue([{ ...publishedQuery, parameterSchemaSnapshot }]);
    vi.spyOn(biApi, 'getDatasetVersion').mockResolvedValue({
      ...draftVersion, status: 'PUBLISHED', parameterSchemaSnapshot,
      bindings: [{ name: 'region', type: 'VIEWER_FILTER', viewerFilterKey: 'area', required: false, value: null }]
    });
    vi.spyOn(biApi, 'getDataset').mockResolvedValue(dataset);
    const run = vi.spyOn(biApi, 'previewPublishedDatasetVersion')
      .mockRejectedValueOnce(new ApiError('server', 'BI result is too large', 400, 'BI_RESULT_TOO_LARGE'))
      .mockResolvedValue({ columns: [], rows: [], refreshedAt: '2026-10-01T00:00:00Z' });
    render(<DatasetEditor embedded versionId="201" />);
    const filter = await screen.findByLabelText('region 预览值');
    const preview = screen.getByRole('button', { name: '预览' });
    await user.click(preview);
    expect(await screen.findByText(/查询结果超过最大行数/)).toBeInTheDocument();
    fireEvent.change(filter, { target: { value: '华北' } });
    expect(screen.queryByText(/查询结果超过最大行数/)).toBeNull();
    await user.click(preview);
    expect(await screen.findByText('预览成功，没有返回数据')).toBeInTheDocument();
    fireEvent.change(filter, { target: { value: '华东' } });
    expect(screen.queryByText('预览成功，没有返回数据')).toBeNull();
    expect(preview).toBeEnabled();
    expect(run).toHaveBeenCalledTimes(2);
  });

  it.each([true, false])('previews an immutable published version only with its native dataset-write capability (%s)', async canWrite => {
    const user = userEvent.setup();
    const published = vi.spyOn(biApi, 'previewPublishedDatasetVersion').mockResolvedValue({ columns: [], rows: [], refreshedAt: '2026-10-01T00:00:00Z' });
    const draft = vi.spyOn(biApi, 'previewDatasetVersion');
    vi.spyOn(biApi, 'listPublishedQueryCatalog').mockResolvedValue([publishedQuery]);
    vi.spyOn(biApi, 'getDatasetVersion').mockResolvedValue({ ...draftVersion, status: 'PUBLISHED' });
    vi.spyOn(biApi, 'getDataset').mockResolvedValue(dataset);
    render(<DatasetEditor embedded versionId="201" permissions={{ canRead: true, canWrite, canPublish: false }} />);
    await screen.findByDisplayValue('销售数据集');
    await waitFor(() => expect(screen.getByRole('button', { name: '保存信息' })).not.toHaveClass('ant-btn-loading'));
    const button = screen.getByRole('button', { name: '预览' });
    if (canWrite) expect(button).toBeEnabled(); else expect(button).toBeDisabled();
    await user.click(button);
    if (canWrite) {
      expect(published).toHaveBeenCalledWith('201', { viewerFilterValues: {} });
      expect(await screen.findByText('预览成功，没有返回数据')).toBeInTheDocument();
    }
    else expect(published).not.toHaveBeenCalled();
    expect(draft).not.toHaveBeenCalled();
  });

  it('shows the exact stored Query pin and columns when its archived publication is absent from the current catalog', async () => {
    const historicalQueryId = '9007199254740993';
    const stored: BiDatasetVersion = { ...draftVersion, status: 'ARCHIVED', queryVersionId: historicalQueryId,
      parameterSchemaSnapshot: '{"type":"object","properties":{"region":{"type":"string"}},"required":["region"]}',
      outputSchemaSnapshot: '[{"name":"historical_amount","type":"DECIMAL","sensitive":false}]',
      bindings: [{ name: 'region', type: 'VIEWER_FILTER', viewerFilterKey: 'selected_region', value: 'HK', required: true }] };
    vi.spyOn(biApi, 'listPublishedQueryCatalog').mockResolvedValue([{ ...publishedQuery, queryVersionId: '901', queryCode: 'new_current', outputSchemaSnapshot: '[{"name":"new_amount","type":"DECIMAL","sensitive":false}]' }]);
    const load = vi.spyOn(biApi, 'getDatasetVersion').mockResolvedValue(stored);
    const root = vi.spyOn(biApi, 'getDataset').mockResolvedValue({ ...dataset, enabled: true, currentPublishedVersionId: '902' });
    const preview = vi.spyOn(biApi, 'previewPublishedDatasetVersion').mockResolvedValue({ columns: ['historical_amount'], rows: [{ values: { historical_amount: { type: 'DECIMAL', value: '12.30' } } }], refreshedAt: '2026-11-08 23:00:00' });
    render(<DatasetEditor embedded versionId="201" />);
    await screen.findByDisplayValue('销售数据集');
    expect(screen.getByText('historical_amount')).toBeInTheDocument();
    expect(screen.getByText(/当前查询版本 ID/)).toHaveTextContent(historicalQueryId);
    await userEvent.setup().click(screen.getByRole('button', { name: '预览' }));
    expect(preview).toHaveBeenCalledWith('201', { viewerFilterValues: { selected_region: { type: 'STRING', value: 'HK' } } });
    expect(await screen.findByText('12.30')).toBeInTheDocument();
    expect(load).toHaveBeenCalledOnce();
    expect(root).toHaveBeenCalledOnce();
  });

  it('uses the new Query columns after selection and does not restore stored columns after clearing it', async () => {
    vi.spyOn(biApi, 'listPublishedQueryCatalog').mockResolvedValue([{ ...publishedQuery, queryVersionId: '901', queryCode: 'new_current', outputSchemaSnapshot: '[{"name":"new_amount","type":"DECIMAL","sensitive":false}]' }]);
    vi.spyOn(biApi, 'getDatasetVersion').mockResolvedValue({ ...draftVersion, queryVersionId: '9007199254740993', outputSchemaSnapshot: '[{"name":"historical_amount","type":"DECIMAL","sensitive":false}]' });
    vi.spyOn(biApi, 'getDataset').mockResolvedValue(dataset);
    render(<DatasetEditor embedded versionId="201" />);
    await screen.findByDisplayValue('销售数据集');
    expect(screen.getByText('historical_amount')).toBeInTheDocument();
    const user = userEvent.setup();
    const query = screen.getByRole('combobox', { name: '已发布查询' });
    await user.click(query);
    await user.click(await screen.findByText('new_current', { selector: '.ant-select-item-option-content' }));
    expect(screen.getByText('new_amount')).toBeInTheDocument();
    expect(screen.queryByText('historical_amount')).not.toBeInTheDocument();
    await user.click(query.closest('.ant-select')!.querySelector('.ant-select-clear')!);
    expect(screen.queryByText('new_amount')).not.toBeInTheDocument();
    expect(screen.queryByText('historical_amount')).not.toBeInTheDocument();
    expect(screen.queryByText(/当前查询版本 ID/)).not.toBeInTheDocument();
  });

  it('shows binding errors directly beside editable bindings', async () => {
    vi.spyOn(biApi, 'listPublishedQueryCatalog').mockResolvedValue([publishedQuery]);
    vi.spyOn(biApi, 'getDatasetVersion').mockResolvedValue({
      ...draftVersion,
      validation: {
        valid: false,
        contentDigest: 'invalid-digest',
        issues: [{ code: 'INVALID_BINDING', message: '参数必须绑定', path: 'bindings[0].name' }],
        validatedAt: '2026-08-26T08:10:00Z'
      }
    });
    vi.spyOn(biApi, 'getDataset').mockResolvedValue(dataset);

    render(<DatasetEditor embedded versionId="201" />);

    await screen.findByDisplayValue('销售数据集');
    expect(screen.getByText('参数必须绑定')).toBeVisible();
    expect(screen.getByRole('button', { name: '发布' })).toBeDisabled();
    expect(screen.queryByRole('button', { name: '修复参数绑定' })).not.toBeInTheDocument();
    expect(screen.getByText('当前查询版本 ID')).toBeInTheDocument();
  });
});
