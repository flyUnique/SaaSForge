import { ConfirmationError } from '../../shared/design/useFeedback';
import { ActionPopconfirm } from '../../shared/design/ActionPopconfirm';
import { Alert, Button, Card, Flex, Form, Input, List, Select, Space, Tag, Typography } from 'antd';
import { useState } from 'react';
import type { ReactNode } from 'react';
import { credentialPermissions } from '../../iam/consoleMenuCatalog';
import {
  bindTencentSmsCredential,
  grantTencentSmsApp,
  listTencentSmsCredentialProviders,
  registerTencentSmsCredentialProvider,
  reviseTencentSmsCredentialProvider,
  selectTencentSmsApp,
  unbindTencentSmsCredential,
  type TencentSmsConfiguration,
  type TencentSmsCredentialProvider,
  type TencentSmsCredentialRevision,
  type TencentSmsCredentialWorkspace
} from '../../shared/api/tencentSmsCredentialApi';
import { usePermission } from '../permissions/usePermission';
import { CredentialSelect } from './CredentialSelect';
import { ProviderFormDialog, ProviderRevisionCard, ProviderStatus, useAppOptions, useNativeSettings, type AppOption, type Save } from './NativeProviderSettingsShared';

const platform = credentialPermissions('platform');
const notificationManage = 'notification:message:manage';
const cloudKinds = ['CLOUD_ACCESS_KEY'] as const;

export function TencentSmsSettings() {
  const state = useNativeSettings(listTencentSmsCredentialProviders);
  const canWrite = usePermission([notificationManage, platform.write], 'all');
  const canBind = usePermission([notificationManage, platform.bind, platform.use], 'all');
  const options = useAppOptions(canWrite && state.data !== undefined);
  const [registering, setRegistering] = useState(false);
  const disabled = state.loading || state.saving;
  const mutationError = !state.saving && state.mutationError && <ConfirmationError message={state.mutationError} />;
  return <Flex vertical gap={8}>
    <ProviderStatus available={state.available} error={state.error} loading={state.loading} reload={state.load} />
    {state.data && <>
      {canWrite && <Flex justify="end"><Button type="primary" disabled={disabled} onClick={() => {
        state.clearMutationError(); setRegistering(true);
      }}>登记短信供应商</Button></Flex>}
      <List dataSource={state.data.providers} rowKey="providerId" locale={{ emptyText: '暂无腾讯云短信供应商' }}
        renderItem={provider => <List.Item style={{ paddingInline: 0 }}><SmsProvider provider={provider} workspace={state.data!} appOptions={options}
          canWrite={canWrite} canBind={canBind} saving={state.saving} loading={state.loading} error={mutationError}
          onOpen={state.clearMutationError} save={state.save} /></List.Item>} />
      {canWrite && <SmsConfigurationForm title="登记短信供应商" open={registering} saving={state.saving} loading={state.loading}
        error={mutationError} onClose={() => setRegistering(false)} save={state.save} action={registerTencentSmsCredentialProvider} />}
    </>}
  </Flex>;
}

function SmsProvider({ provider, workspace, appOptions, canWrite, canBind, saving, loading, error, onOpen, save }: {
  provider: TencentSmsCredentialProvider; workspace: TencentSmsCredentialWorkspace; appOptions: AppOption[];
  canWrite: boolean; canBind: boolean; saving: boolean; loading: boolean; error: ReactNode; onOpen: () => void; save: Save;
}) {
  const [editing, setEditing] = useState(false);
  const [appId, setAppId] = useState<string>();
  const [revision, setRevision] = useState<string>();
  const grants = workspace.appGrants.filter(grant => grant.providerId === provider.providerId);
  const authorized = grants.filter(item => item.authorized);
  const grant = grants.find(item => item.appId === appId);
  const selection = workspace.appSelections.find(item => item.appId === appId);
  // The management endpoint returns registrations in ascending revision order.
  const revisions = [...provider.revisions].sort((a, b) => b.revision.localeCompare(a.revision, 'en', { numeric: true }));
  const latest = revisions[0];
  const available = revisions.filter(item => item.ready);
  const chosen = available.find(item => item.revision === revision);
  const disabled = saving || loading;
  return <ProviderRevisionCard title={provider.providerCode} busy={disabled} actionLabel={canWrite || canBind ? '配置供应商' : '查看供应商'}
    status={latest && <Tag color={latest.ready ? 'green' : 'gold'}>{latest.ready ? '最新修订可用' : latest.bindingId ? '最新修订凭据不可用' : '最新修订待绑定'}</Tag>}
    items={[
      { key: 'revision', label: '最新修订', children: latest?.revision ?? '暂无' },
      { key: 'region', label: '腾讯云地域', children: latest?.region ?? '暂无' },
      { key: 'apps', label: '已授权 App', children: authorized.length }
    ]} error={editing ? undefined : error} nestedEditorOpen={editing}
    onOpen={() => { setAppId(undefined); setRevision(undefined); onOpen(); }} settings={<>
    {canWrite && latest && <Flex justify="end"><Button type="primary" disabled={disabled} onClick={() => {
      onOpen(); setEditing(true);
    }}>新增供应商修订</Button></Flex>}
    <List size="small" dataSource={revisions} rowKey="registrationId" locale={{ emptyText: '暂无短信供应商修订' }}
      renderItem={item => <List.Item style={{ paddingInline: 0 }}><SmsRevision providerId={provider.providerId}
        revision={item} canBind={canBind} disabled={disabled} save={save} /></List.Item>} />
    <Card size="small" title="App 授权"><Flex vertical gap={12}>
      <List size="small" dataSource={authorized} rowKey="appId" locale={{ emptyText: '暂无授权 App' }} renderItem={item => {
        const active = workspace.appSelections.find(choice => choice.appId === item.appId && choice.providerId === provider.providerId);
        const name = appOptions.find(option => option.value === item.appId)?.label ?? item.appId;
        const usable = active && available.some(option => option.registrationId === active.registrationId);
        return <List.Item><Space wrap><Typography.Text>{name}</Typography.Text><Tag>{!active ? '已授权' : usable
          ? `使用修订 ${active.revision}` : `修订 ${active.revision} 不可用`}</Tag></Space></List.Item>;
      }} />
      {canWrite && <>
        <Select aria-label="短信授权 App" options={appOptions} value={appId} showSearch optionFilterProp="label" placeholder="请选择 App"
          onChange={value => { setAppId(value); setRevision(undefined); }} disabled={disabled} />
        {appId && <Flex justify="end">
          {!grant?.authorized && <Button disabled={disabled} onClick={() => void save(() =>
            grantTencentSmsApp(appId, provider.providerId, grant?.versionNo ?? '0', true))}>授权使用</Button>}
          {grant?.authorized && <ActionPopconfirm title="撤销此 App 的腾讯云短信供应商授权？"
            onConfirm={() => save(() => grantTencentSmsApp(appId, provider.providerId, grant.versionNo, false), () => setRevision(undefined))}>
            <Button disabled={disabled}>撤销授权</Button>
          </ActionPopconfirm>}
        </Flex>}
        {appId && grant?.authorized && <>
          <Select aria-label="短信派发修订" value={chosen?.revision} onChange={setRevision} disabled={disabled} placeholder="选择可用修订"
            options={available.map(item => ({ value: item.revision, label: `修订 ${item.revision}` }))} />
          <Flex justify="end"><Button disabled={!chosen || disabled} onClick={() => {
            if (chosen) void save(() => selectTencentSmsApp(appId, provider.providerId, chosen.revision, selection?.versionNo ?? '0'),
              () => setRevision(undefined));
          }}>设为 App 当前修订</Button></Flex>
        </>}
      </>}
    </Flex></Card>
    {canWrite && latest && <SmsConfigurationForm title="新增供应商修订" submitLabel="保存新修订" open={editing}
        saving={saving} loading={loading} error={error} save={save} onClose={() => setEditing(false)}
        current={{ providerCode: provider.providerCode, region: latest.region, sdkAppId: latest.sdkAppId,
          templateIds: latest.templateIds, ...(latest.sign ? { sign: latest.sign } : {}),
          ...(latest.senderId ? { senderId: latest.senderId } : {}) }}
        action={config => reviseTencentSmsCredentialProvider(provider, config)} />}
  </>} />;
}

function SmsRevision({ providerId, revision, canBind, disabled, save }: {
  providerId: string; revision: TencentSmsCredentialRevision; canBind: boolean; disabled: boolean; save: Save;
}) {
  const [credentialId, setCredentialId] = useState<string>();
  return <Card size="small" title={`修订 ${revision.revision}`} style={{ width: '100%', minWidth: 0 }}><Flex vertical gap={8}>
    <Typography.Text style={{ overflowWrap: 'anywhere' }}>{revision.region} · 模板 {revision.templateIds.join('、')}</Typography.Text>
    <Typography.Text type="secondary" style={{ overflowWrap: 'anywhere' }}>{revision.credentialId ? `凭据 ${revision.credentialId} · 绑定 ${revision.bindingId}` : '待绑定凭据'}</Typography.Text>
    {canBind && <>
      <CredentialSelect scope="platform" cloudVendor="TENCENT" kinds={cloudKinds} label={`腾讯云短信凭据（修订 ${revision.revision}）`}
        disabled={disabled} {...(credentialId ? { value: credentialId } : {})} onChange={setCredentialId} />
      {revision.bindingId && !revision.ready && <Alert type="warning" showIcon message="绑定凭据不可用，请核对凭据状态或更换绑定" />}
      <Space wrap>
        <Button type="primary" disabled={!credentialId || disabled} onClick={() => {
          if (credentialId) void save(() => bindTencentSmsCredential(providerId, revision, credentialId), () => setCredentialId(undefined));
        }}>绑定短信凭据</Button>
        {revision.bindingId && revision.bindingVersion !== undefined && <ActionPopconfirm title="解除此修订的凭据绑定？"
          onConfirm={() => save(() => unbindTencentSmsCredential(providerId, revision))}>
          <Button disabled={disabled}>解除绑定</Button>
        </ActionPopconfirm>}
      </Space>
    </>}
  </Flex></Card>;
}

type SmsForm = Omit<TencentSmsConfiguration, 'templateIds'> & { templateIds: string };

function SmsConfigurationForm({ title, submitLabel, current, open, saving, loading, error, onClose, save, action }: {
  title: string; submitLabel?: string; current?: TencentSmsConfiguration; open: boolean; saving: boolean; loading: boolean;
  error: ReactNode; onClose: () => void; save: Save; action: (config: TencentSmsConfiguration) => Promise<void>;
}) {
  const [form] = Form.useForm<SmsForm>();
  return <ProviderFormDialog title={title} submitLabel={submitLabel} open={open} saving={saving} loading={loading} error={error} form={form} onClose={onClose}
    initialValues={current ? { ...current, templateIds: current.templateIds.join(',') } : { region: 'ap-guangzhou' }}
    onSave={(value, onSuccess) => save(() => action({
      ...value, sign: value.sign || undefined, senderId: value.senderId || undefined,
      templateIds: [...new Set(value.templateIds.split(/[,，]/).map(item => item.trim()).filter(Boolean))]
    }), onSuccess)}>
    <Form.Item name="providerCode" label="短信供应商编码" rules={[{ required: true, whitespace: true, max: 60 }]}><Input disabled={!!current || saving || loading} /></Form.Item>
    <Form.Item name="sdkAppId" label="短信 SDK AppID" rules={[{ required: true, whitespace: true, max: 128 }]}><Input /></Form.Item>
    <Form.Item name="region" label="腾讯云地域" rules={[{ required: true },
      { pattern: /^[a-z][a-z0-9-]{1,63}$/, message: '请输入腾讯云地域编码，如 ap-guangzhou' }]}><Input /></Form.Item>
    <Form.Item name="sign" label="短信签名"><Input maxLength={256} /></Form.Item>
    <Form.Item name="senderId" label="国际短信 Sender ID"><Input maxLength={128} /></Form.Item>
    <Form.Item name="templateIds" label="供应商模板 ID（逗号分隔）"
      rules={[{ required: true }, { pattern: /^\s*\d{1,128}(?:\s*[,，]\s*\d{1,128})*\s*$/, message: '请输入以逗号分隔的模板 ID' }]}>
      <Input />
    </Form.Item>
  </ProviderFormDialog>;
}
