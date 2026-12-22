import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../../shared/api/httpClient';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import type { StorageTargetList, StorageTargetRevision } from '../../shared/api/platformStorageTargetApi';
import { PlatformStorageTargetSettings } from './PlatformStorageTargetSettings';

const api = vi.hoisted(() => ({ list: vi.fn(), register: vi.fn(), bind: vi.fn(), select: vi.fn(), unbind: vi.fn() }));
vi.mock('../../shared/api/platformStorageTargetApi', () => ({
  listPlatformStorageTargets: api.list, registerPlatformStorageTarget: api.register, bindPlatformStorageTarget: api.bind,
  selectPlatformStorageTarget: api.select, unbindPlatformStorageTarget: api.unbind
}));
vi.mock('./CredentialSelect', () => ({
  CredentialSelect: ({ label, scope, kinds, cloudVendor, onChange }: {
    label: string;
    scope: string;
    kinds: string[];
    cloudVendor?: string;
    onChange: (value: string) => void;
  }) => <button onClick={() => onChange('9007199254740995')}>{label} · {scope} · {kinds[0]} · {cloudVendor}</button>
}));

const target: StorageTargetRevision = {
  revisionId: '9007199254740996', provider: 'COS', bucket: 'asset-100000', endpoint: 'https://cos.example.test',
  region: 'ap-guangzhou', boundedReadRegion: undefined, canBind: true, binding: undefined, unbindBlockedBy: undefined
};
const pending: StorageTargetList = {
  selectionVersion: '0', currentRevisionId: undefined, revisions: [target], canBind: true, canRegister: true
};
const prepared: StorageTargetRevision = {
  ...target, canBind: false,
  binding: { id: '9007199254740997', credentialId: '9007199254740995', version: '0', materialVersion: '2' }
};

describe('platform storage targets', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    api.list.mockResolvedValue(pending);
  });

  it('binds a fixed Tencent credential through the platform selector before explicit selection', async () => {
    api.bind.mockResolvedValue(undefined);
    api.select.mockResolvedValue(undefined);
    renderWithDesign(<PlatformStorageTargetSettings />);
    expect(await screen.findByText('尚未选择当前存储目标')).toBeVisible();
    expect(screen.queryByRole('button', { name: '绑定凭据' })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: /^配置修订 · 腾讯云 COS/ }));
    fireEvent.click(await screen.findByRole('button', { name: /凭据 · platform · CLOUD_ACCESS_KEY · TENCENT/ }));
    const bound = { ...pending, revisions: [prepared] };
    api.list.mockResolvedValue(bound);
    fireEvent.click(screen.getByRole('button', { name: '绑定凭据' }));
    await waitFor(() => expect(api.bind).toHaveBeenCalledWith(target.revisionId, '9007199254740995'));
    expect(api.select).not.toHaveBeenCalled();
    fireEvent.click(await screen.findByRole('button', { name: '选择当前修订' }));
    fireEvent.click(await screen.findByRole('button', { name: '确认选择' }));
    await waitFor(() => expect(api.select).toHaveBeenCalledWith(bound, prepared));
  });

  it('keeps rejected registration values editable and allows correcting them without reloading', async () => {
    api.register.mockRejectedValueOnce(new ApiError('validation', 'invalid', 400, 'FILE_STORAGE_TARGET_COORDINATES_INVALID'))
      .mockResolvedValueOnce(undefined);
    renderWithDesign(<PlatformStorageTargetSettings />);
    expect(screen.queryByRole('textbox', { name: '存储桶' })).not.toBeInTheDocument();
    fireEvent.click(await screen.findByRole('button', { name: '登记存储修订' }));
    const dialog = await screen.findByRole('dialog', { name: '登记存储修订' });
    fireEvent.change(await screen.findByRole('textbox', { name: '存储桶' }), { target: { value: 'owned-bucket' } });
    const endpoint = screen.getByRole('textbox', { name: '存储端点' });
    fireEvent.change(endpoint, { target: { value: 'https://storage.example.test/path' } });
    fireEvent.change(screen.getByRole('textbox', { name: 'SDK 区域' }), { target: { value: 'ap-test' } });
    fireEvent.change(await screen.findByRole('textbox', { name: 'MinIO 有界读签名区域' }), { target: { value: 'read-test' } });
    const submit = within(dialog).getByRole('button', { name: /^登\s*记$/ });
    fireEvent.click(submit);
    expect(await within(dialog).findByText('存储目标参数无效，请核对后重试')).toBeVisible();
    expect(endpoint).toBeEnabled();
    expect(endpoint).toHaveValue('https://storage.example.test/path');
    fireEvent.change(endpoint, { target: { value: 'https://storage.example.test' } });
    fireEvent.click(submit);
    await waitFor(() => expect(api.register).toHaveBeenLastCalledWith(expect.objectContaining({ endpoint: 'https://storage.example.test' })));
  });

  it('distinguishes an inactive binding from an outdated selection snapshot', async () => {
    api.list.mockResolvedValue({ ...pending, revisions: [prepared] });
    api.select.mockRejectedValueOnce(new ApiError('validation', 'inactive', 409, 'FILE_STORAGE_BINDING_INACTIVE'))
      .mockRejectedValueOnce(new ApiError('validation', 'stale', 409, 'FILE_STORAGE_SELECTION_CONFLICT'));
    renderWithDesign(<PlatformStorageTargetSettings />);
    fireEvent.click(await screen.findByRole('button', { name: /^配置修订 · 腾讯云 COS/ }));
    fireEvent.click(await screen.findByRole('button', { name: '选择当前修订' }));
    fireEvent.click(await screen.findByRole('button', { name: '确认选择' }));
    expect(await screen.findByText('此修订绑定的凭据不可用，请核对凭据状态')).toBeVisible();
    expect(screen.getByRole('button', { name: '登记存储修订' })).toBeEnabled();
    expect(screen.queryByRole('button', { name: '重新加载' })).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: '选择当前修订' }));
    fireEvent.click(await screen.findByRole('button', { name: '确认选择' }));
    expect(await screen.findByText('当前选择或原始库存已变化，请重新加载后核对')).toBeVisible();
    expect(screen.getByRole('button', { name: '重新加载' })).toBeEnabled();
    expect(screen.getByRole('button', { name: '登记存储修订' })).toBeEnabled();
  });

  it('keeps unsaved registration values until discard is explicitly confirmed', async () => {
    renderWithDesign(<PlatformStorageTargetSettings />);
    fireEvent.click(await screen.findByRole('button', { name: '登记存储修订' }));
    const dialog = await screen.findByRole('dialog', { name: '登记存储修订' });
    fireEvent.change(within(dialog).getByRole('textbox', { name: '存储桶' }), { target: { value: 'draft-bucket' } });
    fireEvent.click(within(dialog).getByRole('button', { name: /^取\s*消$/ }));
    fireEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(within(dialog).getByRole('textbox', { name: '存储桶' })).toHaveValue('draft-bucket');
    expect(api.register).not.toHaveBeenCalled();
  });

  it('keeps current and original inventory pins out of the unbind controls', async () => {
    const selected: StorageTargetRevision = { ...prepared, unbindBlockedBy: 'CURRENT' };
    const pinned: StorageTargetRevision = { ...prepared, revisionId: '9007199254740998', unbindBlockedBy: 'ORIGINAL_INVENTORY' };
    api.list.mockResolvedValue({ ...pending, selectionVersion: '3', currentRevisionId: selected.revisionId, revisions: [selected, pinned] });
    renderWithDesign(<PlatformStorageTargetSettings />);
    const settings = await screen.findByRole('region', { name: '对象存储目标' });
    expect(await within(settings).findByText(/当前选择/)).toBeVisible();
    expect(within(settings).getByText('原始对象或写入义务仍引用此修订')).toBeVisible();
    expect(within(settings).queryByRole('button', { name: '解除凭据绑定' })).not.toBeInTheDocument();
  });
});
