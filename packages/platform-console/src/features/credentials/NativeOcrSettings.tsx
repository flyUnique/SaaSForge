import { ConfirmationError } from '../../shared/design/useFeedback';
import { CopyButton } from '../../shared/design/CopyableText';
import { ActionPopconfirm } from '../../shared/design/ActionPopconfirm';
import { Alert, Button, Card, Flex, Form, Input, List, Select, Switch, Tag, Typography } from 'antd';
import { useState } from 'react';
import type { ReactNode } from 'react';
import {
  activateNativeOcrCredentialProvider,
  bindNativeOcrCredential,
  grantNativeOcrApp,
  listNativeOcrCredentialProviders,
  nativeOcrVendors,
  registerNativeOcrCredentialProvider,
  revokeNativeOcrApp,
  type NativeOcrCredentialProvider,
  type NativeOcrRegistration
} from '../../shared/api/nativeOcrCredentialApi';
import { CredentialSelect } from './CredentialSelect';
import { nativeOcrOrigin } from './credentialEndpoint';
import { ProviderFormDialog, ProviderRevisionCard, ProviderStatus, useAppOptions, useNativeSettings, type AppOption, type Save } from './NativeProviderSettingsShared';

const vendorName = { ALIYUN: '阿里云', TENCENT: '腾讯云', VOLCENGINE: '火山引擎', HUAWEI: '华为云' };
const providerState = { STAGED: '待激活', ACTIVE: '可用于部署', RETIRED: '已停用' };
const cloudKinds = ['CLOUD_ACCESS_KEY'] as const;

export function NativeOcrSettings() {
  const state = useNativeSettings(listNativeOcrCredentialProviders);
  const catalog = state.data;
  const canManage = catalog?.canManage ?? false;
  const apps = useAppOptions(canManage);
  const [registering, setRegistering] = useState(false);
  const disabled = state.loading || state.saving;
  const mutationError = !state.saving && state.mutationError && <ConfirmationError message={state.mutationError} />;
  return <Flex vertical gap={8}>
    <ProviderStatus available={state.available} error={state.error} loading={state.loading} reload={state.load} />
    {catalog && <>
      {catalog.selectionRequiresRestart && <Alert type="info" showIcon message="激活后可在部署配置中选择此修订，重启服务后生效。" />}
      {canManage && <Flex justify="end"><Button type="primary" disabled={disabled} onClick={() => {
        state.clearMutationError(); setRegistering(true);
      }}>登记 OCR 供应商修订</Button></Flex>}
      <List dataSource={catalog.providers} rowKey={row => `${row.providerId}:${row.revision}`}
        locale={{ emptyText: '暂无原生 OCR 供应商修订' }}
        renderItem={provider => <List.Item style={{ paddingInline: 0 }}><OcrRevision provider={provider} apps={apps} disabled={disabled}
          canManage={canManage} canBind={catalog.canBind} save={state.save} error={mutationError}
          onOpen={state.clearMutationError} /></List.Item>} />
      {canManage && <OcrRegistrationForm open={registering} saving={state.saving} loading={state.loading}
        error={mutationError} onClose={() => setRegistering(false)} save={state.save} />}
    </>}
  </Flex>;
}

function OcrRevision({ provider, apps, disabled, canManage, canBind, save, error, onOpen }: {
  provider: NativeOcrCredentialProvider; apps: AppOption[]; disabled: boolean;
  canManage: boolean; canBind: boolean; save: Save; error: ReactNode; onOpen: () => void;
}) {
  const [credentialId, setCredentialId] = useState<string>();
  const [appId, setAppId] = useState<string>();
  const staged = provider.state === 'STAGED' && provider.source === 'OPERATOR';
  const deployed = provider.state === 'ACTIVE';
  const manage = canManage && (staged || deployed);
  const bind = canBind && staged && !provider.binding;
  const appName = (id: string) => apps.find(item => item.value === id)?.label ?? id;
  const title = `${vendorName[provider.vendor]} · 修订 ${provider.revision}`;
  return <ProviderRevisionCard title={title} detailTitle={`${title} · 供应商 ${provider.providerId}`} busy={disabled}
    status={<Tag color={deployed ? 'green' : provider.state === 'STAGED' ? 'gold' : undefined}>{providerState[provider.state]}</Tag>}
    items={[
      { key: 'provider', label: '供应商 ID', children: provider.providerId },
      { key: 'region', label: 'OCR 地域', children: provider.region },
      { key: 'origin', label: 'HTTPS 地址', children: provider.origin },
      { key: 'binding', label: '凭据绑定', children: provider.binding
        ? `${provider.binding.credentialId} · 材料版本 ${provider.binding.materialVersion}` : '待绑定凭据' },
      { key: 'apps', label: '授权 App', children: provider.appIds.map(appName).join('、') || '暂无授权' },
      ...(provider.source === 'LEGACY_ADOPTION' ? [{ key: 'source', label: '来源', children: '存量迁入' }] : [])
    ]} actionLabel={!manage && !bind ? '查看部署参数' : undefined} error={error} isDirty={() => Boolean(credentialId || appId)}
    onOpen={() => { setCredentialId(undefined); setAppId(undefined); onOpen(); }} settings={manage || bind || deployed ? <>
      {provider.binding && <Typography.Text>已绑定凭据 {provider.binding.credentialId} · 材料版本 {provider.binding.materialVersion}</Typography.Text>}
      {bind && <Card size="small" title="凭据绑定"><Flex vertical gap={8}>
        <CredentialSelect scope="platform" cloudVendor={provider.vendor} kinds={cloudKinds}
          label={`${vendorName[provider.vendor]} OCR 凭据`} disabled={disabled}
          {...(credentialId ? { value: credentialId } : {})} onChange={setCredentialId} />
        <Flex justify="end"><Button type="primary" disabled={!credentialId || disabled} onClick={() => {
          if (credentialId) void save(() => bindNativeOcrCredential(provider, credentialId), () => setCredentialId(undefined));
        }}>绑定 OCR 凭据</Button></Flex>
      </Flex></Card>}
      {manage && <Card size="small" title="App 授权"><Flex vertical gap={12}>
        {provider.appIds.length > 0 && <List size="small" dataSource={provider.appIds} rowKey={id => id}
          renderItem={id => <List.Item><Flex align="center" wrap gap={8} justify="space-between" style={{ width: '100%' }}>
            <Typography.Text>{appName(id)}</Typography.Text>
            <ActionPopconfirm title="撤销此 App 对该修订的使用授权？" onConfirm={() => save(() => revokeNativeOcrApp(provider, id))}>
              <Button size="small" disabled={disabled}>撤销 App 授权</Button>
            </ActionPopconfirm>
          </Flex></List.Item>} />}
        <Select aria-label="OCR 授权 App" showSearch optionFilterProp="label" placeholder="请选择 App"
          disabled={disabled} value={appId} options={apps.filter(option => !provider.appIds.includes(option.value))} onChange={setAppId} />
        <Flex justify="end"><Button disabled={!appId || disabled} onClick={() => {
          if (appId) void save(() => grantNativeOcrApp(provider, appId), () => setAppId(undefined));
        }}>添加 OCR App 授权</Button></Flex>
      </Flex></Card>}
      {manage && staged && <Flex justify="end">
        <Button type="primary" disabled={disabled || !provider.binding || provider.appIds.length === 0}
          onClick={() => void save(() => activateNativeOcrCredentialProvider(provider))}>激活修订</Button>
      </Flex>}
      {deployed && <Card size="small" title="部署选择参数"><Typography.Paragraph>
        <pre style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere', margin: 0 }}>{deploymentSelection(provider)}</pre>
        <CopyButton label="部署选择参数" value={deploymentSelection(provider)} />
      </Typography.Paragraph></Card>}
    </> : undefined} />;
}

function OcrRegistrationForm({ open, saving, loading, error, onClose, save }: {
  open: boolean; saving: boolean; loading: boolean; error: ReactNode; onClose: () => void; save: Save;
}) {
  const [form] = Form.useForm<NativeOcrRegistration>();
  const vendor = Form.useWatch('vendor', form);
  return <ProviderFormDialog title="登记 OCR 供应商修订" open={open} saving={saving} loading={loading} error={error} form={form} onClose={onClose}
    initialValues={{ textOperation: 'GENERAL_TEXT', singleOrientationMode: false, eraseSeal: true }}
    onSave={(value, onSuccess) => {
      const config = value.vendor === 'HUAWEI' ? value : { vendor: value.vendor, origin: value.origin, region: value.region };
      return save(() => registerNativeOcrCredentialProvider(config), onSuccess);
    }}>
    <Form.Item name="vendor" label="OCR 供应商" rules={[{ required: true }]}>
      <Select options={nativeOcrVendors.map(value => ({ value, label: vendorName[value] }))} />
    </Form.Item>
    <Form.Item name="origin" label="供应商 HTTPS 地址" dependencies={['vendor', 'region']} rules={[
      { required: true },
      { validator: async (_, value) => {
        const { vendor: selected, region } = form.getFieldsValue();
        if (value && selected && region) nativeOcrOrigin(value, selected, region);
      } }
    ]}><Input maxLength={512} /></Form.Item>
    <Form.Item name="region" label="OCR 地域" rules={[{ required: true },
      { pattern: /^[a-z][a-z0-9-]{0,62}$/, message: '请填写地域编码，如 cn-north-1' }
    ]}><Input maxLength={63} /></Form.Item>
    {vendor === 'HUAWEI' && <>
      <Form.Item name="projectId" label="华为云项目 ID" rules={[{ required: true },
        { pattern: /^[A-Za-z0-9_-]{1,64}$/, message: '项目 ID 仅支持字母、数字、下划线和短横线' }]}><Input maxLength={64} /></Form.Item>
      <Form.Item name="textOperation" label="文字识别方式" rules={[{ required: true }]}>
        <Select options={[{ value: 'GENERAL_TEXT', label: '通用文字' }, { value: 'BANK_RECEIPT', label: '银行回单' }]} />
      </Form.Item>
      <Form.Item name="singleOrientationMode" label="单一方向识别" valuePropName="checked"><Switch /></Form.Item>
      <Form.Item name="eraseSeal" label="去除印章" valuePropName="checked"><Switch /></Form.Item>
    </>}
  </ProviderFormDialog>;
}

function deploymentSelection(provider: NativeOcrCredentialProvider) {
  const key = `saasforge.ocr.${provider.vendor.toLowerCase()}`;
  const properties = [`${key}.managed-enabled=true`, `${key}.provider-id=${provider.providerId}`,
    `${key}.provider-revision=${provider.revision}`, `${key}.endpoint=${provider.origin}`, `${key}.region=${provider.region}`];
  if (provider.vendor === 'HUAWEI' && provider.projectId && provider.textOperation) {
    properties.push(`${key}.project-id=${provider.projectId}`, `${key}.text-operation=${provider.textOperation}`,
      `${key}.single-orientation-mode=${provider.singleOrientationMode ?? false}`, `${key}.erase-seal=${provider.eraseSeal ?? true}`);
  }
  return properties.join('\n');
}
