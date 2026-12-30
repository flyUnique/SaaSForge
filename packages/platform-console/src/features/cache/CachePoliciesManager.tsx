import { ActionPopconfirm } from '../../shared/design/ActionPopconfirm';
import { Alert, Button, Card, Modal, Radio, Space, Tag, Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';
import type { CacheScene, CacheSaveResult } from '../../entities/cache/types';
import type { MetadataScope } from '../../entities/metadata-change/types';
import { useOutletContext, type Location } from 'react-router-dom';
import { canReadGlobalCachePolicies } from '../permissions/cachePolicyAccess';
import { useAuth } from '../auth/AuthProvider';
import { usePermission } from '../permissions/usePermission';
import { MetadataVersionDrawer } from '../metadata-change/MetadataVersionDrawer';
import { removeCachePolicyOverride, restoreCachePolicy, saveCachePolicy } from '../../shared/api/cacheApi';
import { cacheModeLabel, cachePolicyVersionPresentation, cacheSaveConfirmation } from './CachePoliciesManagerPresentation';
import { CachePolicyEditor } from './CachePolicyEditor';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useCachePolicyData } from './useCachePolicyData';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { useFeedback } from '../../shared/design/useFeedback';

export function CachePoliciesManager() {
  const auth = useAuth();
  const { me, sessionVersion } = auth;
  const platform = canReadGlobalCachePolicies(auth);
  const route = useOutletContext<Location | null>();
  const initialScope = platform && new URLSearchParams(route?.search).get('metadataScope') === 'GLOBAL' ? 'GLOBAL' : 'APP';
  const appId = me?.app?.appId;
  const owner = `${sessionVersion}/${me?.tenant.tenantId}/${appId}/${platform}`;
  return <CachePolicyWorkspace key={owner + '/' + initialScope} appId={appId} platform={platform} initialScope={initialScope} />;
}

function CachePolicyWorkspace({ appId, platform, initialScope }: { appId?: string; platform: boolean; initialScope: MetadataScope }) {
  const { message } = useFeedback();
  const canWrite = usePermission(['cache:policy:write']);
  const canRestore = usePermission(['cache:policy:write', 'cache:policy:restore'], 'all');
  const canRuntime = usePermission(['cache:runtime:read']);
  const [metadataScope, setScope] = useState<MetadataScope>(initialScope);
  const {
    scenes, policies, publications, loading, catalogError, runtime, loadRuntime, reload, refreshRecords
  } = useCachePolicyData(metadataScope, canRuntime);
  const requests = useRequestEpoch();
  const removeLock = useSubmissionLock();
  const [selected, setSelected] = useState<CacheScene>();
  const [history, setHistory] = useState<string>();
  const historyButtons = useRef(new Map<string, HTMLElement>());
  const [error, setError] = useState<string>();
  const [pendingResult, setPendingResult] = useState<CacheSaveResult>();
  const [editorBusy, setEditorBusy] = useState(false);
  const viewKey = `${appId}/${metadataScope}`;
  const editor = useEditorInteraction({ open: Boolean(selected), identity: `${viewKey}/${selected?.code}`, busy: editorBusy, onClose: () => setSelected(undefined) });
  useEffect(() => {
    requests.invalidate('write');
    setError(undefined);
    setPendingResult(undefined);
    setSelected(undefined);
    setHistory(undefined);
  }, [metadataScope, requests]);

  function refresh() {
    void editor.discard(() => {
      setError(undefined);
      setPendingResult(undefined);
      setSelected(undefined);
      setHistory(undefined);
      void reload();
      void loadRuntime();
    });
  }

  function record(scene: string) { return policies.find(row => row.sceneCode === scene); }
  function publication(scene: string) { return publications.find(row => row.sceneCode === scene); }
  function consistent(scene: string) {
    const row = record(scene); const head = publication(scene);
    return row ? !head || row.versionNo === head.versionNo : !head?.draftRevisionId;
  }
  function expectedVersion(scene: string) { return record(scene)?.versionNo ?? publication(scene)?.versionNo ?? '0'; }
  function showSaveResult(saved: CacheSaveResult) {
    if (saved.configurationStatus === 'PENDING') {
      setPendingResult(saved);
    } else {
      setPendingResult(undefined);
      message.success(cacheSaveConfirmation(saved));
    }
  }
  function remove(scene: string) {
    return removeLock.run(async () => {
      const current = requests.begin('write');
      setError(undefined);
      try {
        const saved = await removeCachePolicyOverride(scene, expectedVersion(scene));
        if (!current()) return;
        showSaveResult(saved);
        await refreshRecords();
      } catch (failure) {
        if (current()) setError(failure instanceof Error ? failure.message : '删除覆盖失败');
      }
    });
  }
  return <Space direction="vertical" size={12} style={{ width: '100%' }}>
    <ConsolePageHeader
      title="缓存策略"
      description="当前应用的完整策略优先于全局策略；没有已发布配置时使用场景默认，元数据正文默认为 LOCAL。保存、恢复和删除均先生成草稿，在版本历史中发布后生效。删除应用覆盖发布后继承全局策略或场景默认；需要关闭时请发布 OFF 策略。"
      primaryAction={<Space wrap>
        <Radio.Group value={metadataScope} disabled={editor.pending || removeLock.pending} onChange={event => { const next = event.target.value as MetadataScope; void editor.discard(() => { setScope(next); setPendingResult(undefined); }); }}>
          <Radio.Button value="APP">当前应用策略</Radio.Button><Radio.Button value="GLOBAL" disabled={!platform || editor.pending || removeLock.pending}>全局策略</Radio.Button>
        </Radio.Group>
        <Button disabled={editor.pending || removeLock.pending} loading={loading || Boolean(runtime?.loading)} onClick={refresh}>刷新状态</Button>
      </Space>}
    />
    {error && <Alert type="error" message={error} />}
    {scenes.some(scene => !consistent(scene.code)) && <Alert type="warning" message="缓存配置在加载期间发生变化，请刷新状态后再编辑" />}
    {pendingResult && <Alert type="warning" message={`已保存修订 ${pendingResult.savedRevision}，当前节点待生效`} />}
    <DataTableShell
      recordLayout={{ title: 'scene', status: 'state', fields: ['policy'] }}
      ariaLabel="缓存策略列表" loading={loading} error={catalogError} onRetry={reload} scrollX={1120}
      dataSource={scenes.map(scene => ({ ...scene, id: scene.code }))} columns={[
      { title: '缓存内容', key: 'scene', render: (_, scene: CacheScene) => <Space direction="vertical" size="small"><Typography.Text>{scene.displayName}</Typography.Text><Typography.Text type="secondary">{scene.code}</Typography.Text></Space> },
      { title: '元数据类型', key: 'type', render: (_, scene: CacheScene) => scene.resourceType ? <Tag>{scene.resourceType}</Tag> : '跨类型历史正文' },
      { title: '场景默认', key: 'default', render: (_, scene: CacheScene) => <Tag>{cacheModeLabel(scene.defaultPolicy.mode)}</Tag> },
      { title: '本作用域编辑配置', key: 'policy', render: (_, scene: CacheScene) => {
        const mode = record(scene.code)?.policy.mode;
        return mode ? <Tag>{cacheModeLabel(mode)}</Tag> : <Typography.Text type="secondary">未设置</Typography.Text>;
      } },
      { title: '发布状态', key: 'state', render: (_, scene: CacheScene) => <Tag color={publication(scene.code)?.draftRevisionId ? 'orange' : undefined}>{publication(scene.code)?.draftRevisionId ? '有待发布草稿' : publication(scene.code)?.publishedRevisionId ? '已发布' : '未发布'}</Tag> },
      { title: '操作', key: 'actions', render: (_, scene: CacheScene) => <Space size={4} wrap>
        <Button type="link" onClick={() => setSelected(scene)}>{canWrite ? '配置' : '查看'}</Button>
        <Button type="link" ref={node => {
          if (node) historyButtons.current.set(scene.code, node);
          else historyButtons.current.delete(scene.code);
        }} onClick={() => setHistory(scene.code)}>版本历史</Button>
        {canWrite && metadataScope === 'APP' && record(scene.code) && <ActionPopconfirm title="生成删除草稿？发布后将继承全局策略或场景默认。" onConfirm={() => remove(scene.code)}><Button type="link" danger disabled={removeLock.pending || !consistent(scene.code)}>删除覆盖</Button></ActionPopconfirm>}
      </Space> }
    ]} />
    <Card title="策略配置缓存（CACHE_POLICY）">
      <Typography.Paragraph type="secondary">缓存策略自身使用独立快照，由服务启动配置控制刷新频率、最大陈旧窗口和读取超时。它会直接复核已发布策略，避免策略读取依赖自身缓存。此处配置的模式与 TTL 作用于元数据正文；策略历史正文仍遵循统一历史缓存策略。</Typography.Paragraph>
    </Card>
    {canRuntime && <DataTableShell recordLayout={{ title: 'node', status: 'status' }} title="节点应用状态" scrollX={640}
      toolbar={<Typography.Text type="secondary">仅展示近期观察到的节点；其他节点状态未知。</Typography.Text>}
      loading={runtime?.loading ?? true}
      error={runtime?.error}
      onRetry={loadRuntime}
      emptyText="近期没有观察到节点"
      dataSource={(runtime?.data?.observedNodes ?? []).map(node => ({ ...node, id: node.nodeId }))}
      columns={[
        { title: '节点', key: 'node', render: (_, node) => `${node.nodeId}${node.current ? '（当前）' : ''}` },
        { title: '已应用修订', dataIndex: 'appliedRevision' }, { title: '状态', dataIndex: 'status' },
        { title: '最近复核', dataIndex: 'verifiedAt' }, { title: '异常', dataIndex: 'failureCode' }
      ]} />}
    <Modal open={Boolean(selected)} onCancel={() => void editor.close()} closable={!editor.pending}
      maskClosable={!editor.pending} keyboard={!editor.pending} title={selected?.displayName} footer={null} width={760} destroyOnHidden>
      {catalogError && <Alert type="error" showIcon message={catalogError} />}
      {selected && <CachePolicyEditor key={`${appId}/${metadataScope}/${selected.code}`}
        scene={selected} record={record(selected.code)} expectedVersion={expectedVersion(selected.code)} canWrite={canWrite && !catalogError && consistent(selected.code) && (metadataScope === 'APP' || platform)}
        onBusyChange={setEditorBusy} onDirty={editor.markDirty} onSaved={editor.markClean}
        onSave={async (policy, version) => {
          const current = requests.begin('write');
          const saved = await saveCachePolicy(metadataScope, selected.code, policy, version);
          if (current()) {
            setPendingResult(saved.configurationStatus === 'PENDING' ? saved : undefined);
            await refreshRecords();
          }
          return saved;
        }} />}
    </Modal>
    {history && <MetadataVersionDrawer returnFocusTo={() => historyButtons.current.get(history)}
      presentation={cachePolicyVersionPresentation} open publicationEnabled onPublished={() => { setPendingResult(undefined); void refreshRecords(); void loadRuntime(); }} identity={{ scope: metadataScope, appId: metadataScope === 'APP' ? appId : undefined, resourceType: 'CACHE_POLICY', resourceKey: history }} onClose={() => setHistory(undefined)}
      onRestore={canRestore && !catalogError && consistent(history) && (metadataScope === 'APP' || platform) ? async revision => {
        const current = requests.begin('write');
        const saved = await restoreCachePolicy(metadataScope, history, revision, expectedVersion(history));
        if (!current()) return;
        showSaveResult(saved);
        await refreshRecords();
      } : undefined} />}
  </Space>;
}
