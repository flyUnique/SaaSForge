import { CopyableText } from '../../shared/design/CopyableText';
import { ActionPopconfirm } from '../../shared/design/ActionPopconfirm';
import { PlusOutlined } from '@ant-design/icons';
import { Alert, Button, Card, Descriptions, Flex, Form, Input, List, Modal, Select, Tag, Typography } from 'antd';
import { useCallback, useEffect, useId, useState } from 'react';
import type { CredentialRecordScope } from '../../entities/credential/types';
import { credentialPermissions } from '../../iam/consoleMenuCatalog';
import {
  bindHttpProvider,
  listHttpProviders,
  registerHttpProvider,
  reviseHttpProvider,
  unbindHttpProvider,
  type HttpProviderRegistration,
  type HttpProviderSelection
} from '../../shared/api/httpProviderCredentialApi';
import { ApiError } from '../../shared/api/httpClient';
import { httpProviderEndpoint } from './credentialEndpoint';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { usePermission } from '../permissions/usePermission';
import { CredentialSelect } from './CredentialSelect';

const kinds = { API_KEY: ['API_KEY'], BEARER: ['BEARER_TOKEN'] } as const;
const protocols = { OPENAI_COMPATIBLE: 'OpenAI 兼容', CUSTOM_OCR: '自定义 HTTP OCR', MANAGED_FUNCTION_OPENAI: '托管函数 OpenAI',
  OPENAI_COMPATIBLE_MODELS: 'OpenAI 模型目录' };
const schemes = { API_KEY: 'API Key', BEARER: 'Bearer Token' };
const scopeNames = { tenant: '当前租户', app: '当前 App', platform: '平台全局' };
const listFailures = {
  unavailable: '当前后端未提供 HTTP 服务商接口。',
  forbidden: '当前身份无权查看此归属的 HTTP 服务商。',
  failed: 'HTTP 服务商列表加载失败。'
} as const;

export function HttpProviderSettings({ scope, onOverlayChange }: {
  scope: CredentialRecordScope;
  onOverlayChange?: (open: boolean) => void;
}) {
  const permissions = credentialPermissions(scope);
  const canRegister = usePermission(['credential:http-provider:manage', permissions.read, permissions.bind, permissions.use], 'all');
  const requests = useRequestEpoch();
  const [providers, setProviders] = useState<HttpProviderSelection[]>([]);
  const [listFailure, setListFailure] = useState<keyof typeof listFailures>();
  const [loading, setLoading] = useState(true);
  const [editorOpen, setEditorOpen] = useState(false);
  const [editing, setEditing] = useState<HttpProviderSelection>();
  const [binding, setBinding] = useState<HttpProviderSelection>();
  const [bindingOpen, setBindingOpen] = useState(false);
  const overlayOpen = (canRegister && editorOpen) || bindingOpen;

  useEffect(() => {
    onOverlayChange?.(overlayOpen);
    return () => onOverlayChange?.(false);
  }, [onOverlayChange, overlayOpen]);

  const load = useCallback(async () => {
    const current = requests.begin('http-provider-list');
    setLoading(true);
    setListFailure(undefined);
    try {
      const items = await listHttpProviders(scope);
      if (current()) setProviders(items);
    } catch (error) {
      if (current()) {
        const status = error instanceof ApiError ? error.status : undefined;
        setListFailure(status === 404 ? 'unavailable' : status === 403 ? 'forbidden' : 'failed');
      }
    } finally {
      if (current()) setLoading(false);
    }
  }, [requests, scope]);

  useEffect(() => { void load(); }, [load]);

  function openEditor(provider?: HttpProviderSelection) {
    setEditing(provider);
    setEditorOpen(true);
  }

  function replaceProvider(updated: HttpProviderSelection) {
    setProviders(items => items.map(item => item.id === updated.id ? updated : item));
  }

  return (
    <Flex vertical gap={12} aria-busy={loading}>
      {listFailure ? <Alert type={listFailure === 'failed' ? 'error' : 'info'} showIcon message={listFailures[listFailure]}
        action={listFailure === 'failed' && <Button onClick={() => void load()}>重新加载</Button>} /> : <>
        {!loading && <Flex align="center" justify="space-between" gap={8} wrap>
          <Typography.Text type="secondary">{scopeNames[scope]} · {providers.length} 个服务商</Typography.Text>
          {canRegister && <Button type="primary" icon={<PlusOutlined aria-hidden />} onClick={() => openEditor()}>登记服务商</Button>}
        </Flex>}
        <List loading={loading} split={false} dataSource={providers} rowKey="id"
          locale={{ emptyText: '暂无已登记服务商' }} renderItem={provider => <List.Item style={{ padding: '0 0 12px' }}>
            <ProviderCard provider={provider}
              onEdit={canRegister ? () => openEditor(provider) : undefined} onUpdate={replaceProvider}
              onBind={() => { setBinding(provider); setBindingOpen(true); }} />
          </List.Item>} />
      </>}
      {canRegister && <HttpProviderEditor key={`connection:${editing?.id ?? 'new'}`} open={editorOpen} scope={scope} provider={editing}
        onClose={() => setEditorOpen(false)} onSave={item => {
          if (editing) replaceProvider(item);
          else setProviders(previous => [...previous, item]);
        }} />}
      {binding && <ProviderBindingEditor key={`binding:${binding.id}`} open={bindingOpen} provider={binding} scope={scope}
        onClose={() => setBindingOpen(false)} onSave={replaceProvider} />}
    </Flex>
  );
}

function HttpProviderEditor({ open, scope, provider, onClose, onSave }: {
  open: boolean;
  scope: CredentialRecordScope;
  provider: HttpProviderSelection | undefined;
  onClose: () => void;
  onSave: (item: HttpProviderSelection) => void;
}) {
  const formId = useId();
  const [form] = Form.useForm<HttpProviderRegistration>();
  const protocol = Form.useWatch('protocol', form) ?? provider?.protocol;
  const editor = useEditorInteraction({ open, onClose });
  const navigation = useDraftNavigationGuard(open && editor.dirty, undefined, { pending: open && editor.pending });

  function save(value: HttpProviderRegistration) {
    return editor.submit(async current => {
      const item = provider
        ? await reviseHttpProvider(provider, value.endpoint, value.scheme)
        : await registerHttpProvider(scope, {
          ...value, providerCode: value.protocol === 'CUSTOM_OCR' ? 'custom-http' : value.providerCode
        });
      if (!current()) return;
      onSave(item);
      editor.markClean();
      onClose();
    });
  }

  return <>
    {open && navigation.hasRouter && <DraftRouteGuard blocked={editor.dirty} pending={editor.pending} />}
    <Modal open={open} title={provider ? '修订连接' : '登记服务商'} width={520} destroyOnHidden
      onCancel={() => void editor.close()} okText={provider ? '保存新修订' : '保存'} cancelText="取消"
      confirmLoading={editor.pending} keyboard={!editor.pending} closable={!editor.pending} maskClosable={!editor.pending}
      okButtonProps={{ htmlType: 'submit', form: formId }} cancelButtonProps={{ disabled: editor.pending }}>
      {editor.error && <Alert type="error" showIcon message={editor.error} />}
      <Form id={formId} form={form} layout="vertical" preserve={false} disabled={editor.pending}
        initialValues={provider ?? { protocol: 'OPENAI_COMPATIBLE', scheme: 'API_KEY' }}
        scrollToFirstError={{ focus: true }} onValuesChange={editor.markDirty} onFinish={save}>
        <Form.Item name="protocol" label="协议" rules={[{ required: true }]}>
          <Select disabled={!!provider} options={Object.entries(protocols)
            .filter(([value]) => value !== 'OPENAI_COMPATIBLE_MODELS' || scope === 'platform')
            .map(([value, label]) => ({ value, label }))} />
        </Form.Item>
        {protocol !== 'CUSTOM_OCR' && <Form.Item name="providerCode" label="服务商编码" rules={[
          { required: true, whitespace: true },
          { pattern: /^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$/, message: '编码须以字母或数字开头，可包含点、短横线和下划线' }
        ]}>
          <Input disabled={!!provider} maxLength={64} autoFocus={!provider} />
        </Form.Item>}
        <Form.Item name="endpoint" label={protocol === 'OPENAI_COMPATIBLE_MODELS' ? '完整 GET 地址' : '完整 POST 地址'}
          dependencies={['protocol']} rules={[
            { required: true, whitespace: true },
            { validator: async (_, value) => {
              if (value) httpProviderEndpoint(value, form.getFieldValue('protocol'));
            } }
          ]}>
          <Input maxLength={2048} autoFocus={!!provider} />
        </Form.Item>
        <Form.Item name="scheme" label="凭据类型" rules={[{ required: true }]}>
          <Select options={Object.entries(schemes).map(([value, label]) => ({ value, label }))} />
        </Form.Item>
      </Form>
    </Modal>
  </>;
}

function ProviderCard({ provider, onEdit, onBind, onUpdate }: {
  provider: HttpProviderSelection;
  onEdit: (() => void) | undefined;
  onBind: () => void;
  onUpdate: (provider: HttpProviderSelection) => void;
}) {
  const requests = useRequestEpoch();
  const removal = useSubmissionLock();
  const [failed, setFailed] = useState(false);
  useEffect(() => setFailed(false), [provider.revision]);

  function removeBinding() {
    if (!provider.canChange || !provider.bindingId || removal.isLocked()) return Promise.resolve();
    const current = requests.begin('http-provider-unbind');
    setFailed(false);
    return removal.run(async () => {
      try {
        await unbindHttpProvider(provider);
        if (current()) onUpdate({ ...provider, bindingId: undefined, bindingVersion: undefined, credentialId: undefined });
      } catch {
        if (current()) setFailed(true);
      }
    });
  }

  return <Card size="small" style={{ width: '100%', minWidth: 0 }}
    title={<Typography.Text strong ellipsis={{ tooltip: provider.providerCode }}>{provider.providerCode}</Typography.Text>}
    extra={<Tag color={provider.credentialId ? 'success' : 'default'} style={{ marginInlineEnd: 0 }}>
      {provider.credentialId ? '已绑定' : '待绑定'}
    </Tag>}>
    <Flex vertical gap={12}>
      <Descriptions size="small" column={{ xs: 1, sm: 2, md: 2, lg: 2, xl: 2, xxl: 2 }} items={[
        { key: 'protocol', label: '协议', children: protocols[provider.protocol] },
        { key: 'revision', label: '修订', children: provider.revision },
        { key: 'endpoint', label: provider.protocol === 'OPENAI_COMPATIBLE_MODELS' ? 'GET 地址' : 'POST 地址', span: 'filled', children:
          <CopyableText style={{ overflowWrap: 'anywhere' }} label="服务地址" value={provider.endpoint} /> },
        { key: 'scheme', label: '凭据类型', children: schemes[provider.scheme] },
        { key: 'providerId', label: '服务商 ID', children: <CopyableText label="服务商 ID" value={provider.id} /> },
        ...(provider.credentialId ? [{ key: 'credentialId', label: '凭据 ID', children: <CopyableText label="凭据 ID" value={provider.credentialId} /> }] : [])
      ]} />
      {provider.canChange && <Flex justify="end" gap={8} wrap>
        {onEdit && <Button disabled={removal.pending} onClick={onEdit}>修订连接</Button>}
        {provider.bindingId ? <ActionPopconfirm title="解除服务商凭据绑定？"
          description="解除后，使用此连接的请求可能无法通过认证。" okText="解除绑定" okButtonProps={{ danger: true }}
          onConfirm={removeBinding}>
          <Button danger loading={removal.pending}>解除凭据绑定</Button>
        </ActionPopconfirm> : <Button onClick={onBind}>绑定凭据</Button>}
      </Flex>}
      {failed && <Alert type="error" showIcon message="解除凭据绑定失败，请重试。" />}
    </Flex>
  </Card>;
}

function ProviderBindingEditor({ open, provider, scope, onClose, onSave }: {
  open: boolean;
  provider: HttpProviderSelection;
  scope: CredentialRecordScope;
  onClose: () => void;
  onSave: (provider: HttpProviderSelection) => void;
}) {
  const formId = useId();
  const [form] = Form.useForm<{ credentialId: string }>();
  const editor = useEditorInteraction({ open, onClose });
  const navigation = useDraftNavigationGuard(open && editor.dirty, undefined, { pending: open && editor.pending });

  return <>
    {open && navigation.hasRouter && <DraftRouteGuard blocked={editor.dirty} pending={editor.pending} />}
    <Modal open={open} title="绑定凭据" width={520} destroyOnHidden
      onCancel={() => void editor.close()} okText="确认绑定" cancelText="取消"
      confirmLoading={editor.pending} keyboard={!editor.pending} closable={!editor.pending} maskClosable={!editor.pending}
      okButtonProps={{ htmlType: 'submit', form: formId }} cancelButtonProps={{ disabled: editor.pending }}>
      <Flex vertical gap={12}>
        <Descriptions size="small" column={1} items={[
          { key: 'provider', label: '服务商', children: provider.providerCode },
          { key: 'revision', label: '修订', children: provider.revision }
        ]} />
        {editor.error && <Alert type="error" showIcon message={editor.error} />}
        <Form form={form} id={formId} layout="vertical" preserve={false} disabled={editor.pending}
          scrollToFirstError={{ focus: true }} onValuesChange={editor.markDirty} onFinish={({ credentialId }) => editor.submit(async current => {
            try {
              const result = await bindHttpProvider(provider, credentialId);
              if (!current()) return;
              onSave(result);
              editor.markClean();
              onClose();
            } catch (error) {
              if (!current()) return;
              if (!(error instanceof ApiError) || error.code !== 'CREDENTIAL_INACTIVE') throw error;
              form.setFieldValue('credentialId', undefined);
              editor.reportFieldError(form, 'credentialId', '当前凭据已停用或过期，请重新选择');
            }
          })}>
          <Form.Item name="credentialId" label="通用凭据" rules={[{ required: true, message: '请选择凭据。' }]}>
            <CredentialSelect label={`${provider.providerCode} 凭据`} scope={scope} kinds={kinds[provider.scheme]} disabled={editor.pending} autoFocus />
          </Form.Item>
        </Form>
      </Flex>
    </Modal>
  </>;
}
