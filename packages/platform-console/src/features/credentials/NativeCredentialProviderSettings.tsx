import { Alert, Button, Card, Collapse, DatePicker, Flex, Form, Input, List, Select, Space, Switch, Tag, Typography } from 'antd';
import type { Dayjs } from 'dayjs';
import { useState } from 'react';
import type { ReactNode } from 'react';
import type { CredentialKind } from '../../entities/credential/types';
import { credentialPermissions } from '../../iam/consoleMenuCatalog';
import {
  bindEsignProvider,
  bindWechatMerchant,
  grantWechatMerchant,
  listEsignProviders,
  listWechatMerchants,
  registerEsignProvider,
  registerWechatMerchant,
  selectEsignProvider,
  selectWechatMerchant,
  type EsignProvider,
  type EsignPurpose,
  type EsignRegistration,
  type WechatMerchant,
  type WechatMerchantCatalog,
  type WechatPurpose,
  type WechatRegistration
} from '../../shared/api/nativeCredentialProviderApi';
import { usePermission } from '../permissions/usePermission';
import { CredentialSelect } from './CredentialSelect';
import { ProviderFormDialog, ProviderRevisionCard, ProviderStatus, useAppOptions, useNativeSettings, type AppOption, type Save } from './NativeProviderSettingsShared';
import { TencentSmsSettings } from './TencentSmsSettings';
import { NativeOcrSettings } from './NativeOcrSettings';

const platform = credentialPermissions('platform');

type Role<P extends string> = { value: P; label: string; kinds: readonly CredentialKind[] };

const signingKinds = ['SIGNING_KEY'] as const;
const aesKinds = ['AES_256_GCM_KEY'] as const;
const wechatRoles: readonly Role<WechatPurpose>[] = [
  { value: 'WECHAT_REQUEST_SIGN', label: '商户签名 RSA', kinds: signingKinds },
  { value: 'WECHAT_CALLBACK_DECRYPT', label: '回调解密 AES', kinds: aesKinds },
  { value: 'WECHAT_CALLBACK_OVERLAP', label: '过渡期解密 AES', kinds: aesKinds }
];
const esignRoles: readonly Role<EsignPurpose>[] = [
  { value: 'OUTBOUND', label: '出站签名 HMAC', kinds: signingKinds },
  { value: 'CALLBACK', label: '回调验签 HMAC', kinds: signingKinds }
];

export function NativeCredentialProviderSettings() {
  const smsReadable = usePermission(['notification:message:read']);
  return <section aria-label="原生供应商凭据">
    <Collapse destroyOnHidden items={[
      { key: 'wechat', label: '微信支付商户', children: <WechatSettings /> },
      { key: 'esignbao', label: '电子签章供应商', children: <EsignSettings /> },
      { key: 'ocr', label: '原生 OCR 供应商', children: <NativeOcrSettings /> },
      ...(smsReadable ? [{ key: 'tencent-sms', label: '腾讯云短信', children: <TencentSmsSettings /> }] : [])
    ]} />
  </section>;
}

function WechatSettings() {
  const state = useNativeSettings(listWechatMerchants);
  const canWrite = usePermission([platform.write]);
  const canBind = usePermission([platform.bind, platform.use], 'all');
  const appOptions = useAppOptions(canWrite && state.data !== undefined);
  const [registering, setRegistering] = useState(false);
  const [form] = Form.useForm<Omit<WechatRegistration, 'aesOverlapUntil'> & { aesOverlapUntil?: Dayjs }>();
  const mutationError = state.mutationError && <Alert type="error" showIcon message={state.mutationError} />;
  const busy = state.saving || state.loading;
  return <Flex vertical gap={8}>
    <ProviderStatus available={state.available} error={state.error} loading={state.loading} reload={state.load} />
    {state.data && <>
      {canWrite && <Flex justify="end"><Button type="primary" disabled={busy} onClick={() => {
        state.clearMutationError(); setRegistering(true);
      }}>登记微信支付修订</Button></Flex>}
      <List dataSource={state.data.revisions} rowKey="id" locale={{ emptyText: '暂无微信支付商户修订' }}
        renderItem={revision => <List.Item style={{ paddingInline: 0 }}><WechatRevision revision={revision} catalog={state.data!}
          canWrite={canWrite} canBind={canBind} appOptions={appOptions}
          error={mutationError} onOpen={state.clearMutationError} disabled={busy} save={state.save} /></List.Item>} />
      {canWrite && <ProviderFormDialog title="登记微信支付修订" open={registering} form={form} loading={state.loading}
        saving={state.saving} error={mutationError} initialValues={{ endpoint: 'API' }} onClose={() => setRegistering(false)}
        onSave={({ aesOverlapUntil, ...value }, onSuccess) => state.save(() => registerWechatMerchant({
          ...value, ...(aesOverlapUntil ? { aesOverlapUntil: aesOverlapUntil.toISOString() } : {})
        }), onSuccess)}>
        <Form.Item name="merchantId" label="商户号" rules={[{ required: true }]}><Input maxLength={64} /></Form.Item>
        <Form.Item name="providerAppId" label="微信 AppID" rules={[{ required: true }]}><Input maxLength={64} /></Form.Item>
        <Form.Item name="endpoint" label="服务端点" rules={[{ required: true }]}>
          <Select options={[{ value: 'API', label: '中国大陆' }, { value: 'APIHK', label: '中国香港' }]} />
        </Form.Item>
        <Form.Item name="notifyUrl" label="HTTPS 回调地址" rules={[{ required: true }]}><Input /></Form.Item>
        <Form.Item name="merchantSerial" label="商户证书序列号" rules={[{ required: true }]}><Input maxLength={128} /></Form.Item>
        <Form.Item name="providerSerial" label="微信支付公钥 ID" rules={[{ required: true }]}><Input maxLength={128} /></Form.Item>
        <Form.Item name="providerPublicKeyBase64" label="微信支付公钥（Base64）" rules={[{ required: true }]}>
          <Input.TextArea maxLength={2048} rows={3} />
        </Form.Item>
        <Form.Item name="aesOverlapUntil" label="旧 AES 解密截止时间"><DatePicker showTime style={{ width: '100%' }} /></Form.Item>
      </ProviderFormDialog>}
    </>}
  </Flex>;
}

function WechatRevision({ revision, catalog, canWrite, canBind, appOptions, disabled, save, error, onOpen }: {
  revision: WechatMerchant; catalog: WechatMerchantCatalog; canWrite: boolean; canBind: boolean;
  appOptions: AppOption[]; disabled: boolean; save: Save; error: ReactNode; onOpen: () => void;
}) {
  const [grantForm] = Form.useForm<{ appId: string; profile: string }>();
  const appId = Form.useWatch('appId', grantForm);
  const profile = Form.useWatch('profile', grantForm);
  const [previousUntil, setPreviousUntil] = useState<Dayjs | null>(null);
  const [bindingDraft, setBindingDraft] = useState(false);
  return <ProviderRevisionCard title={revision.merchantId} detailTitle={`${revision.merchantId} · 修订 ${revision.id}`} busy={disabled}
    status={revision.selected && <Tag color="green">当前选择</Tag>}
    items={[
      { key: 'app', label: '微信 AppID', children: revision.providerAppId },
      { key: 'revision', label: '修订 ID', children: revision.id },
      { key: 'callback', label: 'HTTPS 回调地址', children: revision.notifyUrl },
      ...(revision.aesOverlapUntil ? [{ key: 'overlap', label: '旧 AES 解密截止', children: revision.aesOverlapUntil }] : [])
    ]} error={error} isDirty={() => Boolean(appId || profile || previousUntil || bindingDraft)}
    onOpen={() => { setPreviousUntil(null); setBindingDraft(false); onOpen(); }} settings={canWrite || canBind ? <>
      {canWrite && <Card size="small" title="App 授权"><Form layout="vertical" form={grantForm} disabled={disabled} clearOnDestroy
        onFinish={grant => void save(() => grantWechatMerchant(revision.id, grant.appId, grant.profile), () => grantForm.resetFields())}>
        <Form.Item name="appId" label="授权 App" rules={[{ required: true }]}>
          <Select showSearch optionFilterProp="label" placeholder="请选择 App" options={appOptions} />
        </Form.Item>
        <Form.Item name="profile" label="商户配置码" rules={[{ required: true }]}><Input maxLength={64} /></Form.Item>
        <Flex justify="end"><Button htmlType="submit">添加 App 授权</Button></Flex>
      </Form></Card>}
      {canBind && <Card size="small" title="凭据绑定"><RoleBinding roles={revision.aesOverlapUntil ? wechatRoles : wechatRoles.slice(0, 2)}
        disabled={disabled} onDraftChange={setBindingDraft}
        onBind={(purpose, credentialId, onSuccess) => save(() => bindWechatMerchant(revision.id, purpose, credentialId), onSuccess)} /></Card>}
      {canWrite && !revision.selected && <Card size="small" title="运行选择">
        <Flex vertical gap={8}>
          {catalog.selection.revisionId && <DatePicker aria-label="原回调公钥截止时间" showTime placeholder="原回调公钥截止时间"
            value={previousUntil} onChange={setPreviousUntil} disabled={disabled} />}
          <Flex justify="end"><Button disabled={disabled} onClick={() => void save(() =>
            selectWechatMerchant(revision.id, catalog.selection, previousUntil?.toISOString()), () => setPreviousUntil(null))}>设为当前商户</Button></Flex>
        </Flex>
      </Card>}
    </> : undefined} />;
}

type EsignForm = Omit<EsignRegistration, 'configuration'> & {
  configuration: Omit<EsignRegistration['configuration'], 'downloadHosts' | 'uploadHosts'> & {
    downloadHosts: string; uploadHosts: string;
  };
};

function EsignSettings() {
  const state = useNativeSettings(listEsignProviders);
  const canWrite = usePermission([platform.write]);
  const canBind = usePermission([platform.bind, platform.use], 'all');
  const appOptions = useAppOptions(canWrite && state.data !== undefined);
  const [registering, setRegistering] = useState(false);
  const [form] = Form.useForm<EsignForm>();
  const mutationError = state.mutationError && <Alert type="error" showIcon message={state.mutationError} />;
  const busy = state.saving || state.loading;
  const settings: ReadonlyArray<[keyof EsignForm['configuration'], string]> = [
    ['timeoutMillis', '请求超时（毫秒）'], ['tlsMillis', 'TLS 超时（毫秒）'],
    ['urlTtlMillis', '预签名地址有效期（毫秒）'], ['maxDownloadBytes', '下载大小上限（字节）']
  ];
  return <Flex vertical gap={8}>
    <ProviderStatus available={state.available} error={state.error} loading={state.loading} reload={state.load} />
    {state.data && <>
      {canWrite && <Flex justify="end"><Button type="primary" disabled={busy} onClick={() => {
        state.clearMutationError(); setRegistering(true);
      }}>登记电子签章修订</Button></Flex>}
      <List dataSource={state.data} rowKey="id" locale={{ emptyText: '暂无电子签章供应商修订' }}
        renderItem={provider => <List.Item style={{ paddingInline: 0 }}><EsignRevision provider={provider} canWrite={canWrite} canBind={canBind}
          error={mutationError} onOpen={state.clearMutationError} disabled={busy} save={state.save} /></List.Item>} />
      {canWrite && <ProviderFormDialog title="登记电子签章修订" open={registering} form={form} saving={state.saving}
        loading={state.loading} error={mutationError} onClose={() => setRegistering(false)}
        initialValues={{ configuration: { smsNotice: false } }}
        onSave={(value, onSuccess) => state.save(() => registerEsignProvider({ ...value, configuration: {
          ...value.configuration, downloadHosts: hosts(value.configuration.downloadHosts),
          uploadHosts: hosts(value.configuration.uploadHosts)
        } }), onSuccess)}>
        <Form.Item name="providerAppId" label="供应商 AppID" rules={[{ required: true }]}><Input /></Form.Item>
        <Form.Item name="apiOrigin" label="HTTPS API 地址" rules={[{ required: true }]}><Input /></Form.Item>
        <Form.Item name="callbackUrl" label="HTTPS 回调地址" rules={[{ required: true }]}><Input /></Form.Item>
        <Form.Item name="authorizedApps" label="授权 App" rules={[{ required: true }]}>
          <Select mode="multiple" optionFilterProp="label" placeholder="请选择 App" options={appOptions} />
        </Form.Item>
        {settings.map(([key, label]) => <Form.Item key={key} name={['configuration', key]} label={label}
          rules={[{ required: true }, { pattern: /^[1-9][0-9]*$/, message: '请输入正整数' }]}><Input inputMode="numeric" /></Form.Item>)}
        <Form.Item name={['configuration', 'downloadHosts']} label="下载主机（逗号分隔）"><Input /></Form.Item>
        <Form.Item name={['configuration', 'uploadHosts']} label="上传主机（逗号分隔）"><Input /></Form.Item>
        <Form.Item name={['configuration', 'smsNotice']} label="启用供应商短信" valuePropName="checked"><Switch /></Form.Item>
      </ProviderFormDialog>}
    </>}
  </Flex>;
}

function EsignRevision({ provider, canWrite, canBind, disabled, save, error, onOpen }: {
  provider: EsignProvider; canWrite: boolean; canBind: boolean; disabled: boolean; save: Save; error: ReactNode; onOpen: () => void;
}) {
  const [overlap, setOverlap] = useState(false);
  const [bindingDraft, setBindingDraft] = useState(false);
  const selectable = canWrite && !provider.selected && provider.outbound && provider.callback;
  return <ProviderRevisionCard title={provider.providerAppId} detailTitle={`${provider.providerAppId} · 修订 ${provider.revision}`}
    busy={disabled} status={provider.selected && <Tag color="green">当前选择</Tag>}
    items={[
      { key: 'revision', label: '修订', children: provider.revision },
      { key: 'origin', label: 'HTTPS API 地址', children: provider.apiOrigin },
      { key: 'apps', label: '授权 App', children: provider.authorizedApps.join('、') || '暂无授权' },
      { key: 'outbound', label: '出站凭据', children: provider.outbound?.credentialId ?? '待绑定' },
      { key: 'callback', label: '回调凭据', children: provider.callback?.credentialId ?? '待绑定' },
      ...(provider.previousCallbackUntil
        ? [{ key: 'overlap', label: '原回调凭据截止', children: provider.previousCallbackUntil }] : [])
    ]} error={error} isDirty={() => overlap || bindingDraft} onOpen={() => { setOverlap(false); setBindingDraft(false); onOpen(); }}
    settings={canBind || selectable ? <>
      {canBind && <Card size="small" title="凭据绑定"><RoleBinding roles={esignRoles} disabled={disabled} onDraftChange={setBindingDraft}
        onBind={(purpose, credentialId, onSuccess) => save(() => bindEsignProvider(provider.id, purpose, credentialId), onSuccess)} /></Card>}
      {selectable && <Card size="small" title="运行选择"><Flex vertical gap={12}>
        <Space><Switch aria-label="允许原回调凭据过渡" checked={overlap} onChange={setOverlap} disabled={disabled} />
          <Typography.Text>允许原回调凭据过渡 5 分钟</Typography.Text></Space>
        <Flex justify="end"><Button disabled={disabled} onClick={() => void save(() =>
          selectEsignProvider(provider.id, provider.selectionVersion, overlap), () => setOverlap(false))}>设为当前供应商</Button></Flex>
      </Flex></Card>}
    </> : undefined} />;
}

function RoleBinding<P extends string>({ roles, disabled, onBind, onDraftChange }: {
  roles: readonly Role<P>[]; disabled: boolean; onBind: (purpose: P, credentialId: string, onSuccess: () => void) => Promise<void>;
  onDraftChange: (dirty: boolean) => void;
}) {
  const [role, setRole] = useState<P>(roles[0]!.value);
  const [credentialId, setCredentialId] = useState<string>();
  const purpose = roles.find(item => item.value === role) ?? roles[0]!;
  function selectCredential(id?: string) {
    setCredentialId(id);
    onDraftChange(Boolean(id));
  }
  return <Flex vertical gap={8}>
    <Select aria-label="绑定用途" value={purpose.value}
      onChange={value => { setRole(value); selectCredential(); }}
      options={roles.map(item => ({ value: item.value, label: item.label }))} disabled={disabled} />
    <CredentialSelect label={purpose.label} scope="platform" kinds={purpose.kinds}
      {...(credentialId ? { value: credentialId } : {})} onChange={selectCredential} disabled={disabled} />
    <Flex justify="end"><Button type="primary" disabled={!credentialId || disabled} onClick={() => {
      if (credentialId) void onBind(purpose.value, credentialId, () => selectCredential());
    }}>绑定凭据</Button></Flex>
  </Flex>;
}

function hosts(value?: string) {
  return (value ?? '').split(/[,，]/).map(host => host.trim()).filter(Boolean);
}
