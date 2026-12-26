import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { NotificationFileCodePicker } from './NotificationFileCodePicker';
import type { FileAsset } from '../../shared/api/fileApi';

const api = vi.hoisted(() => ({ createFileAccessUrl: vi.fn(), directUploadFile: vi.fn(), getFileByCode: vi.fn(), listFilesByBizRef: vi.fn() }));
vi.mock('../../shared/api/fileApi', () => api);
const props = { bizType: 'NOTIFICATION', bizId: '123', bizRole: 'ATTACHMENT', filePurpose: 'ATTACHMENT', uploadLabel: '上传附件', selectLabel: '选择附件', manualLabel: '附件编码' };
const file: FileAsset = { fileCode: 'file-A', originalFilename: '说明.pdf', contentType: 'application/pdf', sizeBytes: 12, uploadMode: 'DIRECT', status: 'AVAILABLE', sensitivityLevel: 'INTERNAL', createdAt: '', updatedAt: '' };

describe('NotificationFileCodePicker interaction', () => {
  beforeEach(() => { vi.resetAllMocks(); api.listFilesByBizRef.mockResolvedValue([]); });
  afterEach(cleanup);

  it('keeps the protocol file input out of the tab order', () => {
    renderWithDesign(<NotificationFileCodePicker {...props} />);
    expect(screen.getByLabelText('上传附件文件选择')).toHaveAttribute('tabindex', '-1');
    expect(screen.getByRole('button', { name: '上传附件' })).toBeEnabled();
  });

  it('shows a retryable error inside the dialog instead of an empty collection', async () => {
    api.listFilesByBizRef.mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce([file]);
    const user = userEvent.setup();
    renderWithDesign(<NotificationFileCodePicker {...props} />);
    await user.click(screen.getByRole('button', { name: '选择附件' }));
    const dialog = await screen.findByRole('dialog');
    expect(await within(dialog).findByText('文件列表加载失败')).toBeInTheDocument();
    expect(within(dialog).queryByText('暂无已绑定文件')).not.toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: '重试' }));
    expect(await within(dialog).findByText('说明.pdf')).toBeInTheDocument();
  });

  it('uses Enter for lookup only and clears an old error when the code changes', async () => {
    const submit = vi.fn();
    const user = userEvent.setup();
    api.getFileByCode.mockRejectedValueOnce(new Error('missing')).mockResolvedValueOnce(file);
    renderWithDesign(<form onSubmit={event => { event.preventDefault(); submit(); }}>
      <NotificationFileCodePicker {...props} />
      <button type="submit">保存设置</button>
    </form>);
    const field = screen.getByRole('searchbox', { name: '附件编码' });
    await user.type(field, 'missing{Enter}');
    expect(await screen.findByText('文件编码不存在或无权访问')).toBeVisible();
    await user.clear(field);
    await user.type(field, 'file-A{Enter}');
    expect(await screen.findByText('说明.pdf')).toBeVisible();
    expect(screen.queryByText('文件编码不存在或无权访问')).not.toBeInTheDocument();
    expect(submit).not.toHaveBeenCalled();
  });

  it('discards a file lookup when the user has typed a different reference', async () => {
    let resolve!: (value: FileAsset) => void;
    api.getFileByCode.mockImplementation(() => new Promise<FileAsset>((done) => { resolve = done; }));
    const onChange = vi.fn();
    const user = userEvent.setup();
    renderWithDesign(<NotificationFileCodePicker {...props} onChange={onChange} />);
    const input = screen.getByRole('searchbox', { name: '附件编码' });
    await user.type(input, 'file-A{Enter}');
    await waitFor(() => expect(api.getFileByCode).toHaveBeenCalledWith('file-A'));
    await user.clear(input);
    await user.type(input, 'file-B');
    await act(async () => resolve(file));
    expect(input).toHaveValue('file-B');
    expect(onChange).not.toHaveBeenCalledWith({ fileCode: 'file-A', file });
  });

  it('does not let a pending lookup replace a later local attachment choice', async () => {
    let resolve!: (value: FileAsset) => void;
    api.getFileByCode.mockImplementation(() => new Promise<FileAsset>((done) => { resolve = done; }));
    const onChange = vi.fn();
    const user = userEvent.setup();
    renderWithDesign(<NotificationFileCodePicker {...props} bizId={undefined} onChange={onChange} />);
    await user.type(screen.getByRole('searchbox', { name: '附件编码' }), 'file-A{Enter}');
    await waitFor(() => expect(api.getFileByCode).toHaveBeenCalledOnce());
    const selected = new File(['new'], '新附件.pdf', { type: 'application/pdf' });
    fireEvent.change(screen.getByLabelText('上传附件文件选择'), { target: { files: [selected] } });
    await act(async () => resolve(file));
    expect(onChange).toHaveBeenLastCalledWith({ pendingFile: selected });
    expect(onChange).not.toHaveBeenCalledWith({ fileCode: 'file-A', file });
  });

  it('closes an existing selection dialog when its owner becomes disabled', async () => {
    api.listFilesByBizRef.mockResolvedValue([file]);
    const onChange = vi.fn();
    const user = userEvent.setup();
    const view = renderWithDesign(<NotificationFileCodePicker {...props} onChange={onChange} />);
    await user.click(screen.getByRole('button', { name: '选择附件' }));
    await screen.findByText('说明.pdf');
    view.rerender(<NotificationFileCodePicker {...props} disabled onChange={onChange} />);
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(onChange).not.toHaveBeenCalled();
  });

  it('locks duplicate upload events and discards the response after the reference changes', async () => {
    let resolve!: (value: FileAsset) => void;
    api.directUploadFile.mockImplementation(() => new Promise<FileAsset>((done) => { resolve = done; }));
    const onChange = vi.fn();
    const view = renderWithDesign(<NotificationFileCodePicker {...props} onChange={onChange} />);
    const input = screen.getByLabelText('上传附件文件选择');
    const selected = new File(['content'], '说明.pdf', { type: 'application/pdf' });
    fireEvent.change(input, { target: { files: [selected] } });
    fireEvent.change(input, { target: { files: [selected] } });
    await waitFor(() => expect(api.directUploadFile).toHaveBeenCalledTimes(1));
    view.rerender(<NotificationFileCodePicker {...props} bizId="456" onChange={onChange} />);
    await act(async () => resolve(file));
    expect(onChange).not.toHaveBeenCalled();
  });
});
