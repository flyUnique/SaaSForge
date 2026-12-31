import { ConfirmationError } from '../../shared/design/useFeedback';
import { Button, Card, Collapse, DatePicker, Flex, Form, Input, List, Select, Space, Switch, Tag, Typography } from 'antd';
import type { Dayjs } from 'dayjs';
import { useState } from 'react';
import { validWechatOverlap, wechatCallback, wechatIdentifier, wechatOverlap, wechatPublicKey } from './wechatMerchantRules';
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
import { esignCallback, esignHostList, esignHosts, esignLimit, esignLimits, esignOrigin } from './esignProviderRules';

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
  const mutationError = !state.saving && state.mutationError && <ConfirmationError message={state.mutationError} />;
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
        <Form.Item name="merchantId" label="商户号" rules={[wechatIdentifier]}><Input maxLength={64} /></Form.Item>
        <Form.Item name="providerAppId" label="微信 AppID" rules={[wechatIdentifier]}><Input maxLength={64} /></Form.Item>
        <Form.Item name="endpoint" label="服务端点" rules={[{ required: true }]}>
          <Select options={[{ value: 'API', label: '中国大陆' }, { value: 'APIHK', label: '中国香港' }]} />
        </Form.Item>
        <Form.Item name="notifyUrl" label="HTTPS 回调地址" rules={[{ required: true }, wechatCallback]}><Input /></Form.Item>
        <Form.Item name="merchantSerial" label="商户证书序列号" rules={[wechatIdentifier]}><Input maxLength={128} /></Form.Item>
        <Form.Item name="providerSerial" label="微信支付公钥 ID" rules={[wechatIdentifier]}><Input maxLength={128} /></Form.Item>
        <Form.Item name="providerPublicKeyBase64" label="微信支付公钥（Base64）" validateTrigger="onBlur" rules={[{ required: true }, wechatPublicKey]}>
          <Input.TextArea maxLength={2048} rows={3} />
        </Form.Item>
        <Form.Item name="aesOverlapUntil" label="旧 AES 解密截止时间" rules={[wechatOverlap]}>
          <DatePicker showTime style={{ width: '100%' }} onBlur={({ target }) => {
            // rc-picker 不会为键盘删除后的空字符串触发 onChange。
            if (target instanceof HTMLInputElement && !target.value) form.setFieldValue('aesOverlapUntil', null);
          }} />
        </Form.Item>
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
  const [grantReceipt, setGrantReceipt] = useState<string>();
  const [bindings, setBindings] = useState<WechatPurpose[]>([]);
  const invalidUntil = previousUntil && !validWechatOverlap(previousUntil.valueOf());
  const [bindingDraft, setBindingDraft] = useState(false);
  return <ProviderRevisionCard title={revision.merchantId} detailTitle={`${revision.merchantId} · 修订 ${revision.id}`} busy={disabled}
    status={revision.selected && <Tag color="green">当前选择</Tag>}
    items={[
      { key: 'app', label: '微信 AppID', children: revision.providerAppId },
      { key: 'endpoint', label: '服务端点', children: revision.endpoint === 'APIHK' ? '中国香港' : '中国大陆' },
      { key: 'revision', label: '修订 ID', children: revision.id },
      { key: 'callback', label: 'HTTPS 回调地址', children: revision.notifyUrl },
      ...(revision.aesOverlapUntil ? [{ key: 'overlap', label: '旧 AES 解密截止', children: revision.aesOverlapUntil }] : [])
    ]} error={error} isDirty={() => Boolean(appId || profile || previousUntil || bindingDraft)}
    onOpen={() => { setPreviousUntil(null); setBindingDraft(false); onOpen(); }} settings={canWrite || canBind ? <>
      {canWrite && <Card size="small" title="App 授权"><Form layout="vertical" form={grantForm} disabled={disabled} clearOnDestroy
        onFinish={grant => void save(() => grantWechatMerchant(revision.id, grant.appId, grant.profile), () => {
          const label = appOptions.find(app => app.value === grant.appId)?.label ?? grant.appId;
          setGrantReceipt(`已授权 ${label} · ${grant.profile}`);
          grantForm.resetFields();
        })}>
        <Form.Item name="appId" label="授权 App" rules={[{ required: true }]}>
          <Select showSearch optionFilterProp="label" placeholder="请选择 App" options={appOptions} />
        </Form.Item>
        <Form.Item name="profile" label="商户配置码" rules={[{ required: true },
          { pattern: /^[A-Za-z0-9][A-Za-z0-9_.:-]{0,63}$/, message: '以字母或数字开头，可包含下划线、点、冒号和短横线' }]}><Input maxLength={64} /></Form.Item>
        <Flex justify="end"><Button htmlType="submit">添加 App 授权</Button></Flex>
      </Form>
        {grantReceipt && <Typography.Text role="status">{grantReceipt}</Typography.Text>}
      </Card>}
      {canBind && <Card size="small" title="凭据绑定"><RoleBinding roles={revision.aesOverlapUntil ? wechatRoles : wechatRoles.slice(0, 2)}
        disabled={disabled} onDraftChange={setBindingDraft}
        onBind={(purpose, credentialId, onSuccess) => save(() => bindWechatMerchant(revision.id, purpose, credentialId), () => {
          setBindings(current => current.includes(purpose) ? current : [...current, purpose]);
          onSuccess();
        })} />
        <Space wrap role="status">{wechatRoles.filter(item => bindings.includes(item.value)).map(item =>
          <Tag key={item.value}>已绑定{item.label}</Tag>)}</Space>
      </Card>}
      {canWrite && !revision.selected && <Card size="small" title="运行选择">
        <Flex vertical gap={8}>
          <Typography.Text type="secondary">切换前请授权 App，并绑定商户签名和回调解密凭据。</Typography.Text>
          {catalog.selection.revisionId && <DatePicker aria-label="原回调公钥截止时间" status={invalidUntil ? 'error' : undefined} showTime placeholder="原回调公钥截止时间"
            value={previousUntil} onChange={setPreviousUntil} disabled={disabled} onBlur={({ target }) => {
              if (target instanceof HTMLInputElement && !target.value) setPreviousUntil(null);
            }} />}
          {invalidUntil && <Typography.Text role="alert" type="danger">截止时间应在未来 10 分钟内</Typography.Text>}
          <Flex justify="end"><Button disabled={disabled || Boolean(invalidUntil)} onClick={() => void save(() =>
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
  const mutationError = !state.saving && state.mutationError && <ConfirmationError message={state.mutationError} />;
  const busy = state.saving || state.loading;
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
          ...value.configuration, downloadHosts: esignHosts(value.configuration.downloadHosts),
          uploadHosts: esignHosts(value.configuration.uploadHosts)
        } }), onSuccess)}>
        <Form.Item name="providerAppId" label="供应商 AppID"
          rules={[{ required: true }, { pattern: /^[A-Za-z0-9_-]+$/, message: '请输入字母、数字、短横线或下划线' }]}><Input maxLength={128} /></Form.Item>
        <Form.Item name="apiOrigin" label="HTTPS API 地址"
          rules={[{ required: true }, { validator: async (_, value) => { if (value) esignOrigin(value); } }]}><Input /></Form.Item>
        <Form.Item name="callbackUrl" label="HTTPS 回调地址" rules={[{ required: true }, esignCallback]}><Input /></Form.Item>
        <Form.Item name="authorizedApps" label="授权 App" rules={[{ required: true }]}>
          <Select mode="multiple" optionFilterProp="label" placeholder="请选择 App" options={appOptions} />
        </Form.Item>
        {esignLimits.map(([key, label, max]) => <Form.Item key={key} name={['configuration', key]} label={label}
          rules={[{ required: true }, esignLimit(max)]}><Input inputMode="numeric" /></Form.Item>)}
        <Form.Item name={['configuration', 'downloadHosts']} label="下载主机（逗号分隔）" rules={[esignHostList]}><Input /></Form.Item>
        <Form.Item name={['configuration', 'uploadHosts']} label="上传主机（逗号分隔）" rules={[esignHostList]}><Input /></Form.Item>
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
      { key: 'url', label: 'HTTPS 回调地址', children: provider.callbackUrl },
      ...esignLimits.map(([key, label]) => ({ key, label, children: provider.configuration[key] })),
      { key: 'downloads', label: '下载主机', children: provider.configuration.downloadHosts.join('、') || '未配置' },
      { key: 'uploads', label: '上传主机', children: provider.configuration.uploadHosts.join('、') || '未配置' },
      { key: 'sms', label: '供应商短信', children: provider.configuration.smsNotice ? '已启用' : '未启用' },
      { key: 'apps', label: '授权 App', children: provider.authorizedApps.join('、') || '暂无授权' },
      { key: 'outbound', label: '出站凭据', children: provider.outbound?.credentialId ?? '待绑定' },
      { key: 'callback', label: '回调凭据', children: provider.callback?.credentialId ?? '待绑定' },
      ...(provider.selected && provider.previousCallbackUntil
        ? [{ key: 'overlap', label: '原回调凭据截止', children: provider.previousCallbackUntil }] : [])
    ]} error={error} isDirty={() => overlap || bindingDraft} onOpen={() => { setOverlap(false); setBindingDraft(false); onOpen(); }}
    settings={canBind || selectable ? <>
      {canBind && <Card size="small" title="凭据绑定"><RoleBinding roles={esignRoles} disabled={disabled} onDraftChange={setBindingDraft}
        fixed={{ OUTBOUND: provider.outbound?.credentialId, CALLBACK: provider.callback?.credentialId }}
        onBind={(purpose, credentialId, onSuccess) => save(() => bindEsignProvider(provider.id, purpose, credentialId), onSuccess)} /></Card>}
      {selectable && <Card size="small" title="运行选择"><Flex vertical gap={12}>
        <Space><Switch aria-label="允许原回调凭据过渡" checked={overlap} onChange={setOverlap} disabled={disabled} />
          <Typography.Text>允许原回调凭据过渡 5 分钟</Typography.Text></Space>
        <Flex justify="end"><Button disabled={disabled} onClick={() => void save(() =>
          selectEsignProvider(provider.id, provider.selectionVersion, overlap), () => setOverlap(false))}>设为当前供应商</Button></Flex>
      </Flex></Card>}
    </> : undefined} />;
}

function RoleBinding<P extends string>({ roles, disabled, onBind, onDraftChange, fixed }: {
  fixed?: Partial<Record<P, string | undefined>>;
  roles: readonly Role<P>[]; disabled: boolean; onBind: (purpose: P, credentialId: string, onSuccess: () => void) => Promise<void>;
  onDraftChange: (dirty: boolean) => void;
}) {
  const [role, setRole] = useState<P>(roles[0]!.value);
  const [credentialId, setCredentialId] = useState<string>();
  const purpose = roles.find(item => item.value === role) ?? roles[0]!;
  const bound = fixed?.[purpose.value];
  const duplicate = Boolean(credentialId && fixed && Object.values(fixed).includes(credentialId));
  function selectCredential(id?: string) {
    setCredentialId(id);
    onDraftChange(Boolean(id));
  }
  return <Flex vertical gap={8}>
    <Select aria-label="绑定用途" value={purpose.value}
      onChange={value => { setRole(value); selectCredential(); }}
      options={roles.map(item => ({ value: item.value, label: item.label }))} disabled={disabled} />
    <CredentialSelect label={purpose.label} scope="platform" kinds={purpose.kinds}
      {...(credentialId ? { value: credentialId } : {})} onChange={selectCredential} disabled={disabled || Boolean(bound)} />
    {bound && <Typography.Text role="status">已绑定{purpose.label} · {bound}</Typography.Text>}
    {duplicate && <Typography.Text type="danger" role="alert">出站和回调必须使用不同凭据</Typography.Text>}
    <Flex justify="end"><Button type="primary" disabled={!credentialId || disabled || Boolean(bound) || duplicate} onClick={() => {
      if (credentialId) void onBind(purpose.value, credentialId, () => selectCredential());
    }}>绑定凭据</Button></Flex>
  </Flex>;
}
