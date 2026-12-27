import { CopyableText } from '../../shared/design/CopyableText';
import { ActionPopconfirm } from '../../shared/design/ActionPopconfirm';
import { Alert, Button, Flex, Form, Input, List, Select, Space, Spin, Tag, Typography } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import {
  bindPlatformStorageTarget,
  listPlatformStorageTargets,
  registerPlatformStorageTarget,
  selectPlatformStorageTarget,
  unbindPlatformStorageTarget,
  type StorageTargetList,
  type StorageTargetRegistration,
  type StorageTargetRevision
} from '../../shared/api/platformStorageTargetApi';
import { ApiError } from '../../shared/api/httpClient';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { CredentialSelect } from './CredentialSelect';
import { ProviderFormDialog, ProviderRevisionCard } from './NativeProviderSettingsShared';

function storageTargetFailure(error: unknown) {
  if (error instanceof ApiError) {
    if (error.code === 'FILE_STORAGE_BINDING_INACTIVE' || error.code === 'CREDENTIAL_INACTIVE') {
      return { message: '此修订绑定的凭据不可用，请核对凭据状态', reload: false };
    }
    if (error.status === 400) {
      return { message: '存储目标参数无效，请核对后重试', reload: false };
    }
    if (error.status === 409) {
      return { message: '当前选择或原始库存已变化，请重新加载后核对', reload: true };
    }
  }
  return { message: '存储目标操作失败', reload: true };
}

export function PlatformStorageTargetSettings() {
  const requests = useRequestEpoch();
  const [state, setState] = useState<StorageTargetList>();
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState(false);
  const [failure, setFailure] = useState<{ message: string; reload: boolean }>();
  const [registering, setRegistering] = useState(false);
  const mutationLock = useRef(false);
  const [form] = Form.useForm<StorageTargetRegistration>();
  const provider = Form.useWatch('provider', form);

  const load = useCallback(async () => {
    const current = requests.begin('storage-target-list');
    setLoading(true);
    setFailure(undefined);
    try {
      const result = await listPlatformStorageTargets();
      if (current()) setState(result);
    } catch (error) {
      if (current()) {
        setState(undefined);
        const status = error instanceof ApiError ? error.status : undefined;
        setFailure(status === 404 ? { message: '当前部署尚未启用对象存储目标管理', reload: false }
          : status === 403 ? { message: '当前身份无权查看对象存储目标', reload: false }
            : { message: '存储目标加载失败', reload: true });
      }
    } finally {
      if (current()) setLoading(false);
    }
  }, [requests]);

  useEffect(() => { void load(); }, [load]);

  async function update(operation: () => Promise<void>, onSuccess?: () => void) {
    if (mutationLock.current) return;
    mutationLock.current = true;
    const current = requests.begin('storage-target-update');
    setSaving(true);
    setFailure(undefined);
    try {
      await operation();
      if (current()) {
        onSuccess?.();
        await load();
      }
    } catch (error) {
      if (current()) setFailure(storageTargetFailure(error));
    } finally {
      mutationLock.current = false;
      if (current()) setSaving(false);
    }
  }

  const failureAlert = failure && <Alert type="error" showIcon message={failure.message}
    action={failure.reload && <Button disabled={saving || loading} onClick={() => void load()}>重新加载</Button>} />;

  return (
    <section aria-label="对象存储目标" aria-busy={loading}>
      {!state && failureAlert}
      {!state && loading && <Flex role="status" align="center" gap={8}><Spin size="small" />正在加载存储目标</Flex>}
      {state && <Flex vertical gap={8}>
        <Flex justify="space-between" align="center" wrap gap={8}>
          {!state.currentRevisionId && <Typography.Text type="secondary">尚未选择当前存储目标</Typography.Text>}
          {state.canRegister && <Button type="primary" style={{ marginInlineStart: 'auto' }} disabled={saving || loading} onClick={() => {
            setFailure(undefined);
            setRegistering(true);
          }}>登记存储修订</Button>}
        </Flex>
        <List dataSource={state.revisions} rowKey="revisionId" locale={{ emptyText: '暂无已登记修订' }}
          renderItem={revision => <List.Item style={{ paddingInline: 0 }}><StorageRevision
            revision={revision} current={revision.revisionId === state.currentRevisionId} canBind={state.canBind}
            canSelect={state.canRegister && state.canBind} disabled={saving || loading}
            error={failureAlert} onOpen={() => setFailure(undefined)}
            onBind={(credentialId, onSuccess) => update(() => bindPlatformStorageTarget(revision.revisionId, credentialId), onSuccess)}
            onSelect={() => update(() => selectPlatformStorageTarget(state, revision))}
            onUnbind={() => update(() => unbindPlatformStorageTarget(revision))} /></List.Item>} />
        {state.canRegister && (
          <ProviderFormDialog title="登记存储修订" open={registering} form={form} loading={loading} saving={saving}
            error={failureAlert} initialValues={{ provider: 'MINIO' }} onClose={() => setRegistering(false)}
            onSave={(value, onSuccess) => update(() => registerPlatformStorageTarget(value), onSuccess)}>
            <Form.Item name="provider" label="存储服务商" rules={[{ required: true }]}>
              <Select options={[{ value: 'MINIO', label: 'MinIO' }, { value: 'COS', label: '腾讯云 COS' }]} />
            </Form.Item>
            <Form.Item name="bucket" label="存储桶" rules={[{ required: true }]}><Input maxLength={255} /></Form.Item>
            <Form.Item name="endpoint" label="存储端点" rules={[{ required: true }]}><Input maxLength={2000} /></Form.Item>
            <Form.Item name="region" label="SDK 区域" rules={[{ required: true }]}><Input maxLength={64} /></Form.Item>
            {(provider ?? 'MINIO') === 'MINIO' && <Form.Item name="boundedReadRegion" label="MinIO 有界读签名区域"
              preserve={false} rules={[{ required: true }]}><Input maxLength={64} /></Form.Item>}
          </ProviderFormDialog>
        )}
      </Flex>}
    </section>
  );
}

function StorageRevision({ revision, current, canBind, canSelect, disabled, error, onOpen, onBind, onSelect, onUnbind }: {
  revision: StorageTargetRevision;
  current: boolean;
  canBind: boolean;
  canSelect: boolean;
  disabled: boolean;
  error: ReactNode;
  onOpen: () => void;
  onBind: (credentialId: string, onSuccess: () => void) => Promise<void>;
  onSelect: () => Promise<void>;
  onUnbind: () => Promise<void>;
}) {
  const [credentialId, setCredentialId] = useState<string>();
  const cos = revision.provider === 'COS';
  const title = `${cos ? '腾讯云 COS' : 'MinIO'} · ${revision.bucket}`;
  const bindable = canBind && revision.canBind;
  const selectable = canSelect && !current && Boolean(revision.binding);
  const unbindable = canBind && Boolean(revision.binding) && !revision.unbindBlockedBy;
  return <ProviderRevisionCard title={title} detailTitle={`${title} · 修订 ${revision.revisionId}`} busy={disabled}
    status={<Tag color={current ? 'green' : undefined}>{current ? '当前选择' : `修订 ${revision.revisionId}`}</Tag>}
    items={[
      ...(current ? [{ key: 'revision', label: '修订 ID', children: revision.revisionId }] : []),
      { key: 'endpoint', label: '存储端点', children: <CopyableText label="存储端点" value={revision.endpoint} /> },
      { key: 'region', label: 'SDK 区域', children: revision.region },
      ...(revision.boundedReadRegion ? [{ key: 'read-region', label: '有界读区域', children: revision.boundedReadRegion }] : []),
      { key: 'binding', label: '凭据绑定', children: revision.binding
        ? `${revision.binding.credentialId} · 材料版本 ${revision.binding.materialVersion}`
        : revision.canBind ? '待绑定凭据' : '暂无可用绑定' },
      ...(revision.unbindBlockedBy === 'ORIGINAL_INVENTORY'
        ? [{ key: 'reference', label: '库存引用', children: '原始对象或写入义务仍引用此修订' }] : [])
    ]} error={error} isDirty={() => Boolean(credentialId)} onOpen={() => { setCredentialId(undefined); onOpen(); }}
    settings={bindable || selectable || unbindable ? <>
      {bindable && <Flex vertical gap={8}>
        <CredentialSelect label={`存储修订 ${revision.revisionId} 凭据`} scope="platform"
          kinds={cos ? ['CLOUD_ACCESS_KEY'] : ['AWS_ACCESS_KEY']} {...(cos ? { cloudVendor: 'TENCENT' } : {})}
          {...(credentialId ? { value: credentialId } : {})} onChange={setCredentialId} disabled={disabled} />
        <Flex justify="end"><Button type="primary" disabled={!credentialId || disabled}
          onClick={() => { if (credentialId) void onBind(credentialId, () => setCredentialId(undefined)); }}>绑定凭据</Button></Flex>
      </Flex>}
      <Space wrap>
        {selectable && <ActionPopconfirm title="将该修订设为当前存储目标？" okText="确认选择" onConfirm={onSelect}>
          <Button disabled={disabled}>选择当前修订</Button>
        </ActionPopconfirm>}
        {unbindable && <ActionPopconfirm title="解除该修订的凭据绑定？" okText="确认解除" onConfirm={onUnbind}>
          <Button disabled={disabled}>解除凭据绑定</Button>
        </ActionPopconfirm>}
      </Space>
    </> : undefined} />;
}
