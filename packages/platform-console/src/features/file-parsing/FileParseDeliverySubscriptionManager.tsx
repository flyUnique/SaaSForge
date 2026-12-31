import { Alert, App, Button, Form, Input, Modal, Select, Space, Switch, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useEffect, useReducer, useState } from 'react';
import {
  createFileParseDeliverySubscription, listFileParseDeliverySubscriptions, updateFileParseDeliverySubscription
} from '../../shared/api/fileParseDeliveryApi';
import type {
  FileParseDeliveryConfiguration, FileParseDeliveryEvent, FileParseDeliverySubscription
} from '../../shared/api/fileParseDeliveryApi';
import { ApiError } from '../../shared/api/httpClient';
import { DEFAULT_PAGE_QUERY } from '../../shared/api/pageTypes';
import type { PageResult } from '../../shared/api/pageTypes';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { DraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';
import { useAuth } from '../auth/AuthProvider';
import { CredentialSelect } from '../credentials/CredentialSelect';
import { useCredentialSelectionAccess } from '../credentials/useCredentialSelectionAccess';
import { hasAllDataScopes } from '../permissions/dataScopeUtils';
import { usePermission } from '../permissions/usePermission';

type FormValues = FileParseDeliveryConfiguration & { code: string };

const EVENT_NAMES: Record<FileParseDeliveryEvent, string> = {
  CANDIDATE_READY: '候选结果就绪',
  PARSING_FAILED: '解析失败',
  ADOPTED: '结果已采纳'
};
const events = (Object.keys(EVENT_NAMES) as FileParseDeliveryEvent[]).map(value => ({ value, label: EVENT_NAMES[value] }));
const RESOURCE = 'file-parsing:delivery-subscription';

export function FileParseDeliverySubscriptionManager() {
  const { me, rolesSet, isSwitchingTenant } = useAuth();
  const { identity, canSelect } = useCredentialSelectionAccess('tenant');
  const read = usePermission([`${RESOURCE}:read`]);
  const canWrite = usePermission([`${RESOURCE}:write`]) && canSelect;
  if (!me || isSwitchingTenant || !read || !hasAllDataScopes([RESOURCE], me.dataScopes, rolesSet)) {
    return <ConsolePageHeader title="文件解析完成订阅"
      status={<Alert type="info" showIcon message="无权限查看完成订阅" />} />;
  }
  return <SubscriptionList key={`${identity}:${canWrite}`} canWrite={canWrite} />;
}

function SubscriptionList({ canWrite }: { canWrite: boolean }) {
  const { message } = App.useApp();
  const [form] = Form.useForm<FormValues>();
  const [query, setQuery] = useState(DEFAULT_PAGE_QUERY);
  const [page, setPage] = useState<PageResult<FileParseDeliverySubscription>>();
  const [revision, refresh] = useReducer((number: number) => number + 1, 0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string>();
  const [editing, setEditing] = useState<FileParseDeliverySubscription>();
  const [open, setOpen] = useState(false);
  const editor = useEditorInteraction({
    open, identity: editing?.id, onClose: () => setOpen(false)
  });
  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    setLoading(true);
    setError(undefined);
    void listFileParseDeliverySubscriptions(query, signal).then(result => {
      if (!signal.aborted) setPage(result);
    }).catch(() => {
      if (!signal.aborted) setError('完成订阅加载失败，请重试。');
    }).finally(() => {
      if (!signal.aborted) setLoading(false);
    });
    return () => controller.abort();
  }, [query, revision]);

  function edit(row?: FileParseDeliverySubscription) {
    if (!canWrite) return;
    setEditing(row);
    setOpen(true);
  }

  async function save(values: FormValues) {
    if (!canWrite || !open) return;
    const configuration = {
      endpoint: values.endpoint.trim(), eventKinds: values.eventKinds, active: values.active,
      credentialId: values.credentialId
    };
    return editor.submit(async current => {
      if (!current()) return;
      try {
        if (editing) await updateFileParseDeliverySubscription(editing.id, { ...configuration, versionNo: editing.versionNo });
        else await createFileParseDeliverySubscription({ ...configuration, code: values.code.trim() });
      } catch (failure) {
        if (!current()) return;
        if (failure instanceof ApiError && failure.code === 'FILE_PARSE_DELIVERY_SUBSCRIPTION_CONFLICT') {
          editor.setError('订阅编码已存在或配置已变更，请刷新后重试。');
        } else if (failure instanceof ApiError && failure.code === 'CREDENTIAL_SIGNING_ALGORITHM_MISMATCH') {
          editor.setError('请选择原生 HMAC-SHA256 签名凭据。');
        } else if (failure instanceof ApiError && failure.code === 'FILE_PARSE_DELIVERY_LOOPBACK_UNAPPROVED') {
          editor.setError('此回环地址需要服务器批准的完整地址。');
        } else if (failure instanceof ApiError && failure.code === 'FILE_PARSE_DELIVERY_SIGNING_KEY_TOO_SHORT') {
          editor.setError('签名凭据需要至少 16 字节的原生 HMAC-SHA256 材料。');
        } else if (failure instanceof ApiError && failure.code === 'FILE_PARSE_DELIVERY_SIGNING_KEY_FACT_REQUIRED') {
          editor.setError('此凭据版本需由授权人员轮换后再绑定。');
        } else {
          editor.setError('保存失败，请检查目标地址、签名凭据和维护权限。');
        }
        return;
      }
      if (!current()) return;
      editor.markClean();
      setOpen(false);
      message.success('完成订阅已保存');
      refresh();
    }, form);
  }

  const columns: ColumnsType<FileParseDeliverySubscription> = [
    { title: '订阅编码', dataIndex: 'code' },
    { title: '投递地址', dataIndex: 'endpoint', ellipsis: true, render: value => <Typography.Text>{value}</Typography.Text> },
    { title: '事件', key: 'events', render: (_, row) => row.eventKinds.map(kind => EVENT_NAMES[kind]).join('、') },
    { title: '状态', key: 'status', render: (_, row) => <StatusTag tone={row.active && row.bound ? 'success' : 'default'}>
      {row.active ? row.bound ? '启用' : '缺少凭据' : '停用'}
    </StatusTag> },
    { title: '操作', key: 'actions', render: (_, row) => canWrite
      ? <Button type="link" onClick={() => edit(row)}>编辑</Button> : null }
  ];

  return <Space direction="vertical" size={16} style={{ width: '100%' }}>
    <ConsolePageHeader title="文件解析完成订阅" primaryAction={<Space>
      <Button onClick={refresh} loading={loading}>刷新</Button>
      {canWrite && <Button type="primary" onClick={() => edit()}>新增订阅</Button>}
    </Space>} />
    <DataTableShell
      recordLayout={{ title: 'code', status: 'status', fields: ['endpoint', 'events'] }}
      columns={columns} dataSource={page?.items ?? []}
      loading={loading} error={error} onRetry={refresh} ariaLabel="完成订阅" emptyText="暂无完成订阅"
      pagination={{ ...query, total: page?.total ?? 0,
        onChange: (pageNo, pageSize) => {
          // Mark the query as pending before the pager unmounts so keyboard focus survives the read.
          setLoading(true);
          setPage(undefined);
          setQuery({ pageNo, pageSize });
        } }} />
    <Modal open={open && canWrite} title={editing ? '编辑完成订阅' : '新增完成订阅'}
      destroyOnHidden onCancel={() => void editor.close()} onOk={() => form.submit()} okText="保存" cancelText="取消"
      confirmLoading={editor.pending} maskClosable={!editor.pending} keyboard={!editor.pending} closable={!editor.pending}
      cancelButtonProps={{ disabled: editor.pending }}>
      {editor.error && <Alert type="error" showIcon message={editor.error} />}
      <DraftNavigationGuard blocked={editor.dirty} pending={editor.pending} />
      <Form form={form} layout="vertical" clearOnDestroy disabled={editor.pending} onValuesChange={() => { editor.markDirty(); editor.setError(undefined); }} onFinish={save}
        scrollToFirstError={{ focus: true }} initialValues={editing
          ? { code: editing.code, endpoint: editing.endpoint, eventKinds: editing.eventKinds, active: editing.active,
              credentialId: editing.credentialId ?? undefined }
          : { active: true, eventKinds: ['CANDIDATE_READY'] }}>
        <Form.Item name="code" label="订阅编码" rules={[
          { required: true, whitespace: true, message: '请填写订阅编码' },
          { pattern: /^[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}$/, message: '请以字母或数字开头，仅使用字母、数字、点、下划线和短横线' }
        ]} validateFirst>
          <Input aria-label="订阅编码" disabled={Boolean(editing) || editor.pending} maxLength={64} />
        </Form.Item>
        <Form.Item name="endpoint" label="投递地址" extra="回环 HTTP 仅支持服务器批准的完整地址。" rules={[{ required: true, whitespace: true, message: '请填写投递地址' }]}>
          <Input aria-label="投递地址" placeholder="https://receiver.example.com/callback" maxLength={2048} />
        </Form.Item>
        <Form.Item name="eventKinds" label="事件" rules={[{ type: 'array', required: true, min: 1, message: '请至少选择一个事件' }]}>
          <Select aria-label="事件" mode="multiple" options={events} />
        </Form.Item>
        <Form.Item name="active" label="启用订阅" valuePropName="checked">
          <Switch aria-label="启用订阅" />
        </Form.Item>
        <Form.Item name="credentialId" label="签名凭据" extra="选择原生 HMAC-SHA256 租户凭据。" dependencies={['active']}
          rules={[({ getFieldValue }) => ({ required: getFieldValue('active') === true, message: '启用订阅时请选择签名凭据' })]}>
          <CredentialSelect kinds={['SIGNING_KEY']} label="签名凭据" />
        </Form.Item>
      </Form>
    </Modal>
  </Space>;
}
