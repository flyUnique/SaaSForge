import { Alert, Button, Space, Tag, Typography } from 'antd';
import { useEffect, useLayoutEffect, useRef, useState } from 'react';

import type { DirectoryItem } from '../../../entities/agent/directoryTypes';
import { hasVersions } from '../../../entities/agent/lifecycleTypes';
import type { LifecycleAction, LifecycleIntent } from '../../../entities/agent/lifecycleTypes';
import { listLifecycleVersions } from '../../../shared/api/agentLifecycleApi';
import type { LifecycleReceipt } from '../../../shared/api/agentLifecycleApi';
import { DetailDrawer } from '../../../shared/design/DetailDrawer';
import { useConfirmAction } from '../../../shared/design/useFeedback';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../../shared/hooks/useDraftNavigationGuard';
import { usePageStepFocus } from '../../../shared/hooks/usePageStepFocus';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { focusDrawerResult, focusOverlayButtonOnMouseDown } from '../../../shared/utils/overlayFocus';
import { UnconfirmedAgentOperation } from '../agentOperations';
import { createIdempotencyKey } from '../createIdempotencyKey';
import { directoryNames, scopeNames } from './directoryAccess';
import type { directoryAccess } from './directoryAccess';
import { LifecycleImpactPanel } from './LifecycleImpactPanel';
import type { LifecycleChoice } from './LifecycleImpactPanel';
import { releaseStatusLabel } from '../agentEnumLabels';
import { consequences, lifecycle, lifecycleError, verbs } from './lifecycleOperations';

type Props = {
  item: DirectoryItem;
  opener: HTMLElement;
  canAct: ReturnType<typeof directoryAccess>['canAct'];
  onClose: () => void;
  onInvalidate: () => void;
  onSuccess: (receipt: LifecycleReceipt) => void;
};

type VersionPosition = { history: string[]; choice: LifecycleChoice };

function VersionList({ item, canAct, origin, choose }: {
  item: DirectoryItem; canAct: Props['canAct']; origin?: VersionPosition; choose: (position: VersionPosition) => void;
}) {
  const requests = useRequestEpoch();
  const [history, setHistory] = useState(origin?.history ?? []);
  const [paging, setPaging] = useState(false);
  const [page, setPage] = useState<Awaited<ReturnType<typeof listLifecycleVersions>>>();
  const [error, setError] = useState<string>();
  const returning = useRef(origin?.choice);
  const previousAction = useRef<HTMLButtonElement>(null);
  const list = useRef<HTMLDivElement>(null);
  const loading = !page && !error;
  const { pager } = usePageStepFocus(loading);
  function changePage(cursors: string[]) {
    setPaging(true);
    setPage(undefined);
    setError(undefined);
    setHistory(cursors);
  }
  useLayoutEffect(() => {
    if (!returning.current || !page) return;
    returning.current = undefined;
    focusDrawerResult(previousAction.current ?? list.current);
  }, [page]);
  useEffect(() => {
    const current = requests.begin('versions');
    void listLifecycleVersions(item, history.at(-1)).then(data => {
      if (current()) { setPage(data); setPaging(false); }
    }).catch((caught: unknown) => { if (current()) setError(lifecycleError(caught)); });
    return () => requests.invalidate('versions');
  }, [item, history, requests]);
  const next = page?.nextId;
  return <Space ref={list} tabIndex={-1} direction="vertical" size="middle" style={{ width: '100%' }}>
    {!page && !error && <span role="status">正在读取版本…</span>}
    {page && !page.items.length && <Alert type="info" message="当前没有版本。" />}
    {page?.items.map(version => {
      const actions: LifecycleAction[] = version.status === 'ACTIVE' ? ['RETIRE', 'SECURITY_RETIRE']
        : version.status === 'STAGED' ? ['ABANDON'] : [];
      return <div key={version.versionId} style={{ paddingBlock: 8 }}>
        <Space wrap><strong>v{version.version}</strong>
          <Tag color={version.status === 'ACTIVE' ? 'success' : 'default'}>
            {releaseStatusLabel(version.status)}
          </Tag>{version.executionTarget}</Space>
        <div>版本 ID {version.versionId} · 修订 {version.versionNo}</div>
        <details>
          <summary aria-label={`查看 v${version.version} 内容摘要`}
            style={{ minHeight: 40, lineHeight: '40px', cursor: 'pointer' }}>内容摘要</summary>
          <code style={{ display: 'block', overflowWrap: 'anywhere', marginBottom: 8 }}>{version.contentHash}</code>
        </details>
        <Space wrap>{actions.filter(action => canAct(item, action)).map(action =>
          <Button key={action} danger={action === 'SECURITY_RETIRE'} aria-label={`检查${verbs[action]} v${version.version}`}
            ref={origin?.choice.version?.versionId === version.versionId && origin.choice.action === action ? previousAction : undefined}
            onClick={() => choose({ history, choice: { version, action } })}>检查{verbs[action]}</Button>)}</Space>
      </div>;
    })}
    {(next || history.length > 0 || paging || error) && <Space key="version-pagination" wrap {...pager}>
      {error && <Alert type="error" message={error} action={<Button onClick={() => changePage([...history])}>重新查询</Button>} />}
      <Button disabled={!history.length || !page} onClick={() => changePage(history.slice(0, -1))}>上一页版本</Button>
      <span role="status">第 {history.length + 1} 页</span>
      <Button disabled={!next} onClick={() => next && changePage([...history, next])}>下一页版本</Button>
    </Space>}
    {canAct(item, 'DELETE') && page && history.length === 0 && page.items.length === 0 &&
      <Button ref={origin?.choice.action === 'DELETE' ? previousAction : undefined} danger
        onClick={() => choose({ history, choice: { action: 'DELETE' } })}>检查删除空目录</Button>}
  </Space>;
}

export function LifecycleDrawer({ item, opener, canAct, onClose, onSuccess, onInvalidate }: Props) {
  const versioned = hasVersions(item.resourceType);
  const [choice, choose] = useState<LifecycleChoice | undefined>(versioned ? undefined :
    { action: item.resourceType === 'ALIAS' ? 'UNBIND' : 'DELETE' });
  const [origin, setOrigin] = useState<VersionPosition>();
  const [reason, setReason] = useState('');
  const [busy, setBusy] = useState(false);
  const [pending, setPending] = useState<LifecycleIntent>();
  const [error, setError] = useState<string>();
  const confirm = useConfirmAction();
  const requests = useRequestEpoch();
  const lock = useRef(false);
  const { hasRouter } = useDraftNavigationGuard(Boolean(reason), undefined, { pending: busy });
  const name = directoryNames[item.resourceType];
  const title = versioned ? `${name}版本管理` : `${verbs[item.resourceType === 'ALIAS' ? 'UNBIND' : 'DELETE']}${name}`;
  const summary = `${scopeNames[item.metadataScope]} · ${item.code} · ID ${item.resourceId} · 修订 ${item.versionNo}`;

  async function leave(back = false) {
    if (lock.current) return;
    if (reason && !await confirm({ title: '放弃本次操作原因？', content: '输入的原因不会保存。',
      okText: '放弃输入', cancelText: '继续编辑', danger: true })) return;
    if (back) { setReason(''); choose(undefined); }
    else onClose();
  }

  async function execute() {
    if (!choice || lock.current || !canAct(item, choice.action)) return false;
    const current = requests.begin('write');
    const { action, version } = choice;
    const verb = verbs[action];
    lock.current = true;
    setBusy(true);
    try {
      if (pending) {
        try {
          const receipt = await lifecycle.reconcile(pending);
          if (current()) onSuccess(receipt);
        } catch (caught) { if (current()) setError(lifecycleError(caught)); }
        return false;
      }
      if (!await confirm({
        title: `确认${verb}${name}？`, danger: true, okText: `确认${verb}`,
        content: <Space direction="vertical" style={{ overflowWrap: 'anywhere' }}>
          <strong>{summary}</strong>
          {version && <span>v{version.version} · 版本 ID {version.versionId} · 修订 {version.versionNo}</span>}
          <span>{consequences[action]}</span><span>操作原因 · {reason.trim()}</span>
        </Space>
      }) || !current()) return false;
      const intent = {
        resourceType: item.resourceType, resourceId: item.resourceId, metadataScope: item.metadataScope,
        versionId: version?.versionId, action, expectedVersionNo: version?.versionNo ?? item.versionNo,
        idempotencyKey: createIdempotencyKey('agent-lifecycle')
      };
      try {
        onInvalidate();
        const receipt = await lifecycle.execute({ ...intent, reason: reason.trim() });
        if (current()) onSuccess(receipt);
      } catch (caught) {
        if (!(caught instanceof UnconfirmedAgentOperation)) throw caught;
        if (current()) { setReason(''); setPending(intent); }
      }
      return true;
    } finally {
      if (current()) { lock.current = false; setBusy(false); }
    }
  }

  return <DetailDrawer title={title} open width={610} returnFocusTo={() => opener} closable={!busy}
    maskClosable={!busy} keyboard={!busy} onClose={() => void leave()}
    footer={<Space wrap onMouseDown={focusOverlayButtonOnMouseDown}>
      {versioned && choice && !pending && <Button disabled={busy} onClick={() => void leave(true)}>返回版本列表</Button>}
      <Button disabled={busy} onClick={() => void leave()}>关闭</Button>
    </Space>}>
    {hasRouter && <DraftRouteGuard blocked={Boolean(reason)} pending={busy} />}
    <Space direction="vertical" size="middle" style={{ width: '100%', overflowWrap: 'anywhere' }}>
      <Typography.Text strong>{item.name}</Typography.Text>
      <span>{summary}</span>
      {item.resourceType === 'ALIAS' && <span>定义 ID {item.definitionId} · 目标版本 ID {item.releaseId}</span>}
      {pending ? <>
        <Alert showIcon type="warning" message="结果尚未确认，请查询操作结果。系统不会自动重复提交。" description={error} />
        <Button type="primary" loading={busy} onClick={() => void execute()}>查询操作结果</Button>
      </> : choice ? <LifecycleImpactPanel item={item} choice={choice} reason={reason} busy={busy}
        onReason={setReason} onSubmit={execute} /> : <VersionList item={item} canAct={canAct} origin={origin}
          choose={position => { setOrigin(position); choose(position.choice); }} />}
    </Space>
  </DetailDrawer>;
}
