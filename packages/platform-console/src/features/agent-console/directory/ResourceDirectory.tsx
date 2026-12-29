import { Alert, Button, Input, Select, Space, Tag, Typography } from 'antd';
import { useEffect, useId, useRef, useState } from 'react';

import { hasVersions } from '../../../entities/agent/lifecycleTypes';
import type { LifecycleIntent } from '../../../entities/agent/lifecycleTypes';
import type { LifecycleReceipt } from '../../../shared/api/agentLifecycleApi';
import { isComposingKey } from '../../../shared/utils/keyboard';
import { nextDirectoryAction } from '../../../entities/agent/directoryTypes';
import type {
  DirectoryIntent, DirectoryItem, DirectoryKind, DirectoryReceipt, DirectoryTarget
} from '../../../entities/agent/directoryTypes';
import type { AgentMetadataScope } from '../../../entities/agent/types';
import { listAgentDirectory } from '../../../shared/api/agentDirectoryApi';
import { useConfirmAction, useFeedback } from '../../../shared/design/useFeedback';
import { useNarrowContainer } from '../../../shared/hooks/useNarrowContainer';
import { captureOverlayOpener } from '../../../shared/hooks/useOverlayFocusRestore';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { DataTableShell } from '../../../shared/ui/DataTableShell/DataTableShell';
import { SessionRecoveryWarning } from '../../../shared/design/SessionRecoveryWarning';
import { MetadataVersionsAction } from '../../metadata-change/MetadataVersionsAction';
import { LifecycleDrawer } from './LifecycleDrawer';
import { lifecycle, lifecycleError, missingLifecycleReceipt, verbs } from './lifecycleOperations';
import { DirectoryActionDrawer } from './DirectoryActionDrawer';
import { actionNames, directoryNames, scopeNames } from './directoryAccess';
import type { directoryAccess } from './directoryAccess';
import { directoryError, missingReceipt, operations } from './directoryOperations';

type Props = {
  access: ReturnType<typeof directoryAccess>;
  invalidate: (kind: DirectoryKind) => void;
};
type Selection = { item: DirectoryItem; opener: HTMLElement; pending?: DirectoryIntent };
type LookupIntent = DirectoryIntent | LifecycleIntent;
type Page = Awaited<ReturnType<typeof listAgentDirectory>>;
type Filters = { resourceType: DirectoryKind; metadataScope: AgentMetadataScope; keyword: string; cursors: string[] };

// The directory and lifecycle stores issue request keys independently.
function lookupKey(intent: LookupIntent) {
  return `${intent.action}:${intent.idempotencyKey}`;
}

function isLifecycleIntent(intent: LookupIntent): intent is LifecycleIntent {
  return intent.action !== 'ENABLE' && intent.action !== 'DISABLE';
}

function sameTarget(a: DirectoryTarget, b: DirectoryTarget) {
  return a.resourceType === b.resourceType && a.resourceId === b.resourceId && a.metadataScope === b.metadataScope;
}

export default function ResourceDirectory({ access, invalidate }: Props) {
  const { message } = useFeedback();
  const confirm = useConfirmAction();
  const lookupLabel = useId();
  const [unresolved, setUnresolved] = useState<string>();
  const requests = useRequestEpoch();
  const { ref, narrow, element } = useNarrowContainer();
  const [filters, setFilters] = useState<Filters>({
    resourceType: access.kinds[0], metadataScope: 'TENANT', keyword: '', cursors: []
  });
  const { resourceType, metadataScope, keyword, cursors } = filters;
  const [input, setInput] = useState('');
  const [page, setPage] = useState<Page>();
  const [error, setError] = useState<string>();
  const [selection, setSelection] = useState<Selection>();
  const [managed, setManaged] = useState<Selection>();
  const [outstanding, setOutstanding] = useState<LifecycleIntent[]>([]);
  const [lookingUp, setLookingUp] = useState<string>();
  const lookupLock = useRef(false);
  const restoreResult = useRef<ReturnType<typeof captureOverlayOpener>>();
  const [revision, setRevision] = useState(0);
  const [pending, setPending] = useState<DirectoryIntent[]>([]);
  const [storageError, setStorageError] = useState<{ cause: unknown }>();
  const loading = !page && !error;
  const next = page?.nextId;
  const sharedReadOnly = metadataScope === 'APP' && !access.shared;

  function readPending() {
    try {
      setPending(operations.pending());
      setOutstanding(lifecycle.pending());
      setStorageError(undefined);
    } catch (cause) {
      setPending([]);
      setOutstanding([]);
      setStorageError({ cause });
    }
  }
  useEffect(() => {
    readPending();
    const current = requests.begin('page');
    setPage(undefined);
    setError(undefined);
    void listAgentDirectory({ ...filters, afterId: filters.cursors.at(-1) }).then(result => {
      if (current()) setPage(result);
    }).catch((caught: unknown) => {
      if (current()) setError(directoryError(caught));
    });
    return () => requests.invalidate('page');
  }, [filters, revision, requests]);

  // A successful change reloads the whole page, replacing the original opener.
  // Return to its replacement, or to the table when the row no longer exists.
  function rememberAction(current: Selection | undefined) {
    const opener = current?.opener;
    const region = opener?.closest<HTMLElement>('[role="region"]');
    if (!opener || !region) return;
    const action = opener.dataset.directoryAction;
    restoreResult.current = captureOverlayOpener(opener, () =>
      region.querySelector<HTMLElement>(`button[data-directory-action="${action}"]:not(:disabled)`) ?? region
    );
  }

  useEffect(() => {
    if (!page && !error) return;
    restoreResult.current?.();
    restoreResult.current = undefined;
  }, [page, error]);

  function search(update: Partial<Filters>) {
    restoreResult.current = undefined;
    setPage(undefined);
    setFilters(previous => ({ ...previous, keyword: input.trim(), cursors: [], ...update }));
  }

  function changePage(cursors: string[]) {
    // Both cursor controls can become disabled. Move before loading so later input wins.
    const region = element?.querySelector<HTMLElement>('.data-table-shell[role="region"]');
    region?.focus({ preventScroll: true });
    region?.scrollIntoView?.({ block: 'start', inline: 'nearest' });
    search({ cursors });
  }

  function refresh() {
    setRevision(n => n + 1);
  }

  function complete(receipt: DirectoryReceipt) {
    rememberAction(selection);
    setSelection(undefined);
    void message.success(`已确认${actionNames[receipt.action]}${directoryNames[receipt.resourceType]}，操作 ID ${receipt.operationId}`);
    refresh();
  }

  function finishAction(receipt: LifecycleReceipt) {
    rememberAction(managed);
    setManaged(undefined);
    void message.success(`已确认${verbs[receipt.action]}${directoryNames[receipt.resourceType]}，操作 ID ${receipt.operationId}`);
    invalidate(receipt.resourceType);
    if ((receipt.action === 'DELETE' || receipt.action === 'UNBIND') && page?.items.length === 1 && cursors.length) {
      setFilters(previous => ({ ...previous, cursors: previous.cursors.slice(0, -1) }));
    } else refresh();
  }

  async function lookup(intent: LookupIntent, dismissMissing = false) {
    if (lookupLock.current) return;
    const current = requests.begin('lookup');
    lookupLock.current = true;
    setLookingUp(lookupKey(intent));
    // A lookup may complete after the user has switched back to a dependent list.
    invalidate(intent.resourceType);
    setUnresolved(undefined);
    try {
      if (isLifecycleIntent(intent)) {
        if (dismissMissing && (!await confirm({
          title: '结束本地核对？', danger: true, okText: '仅清除标识',
          content: '将再次查询回执。若仍未找到，只清除此浏览器的核对标识。原请求可能仍会完成，请先检查最新状态再操作。'
        }) || !current())) return;
        const receipt = await lifecycle.reconcile(intent);
        if (current()) finishAction(receipt);
      } else {
        const receipt = await operations.reconcile(intent);
        if (current()) complete(receipt);
      }
    } catch (caught) {
      if (!current()) return;
      if (isLifecycleIntent(intent)) {
        if (missingLifecycleReceipt(caught)) {
          if (dismissMissing) {
            try { lifecycle.forget(intent); readPending(); refresh(); }
            catch { void message.error('无法清除核对标识，请检查浏览器存储。'); }
            return;
          }
          setUnresolved(lookupKey(intent));
        }
        void message.warning(lifecycleError(caught));
      } else void message.warning(missingReceipt(caught)
        ? '暂未查到回执，请稍后再查，或在原资源中核对结果。' : '暂时无法查询回执，请稍后重试。');
    } finally {
      if (current()) { lookupLock.current = false; setLookingUp(undefined); }
    }
  }

  function lookupNotice(intent: LookupIntent, index: number) {
    const key = lookupKey(intent);
    const busy = lookingUp === key;
    const locked = Boolean(lookingUp || selection || managed);
    const labelId = `${lookupLabel}-${intent.action}-${index}`;
    const isLifecycle = isLifecycleIntent(intent);
    const version = isLifecycle && intent.versionId ? ` · 版本 ID ${intent.versionId}` : '';
    const action = isLifecycle ? verbs[intent.action] : actionNames[intent.action];
    return <Alert type="warning" showIcon key={key}
      message={<span id={labelId}>{scopeNames[intent.metadataScope]} · {directoryNames[intent.resourceType]} ID {intent.resourceId}{version} 的{action}结果待核对</span>}
      action={<Space wrap>
        <Button loading={busy} aria-busy={busy} aria-describedby={labelId} disabled={locked}
          onClick={() => void lookup(intent)}>查询操作结果</Button>
        {isLifecycle && unresolved === key && <Button danger aria-describedby={labelId} disabled={locked}
          onClick={() => void lookup(intent, true)}>结束本地核对</Button>}
      </Space>} />;
  }

  const hasSearch = input.trim() !== keyword;
  const title = directoryNames[resourceType];
  function status(row: DirectoryItem) {
    return row.status === 'ACTIVE' ? <Tag color="success">已启用</Tag> : <Tag>已停用</Tag>;
  }
  function resourceName(row: DirectoryItem) {
    return <div style={{ overflowWrap: 'anywhere' }}>
      <strong>{row.name}</strong>
      <div>{row.code}{narrow && ` · ID ${row.resourceId}`}</div>
      {row.definitionId && <div>定义 ID {row.definitionId} · 版本 ID {row.releaseId}</div>}
    </div>;
  }
  function button(item: DirectoryItem) {
    const prior = pending.find(op => sameTarget(op, item) && access.canChange(op, op.action));
    const action = prior?.action ?? nextDirectoryAction(item);
    const text = prior ? '核对结果' : `检查${actionNames[action]}`;
    const canToggle = access.canChange(item, action);
    const versions = hasVersions(item.resourceType);
    const removal = item.resourceType === 'ALIAS' ? 'UNBIND' : 'DELETE';
    const manage = versions || access.canAct(item, removal);
    const openText = versions ? '版本管理' : `检查${verbs[removal]}`;
    const unresolved = outstanding.find(entry => sameTarget(entry, item) && access.canAct(entry, entry.action));
    const disabled = Boolean(lookingUp || storageError || hasSearch);
    if (!canToggle && !manage) return <Typography.Text type="secondary">只读</Typography.Text>;
    return <Space wrap size={0}>
      {canToggle && <Button type="link" data-directory-action={`toggle-${item.resourceId}`} aria-label={`${text} ${item.code} ID ${item.resourceId}`}
          disabled={disabled || Boolean(unresolved)}
          onClick={event => setSelection({ item, opener: event.currentTarget, pending: prior })}>{text}</Button>}
      {manage && <Button type="link" data-directory-action={`manage-${item.resourceId}`} aria-label={`${openText} ${item.code} ID ${item.resourceId}`}
        disabled={disabled || Boolean(prior || unresolved)}
        onClick={event => setManaged({ item, opener: event.currentTarget })}>{openText}</Button>}
      {item.resourceType === 'CAPABILITY' && !disabled && !prior && !unresolved && <MetadataVersionsAction
        identity={{ scope: item.metadataScope, resourceType: 'AGENT_CAPABILITY', resourceKey: item.code }}
        label="版本历史" onPublished={() => invalidate('CAPABILITY')} />}
    </Space>;
  }
  return <Space ref={ref} direction="vertical" size="middle" style={{ width: '100%' }}>
    {storageError && <SessionRecoveryWarning cause={storageError.cause} onRetry={readPending} />}
    {outstanding.filter(intent => access.canAct(intent, intent.action)).map(lookupNotice)}
    {pending.filter(intent => access.canChange(intent, intent.action)).map(lookupNotice)}
    <Space wrap>
      <Select aria-label="资源类型" style={{ width: 145 }} value={resourceType}
        options={access.kinds.map(value => ({ value, label: directoryNames[value] }))}
        onChange={value => {
          setInput('');
          search({ resourceType: value, metadataScope: value === 'MCP' ? 'TENANT' : metadataScope, keyword: '' });
        }} />
      {resourceType !== 'MCP' && <Select aria-label="资源归属" value={metadataScope} style={{ width: 130 }}
        options={Object.entries(scopeNames).map(([value, label]) => ({ value, label }))}
        onChange={value => search({ metadataScope: value })} />}
      <Input aria-label="名称或编码" placeholder="搜索名称或编码" allowClear maxLength={100} value={input}
        onChange={event => {
          setInput(event.target.value);
          if (!event.target.value && keyword) search({ keyword: '' });
        }} onPressEnter={event => {
          if (!isComposingKey(event.nativeEvent) && !event.repeat) search({});
        }} />
      <Button type="primary" onClick={() => search({})}>查询</Button>
      <Button onClick={refresh} loading={loading}>刷新列表</Button>
    </Space>
    <Typography.Text type="secondary">在版本管理中退役已发布版本、废弃暂存版本或删除空目录。解绑别名前需先停用。</Typography.Text>
    {sharedReadOnly && <Alert type="info" showIcon message="应用共享资源仅超级管理员可更改。" />}
    <DataTableShell title={title} scrollX={narrow ? '100%' : 764} loading={loading} error={error} onRetry={refresh}
      dataSource={(page?.items ?? []).map(item => ({ ...item, id: item.resourceId }))}
      hasActiveFilters={Boolean(keyword)} onClearFilters={() => { setInput(''); search({ keyword: '' }); }}
      emptyText={`${scopeNames[metadataScope]}暂无${title}`}
      columns={[
        { title: '名称与编码', hidden: narrow, width: 250, render: (_, row) => resourceName(row) },
        { title: '资源 ID', hidden: narrow, dataIndex: 'resourceId' },
        { title: '修订', hidden: narrow, dataIndex: 'versionNo' },
        { title: '状态', hidden: narrow, render: (_, row) => status(row) },
        // Keep the same buttons mounted across reflow, including the opener of an active drawer.
        { key: 'actions', title: narrow ? '资源信息与操作' : '操作', width: narrow ? undefined : 214,
          render: (_, item) => <div style={{ overflowWrap: 'anywhere', whiteSpace: 'normal' }}>
            {narrow && <>{resourceName(item)}<div>修订 {item.versionNo}</div>{status(item)}</>}
            {button(item)}
          </div> }
      ]} />
    <Space wrap>
      <span role="status">{hasSearch ? '筛选条件已变更，请查询' :
        `${scopeNames[metadataScope]} · 第 ${cursors.length + 1} 页 · 本页 ${page?.items.length ?? 0} 条`}</span>
      <Button disabled={loading || !cursors.length || hasSearch} onClick={() => changePage(cursors.slice(0, -1))}>上一页</Button>
      <Button disabled={!next || hasSearch} onClick={() => next && changePage([...cursors, next])}>下一页</Button>
    </Space>
    {managed && <LifecycleDrawer {...managed} canAct={access.canAct} onSuccess={finishAction}
      onInvalidate={() => invalidate(managed.item.resourceType)}
      onClose={() => { setManaged(undefined); readPending(); }} />}
    {selection && <DirectoryActionDrawer {...selection} onSuccess={complete}
      onInvalidate={() => invalidate(selection.item.resourceType)}
      onClose={() => { requests.invalidate('latest'); setSelection(undefined); readPending(); }} onRefresh={async () => {
        const current = requests.begin('latest');
        const latest = await listAgentDirectory({ ...filters, afterId: cursors.at(-1) });
        if (!current()) return;
        setPage(latest);
        const target = latest.items.find(row => sameTarget(selection.item, row));
        if (!target || target.status !== selection.item.status) throw new Error('资源状态已变化，请关闭后在列表中核对。');
        setSelection({ ...selection, item: target });
      }} />}
  </Space>;
}
