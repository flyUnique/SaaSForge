import { Alert, Button, Modal, Space, Typography } from 'antd';
import { useEffect, useState } from 'react';

import {
  deleteAgentStudioDraft, findAgentDraftDeletion, parseDraftDeletionIntent,
  type DraftDeletionIntent
} from '../../shared/api/agentApi';
import { ApiError } from '../../shared/api/httpClient';
import { useConfirmAction, useFeedback } from '../../shared/design/useFeedback';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { agentOperations } from '../agent-console/agentOperations';

export const deletions = agentOperations('agent-draft-deletions',
  value => parseDraftDeletionIntent(value), intent => findAgentDraftDeletion(intent),
  ({ definitionId, ...request }) => deleteAgentStudioDraft(definitionId, request));

export function pendingDeletion(definition: Pick<DraftDeletionIntent, 'definitionId' | 'metadataScope'>) {
  try {
    return deletions.pending().find(item => item.definitionId === definition.definitionId
      && item.metadataScope === definition.metadataScope);
  } catch (cause) {
    return { cause };
  }
}

export function missingDeletion(error: unknown) {
  return error instanceof ApiError && error.status === 404 && error.code === 'AGENT_DRAFT_DELETE_NOT_FOUND';
}

export function DraftDeletionRecovery({ intent, disabled, onReload }: {
  intent: DraftDeletionIntent;
  disabled?: boolean;
  onReload: () => void;
}) {
  const [open, setOpen] = useState(false);
  const [missing, setMissing] = useState(false);
  const [error, setError] = useState<string>();
  const requests = useRequestEpoch();
  const lock = useSubmissionLock();
  const confirm = useConfirmAction();
  const { message } = useFeedback();
  useEffect(() => {
    if (disabled) {
      requests.invalidate('lookup');
      setOpen(false);
    }
  }, [disabled, requests]);

  async function check() {
    const current = requests.begin('lookup');
    setOpen(true);
    setMissing(false);
    setError(undefined);
    try {
      const receipt = await deletions.reconcile(intent);
      if (!current()) return;
      void message.success(`原草稿 #${intent.draftId} 已删除，操作编号 ${receipt.actionId}`);
      onReload();
    } catch (cause) {
      if (!current()) return;
      const absent = missingDeletion(cause);
      setMissing(absent);
      setError(absent ? '暂未查到删除回执，原请求仍可能执行。请稍后再查。' : '未能核对删除结果，请检查网络和权限后重试。');
    }
  }

  async function forget() {
    const current = requests.begin('lookup');
    if (!await confirm({ title: '结束核对原草稿？', content: '只清除本标签页的待核对记录，原请求仍可能执行。',
      okText: '结束核对', cancelText: '继续核对', danger: true }) || !current()) return;
    try {
      deletions.forget(intent);
      onReload();
    } catch { setError('无法清除核对记录，请检查浏览器存储。'); }
  }

  function close() {
    if (lock.isLocked()) return;
    setOpen(false);
  }

  return <>
    <Button size="small" disabled={disabled} onClick={() => void lock.run(check)}>核对删除结果</Button>
    <Modal title="核对草稿删除结果" open={open} maskClosable={false} keyboard={!lock.pending} closable={!lock.pending}
      onCancel={close} footer={<Space wrap>
        {missing && <Button danger disabled={disabled || lock.pending} onClick={() => void lock.run(forget)}>结束核对</Button>}
        <Button disabled={lock.pending} onClick={close}>关闭</Button>
        <Button type="primary" disabled={disabled} loading={lock.pending} aria-label="再次核对" aria-busy={lock.pending}
          onClick={() => void lock.run(check)}>再次核对</Button>
      </Space>}>
      <Space direction="vertical" className="agent-studio-full-width">
        <Typography.Text strong>原草稿 #{intent.draftId} · 修订 {intent.expectedVersionNo}</Typography.Text>
        <Typography.Text>仅查询原请求回执，不会再次删除草稿。关闭后可继续核对。</Typography.Text>
        <div role="status" aria-live="polite">
          {error ? <Alert showIcon type={missing ? 'warning' : 'error'} message={error} /> : '正在查询回执…'}
        </div>
      </Space>
    </Modal>
  </>;
}
