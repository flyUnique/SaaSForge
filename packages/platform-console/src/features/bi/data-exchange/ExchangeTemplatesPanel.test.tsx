import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import * as api from '../../../shared/api/exchangeTemplateApi';
import { ExchangeTemplatesPanel } from './ExchangeTemplatesPanel';

vi.mock('../../permissions/usePermission', () => ({ usePermission: () => true }));
vi.mock('../../metadata-change/MetadataVersionsAction', () => ({ MetadataVersionsAction: () => null }));
vi.mock('../../../shared/api/exchangeTemplateApi', () => ({
  exchangeMetadataScope: () => 'TENANT', listExchangeTemplates: vi.fn(), createExchangeTemplate: vi.fn(),
  listExchangeTemplateVersions: vi.fn(), getExchangeTemplateVersion: vi.fn(), createExchangeTemplateVersion: vi.fn(),
  updateExchangeTemplateDraft: vi.fn(), validateExchangeTemplateVersion: vi.fn(), uploadExchangeTemplateWorkbook: vi.fn(),
  submitExchangeTemplateVersion: vi.fn(), approveExchangeTemplateVersion: vi.fn(), rejectExchangeTemplateVersion: vi.fn(),
  archiveExchangeTemplateVersion: vi.fn(), setExchangeTemplateEnabled: vi.fn(), listExchangeImportHandlers: vi.fn()
}));
vi.mock('../../../shared/api/dataExchangeApi', () => ({ listExchangeQueries: vi.fn().mockResolvedValue({ items: [] }) }));
const template: api.ExchangeTemplate = { id: '9007199254740993', templateCode: 'generic_export', direction: 'EXPORT', metadataScope: 'TENANT', tenantId: '8', enabled: true };
beforeEach(() => {
  vi.clearAllMocks();
  vi.mocked(api.listExchangeTemplates).mockResolvedValue({ items: [template], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
  vi.mocked(api.listExchangeTemplateVersions).mockResolvedValue({ items: [], total: 0, pageNo: 1, pageSize: 10, totalPages: 0, hasNext: false });
  vi.mocked(api.listExchangeImportHandlers).mockResolvedValue([]);
});

describe('exchange template lifecycle', () => {
  it('retains a failed create draft and locks duplicate submissions before any response', async () => {
    let reject!: (reason: Error) => void;
    vi.mocked(api.createExchangeTemplate).mockReturnValue(new Promise((_resolve, failure) => { reject = failure; }));
    render(<ExchangeTemplatesPanel />);
    fireEvent.click(await screen.findByRole('button', { name: '新增模板' }));
    fireEvent.change(screen.getByLabelText('模板编码'), { target: { value: 'new_export' } });
    const save = screen.getByRole('button', { name: '创建模板' });
    act(() => { fireEvent.click(save); fireEvent.click(save); });
    await waitFor(() => expect(api.createExchangeTemplate).toHaveBeenCalledTimes(1));
    await act(async () => { reject(new Error('duplicate code')); });
    expect(await screen.findByText('duplicate code')).toBeInTheDocument();
    expect(screen.getByLabelText('模板编码')).toHaveValue('new_export');
  });

  it('opens real version management and explains an empty import-handler registry', async () => {
    vi.mocked(api.listExchangeTemplates).mockResolvedValue({ items: [{ ...template, direction: 'IMPORT' }], total: 1, pageNo: 1, pageSize: 20, totalPages: 1, hasNext: false });
    render(<ExchangeTemplatesPanel />);
    fireEvent.click(await screen.findByRole('button', { name: '管理模板 generic_export' }));
    fireEvent.click(await screen.findByRole('button', { name: '新建版本' }));
    expect(await screen.findByText('当前服务未注册导入处理器，请由接入模块提供后再创建导入版本。')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '创建版本草稿' })).toBeDisabled();
    expect(api.createExchangeTemplateVersion).not.toHaveBeenCalled();
  });

  it('retains the published version and confirmation when archiving fails', async () => {
    const published: api.ExchangeTemplateVersion = {
      versionId: '101', resourceId: template.id, versionNo: 2, source: 'ONLINE', status: 'PUBLISHED',
      contentDigest: 'published-digest', processingMode: 'DIRECT_WRITE', definition: {}, maxRows: 1000, timeoutSeconds: 60
    };
    vi.mocked(api.listExchangeTemplateVersions).mockResolvedValue({ items: [published], total: 1, pageNo: 1, pageSize: 10, totalPages: 1, hasNext: false });
    vi.mocked(api.archiveExchangeTemplateVersion).mockRejectedValueOnce(new Error('版本仍被引用'));
    render(<ExchangeTemplatesPanel />);
    fireEvent.click(await screen.findByRole('button', { name: '管理模板 generic_export' }));
    fireEvent.click(await screen.findByRole('button', { name: '查看版本 2' }));
    fireEvent.click(await screen.findByRole('tab', { name: '校验与发布' }));
    fireEvent.click(await screen.findByRole('button', { name: '归档版本' }));
    const confirmation = await screen.findByRole('dialog', { name: '归档模板“generic_export”的版本 2？' });
    fireEvent.click(within(confirmation).getByRole('button', { name: '归档版本' }));
    expect(await within(confirmation).findByRole('alert')).toHaveTextContent('版本仍被引用');
    expect(api.archiveExchangeTemplateVersion).toHaveBeenCalledWith('101');
    expect(api.listExchangeTemplateVersions).toHaveBeenCalledOnce();
    expect(screen.getByRole('heading', { name: '版本 2' })).toBeInTheDocument();
  });
});
