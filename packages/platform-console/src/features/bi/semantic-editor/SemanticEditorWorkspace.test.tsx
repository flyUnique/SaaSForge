import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { BiDatasetVersion } from '../../../entities/bi/catalogTypes';
import * as biApi from '../../../shared/api/biApi';
import { DimensionEditor } from './DimensionEditor';
import { MetricEditor } from './MetricEditor';

const datasetVersion: BiDatasetVersion = {
  versionId: '201', datasetId: '101', revisionNo: 2, status: 'PUBLISHED', queryVersionId: '401',
  parameterSchemaSnapshot: '{"type":"object","properties":{}}',
  outputSchemaSnapshot: '[{"name":"amount","type":"DECIMAL","sensitive":false}]',
  bindings: [], maxRows: 500, queryTimeoutSeconds: 15, cacheTtlSeconds: 60, versionNo: '3'
};
const permissions = { canRead: true, canWrite: true, canPublish: true };

describe('semantic editor workspace', () => {
  afterEach(() => { cleanup(); vi.restoreAllMocks(); });

  it.each(['Metric', 'Dimension'] as const)('retains %s input after create failure and locks save/publish with original versions', async (kind) => {
    const Component = kind === 'Metric' ? MetricEditor : DimensionEditor;
    const create = vi.spyOn(biApi, kind === 'Metric' ? 'createMetric' : 'createDimension');
    const update = vi.spyOn(biApi, kind === 'Metric' ? 'updateMetricDraft' : 'updateDimensionDraft');
    const publish = vi.spyOn(biApi, kind === 'Metric' ? 'publishMetricVersion' : 'publishDimensionVersion');
    create.mockRejectedValueOnce(new Error('保存失败：服务暂不可用'));
    const saved = { versionId: '9007199254740993', [kind === 'Metric' ? 'metricId' : 'dimensionId']: '901', versionNo: '27', status: 'DRAFT', validation: { valid: true, issues: [] } } as never;
    vi.spyOn(biApi, kind === 'Metric' ? 'getMetric' : 'getDimension').mockResolvedValue({ name: '保留草稿名', versionNo: '8' } as never);
    create.mockResolvedValueOnce(saved);
    let rejectPublish!: (error: Error) => void;
    publish.mockImplementation(() => new Promise<never>((_, reject) => { rejectPublish = reject; }));
    render(<Component embedded datasetVersion={datasetVersion} permissions={permissions} />);
    fireEvent.change(screen.getByLabelText('编码'), { target: { value: 'AMOUNT' } });
    fireEvent.change(screen.getByLabelText('名称'), { target: { value: '保留草稿名' } });
    const user = userEvent.setup();
    await user.click(screen.getByRole('combobox', { name: '来源列' }));
    await user.click(await screen.findByText('amount', { selector: '.ant-select-item-option-content' }));
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('保存失败');
    expect(screen.getByLabelText('名称')).toHaveValue('保留草稿名');
    fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
    await waitFor(() => expect(create).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(screen.getByRole('button', { name: '发布' })).toBeEnabled());
    const button = screen.getByRole('button', { name: '发布' });
    act(() => { fireEvent.click(button); fireEvent.click(button); fireEvent.click(screen.getByRole('button', { name: '保存草稿' })); });
    await waitFor(() => expect(publish).toHaveBeenCalledOnce());
    expect(update).not.toHaveBeenCalled();
    expect(screen.getByLabelText('名称')).toBeDisabled();
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeDisabled();
    expect(publish).toHaveBeenCalledWith('9007199254740993', { expectedVersionNo: '27', [kind === 'Metric' ? 'expectedMetricVersionNo' : 'expectedDimensionVersionNo']: '8' });
    await act(async () => rejectPublish(new Error('发布失败：版本冲突')));
    expect(screen.getByRole('alert')).toHaveTextContent('发布失败');
    expect(screen.getByLabelText('名称')).toHaveValue('保留草稿名');
    expect(screen.getByRole('button', { name: '保存草稿' })).toBeEnabled();
  });

  it('shows dimension fields directly without creating a draft', async () => {
    const create = vi.spyOn(biApi, 'createDimension');
    render(<DimensionEditor embedded datasetVersion={datasetVersion} permissions={permissions} />);

    expect(screen.getByText('数据集版本 ID 201')).toBeInTheDocument();
    expect(screen.getByRole('combobox', { name: '来源列' })).toBeVisible();
    expect(screen.queryByRole('navigation', { name: /步骤/ })).not.toBeInTheDocument();
    expect(create).not.toHaveBeenCalled();
  });

  it('shows metric fields and validation directly without creating a draft', async () => {
    const create = vi.spyOn(biApi, 'createMetric');
    render(<MetricEditor embedded datasetVersion={datasetVersion} permissions={permissions} />);

    expect(screen.getByText('尚未校验')).toBeVisible();
    expect(screen.getByText('数据集版本 ID 201')).toBeInTheDocument();
    expect(create).not.toHaveBeenCalled();
  });
});
