import { Alert, Button, Card, Input, Modal, Space, Spin, Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';

import type { AgentStudioShell } from '../../entities/agent-studio/types';
import { getAgentStudio, parseDraftDeletionIntent } from '../../shared/api/agentApi';
import type { DeleteAgentStudioDraftRequest } from '../../shared/api/agentApi';
import { ApiError } from '../../shared/api/httpClient';
import { isMutationRejected } from '../../shared/api/mutationOutcome';
import { useConfirmAction, useFeedback } from '../../shared/design/useFeedback';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { UnconfirmedAgentOperation } from '../agent-console/agentOperations';
import { createIdempotencyKey } from '../agent-console/createIdempotencyKey';
import { directoryAccess, scopeNames } from '../agent-console/directory/directoryAccess';
import { useAuth } from '../auth/AuthProvider';
import { SessionRecoveryWarning } from '../../shared/design/SessionRecoveryWarning';
import { deletions, DraftDeletionRecovery, missingDeletion, pendingDeletion } from './DraftDeletionRecovery';

type DraftTarget = {
  definition: AgentStudioShell['definition'];
  draft: Omit<AgentStudioShell['draft'], 'safeSummary'>;
  disabled?: boolean;
  published?: boolean;
  onReload: () => void;
  onOpenChange?: (open: boolean) => void;
};

export function AgentDraftDeleteButton(props: DraftTarget) {
  const { definition, draft } = props;
  const auth = useAuth();
  const access = directoryAccess(auth);
  const allowed = access.canAct({ resourceType: 'DEFINITION', metadataScope: definition.metadataScope }, 'DELETE');
  return <DraftActions {...props} allowed={allowed}
    key={JSON.stringify([auth.sessionVersion, definition.metadataScope, definition.definitionId, draft.draftId, draft.versionNo])} />;
}

function DraftActions(props: DraftTarget & { allowed: boolean }) {
  const { definition, draft, allowed } = props;
  const [prior, setPrior] = useState(() => pendingDeletion(definition));
  if (prior) {
    if (!allowed) return null;
    if ('cause' in prior) return <SessionRecoveryWarning cause={prior.cause} compact disabled={props.disabled}
      onRetry={() => setPrior(pendingDeletion(definition))} />;
    return <DraftDeletionRecovery intent={prior} disabled={props.disabled} onReload={props.onReload} />;
  }
  if (props.published || !draft.persisted || !draft.draftId || draft.baseReleaseId || draft.materializedReleaseId
    || draft.materializedDraftVersionNo || draft.materializedContentHash || definition.lastReleaseNo !== 0) return null;
  return <DeleteDialog {...props} draftId={draft.draftId} onUnresolved={() => setPrior(pendingDeletion(definition))} />;
}

function DeleteDialog({ definition, draft, draftId, disabled, allowed, onReload, onOpenChange, onUnresolved }:
  DraftTarget & { allowed: boolean; draftId: string; onUnresolved: () => void }) {
  const [open, setOpen] = useState(false);
  const [reason, setReason] = useState('');
  const [unknown, setUnknown] = useState<DeleteAgentStudioDraftRequest>();
  const [blocked, setBlocked] = useState(false);
  const { message } = useFeedback();
  const confirm = useConfirmAction();
  const confirmation = useRef<AbortController>();
  const editor = useEditorInteraction({ open, isDirty: () => Boolean(reason || unknown), onClose() {
    if (unknown) onUnresolved();
    setOpen(false);
    setReason('');
    setUnknown(undefined);
    setBlocked(false);
  } });
  useEffect(() => {
    if (!open) return;
    onOpenChange?.(true);
    return () => onOpenChange?.(false);
  }, [onOpenChange, open]);
  useEffect(() => {
    if (!allowed || disabled) confirmation.current?.abort();
  }, [allowed, disabled]);

  const target = `${scopeNames[definition.metadataScope]} · ${definition.name}（${definition.code}）· 草稿 #${draftId} · 修订 ${draft.versionNo}`;
  const canSubmit = allowed && !disabled && !blocked && reason.trim().length > 0;
  function submit() {
    if (!canSubmit) return;
    void editor.submit(async current => {
      const controller = new AbortController();
      confirmation.current = controller;
      const approved = await confirm({ title: '确认永久删除这份草稿？', content: target, danger: true,
        okText: '永久删除', signal: controller.signal });
      if (!approved || !current() || controller.signal.aborted) return;
      const request = unknown ?? { draftId, metadataScope: definition.metadataScope, expectedVersionNo: draft.versionNo,
        reason: reason.trim(), idempotencyKey: createIdempotencyKey('draft-delete') };
      try {
        const receipt = await deletions.execute({ ...request, definitionId: definition.definitionId });
        if (!current()) return;
        if (controller.signal.aborted) {
          setUnknown(request);
          return;
        }
        void message.success(`草稿已删除，操作编号 ${receipt.actionId}`);
        onReload();
      } catch (error) {
        if (!current()) return;
        if (controller.signal.aborted || error instanceof UnconfirmedAgentOperation) {
          setUnknown(request);
          return;
        }
        if (!isMutationRejected(error)) {
          editor.setError('无法保存请求标识，请检查浏览器会话存储后重试。');
        } else if (error instanceof ApiError && [403, 404, 409].includes(error.status ?? 0)) {
          setBlocked(true);
          editor.setError(error.code === 'AGENT_DRAFT_DELETE_BLOCKED'
            ? '草稿已冻结或存在关联历史，无法删除。' : '草稿状态或权限已变化，请重新读取后核对。');
        } else {
          editor.setError('请求未通过校验，请检查输入或稍后重试。');
        }
      }
    });
  }

  function checkOriginal() {
    if (!unknown || !allowed || disabled) return;
    const intent = parseDraftDeletionIntent({ ...unknown, definitionId: definition.definitionId });
    void editor.submit(async current => {
      const controller = new AbortController();
      confirmation.current = controller;
      try {
        const receipt = await deletions.reconcile(intent);
        if (!current() || controller.signal.aborted) return;
        void message.success(`原草稿 #${receipt.draftId} 已删除，操作编号 ${receipt.actionId}`);
        onReload();
      } catch (cause) {
        if (current()) editor.setError(missingDeletion(cause)
          ? '暂未查到删除回执，原请求仍可能执行。请稍后再查。' : '未能核对删除结果，请检查网络和权限后重试。');
      }
    });
  }

  return <>
    {allowed && <Button size="small" danger disabled={disabled} onClick={() => setOpen(true)}>删除未提交草稿</Button>}
    <Modal open={open} title="删除未提交草稿" cancelText="取消" onCancel={() => void editor.close()} onOk={submit}
      okText={unknown ? '按原请求重试' : '继续删除'} okButtonProps={{ danger: true, disabled: !canSubmit }}
      confirmLoading={editor.pending} cancelButtonProps={{ disabled: editor.pending }} closable={!editor.pending}
      keyboard={!editor.pending} maskClosable={false}>
      <Space direction="vertical" className="agent-studio-full-width">
        <Typography.Text strong>{target}</Typography.Text>
        <Alert type="warning" showIcon message="删除后无法恢复" description="删除这份草稿及其技能和能力绑定，保留 Agent 定义。存在提交、冻结或引用历史时将拒绝删除。" />
        {!allowed && <Alert type="warning" showIcon message="当前已无删除权限，请核对授权后重试。" />}
        {unknown && !blocked && <Alert type="warning" showIcon message="删除结果尚未确认。核对只查询回执。按原请求重试可能继续执行删除。" />}
        {editor.error && <Alert type="error" showIcon message={editor.error} />}
        <label className="agent-studio-field"><span>删除原因</span>
          <Input.TextArea aria-label="删除原因" maxLength={1000} rows={3} value={reason}
            disabled={editor.pending || !!unknown || !allowed} onChange={event => setReason(event.target.value)} />
        </label>
        {unknown && allowed && <Button disabled={disabled || editor.pending} onClick={checkOriginal}>核对删除结果</Button>}
        {(blocked || unknown) && <Button disabled={editor.pending} onClick={() => void editor.discard(onReload)}>重新读取草稿</Button>}
      </Space>
    </Modal>
  </>;
}

/** Reads only the safe summary. Opening the full editor also requires definition management. */
export function AgentDraftSummary({ definitionId, onReload }: { definitionId: string; onReload: () => void }) {
  const [summary, setSummary] = useState<AgentStudioShell>();
  const [failed, setFailed] = useState(false);
  useEffect(() => {
    const controller = new AbortController();
    void getAgentStudio(definitionId, controller.signal).then(result => {
      if (controller.signal.aborted) return;
      if (result.definition.definitionId === definitionId) setSummary(result);
      else setFailed(true);
    }).catch(() => { if (!controller.signal.aborted) setFailed(true); });
    return () => controller.abort();
  }, [definitionId]);
  return <Card title="Agent 工作室" extra={<Link to="/platform/agents">返回 Agent 管理</Link>}>
    {failed ? <Alert type="error" showIcon message="无法读取草稿摘要" action={<Button onClick={onReload}>重试</Button>} />
      : !summary ? <Spin /> : <Space direction="vertical">
        <Typography.Text strong>{summary.definition.name}（{summary.definition.code}）</Typography.Text>
        <Typography.Text type="secondary">当前仅可查看摘要，编辑草稿需要管理权限。</Typography.Text>
        <Typography.Text>{summary.draft.persisted ? `已保存草稿，修订 ${summary.draft.versionNo}` : '暂无已保存的草稿'}</Typography.Text>
        <AgentDraftDeleteButton definition={summary.definition} draft={summary.draft}
          published={!!summary.published} onReload={onReload} />
      </Space>}
  </Card>;
}
