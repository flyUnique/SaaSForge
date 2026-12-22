import { Alert, Button, Input, Space, Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';

import type {
  DirectoryImpact, DirectoryIntent, DirectoryItem, DirectoryReceipt
} from '../../../entities/agent/directoryTypes';
import { nextDirectoryAction } from '../../../entities/agent/directoryTypes';
import { getDirectoryImpact } from '../../../shared/api/agentDirectoryApi';
import { DetailDrawer } from '../../../shared/design/DetailDrawer';
import { useConfirmAction } from '../../../shared/design/useFeedback';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../../shared/hooks/useDraftNavigationGuard';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { focusOverlayButtonOnMouseDown } from '../../../shared/utils/overlayFocus';
import { UnconfirmedAgentOperation } from '../agentOperations';
import { createIdempotencyKey } from '../createIdempotencyKey';
import { actionNames, directoryNames, scopeNames } from './directoryAccess';
import { directoryError, missingReceipt, operations } from './directoryOperations';

type Props = {
  item: DirectoryItem;
  opener: HTMLElement;
  pending?: DirectoryIntent;
  onClose: () => void;
  onInvalidate: () => void;
  onSuccess: (receipt: DirectoryReceipt) => void;
  onRefresh: () => Promise<void>;
};

function consequence(item: DirectoryItem) {
  if (item.resourceType === 'ALIAS') return item.status === 'ACTIVE'
    ? '停用后，无法再通过此别名启动。定义、其他别名和目标版本保持原状。'
    : '只恢复此别名的入口，目标版本和依赖仍须可用。';
  if (item.resourceType === 'MCP') return item.status === 'ACTIVE'
    ? '停用将阻断后续调用。连接配置和凭据绑定保留，重新启用后须重新发现并发布新的能力版本。'
    : '启用后仍须重新发现并发布新的能力版本，原绑定不会自动恢复执行。';
  return item.status === 'ACTIVE'
    ? '停用将阻断后续使用，正在执行的任务可能失败。保留版本和引用，已发生的外部操作无法撤回。'
    : '启用仅恢复目录状态，不会重新发布版本、恢复已退役版本或重启中断的任务。';
}

export function DirectoryActionDrawer({ item, opener, pending, onClose, onInvalidate, onSuccess, onRefresh }: Props) {
  const [intent, setIntent] = useState(pending);
  const [mayRepeat, setMayRepeat] = useState(false);
  const [retry, setRetry] = useState(false);
  const [reason, setReason] = useState('');
  const [frozenReason, setFrozenReason] = useState<string>();
  const [impact, setImpact] = useState<DirectoryImpact>();
  const [error, setError] = useState<string>();
  const [reload, setReload] = useState(0);
  const [checking, setChecking] = useState(false);
  const [busy, setBusy] = useState(false);
  const lock = useRef(false);
  const requests = useRequestEpoch();
  const confirm = useConfirmAction();
  const { hasRouter } = useDraftNavigationGuard(Boolean(reason), undefined, { pending: busy });
  const action = intent?.action ?? nextDirectoryAction(item);
  const verb = actionNames[action];
  const label = directoryNames[item.resourceType];
  const scope = scopeNames[item.metadataScope];
  const canRetry = intent && intent.expectedVersionNo === item.versionNo && action === nextDirectoryAction(item);
  const valid = reason.trim().length > 0 && !reason.includes('\0') && reason.trim().length <= 1000;
  const waiting = Boolean(intent && (!retry || !canRetry));
  const obsolete = intent && mayRepeat && BigInt(item.versionNo) > BigInt(intent.expectedVersionNo);
  const summary = `${scope} · ${label} · ${item.code} · ID ${item.resourceId} · 修订 ${item.versionNo}`;

  useEffect(() => {
    const current = requests.begin('preview');
    setImpact(undefined);
    if (waiting) return;
    setChecking(true);
    setError(undefined);
    void getDirectoryImpact(item).then(result => {
      if (current()) setImpact(result);
    }).catch((caught: unknown) => {
      if (current()) setError(directoryError(caught));
    }).finally(() => { if (current()) setChecking(false); });
    return () => requests.invalidate('preview');
  }, [item, reload, requests, waiting]);

  async function refresh() {
    if (lock.current) return;
    lock.current = true;
    setBusy(true);
    try { await onRefresh(); }
    catch (caught) { setError(directoryError(caught)); }
    finally { lock.current = false; setBusy(false); }
  }

  async function finishObsolete() {
    if (!intent || !obsolete || lock.current) return;
    if (!await confirm({
      title: '结束旧修订的核对？',
      content: '原请求未查到回执，资源修订已推进。只清除此浏览器的待核对标识，不会撤销或重新执行。',
      okText: '结束核对', danger: true
    })) return;
    try {
      operations.forget(intent);
      setIntent(undefined);
      setFrozenReason(undefined);
      setRetry(false);
      setMayRepeat(false);
      setError(undefined);
      if (intent.action !== nextDirectoryAction(item)) onClose();
    } catch {
      setError('无法清除旧标识，请检查浏览器存储。');
    }
  }

  async function close() {
    if (lock.current) return;
    if (!reason || await confirm({
      title: '放弃本次操作原因？', content: '输入的原因不会保存。待核对的回执仍可查询。',
      okText: '放弃并关闭', cancelText: '继续编辑', danger: true
    })) onClose();
  }

  function unresolved(next: DirectoryIntent, cause: unknown) {
    setIntent(next);
    setRetry(false);
    setImpact(undefined);
    setError(missingReceipt(cause)
      ? '暂未查到回执，您可以稍后再查。'
      : '结果尚未确认，请查询操作结果。系统不会自动重复提交。');
    setMayRepeat(missingReceipt(cause));
  }

  async function execute(lookup: boolean) {
    if (lock.current || (lookup ? !intent : !impact?.allowed || !valid || waiting || (intent && !canRetry))) return;
    const current = requests.begin('write');
    lock.current = true;
    setBusy(true);
    try {
      if (lookup && intent) {
        onInvalidate();
        try {
          const result = await operations.reconcile(intent);
          if (current()) onSuccess(result);
        } catch (caught) { if (current()) unresolved(intent, caught); }
        return;
      }
      if (!await confirm({
        title: `确认${verb}${label}？`, content: <Space direction="vertical" style={{ overflowWrap: 'anywhere' }}>
          <strong>{summary}</strong>
          <span>{consequence(item)}</span>
          <span>操作原因 · {reason.trim()}</span>
        </Space>,
        okText: `确认${verb}`, danger: action === 'DISABLE'
      }) || !current()) return;
      const next = intent ?? {
        resourceType: item.resourceType, resourceId: item.resourceId, metadataScope: item.metadataScope, action,
        expectedVersionNo: item.versionNo, idempotencyKey: createIdempotencyKey('agent-directory')
      };
      try {
        onInvalidate();
        const result = await operations.execute({ ...next, reason: reason.trim() });
        if (current()) onSuccess(result);
      } catch (caught) {
        if (!current()) return;
        if (caught instanceof UnconfirmedAgentOperation) {
          setFrozenReason(reason);
          unresolved(next, caught.lookupError);
        } else {
          setImpact(undefined);
          setIntent(undefined);
          setRetry(false);
          setMayRepeat(false);
          setFrozenReason(undefined);
          setError(directoryError(caught));
        }
      }
    } finally {
      if (current()) { lock.current = false; setBusy(false); }
    }
  }

  return <DetailDrawer open title={`${verb}${label}`} width={560} closable={!busy} onClose={() => void close()}
    returnFocusTo={() => opener} footer={<Space wrap onMouseDown={focusOverlayButtonOnMouseDown}>
      <Button disabled={busy} onClick={() => void close()}>关闭</Button>
      {waiting ? <Button type="primary" loading={busy} onClick={() => void execute(true)}>查询操作结果</Button>
        : <Button type="primary" danger={action === 'DISABLE'} loading={busy}
            disabled={!impact?.allowed || !valid || checking} onClick={() => void execute(false)}>{`提交${verb}`}</Button>}
    </Space>}>
    {hasRouter && <DraftRouteGuard blocked={Boolean(reason)} pending={busy} />}
    <Space direction="vertical" size="middle" style={{ width: '100%', overflowWrap: 'anywhere' }}>
      <Typography.Text strong>{item.name}</Typography.Text>
      <span>{summary}</span>
      {item.resourceType === 'ALIAS' && <span>定义 ID {item.definitionId} · 目标版本 ID {item.releaseId}</span>}
      {waiting && <Alert type="warning" message={`原请求修订 ${intent?.expectedVersionNo}，请先核对${verb}结果。`} />}
      {error && <Alert type="error" showIcon message={error} />}
      {waiting && obsolete && <Button disabled={busy} onMouseDown={focusOverlayButtonOnMouseDown}
        onClick={() => void finishObsolete()}>结束旧修订核对</Button>}
      {waiting && mayRepeat && canRetry && <Button disabled={busy} onClick={() => setRetry(true)}>重新检查原操作</Button>}
      {!waiting && <>
        <Alert type={action === 'DISABLE' ? 'warning' : 'info'} showIcon message={consequence(item)} />
        {checking && <span role="status">正在检查影响…</span>}
        {impact && <div role="status">
          <div>有效版本 {impact.activeVersions} · 可见启用别名 {impact.activeAliases} · 可见在途运行 {impact.inFlightRuns}</div>
          {impact.hasOtherImpact && <Alert type="warning" message="还有当前范围外的影响，上述数量仅包含可见记录。" />}
          {!impact.allowed && <Alert type="warning" message="关联版本或依赖不可用，暂时无法启用。请先处理依赖。" />}
        </div>}
        {!checking && <Space wrap>
          <Button disabled={busy} onClick={() => setReload(n => n + 1)}>重新检查影响</Button>
          {!impact && <Button disabled={busy} onClick={() => void refresh()}>核对最新修订</Button>}
        </Space>}
        {retry && <Alert type="info" message="仅使用原操作标识重试，请保持操作原因与首次提交一致。" />}
        <label htmlFor="agent-directory-reason">操作原因（必填）</label>
        <Input.TextArea id="agent-directory-reason" placeholder="请说明本次变更的原因，不要填写凭据或敏感信息"
          value={reason} disabled={busy} readOnly={frozenReason !== undefined} showCount maxLength={1000} rows={4}
          onChange={event => setReason(event.target.value)} />
      </>}
    </Space>
  </DetailDrawer>;
}
