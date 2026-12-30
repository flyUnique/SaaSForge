import { IntegerFormItem } from '../../shared/design/IntegerFormItem';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { Alert, Checkbox, Form, Input, Modal, Select } from 'antd';
import { useEffect, useRef, useState } from 'react';

import { ApiError } from '../../shared/api/httpClient';
import type {
  MessageChannel,
  MessageChannelAccount,
  MessageChannelAccountPayload
} from '../../shared/api/notificationApi';
import {
  JsonObjectEditor,
  jsonObjectField,
  type JsonObjectEditorHandle
} from '../../shared/ui/JsonEditor/JsonObjectEditor';
import { externalChannelOptions } from './messageCatalog';
import { NotificationHttpAccountFields } from './NotificationHttpAccountFields';
import { CredentialSelect } from '../../features/credentials/CredentialSelect';
import { useHttpProfileAccess } from '../../features/http-profiles/useHttpProfileAccess';
import { useMessageManagementPermission } from '../../features/messages/useMessageManagementPermission';
import { hasMixedJsonArray } from '../../shared/ui/JsonEditor/jsonObjectEditorModel';
import { parseJsonForSubmission } from '../../shared/utils/jsonSource';

type MessageChannelAccountFormValues = {
  channel: MessageChannel;
  providerCode: string;
  accountName: string;
  senderName?: string;
  senderAddress?: string;
  robotName?: string;
  priority?: number;
  atAll?: boolean;
  changeDingTalkCredential?: boolean;
  dingTalkEndpoint?: string;
  dingTalkTokenCredentialId?: string;
  dingTalkSigningCredentialId?: string;
  httpEndpointProfileId?: string;
  callbackPath?: string;
};

type MessageChannelAccountModalProps = {
  open: boolean;
  saving: boolean;
  account?: MessageChannelAccount | null;
  onCancel: () => void;
  onSubmit: (payload: MessageChannelAccountPayload) => Promise<void> | void;
};

const providerCodePattern = /^[A-Za-z0-9._-]{2,60}$/;

export function MessageChannelAccountModal({
  open,
  saving,
  account,
  onCancel,
  onSubmit
}: MessageChannelAccountModalProps) {
  const [form] = Form.useForm<MessageChannelAccountFormValues>();
  const editor = useEditorInteraction({ open, identity: account, busy: saving, onClose: onCancel });
  const configPayloadRef = useRef<JsonObjectEditorHandle>(null);
  const configEdited = useRef(false);
  const [configPayload, setConfigPayload] = useState<Record<string, unknown>>({});
  const [configPayloadError, setConfigPayloadError] = useState<string>();
  const channel = Form.useWatch('channel', form);
  const activeChannel = channel ?? account?.channel ?? 'DINGTALK';
  const isDingTalk = activeChannel === 'DINGTALK';
  const isHttp = activeChannel === 'HTTP_CALLBACK';
  const http = useHttpProfileAccess();
  const canManage = useMessageManagementPermission();
  const profileId = Form.useWatch('httpEndpointProfileId', form);
  const canKeepBinding = !!account?.httpEndpointProfileId && account.httpEndpointProfileId === profileId;
  const bindingBlocked = !canManage || !http.canBind;
  const httpBlocked = isHttp && (bindingBlocked || (!http.canRead && !canKeepBinding));
  const changeDingTalkCredential = Form.useWatch('changeDingTalkCredential', form);
  const editDingTalkCredential = !account || changeDingTalkCredential;
  const existingDingTalkEndpoint = account?.dingTalkConfiguration?.endpoint;

  useEffect(() => {
    if (!open) {
      return;
    }
    const parsedConfig = parseAccountConfig(account?.configPayload);
    configEdited.current = false;
    form.setFieldsValue({
      channel: account?.channel ?? 'DINGTALK',
      providerCode: account?.providerCode ?? '',
      accountName: account?.accountName ?? '',
      senderName: account?.senderName,
      senderAddress: account?.senderAddress,
      robotName: account?.robotName,
      priority: account?.priority ?? 0,
      atAll: account?.atAll ?? false,
      changeDingTalkCredential: false,
      dingTalkEndpoint: account?.dingTalkConfiguration?.endpoint ?? 'https://oapi.dingtalk.com/robot/send',
      dingTalkTokenCredentialId: account?.dingTalkConfiguration?.tokenCredentialId,
      dingTalkSigningCredentialId: account?.dingTalkConfiguration?.signingCredentialId,
      httpEndpointProfileId: account?.httpEndpointProfileId,
      callbackPath: account?.callbackPath
    });
    setConfigPayload(parsedConfig.value);
    setConfigPayloadError(parsedConfig.error);
  }, [account, form, open]);

  async function handleFinish(values: MessageChannelAccountFormValues, isCurrent: () => boolean) {
    if (httpBlocked) return;
    const nextChannel = values.channel ?? 'DINGTALK';
    // Omitting an unedited configuration asks the service to retain its stored JSON.
    let config: string | undefined;
    if (nextChannel !== 'HTTP_CALLBACK' && (!account || configEdited.current)) {
      if (!configPayloadRef.current) return;
      try { config = JSON.stringify(configPayloadRef.current.validate()); }
      catch { return; }
    }
    const payload: MessageChannelAccountPayload = {
      channel: nextChannel,
      providerCode: trimRequired(values.providerCode),
      accountName: trimRequired(values.accountName),
      senderName: blankToUndefined(values.senderName),
      senderAddress: blankToUndefined(values.senderAddress),
      priority: values.priority ?? 0,
      ...(config !== undefined && { configPayload: config })
    };
    if (nextChannel === 'DINGTALK') {
      payload.robotName = trimOptional(values.robotName);
      payload.atAll = Boolean(values.atAll);
      payload.expectedVersion = account?.versionNo;
      if ((!account || values.changeDingTalkCredential) && values.dingTalkEndpoint && values.dingTalkTokenCredentialId) {
        payload.dingTalkSelection = {
          endpoint: values.dingTalkEndpoint.trim(),
          tokenCredentialId: values.dingTalkTokenCredentialId,
          signingCredentialId: values.dingTalkSigningCredentialId
        };
      }
    }
    if (nextChannel === 'HTTP_CALLBACK') {
      payload.httpEndpointProfileId = values.httpEndpointProfileId;
      payload.callbackPath = values.callbackPath?.trim();
      payload.configPayload = '{}';
    }
    try {
      await onSubmit(payload);
    } catch (failure) {
      if (!isCurrent()) return;
      if (failure instanceof ApiError && failure.code === 'MESSAGE_CHANNEL_ACCOUNT_DUPLICATED') {
        editor.reportFieldError(form, 'providerCode', '当前通道的供应商编码已存在，请更换编码。');
        return;
      }
      throw failure;
    }
  }

  return (
    <Modal
      title={account ? '编辑通道账号' : '新增通道账号'}
      open={open}
      confirmLoading={editor.pending}
      keyboard={!editor.pending}
      closable={!editor.pending}
      maskClosable={!editor.pending}
      cancelButtonProps={{ disabled: editor.pending }}
      okButtonProps={{ disabled: httpBlocked }}
      okText="保存"
      cancelText="取消"
      onCancel={() => void editor.close()}
      onOk={() => form.submit()}
      destroyOnHidden
      afterOpenChange={(nextOpen) => {
        if (!nextOpen) {
          form.resetFields();
          setConfigPayload({});
          setConfigPayloadError(undefined);
        }
      }}
    >
      {editor.error && <Alert type="error" showIcon message={editor.error} />}
      <Form<MessageChannelAccountFormValues> disabled={editor.pending} scrollToFirstError={{ focus: true }} onValuesChange={editor.markDirty}
        form={form}
        layout="vertical"
        onFinish={(values) => editor.submit(isCurrent => handleFinish(values, isCurrent), form)}
      >
        <Form.Item
          label="通道"
          name="channel"
          rules={[{ required: true, message: '请选择通道' }]}
        >
          <Select options={externalChannelOptions} disabled={(Boolean(account)) || editor.pending} />
        </Form.Item>
        <Form.Item
          label="供应商编码"
          name="providerCode"
          rules={[
            { required: true, whitespace: true, message: '请填写供应商编码' },
            {
              pattern: providerCodePattern,
              message: '供应商编码只能包含字母、数字、点、下划线和短横线，长度 2-60'
            }
          ]}
        >
          <Input placeholder={providerPlaceholder(activeChannel)} allowClear />
        </Form.Item>
        <Form.Item
          label="账号名称"
          name="accountName"
          rules={[{ required: true, whitespace: true, message: '请填写账号名称' }]}
        >
          <Input placeholder={accountNamePlaceholder(activeChannel)} allowClear />
        </Form.Item>
        <Form.Item label="发送方名称" name="senderName">
          <Input placeholder="SaaSForge" allowClear />
        </Form.Item>
        <Form.Item label="发送方地址" name="senderAddress">
          <Input placeholder={senderAddressPlaceholder(activeChannel)} allowClear />
        </Form.Item>
        <IntegerFormItem
          label="优先级"
          name="priority"
          required={false}
          min={0}
          max={9999}
          inputProps={{ style: { width: '100%' } }}
        />
        {isDingTalk ? (
          <>
            <Form.Item label="机器人名称" name="robotName">
              <Input placeholder="运营机器人" allowClear />
            </Form.Item>
            <Form.Item name="atAll" valuePropName="checked">
              <Checkbox>@所有人</Checkbox>
            </Form.Item>
            {account && <Form.Item name="changeDingTalkCredential" valuePropName="checked"
              extra={account.credentialConfigured ? '已配置托管凭据' : '当前凭据不可用，可重新选择'}>
              <Checkbox>更改机器人目标或凭据</Checkbox>
            </Form.Item>}
            {editDingTalkCredential && <>
              <Form.Item label="机器人公开地址" name="dingTalkEndpoint" extra="仅填写 HTTPS 地址。访问令牌和签名从租户凭据选择。"
                rules={[
                  { required: true, whitespace: true, message: '请填写机器人公开地址' },
                  { validator: (_, value) => validateDingTalkEndpoint(value, existingDingTalkEndpoint) }
                ]}>
                <Input placeholder="https://oapi.dingtalk.com/robot/send" maxLength={2048} allowClear />
              </Form.Item>
              <Form.Item label="访问令牌凭据" name="dingTalkTokenCredentialId"
                rules={[{ required: true, message: '请选择租户 API Key 凭据' }]}>
                <CredentialSelect scope="tenant" kinds={['API_KEY']} label="访问令牌凭据" />
              </Form.Item>
              <Form.Item label="签名凭据（可选）" name="dingTalkSigningCredentialId" extra="选择原生 HMAC-SHA256 签名凭据。">
                <CredentialSelect scope="tenant" kinds={['SIGNING_KEY']} label="签名凭据" />
              </Form.Item>
            </>}
          </>
        ) : null}
        {isHttp ? <NotificationHttpAccountFields blocked={bindingBlocked} canRead={http.canRead} keepBinding={canKeepBinding} /> : null}
        {!isHttp ? <Form.Item {...jsonObjectField('扩展配置 JSON')} extra={configPayloadDescription(activeChannel)}>
          {configPayloadError ? (
            <Alert
              type="warning"
              showIcon
              message={configPayloadError}
              style={{ marginBottom: 12 }}
            />
          ) : <JsonObjectEditor
            onEdit={() => { configEdited.current = true; editor.markDirty(); }}
            key={`${account?.id ?? 'new'}-${activeChannel}`}
            ref={configPayloadRef}
            value={configPayload}
            addButtonLabel="新增配置项"
            emptyText="暂无扩展配置"
            ariaLabelPrefix="通道账号配置"
          />}
        </Form.Item> : null}
      </Form>
    </Modal>
  );
}

function trimRequired(value: string) {
  return value.trim();
}

function blankToUndefined(value?: string) {
  if (value == null || value.trim() === '') {
    return undefined;
  }
  return value.trim();
}

function trimOptional(value?: string) {
  return value == null ? undefined : value.trim();
}

function providerPlaceholder(channel: MessageChannel) {
  if (channel === 'HTTP_CALLBACK') return 'http-callback';
  if (channel === 'EMAIL') {
    return 'smtp';
  }
  if (channel === 'SMS') {
    return 'sms';
  }
  return 'ops-alerts';
}

function accountNamePlaceholder(channel: MessageChannel) {
  if (channel === 'HTTP_CALLBACK') return '回调接收端';
  if (channel === 'EMAIL') {
    return '网易企业邮箱';
  }
  if (channel === 'SMS') {
    return '短信通道';
  }
  return '运营提醒群';
}

function senderAddressPlaceholder(channel: MessageChannel) {
  if (channel === 'EMAIL') {
    return 'notice@example.com';
  }
  if (channel === 'SMS') {
    return '+85230000000';
  }
  return '可选';
}

function configPayloadDescription(channel: MessageChannel) {
  if (channel === 'SMS') {
    return '例如 providerRoute: TENCENT_CLOUD';
  }
  if (channel === 'EMAIL') {
    return '例如 region: ap-east-1';
  }
  return '机器人名称、@所有人和凭证使用上方独立字段；这里只维护低敏扩展配置';
}

function parseAccountConfig(configPayload?: string): {
  value: Record<string, unknown>;
  error?: string;
} {
  try {
    const parsed = parseJsonForSubmission(configPayload == null || configPayload.trim() === '' ? '{}' : configPayload);
    if (!parsed || Array.isArray(parsed) || typeof parsed !== 'object' || hasMixedJsonArray(parsed)) {
      throw new Error('config payload must be a JSON object');
    }
    return { value: parsed as Record<string, unknown> };
  } catch {
    return {
      value: {},
      error: '编辑器无法完整还原扩展配置。本次保存将保留原配置。'
    };
  }
}

async function validateDingTalkEndpoint(value?: string, current?: string) {
  const endpoint = blankToUndefined(value);
  if (!endpoint || endpoint === current) return;
  try {
    const url = new URL(endpoint);
    if (url.protocol !== 'https:' || url.hostname !== 'oapi.dingtalk.com' || url.port || url.username || url.password
        || url.pathname !== '/robot/send' || url.hash) {
      throw new Error();
    }
    const reserved = new Set(['accesstoken', 'token', 'sign', 'signature', 'signingsecret', 'timestamp',
      'authorization', 'apikey', 'secret', 'webhookurl', 'password']);
    for (const key of url.searchParams.keys()) {
      if (reserved.has(key.toLowerCase().replace(/[^a-z0-9]/g, ''))) throw new Error();
    }
  } catch {
    throw new Error('请填写钉钉机器人公开 HTTPS 地址，凭据从下方选择');
  }
}
