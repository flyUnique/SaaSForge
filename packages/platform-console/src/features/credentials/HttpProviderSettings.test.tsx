import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import type { HttpProviderSelection } from '../../shared/api/httpProviderCredentialApi';
import { ApiError } from '../../shared/api/httpClient';
import { HttpProviderSettings } from './HttpProviderSettings';

const api = vi.hoisted(() => ({
  list: vi.fn(), register: vi.fn(), revise: vi.fn(), bind: vi.fn(), unbind: vi.fn(),
  canManage: true
}));

vi.mock('../../shared/api/httpProviderCredentialApi', () => ({
  listHttpProviders: api.list, registerHttpProvider: api.register, reviseHttpProvider: api.revise,
  bindHttpProvider: api.bind, unbindHttpProvider: api.unbind
}));
vi.mock('../permissions/usePermission', () => ({ usePermission: () => api.canManage }));
vi.mock('./CredentialSelect', () => ({
  CredentialSelect: ({ label, scope, kinds, onChange }: {
    label: string;
    scope: string;
    kinds: string[];
    onChange: (value: string) => void;
  }) => <button type="button" onClick={() => onChange('9007199254740999')}>{label} · {scope} · {kinds[0]}</button>
}));

const provider: HttpProviderSelection = {
  id: '9007199254740998', revision: '1', ownerScope: 'APP', protocol: 'CUSTOM_OCR', providerCode: 'custom-http',
  endpoint: 'https://ocr.example.test/recognize', scheme: 'BEARER', canChange: true,
  credentialId: undefined, bindingId: undefined, bindingVersion: undefined
};

describe('HTTP provider credentials', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    api.canManage = true;
    api.list.mockResolvedValue([provider]);
  });

  it('uses the owning App selector and retains lossless provider and binding coordinates', async () => {
    api.bind.mockResolvedValue({ ...provider, credentialId: '9007199254740999', bindingId: '901', bindingVersion: '0' });
    renderWithDesign(<HttpProviderSettings scope="app" />);
    const action = await screen.findByRole('button', { name: '绑定凭据' });
    expect(screen.queryByRole('button', { name: 'custom-http 凭据 · app · BEARER_TOKEN' })).not.toBeInTheDocument();
    fireEvent.click(action);
    const dialog = await screen.findByRole('dialog', { name: '绑定凭据' });
    fireEvent.click(within(dialog).getByRole('button', { name: 'custom-http 凭据 · app · BEARER_TOKEN' }));
    fireEvent.click(within(dialog).getByRole('button', { name: '确认绑定' }));
    await waitFor(() => expect(api.bind).toHaveBeenCalledWith(provider, '9007199254740999'));
    expect(await screen.findByText('已绑定')).toBeVisible();
    expect(screen.getByText('9007199254740999')).toBeVisible();
  });

  it('keeps the revision dialog independent after cancelling a binding for the same provider', async () => {
    const errors = vi.spyOn(console, 'error');
    try {
      renderWithDesign(<HttpProviderSettings scope="app" />);
      fireEvent.click(await screen.findByRole('button', { name: '绑定凭据' }));
      const binding = await screen.findByRole('dialog', { name: '绑定凭据' });
      fireEvent.click(within(binding).getByRole('button', { name: /取\s*消/ }));
      await waitFor(() => expect(screen.queryByRole('dialog', { name: '绑定凭据' })).not.toBeInTheDocument());
      fireEvent.click(screen.getByRole('button', { name: '修订连接' }));
      const editor = await screen.findByRole('dialog', { name: '修订连接' });
      expect(within(editor).getByLabelText('完整 POST 地址')).toHaveValue(provider.endpoint);
      expect(errors.mock.calls.some(([message]) => String(message).includes('same key'))).toBe(false);
    } finally {
      errors.mockRestore();
    }
  });

  it('shows safe provider metadata for readers without rendering writes', async () => {
    api.canManage = false;
    api.list.mockResolvedValue([{ ...provider, canChange: false }]);
    renderWithDesign(<HttpProviderSettings scope="app" />);
    expect(await screen.findByText('https://ocr.example.test/recognize')).toBeVisible();
    expect(screen.getByText('自定义 HTTP OCR')).toBeVisible();
    expect(screen.queryByText(/CUSTOM_OCR/)).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '绑定凭据' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '登记服务商' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '修订连接' })).not.toBeInTheDocument();
  });

  it('opens registration only on demand and retains the draft on save failure', async () => {
    api.register.mockRejectedValueOnce(new Error('registration failed'));
    renderWithDesign(<HttpProviderSettings scope="app" />);
    const register = await screen.findByRole('button', { name: '登记服务商' });
    expect(screen.queryByLabelText('完整 POST 地址')).not.toBeInTheDocument();
    fireEvent.click(register);
    const dialog = await screen.findByRole('dialog', { name: '登记服务商' });
    fireEvent.change(within(dialog).getByLabelText('服务商编码'), { target: { value: 'example' } });
    fireEvent.change(within(dialog).getByLabelText('完整 POST 地址'), { target: { value: 'https://example.test/ocr' } });
    fireEvent.click(within(dialog).getByRole('button', { name: /保\s*存/ }));
    await waitFor(() => expect(within(dialog).getByText('保存失败，输入已保留，请检查后重试。')).toBeVisible());
    expect(within(dialog).getByLabelText('完整 POST 地址')).toHaveValue('https://example.test/ocr');
  });

  it('explains an unavailable backend endpoint without offering registration', async () => {
    api.list.mockRejectedValueOnce(new ApiError('server', 'No route', 404));
    renderWithDesign(<HttpProviderSettings scope="app" />);
    expect(await screen.findByText('当前后端未提供 HTTP 服务商接口。')).toBeVisible();
    expect(screen.queryByRole('button', { name: '登记服务商' })).not.toBeInTheDocument();
    expect(screen.queryByLabelText('完整 POST 地址')).not.toBeInTheDocument();
  });
});
