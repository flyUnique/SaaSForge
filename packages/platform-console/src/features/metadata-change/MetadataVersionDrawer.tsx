import { ConsolePagination } from '../../shared/design/ConsolePagination';
import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { DetailDrawer as Drawer, type DrawerFocusReturnTarget } from '../../shared/design/DetailDrawer';
import { useDialogTarget } from '../../shared/hooks/useDialogTarget';
import { focusDrawerResult } from '../../shared/utils/overlayFocus';
import { ApiError } from '../../shared/api/httpClient';
import { Alert, Button, Checkbox, Empty, Modal, Space, Spin, Tag, Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';
import type { MetadataComparison, MetadataIdentity, MetadataRevision, MetadataVersionPresentation } from '../../entities/metadata-change/types';
import { compareMetadataVersions, getMetadataRevision, listMetadataVersions } from '../../shared/api/metadataChangeApi';
import type { PageQuery, PageResult } from '../../shared/api/pageTypes';
import { MetadataVersionContent } from './MetadataVersionContent';
import { MetadataPublicationPanel } from './MetadataPublicationPanel';
import { chronologicalVersions, fieldLabel, formatField, parseContent, versionLabel } from './versionPresentation';
import './MetadataVersionDrawer.css';

const operationLabels = { CREATE: '已创建', UPDATE: '已修改', DELETE: '已删除', RESTORE: '已恢复', BASELINE: '系统迁移基线' };
const lifecycleLabels: Record<string, string> = { DRAFT: '草稿', HISTORICAL: '历史版本', DELETED: '已删除', PUBLISHED: '已发布', ARCHIVED: '已归档', REVOKED: '已撤销', WITHDRAWN: '已撤销', ACTIVE: '已启用', INACTIVE: '已停用', ENABLED: '已启用', DISABLED: '已停用', STAGED: '待准入', RETIRED: '已退役', ABANDONED: '已放弃', PENDING_REVIEW: '待审核', REJECTED: '审核未通过' };
const defaultDataSource = { list: listMetadataVersions, get: getMetadataRevision, compare: compareMetadataVersions };
export type MetadataVersionDataSource = {
  list: (identity: MetadataIdentity, page: PageQuery) => Promise<PageResult<MetadataRevision>>;
  get: (identity: MetadataIdentity, revisionId: string) => Promise<MetadataRevision>;
  compare: (identity: MetadataIdentity, leftId: string, rightId: string) => Promise<MetadataComparison>;
};
export type MetadataVersionDrawerProps = {
  returnFocusTo?: DrawerFocusReturnTarget;
  open: boolean; identity: MetadataIdentity; onClose: () => void; onRestore?: (revisionId: string) => Promise<void>;
  presentation?: MetadataVersionPresentation; dataSource?: MetadataVersionDataSource; sessionKey?: string | number;
  publicationEnabled?: boolean; publicationDisabledReason?: string; onPublished?: (revisionId: string) => void;
};
export type { MetadataFieldPresentation, MetadataVersionPresentation } from '../../entities/metadata-change/types';

const sourceKeys = new WeakMap<MetadataVersionDataSource, number>();
let nextSourceKey = 0;
function sourceKey(source: MetadataVersionDataSource) {
  if (!sourceKeys.has(source)) sourceKeys.set(source, ++nextSourceKey);
  return sourceKeys.get(source);
}

/** A fresh identity/open session owns its request tokens and restore confirmation. */
export function MetadataVersionDrawer(props: MetadataVersionDrawerProps) {
  const { identity, open } = props;
  return <VersionBrowser key={JSON.stringify([identity.scope, identity.resourceType, identity.resourceKey, identity.appId, identity.tenantId, props.sessionKey, sourceKey(props.dataSource ?? defaultDataSource), open])} {...props} />;
}

function VersionBrowser({ open, identity, onClose, returnFocusTo, onRestore, presentation, dataSource = defaultDataSource, publicationEnabled, publicationDisabledReason, onPublished }: MetadataVersionDrawerProps) {
  const [versions, setVersions] = useState<MetadataRevision[]>([]);
  const [total, setTotal] = useState(0);
  const [page, setPage] = useState(1);
  const [selected, setSelected] = useState<MetadataRevision>();
  const [references, setReferences] = useState<Record<string, MetadataRevision>>({});
  const [compared, setCompared] = useState<MetadataRevision[]>([]);
  const [comparison, setComparison] = useState<{ result: MetadataComparison; left: MetadataRevision; right: MetadataRevision }>();
  const [error, setError] = useState<string>();
  const [loading, setLoading] = useState(false);
  const [detailLoading, setDetailLoading] = useState(false);
  const [comparing, setComparing] = useState(false);
  const [restoring, setRestoring] = useState(false);
  const { value: restoreTarget, open: confirmingRestore, show: confirmRestore, close: closeRestore,
    afterClose: afterRestoreClose } = useDialogTarget<MetadataRevision>();
  const [refresh, setRefresh] = useState(0);
  const [tab, setTab] = useState('content');
  const generation = useRef(0);
  const detailRequest = useRef(0);
  const compareRequest = useRef(0);
  const preferredRevision = useRef<string>();
  const focusAfterReload = useRef(false);
  const selectedButton = useRef<HTMLButtonElement>(null);
  const retryButton = useRef<HTMLButtonElement>(null);
  const versionHeading = useRef<HTMLDivElement>(null);
  const { scope, resourceType, resourceKey, appId, tenantId } = identity;

  useEffect(() => {
    const request = ++generation.current;
    ++detailRequest.current; ++compareRequest.current;
    setVersions([]); setSelected(undefined); setReferences({}); setComparison(undefined);
    setError(undefined); setDetailLoading(false); setComparing(false); closeRestore(); setTab('content');
    if (!open) return;
    setLoading(true);
    void dataSource.list({ scope, resourceType, resourceKey, appId, tenantId }, { pageNo: page, pageSize: 20 })
      .then(async result => {
        if (request !== generation.current) return;
        const preferredId = preferredRevision.current;
        const visible = preferredId ? result.items.find(item => item.id === preferredId) : result.items[0];
        const value = preferredId && !visible
          ? await dataSource.get({ scope, resourceType, resourceKey, appId, tenantId }, preferredId)
          : visible;
        if (request !== generation.current) return;
        preferredRevision.current = undefined;
        setVersions(result.items); setTotal(result.total); setSelected(value);
      })
      .catch(failure => { if (request === generation.current) setError(historyError(failure, '元数据版本加载失败，请重试')); })
      .finally(() => { if (request === generation.current) setLoading(false); });
    return () => { generation.current = request + 1; };
  }, [open, scope, resourceType, resourceKey, appId, tenantId, page, refresh, dataSource, closeRestore]);

  // A confirmed action or retry replaces its trigger. Leave an intentional focus change alone.
  useEffect(() => {
    // The version list may finish while the restore dialog is still closing.
    if (!focusAfterReload.current || loading || restoreTarget) return;
    focusAfterReload.current = false;
    focusDrawerResult(error ? retryButton.current : selectedButton.current ?? versionHeading.current);
  }, [loading, selected, error, restoreTarget]);

  // Resolve provenance independently of the visible page. A source failure does not hide the version itself.
  useEffect(() => {
    let active = true;
    const ids = [selected?.restoredFromRevisionId, selected?.operation === 'DELETE' ? selected.predecessorId : undefined]
      .filter((id): id is string => Boolean(id));
    for (const id of ids) {
      const known = versions.find(row => row.id === id);
      if (known) { setReferences(previous => ({ ...previous, [id]: known })); continue; }
      void dataSource.get({ scope, resourceType, resourceKey, appId, tenantId }, id)
        .then(value => { if (active) setReferences(previous => ({ ...previous, [id]: value })); })
        .catch(() => { /* The explicit source link remains available for a retry with visible error feedback. */ });
    }
    return () => { active = false; };
  }, [selected?.restoredFromRevisionId, selected?.predecessorId, selected?.operation, versions, scope, resourceType, resourceKey, appId, tenantId, dataSource]);

  function selectRevision(revision: MetadataRevision) {
    ++detailRequest.current; setDetailLoading(false); setSelected(revision); setError(undefined); setTab('content'); closeRestore();
  }
  async function viewRevision(id: string) {
    const known = versions.find(row => row.id === id) ?? references[id];
    if (known) { selectRevision(known); return; }
    const request = ++detailRequest.current, session = generation.current;
    setDetailLoading(true); setError(undefined);
    try {
      const revision = await dataSource.get(identity, id);
      if (session === generation.current && request === detailRequest.current) { setSelected(revision); setTab('content'); closeRestore(); }
    } catch { if (session === generation.current && request === detailRequest.current) setError('版本内容加载失败，请重试'); }
    finally { if (session === generation.current && request === detailRequest.current) setDetailLoading(false); }
  }
  function reloadVersions() {
    focusAfterReload.current = true;
    setCompared([]);
    setRefresh(value => value + 1);
  }
  function changePage(next: number) {
    preferredRevision.current = undefined;
    // Keep the first selection while looking for its counterpart on another page.
    if (compared.length === 2) setCompared([]);
    setPage(next);
  }
  function toggleComparison(revision: MetadataRevision, checked: boolean) {
    ++compareRequest.current; setComparing(false); setComparison(undefined);
    setCompared(previous => checked ? [...previous, revision].slice(-2) : previous.filter(row => row.id !== revision.id));
  }
  async function compare() {
    const [left, right] = chronologicalVersions(compared);
    if (!left || !right) return;
    const request = ++compareRequest.current, session = generation.current;
    setComparing(true); setError(undefined); setComparison(undefined); setTab('comparison');
    try {
      const result = await dataSource.compare(identity, left.id, right.id);
      if (session === generation.current && request === compareRequest.current) setComparison({ result, left, right });
    } catch { if (session === generation.current && request === compareRequest.current) setError('版本比较失败，请重试'); }
    finally { if (session === generation.current && request === compareRequest.current) setComparing(false); }
  }
  function canRestore(revision: MetadataRevision): boolean {
    return Boolean(onRestore && !revision.current && revision.operation !== 'DELETE' && revision.snapshot && revision.canRestore);
  }
  async function restore() {
    if (!confirmingRestore || !restoreTarget || !canRestore(restoreTarget) || !onRestore || restoring) return;
    const session = generation.current; setRestoring(true); setError(undefined);
    try {
      await onRestore(restoreTarget.id);
      if (session === generation.current) { closeRestore(); setPage(1); reloadVersions(); }
    } catch (failure) { if (session === generation.current) { closeRestore(); setError(failure instanceof Error ? failure.message : '恢复失败，请重试'); } }
    finally { if (session === generation.current) setRestoring(false); }
  }
  const scopeLabel = { APP: '应用范围', TENANT: '租户范围', GLOBAL: '全局范围' }[scope];
  const resourceLabel = presentation?.resourceLabel ?? '元数据';
  const versionTitle = resourceLabel.endsWith('版本') ? resourceLabel : `${resourceLabel}版本`;
  const ordered = chronologicalVersions(compared);
  const footer = selected && <div className="metadata-version-footer">
    <div><strong>{canRestore(selected) ? `以${versionLabel(selected)}的内容创建新版本` : publicationEnabled ? '查看版本内容与发布状态' : selected.current ? '正在查看最新编辑记录' : '此版本仅供查看'}</strong>
      <p>{canRestore(selected) ? '保留全部历史；生效仍遵循资源的审核和发布规则。'
        : selected.operation === 'DELETE' ? '删除记录不含配置内容，请先查看删除前版本。'
          : publicationEnabled ? '发布动作按所选精确版本校验；最新编辑不代表当前生效。'
          : selected.current ? '最新编辑不代表当前生效，无需重复恢复。'
            : presentation?.restoreUnavailableMessages?.[selected.restoreUnavailableReason ?? '']
              ?? (selected.restoreUnavailableReason && !/^[A-Z0-9_]+$/.test(selected.restoreUnavailableReason) ? selected.restoreUnavailableReason : undefined)
              ?? (!onRestore ? '当前入口未开放恢复操作。' : '该版本暂不支持恢复，请通过所属资源的管理入口操作。')}</p></div>
    {canRestore(selected) && <Button type="primary" disabled={detailLoading} loading={restoring} onClick={() => confirmRestore(selected)}>恢复为新版本</Button>}
  </div>;
  return <>
    <Drawer open={open} returnFocusTo={returnFocusTo} onClose={() => {
      // Escape can reach the drawer while the confirmation is still taking focus.
      if (restoring) return;
      if (confirmingRestore) closeRestore();
      else onClose();
    }} title={`${versionTitle} · ${resourceKey}`}
      width={960} rootClassName="metadata-version-drawer" footer={loading && !selected ? null : footer}>
      <div className="metadata-version-layout">
        <aside className="metadata-version-sidebar" aria-label="版本历史">
          <div className="metadata-version-sidebar-heading"><h3>版本历史</h3><Typography.Text type="secondary">{total} 条记录</Typography.Text></div>
          <Spin spinning={loading} />
          <ol className="metadata-version-list">
            {versions.map(row => <li key={row.id} data-selected={selected?.id === row.id}>
              <Checkbox aria-label={`选择${versionLabel(row)} 参与比较`} checked={compared.some(item => item.id === row.id)}
                onChange={event => toggleComparison(row, event.target.checked)} />
              <button ref={selected?.id === row.id ? selectedButton : undefined} type="button" className="metadata-version-item" aria-label={`查看${versionLabel(row)}`} aria-current={selected?.id === row.id ? 'true' : undefined}
                onClick={() => selectRevision(row)}>
                <span className="metadata-version-item-title"><strong>{versionLabel(row)}</strong>
                  {row.current && <Tag color="blue">{row.operation === 'DELETE' ? (row.lifecycle === 'DRAFT' ? '待发布删除' : '当前已删除') : '最新编辑'}</Tag>}
                  {row.effective && <Tag color="green">当前生效</Tag>}</span>
                <span className="metadata-version-item-info"><span>{row.operation ? row.operation === 'DELETE' && row.lifecycle === 'DRAFT' ? '删除草稿' : operationLabels[row.operation] : presentation?.lifecycleLabels?.[row.lifecycle ?? ''] ?? lifecycleLabels[row.lifecycle ?? ''] ?? row.lifecycle ?? '版本记录'}</span>
                  {row.changedAt ? <time dateTime={row.changedAt}>{row.changedAt.replace('T', ' ').replace(/\.\d+/, '').replace(/Z$/, ' UTC')}</time> : <span>时间未记录</span>}</span>
              </button>
            </li>)}
          </ol>
          {!loading && versions.length === 0 && <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="此范围尚未配置版本记录" />}
          {total > 20 && <div className="metadata-version-pagination"><ConsolePagination loading={loading} size="small" current={page} total={total} pageSize={20}
            showSizeChanger={false} showLessItems onChange={changePage} /></div>}
        </aside>
        <section className="metadata-version-main" aria-label="版本详情">
          {error && <Alert type="error" showIcon message={error} action={<Button ref={retryButton} size="small" onClick={reloadVersions}>重新加载</Button>} />}
          <div className="metadata-version-toolbar">
            <div><Typography.Text>{ordered.length ? ordered.map(versionLabel).join(' → ') : '选择两个版本，查看内容变化'}</Typography.Text>
              <p>{total > 20 && compared.length === 1 ? '已选 1 个版本，可翻页选择另一个版本' : '勾选左侧版本 · 从较早版本比较到较新版本'}</p></div>
            <Button disabled={compared.length !== 2} loading={comparing} onClick={() => void compare()}>比较所选版本</Button>
          </div>
          {selected ? <>
            <div className="metadata-version-eyebrow">{scopeLabel} · {presentation?.resourceLabel ?? resourceType}</div>
            <ConsoleTabs tabListLabel="版本详情" activeKey={tab} onChange={setTab} items={[
              { key: 'content', label: '版本内容', children: <Spin spinning={detailLoading}>
                <section aria-label="版本内容">
                  <div className="metadata-version-heading" tabIndex={-1} ref={versionHeading}><Typography.Title level={3} className="console-section-heading">{versionLabel(selected)}</Typography.Title>
                    {selected.operation && <Tag>{selected.operation === 'DELETE' && selected.lifecycle === 'DRAFT' ? '删除草稿' : operationLabels[selected.operation]}</Tag>}
                    {selected.current && <Tag color="blue">{selected.operation === 'DELETE' ? (selected.lifecycle === 'DRAFT' ? '待发布删除' : '当前已删除') : '最新编辑'}</Tag>}
                    {selected.lifecycle && <Tag>{presentation?.lifecycleLabels?.[selected.lifecycle] ?? lifecycleLabels[selected.lifecycle] ?? selected.lifecycle}</Tag>}
                    {selected.effective && <Tag color="green">当前生效</Tag>}</div>
                  <div className="metadata-version-meta"><span>记录时间：{selected.changedAt?.replace('T', ' ') ?? '未记录'}</span>
                    <span>操作人：{selected.operation === 'BASELINE' ? '系统迁移' : selected.changedBy ?? '未记录'}</span>
                  </div>
                  {selected.restoredFromRevisionId && <Typography.Paragraph>
                    <Button type="link" style={{ padding: 0 }} onClick={() => void viewRevision(selected.restoredFromRevisionId!)}>
                      {references[selected.restoredFromRevisionId] ? `恢复来源：${versionLabel(references[selected.restoredFromRevisionId])}` : '查看恢复来源'}
                    </Button></Typography.Paragraph>}
                  {publicationEnabled && <MetadataPublicationPanel identity={identity} revisionId={selected.id}
                    targetLabel={`${scopeLabel} · ${resourceLabel} · ${resourceKey} · ${versionLabel(selected)}`}
                    disabledReason={publicationDisabledReason} onPublished={id => {
                      preferredRevision.current = id;
                      setPage(1); reloadVersions();
                      onPublished?.(id);
                    }} />}
                  {selected.operation === 'DELETE' ? <Space direction="vertical" size="middle" style={{ width: '100%' }}>
                    <Alert type="info" showIcon message={selected.lifecycle === 'DRAFT' ? '删除尚未发布，当前生效策略保持不变' : selected.current ? '配置已删除，历史内容仍保留' : '这是一条删除记录，历史内容仍保留'}
                      description="删除记录本身不包含配置内容。查看删除前版本后，可将历史内容恢复为新版本。" />
                    {selected.predecessorId && <Button onClick={() => void viewRevision(selected.predecessorId!)}>
                      查看删除前版本{references[selected.predecessorId] ? ` · ${versionLabel(references[selected.predecessorId])}` : ''}
                    </Button>}
                  </Space> : <><Typography.Paragraph type="secondary">{presentation?.description}</Typography.Paragraph><MetadataVersionContent snapshot={selected.snapshot} presentation={presentation} /></>}

                </section>
              </Spin> },
              { key: 'comparison', label: '内容差异', children: <Spin spinning={comparing}>
                {comparison ? <section aria-label="版本差异">
                  <Typography.Title level={3} className="console-section-heading">{versionLabel(comparison.left)} → {versionLabel(comparison.right)}</Typography.Title>
                  {!comparison.result.compatible && <Alert type="warning" showIcon message="内容协议不同，仅供查看比较" />}
                  {comparison.result.differences.length ? <ResponsiveTable size="middle" rowKey="path" pagination={false} scroll={{ x: 480 }} dataSource={comparison.result.differences} columns={[
                    { title: '字段', width: '28%', render: (_, row) => fieldLabel(row.path, presentation) },
                    { title: `${versionLabel(comparison.left)} · 原值`, width: '36%', render: (_, row) => <pre className="metadata-version-diff-value">{formatField(row.beforeJson === undefined ? undefined : parseContent(row.beforeJson).value, row.path, presentation)}</pre> },
                    { title: `${versionLabel(comparison.right)} · 新值`, width: '36%', render: (_, row) => <pre className="metadata-version-diff-value">{formatField(row.afterJson === undefined ? undefined : parseContent(row.afterJson).value, row.path, presentation)}</pre> }
                  ]} /> : <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="两个版本内容相同" />}
                </section> : <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={comparing ? '正在比较版本内容…' : '勾选两个版本后，点击“比较所选版本”'} />}
              </Spin> }
            ]} />
          </> : !loading && <Empty className="metadata-version-empty" image={Empty.PRESENTED_IMAGE_SIMPLE} description="选择版本查看内容" />}
        </section>
      </div>
    </Drawer>
    <Modal open={confirmingRestore} destroyOnHidden afterClose={afterRestoreClose} keyboard={!restoring} title={restoreTarget ? `恢复${versionLabel(restoreTarget)} 的内容` : '恢复历史内容'}
      onCancel={() => { if (!restoring) closeRestore(); }} onOk={() => void restore()} confirmLoading={restoring}
      okText="确认恢复并创建新版本" cancelText="取消" width={640} closable={!restoring} maskClosable={!restoring} cancelButtonProps={{ disabled: restoring }}>
      <Alert type="info" showIcon message="将历史内容保存为新的最新编辑版本" description="不会删除现有历史，也不会跳过资源的审核和发布流程。请核对以下恢复内容。" />
      <div className="metadata-version-confirm"><MetadataVersionContent snapshot={restoreTarget?.snapshot} presentation={presentation} showRaw={false} /></div>
    </Modal>
  </>;
}

function historyError(error: unknown, fallback: string) {
  if (error instanceof ApiError && (error.status === 404 || error.code === 'METADATA_REVISION_NOT_FOUND')) return '当前范围未配置此资源的版本历史，不会切换到其他范围。';
  if (error instanceof ApiError && error.status === 403) return '没有读取当前资源版本历史的权限。';
  return fallback;
}
