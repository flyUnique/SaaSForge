import { ActionPopconfirm } from '../../shared/design/ActionPopconfirm';
import { Alert, Button, Descriptions, Modal, Space, Typography } from 'antd';
import { useCallback, useEffect, useState } from 'react';
import type { MessagingKind, MessagingReferences, MessagingResource, MessagingRevision, MessagingScope } from '../../entities/messaging/types';
import { getMessagingResource, getMessagingDraining, getMessagingReferences, probeMessaging } from '../../shared/api/messagingApi';
import { DetailDrawer, type DrawerFocusReturnTarget } from '../../shared/design/DetailDrawer';
import { ConfirmationError, DialogFeedback } from '../../shared/design/useFeedback';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { formatDateTime } from '../../shared/utils/dateTime';
import { usePermission } from '../permissions/usePermission';
import { MessagingHistory } from './MessagingHistory';
import { messagingPermissionResource, messagingStatusLabels, sameMessagingResource } from './messagingPresentation';

export type MessagingOperation = 'activate' | 'disable' | 'archive' | 'default' | 'clear-default' | 'drain';

type Props = {
  kind: MessagingKind;
  scope: MessagingScope;
  resource: MessagingResource;
  pending: boolean;
  onReload: (root: MessagingResource) => void;
  onClose: () => void;
  onEdit: (revision: MessagingRevision, opener: HTMLElement) => void;
  onAction: (action: MessagingOperation, revisionId?: string) => Promise<void>;
  editError?: string;
  returnFocusTo?: DrawerFocusReturnTarget;
};

export function MessagingDetails({
  kind, scope, resource, pending, onClose, onEdit, onAction, onReload, editError, returnFocusTo
}: Props) {
  const singular = messagingPermissionResource[kind];
  const canDisable = usePermission([`messaging:${singular}:disable`]);
  const canArchive = usePermission([`messaging:${singular}:archive`]);
  const canDefault = usePermission(['messaging:binding:default']);
  const canDrain = usePermission(['messaging:subscription:drain']);
  const requests = useRequestEpoch();
  const probeLock = useSubmissionLock();
  const [refs, setRefs] = useState<MessagingReferences>();
  const [draining, setDraining] = useState(false);
  const [error, setError] = useState<string>();
  const [actionError, setActionError] = useState<string>();
  const [loading, setLoading] = useState(true);
  const [probe, setProbe] = useState<string>();
  const [refresh, setRefresh] = useState(0);

  const load = useCallback(async () => {
    const current = requests.begin('detail');
    setLoading(true);
    setError(undefined);
    try {
      const [head, reference, drain] = await Promise.all([
        getMessagingResource(kind, scope, resource.id),
        kind !== 'subscriptions' ? getMessagingReferences(kind, scope, resource.id) : undefined,
        kind === 'subscriptions' ? getMessagingDraining(scope, resource.id) : false
      ]);
      if (!current()) return;
      if (!sameMessagingResource(resource, head)) throw new Error('消息配置标识不一致');
      setRefs(reference);
      setDraining(drain);
      setActionError(undefined);
      if (head.versionNo !== resource.versionNo) onReload(head);
    } catch {
      if (current()) setError('详情加载失败，请重试。');
    } finally {
      if (current()) setLoading(false);
    }
  }, [kind, scope, resource, requests, onReload]);

  useEffect(() => {
    void load();
    return () => requests.invalidate('detail');
  }, [load, requests]);

  function refreshDetails() {
    setRefresh(previous => previous + 1);
    void load();
  }

  async function apply(action: MessagingOperation, revisionId?: string) {
    setActionError(undefined);
    try {
      await onAction(action, revisionId);
    } catch {
      setActionError('配置操作失败，可能存在版本冲突或在途引用。请刷新详情后重试。');
    }
  }

  async function test(revision: MessagingRevision) {
    return probeLock.run(async () => {
      const current = requests.begin('probe');
      setProbe(undefined);
      try {
        const result = await probeMessaging(scope, resource.id, revision.id);
        const outcome = result.connected ? '连接成功' : `连接失败（${result.errorCode ?? '未知原因'}）`;
        if (current()) setProbe(`修订 ${revision.revisionNo}：${outcome} · ${formatDateTime(result.checkedAt)}`);
      } catch {
        if (current()) setProbe('连接测试失败，请检查权限或网络后重试。');
      }
    });
  }

  const clearLock = useSubmissionLock();
  const [clearOpen, setClearOpen] = useState(false);
  const [clearError, setClearError] = useState(false);
  const busy = pending || clearLock.pending;
  useEffect(() => { if (!resource.defaultTarget) setClearOpen(false); }, [resource.defaultTarget]);
  async function clearDefault() {
    if (busy || loading || error) return;
    await clearLock.run(async () => {
      setClearError(false);
      try { await onAction('clear-default'); setClearOpen(false); }
      catch { setClearError(true); }
    });
  }
  const blocked = busy || loading || Boolean(error);
  const confirm = (label: string, action: 'disable' | 'archive' | 'default' | 'drain') => (
    <ActionPopconfirm
      title={`确认${label}“${resource.name}”？`}
      description={action === 'default' ? '仅影响新消息。已受理消息继续使用原目标。' :
        action === 'drain' ? '继续消费存量，确认后还需显式停用。积压未知不会自动关闭。' :
          '已有消息仍保留原目标与历史事实。'}
      okText="确认" cancelText="取消" onConfirm={() => apply(action)}
    >
      <Button disabled={blocked} danger={action === 'disable' || action === 'archive'}>{label}</Button>
    </ActionPopconfirm>
  );
  return <DetailDrawer open title={resource.name} aria-label={`${resource.name}详情`} width={800}
    onClose={onClose} returnFocusTo={returnFocusTo}
    footer={<Button disabled={busy} onClick={onClose}>返回列表</Button>}
    maskClosable={!busy} keyboard={!busy} closable={!busy}>
    <Modal open={clearOpen} title={`取消默认“${resource.name}”？`} okText="确认取消默认" cancelText="取消"
      confirmLoading={clearLock.pending} okButtonProps={{ disabled: blocked }} cancelButtonProps={{ disabled: busy }}
      maskClosable={!busy} keyboard={!busy} closable={!busy} onCancel={() => { if (!busy) setClearOpen(false); }} onOk={() => void clearDefault()}>
      <Typography.Paragraph>{scope === 'APP' && resource.channelCode === 'async-job' ? '未指定目标的新通知将使用后台线程（THREAD）；显式指定的规则和已受理任务不变。' : '该通道不再有此默认目标；使用默认目标的调用方须重新配置。已有消息和任务不变。'}</Typography.Paragraph>
      {clearError && <ConfirmationError showIcon={false} message="取消默认失败，请刷新最新事实后重试。" action={<Button disabled={busy || loading} onClick={() => void load()}>刷新事实</Button>} />}
    </Modal>
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <Descriptions column={{ xs: 1, sm: 2 }} size="small" bordered styles={{ content: { overflowWrap: 'anywhere' } }} items={[
        { key: 'code', label: '配置编码', children: resource.code },
        { key: 'owner', label: '配置范围', children: scope === 'APP' ? '当前应用' : '全局' },
        { key: 'desired', label: '期望状态', children: draining ? '排空中（继续消费）' : messagingStatusLabels[resource.status] },
        { key: 'active', label: '激活修订 ID', children: resource.activeRevisionId ?? '尚未激活' },
        { key: 'latest', label: '最新修订', children: resource.latestRevisionNo },
        ...(resource.channelCode ? [{ key: 'channel', label: '逻辑通道', children: resource.channelCode }] : []),
        ...(resource.defaultTarget !== undefined ? [{ key: 'default', label: '默认目标', children: resource.defaultTarget ? '是' : '否' }] : [])
      ]} />
      <Space wrap><Button loading={loading} disabled={busy} onClick={refreshDetails}>刷新详情</Button>{canDisable && resource.status === 'ACTIVE' && confirm('停用', 'disable')}{canArchive && resource.status === 'DISABLED' && !resource.defaultTarget && confirm('归档', 'archive')}{kind === 'bindings' && canDefault && resource.status === 'ACTIVE' && !resource.defaultTarget && confirm('设为默认', 'default')}{kind === 'bindings' && canDefault && resource.defaultTarget && <Button disabled={blocked} onClick={() => { setClearError(false); setClearOpen(true); }}>取消默认</Button>}{kind === 'subscriptions' && canDrain && resource.status === 'ACTIVE' && !draining && confirm('请求排空', 'drain')}</Space>
      {error && <Alert type="error" message={error} action={<Button onClick={() => void load()}>重试</Button>} />}
      {actionError && <ConfirmationError showIcon={false} message={actionError} action={<Button disabled={busy} onClick={refreshDetails}>刷新详情</Button>} />}
      {editError && <ConfirmationError showIcon={false} message={editError} />}
      {probe && <DialogFeedback type="info" message={probe} />}
      {refs && <Alert type="info" message={`待投递 Outbox：${refs.pendingOutbox}；保留任务目标：${refs.retainedTaskTargets}；活动订阅：${refs.activeSubscriptions}。Broker 积压：未知。`} description="保留的任务目标不代表任务未完成；停用或默认切换不会改写历史目标。" />}
      <MessagingHistory kind={kind} scope={scope} resource={resource}
        refresh={refresh} busy={blocked} probing={probeLock.pending}
        onTest={test} onEdit={onEdit} onActivate={revisionId => apply('activate', revisionId)}
      />
    </Space>
  </DetailDrawer>;
}
