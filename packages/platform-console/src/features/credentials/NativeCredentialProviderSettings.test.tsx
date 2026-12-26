import { fireEvent, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import {
  bindWechatMerchant,
  listEsignProviders,
  listWechatMerchants,
  selectWechatMerchant
} from '../../shared/api/nativeCredentialProviderApi';
import { bindNativeOcrCredential, listNativeOcrCredentialProviders, type NativeOcrCredentialProvider } from '../../shared/api/nativeOcrCredentialApi';
import { bindTencentSmsCredential, listTencentSmsCredentialProviders } from '../../shared/api/tencentSmsCredentialApi';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { validWechatOverlap } from './wechatMerchantRules';
import { NativeCredentialProviderSettings } from './NativeCredentialProviderSettings';

vi.mock('../../shared/api/nativeCredentialProviderApi', () => ({
  bindWechatMerchant: vi.fn(),
  listEsignProviders: vi.fn(),
  listWechatMerchants: vi.fn(),
  selectWechatMerchant: vi.fn()
}));

vi.mock('../../shared/api/nativeOcrCredentialApi', async () => ({
  ...await vi.importActual<typeof import('../../shared/api/nativeOcrCredentialApi')>('../../shared/api/nativeOcrCredentialApi'),
  bindNativeOcrCredential: vi.fn(),
  listNativeOcrCredentialProviders: vi.fn()
}));

vi.mock('../../shared/api/tencentSmsCredentialApi', async () => ({
  ...await vi.importActual<typeof import('../../shared/api/tencentSmsCredentialApi')>('../../shared/api/tencentSmsCredentialApi'),
  bindTencentSmsCredential: vi.fn(),
  listTencentSmsCredentialProviders: vi.fn()
}));

vi.mock('../../shared/api/iamApi', () => ({ listIamApps: vi.fn().mockResolvedValue([]) }));

let canWrite = true;
vi.mock('../permissions/usePermission', () => ({ usePermission: () => canWrite }));

vi.mock('./CredentialSelect', () => ({
  CredentialSelect: ({ label, scope, onChange, kinds, cloudVendor }: {
    label: string; scope: string; onChange: (id: string) => void; kinds: string[]; cloudVendor?: string;
  }) => <button type="button" data-scope={scope} data-kinds={kinds.join(',')} data-vendor={cloudVendor}
    onClick={() => onChange('91000000000000001')}>选择 {label}</button>
}));

describe('NativeCredentialProviderSettings', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    canWrite = true;
  });

  it('accepts future overlap deadlines up to and including ten minutes', () => {
    const now = Date.UTC(2026, 0, 1);
    expect(validWechatOverlap(now, now)).toBe(false);
    expect(validWechatOverlap(now + 1, now)).toBe(true);
    expect(validWechatOverlap(now + 600000, now)).toBe(true);
    expect(validWechatOverlap(now + 600001, now)).toBe(false);
    expect(validWechatOverlap(NaN, now)).toBe(false);
  });

  it('loads only the expanded provider and binds a platform credential to the exact merchant purpose', async () => {
    vi.mocked(listWechatMerchants).mockResolvedValue({
      revisions: [{
        id: '81000000000000001', merchantId: 'synthetic-merchant', providerAppId: 'wx-synthetic',
        endpoint: 'API', notifyUrl: 'https://merchant.example.test/api/v1/payment/notifications/wechat',
        merchantSerial: 'CERT1', providerSerial: 'PUB_KEY_ID_1', aesOverlapUntil: undefined, selected: false
      }],
      selection: { revisionId: '81000000000000002', version: '8' }
    });
    vi.mocked(bindWechatMerchant).mockResolvedValue();
    vi.mocked(selectWechatMerchant).mockResolvedValue();

    renderWithDesign(<NativeCredentialProviderSettings />);
    expect(listWechatMerchants).not.toHaveBeenCalled();
    fireEvent.click(screen.getByText('微信支付商户'));
    expect(screen.queryByRole('textbox', { name: '商户号' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '绑定凭据' })).not.toBeInTheDocument();
    fireEvent.click(await screen.findByRole('button', { name: /^配置修订 · synthetic-merchant/ }));
    const picker = await screen.findByRole('button', { name: '选择 商户签名 RSA' });
    expect(picker).toHaveAttribute('data-scope', 'platform');
    expect(picker).toHaveAttribute('data-kinds', 'SIGNING_KEY');
    expect(listEsignProviders).not.toHaveBeenCalled();

    fireEvent.click(picker);
    fireEvent.click(screen.getByRole('button', { name: '绑定凭据' }));
    await waitFor(() => expect(bindWechatMerchant)
      .toHaveBeenCalledWith('81000000000000001', 'WECHAT_REQUEST_SIGN', '91000000000000001'));
    await waitFor(() => expect(screen.getByRole('button', { name: '设为当前商户' })).not.toBeDisabled());
    fireEvent.click(screen.getByRole('button', { name: '设为当前商户' }));
    await waitFor(() => expect(selectWechatMerchant)
      .toHaveBeenCalledWith('81000000000000001', { revisionId: '81000000000000002', version: '8' }, undefined));
  });

  it('shows the separate eSign bindings to read-only platform users without mutation controls', async () => {
    canWrite = false;
    vi.mocked(listEsignProviders).mockResolvedValue([{
      id: '81000000000000001', revision: '2', providerAppId: 'controlled-esign',
      apiOrigin: 'https://esign.example.test', callbackUrl: 'https://merchant.example.test/callback',
      configuration: { timeoutMillis: '10000', tlsMillis: '5000', urlTtlMillis: '1800000', maxDownloadBytes: '1048576',
        downloadHosts: ['files.example.test'], uploadHosts: [], smsNotice: false },
      authorizedApps: ['21'], selected: true, selectionVersion: '4', previousCallbackUntil: undefined,
      outbound: { id: '8401', credentialId: '8501', materialVersion: '2', version: '0' },
      callback: { id: '8402', credentialId: '8502', materialVersion: '3', version: '0' }
    }]);

    renderWithDesign(<NativeCredentialProviderSettings />);
    fireEvent.click(screen.getByText('电子签章供应商'));
    expect(await screen.findByText('8501')).toBeVisible();
    expect(screen.getByText('8502')).toBeVisible();
    expect(screen.getByText('files.example.test')).toBeVisible();
    expect(screen.getByText('https://merchant.example.test/callback')).toBeVisible();
    expect(screen.queryByRole('button', { name: '绑定凭据' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '登记电子签章修订' })).not.toBeInTheDocument();
  });

  it('limits the SMS picker to Tencent and keeps the exact binding revision in the request', async () => {
    const revision = {
      registrationId: '81000000000000001', revision: '3', origin: 'https://sms.tencentcloudapi.com',
      region: 'ap-guangzhou', sdkAppId: 'synthetic-app', sign: undefined, senderId: undefined,
      templateIds: ['10001', '10002'], credentialId: '81000000000000002', bindingId: '81000000000000003',
      bindingVersion: '9', ready: true
    };
    vi.mocked(listTencentSmsCredentialProviders).mockResolvedValue({
      providers: [{ providerId: '81000000000000004', providerCode: 'tencent', versionNo: '5', revisions: [revision] }],
      appGrants: [], appSelections: []
    });
    vi.mocked(bindTencentSmsCredential).mockResolvedValue();

    renderWithDesign(<NativeCredentialProviderSettings />);
    fireEvent.click(screen.getByText('腾讯云短信'));
    fireEvent.click(await screen.findByRole('button', { name: '配置供应商 · tencent' }));
    const picker = await screen.findByRole('button', { name: '选择 腾讯云短信凭据（修订 3）' });
    expect(picker).toHaveAttribute('data-scope', 'platform');
    expect(picker).toHaveAttribute('data-kinds', 'CLOUD_ACCESS_KEY');
    expect(picker).toHaveAttribute('data-vendor', 'TENCENT');
    expect(screen.getByText('凭据 81000000000000002 · 绑定 81000000000000003')).toBeVisible();
    fireEvent.click(picker);
    fireEvent.click(screen.getByRole('button', { name: '绑定短信凭据' }));
    await waitFor(() => expect(bindTencentSmsCredential)
      .toHaveBeenCalledWith('81000000000000004', revision, '91000000000000001'));
  });

  it('opens the next SMS revision from the newest registration and identifies an inactive selection', async () => {
    const revision = {
      registrationId: '501', revision: '9', origin: 'https://sms.tencentcloudapi.com',
      region: 'ap-guangzhou', sdkAppId: 'mock-client', sign: undefined, senderId: undefined,
      templateIds: ['1200'], credentialId: '51', bindingId: '71', bindingVersion: '1', ready: true
    };
    const latest = { ...revision, registrationId: '502', revision: '10', templateIds: ['1201'], ready: false };
    vi.mocked(listTencentSmsCredentialProviders).mockResolvedValue({
      providers: [{ providerId: '61', providerCode: 'regional', versionNo: '10', revisions: [revision, latest] }],
      appGrants: [{ providerId: '61', appId: '21', versionNo: '1', authorized: true }],
      appSelections: [{ providerId: '61', appId: '21', versionNo: '1', revision: '10', registrationId: '502' }]
    });
    renderWithDesign(<NativeCredentialProviderSettings />);
    fireEvent.click(screen.getByText('腾讯云短信'));
    expect(await screen.findByText('最新修订凭据不可用')).toBeVisible();
    fireEvent.click(screen.getByRole('button', { name: '配置供应商 · regional' }));
    expect(await screen.findByText('修订 10 不可用')).toBeVisible();
    fireEvent.click(screen.getByRole('button', { name: '新增供应商修订' }));
    expect(await screen.findByLabelText('供应商模板 ID（逗号分隔）')).toHaveValue('1201');
  });

  it('limits OCR bindings to the exact vendor and provider revision and honors the API write flags', async () => {
    const provider: NativeOcrCredentialProvider = {
      providerId: '81000000000000005', revision: '12', version: '4', vendor: 'HUAWEI',
      origin: 'https://ocr.cn-north-4.myhuaweicloud.com', region: 'cn-north-4',
      projectId: 'test-project', textOperation: 'GENERAL_TEXT', singleOrientationMode: false, eraseSeal: true,
      state: 'STAGED', source: 'OPERATOR', binding: undefined, appIds: ['21']
    };
    vi.mocked(listNativeOcrCredentialProviders).mockResolvedValue({
      providers: [provider], canManage: false, canBind: true, selectionRequiresRestart: true
    });
    vi.mocked(bindNativeOcrCredential).mockResolvedValue();

    renderWithDesign(<NativeCredentialProviderSettings />);
    fireEvent.click(screen.getByText('原生 OCR 供应商'));
    fireEvent.click(await screen.findByRole('button', { name: '配置修订 · 华为云 · 修订 12 · 供应商 81000000000000005' }));
    const picker = await screen.findByRole('button', { name: '选择 华为云 OCR 凭据' });
    expect(picker).toHaveAttribute('data-scope', 'platform');
    expect(picker).toHaveAttribute('data-kinds', 'CLOUD_ACCESS_KEY');
    expect(picker).toHaveAttribute('data-vendor', 'HUAWEI');
    expect(screen.queryByRole('button', { name: '激活修订' })).not.toBeInTheDocument();
    fireEvent.click(picker);
    fireEvent.click(screen.getByRole('button', { name: '绑定 OCR 凭据' }));
    await waitFor(() => expect(bindNativeOcrCredential).toHaveBeenCalledWith(provider, '91000000000000001'));
  });
});
