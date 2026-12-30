import { CopyableText } from '../../shared/design/CopyableText';
import { Alert, Button, Descriptions, Form, Select, Space, Steps, Typography } from 'antd';
import { useEffect, useMemo, useRef, useState } from 'react';

import { createReleaseBundle, listReleaseResourceTypes } from '../../shared/api/metadataReleaseApi';
import type { ArtifactKey, PromotionReceipt, ReleaseBundleView, ReleaseResourceType, ReleaseRootInput } from '../../shared/api/metadataReleaseApi';
import { DetailDrawer as Drawer, type DrawerFocusReturnTarget } from '../../shared/design/DetailDrawer';
import { optionId, usePagedOptions } from '../../shared/hooks/usePagedOptions';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { resourceSelectMenu } from '../../shared/ui/resourceSelectMenu';
import { usePermission } from '../permissions/usePermission';
import { useCredentialSelectionAccess } from '../credentials/useCredentialSelectionAccess';
import { ReleaseDependencyTable } from './ReleaseDependencyTable';
import { ReleaseTargetCreateModal } from './ReleaseTargetCreateModal';
import { ReleasePushAction } from './ReleasePushAction';
import { ReleaseTargetPicker } from './ReleaseTargetPicker';
import { releaseResourceAdapter, releaseResourceLabel, type ReleaseResourceOption, type ReleaseVersionOption } from './releaseResourceAdapters';
import { useBundlePush } from './useBundlePush';
import { useReleaseBundleAccess, type ReleaseBundleAccess } from './useReleaseBundleAccess';
import { useReleaseTargetPages } from './useReleaseTargetPages';

type InitialSelection = {
  resourceType: ArtifactKey['resourceType'];
  resourceCode: string;
  versionId: string;
  metadataScope?: ArtifactKey['metadataScope'];
};

type ReleasePromotionWizardProps = {
  open: boolean;
  initialSelection?: InitialSelection;
  onClose: (changes: { requestedBundle: boolean; refreshTargets: boolean }) => void;
  onPushed?: (receipt: PromotionReceipt) => void;
  returnFocusTo?: DrawerFocusReturnTarget;
};

export function ReleasePromotionWizard(props: ReleasePromotionWizardProps) {
  const access = useReleaseBundleAccess();
  const source = props.initialSelection;
  const owner = JSON.stringify([access.owner, access.canCreate, source?.resourceType,
    source?.metadataScope, source?.resourceCode, source?.versionId]);
  return <PromotionSession key={owner} access={access} {...props} />;
}

function PromotionSession({ open, initialSelection, onClose, onPushed, returnFocusTo, access }:
  ReleasePromotionWizardProps & { access: ReleaseBundleAccess }) {
  const { appCode, canCreate, canReadTargets } = access;
  const credentials = useCredentialSelectionAccess('app');
  const canRegister = usePermission(['metadata-release:target:write']) && credentials.canSelect;
  const enabled = open && canCreate;
  const creating = useSubmissionLock();
  const changes = useRef({ requestedBundle: false, refreshTargets: false });
  const requests = useRequestEpoch();
  const [resourceType, setResourceType] = useState<ArtifactKey['resourceType']>(initialSelection?.resourceType ?? 'REPORT_VERSION');
  const [resourceTypes, setResourceTypes] = useState<ReleaseResourceType[]>([]);
  const [metadataScope, setMetadataScope] = useState<ArtifactKey['metadataScope']>(initialSelection?.metadataScope ?? 'APP');
  const [selected, setSelected] = useState<ReleaseResourceOption>();
  const hasInitial = Boolean(initialSelection);
  const [preselect, setPreselect] = useState(hasInitial);
  const [keyword, setKeyword] = useState<string>();
  const filter = keyword?.trim() ?? initialSelection?.resourceCode;
  const [versionId, setVersionId] = useState(initialSelection?.versionId ?? '');
  const [targetCreateOpen, setTargetCreateOpen] = useState(false);
  const [bundle, setBundle] = useState<ReleaseBundleView>();
  const [error, setError] = useState<string>();
  const [catalogError, setCatalogError] = useState<string>();
  const [reload, setReload] = useState(0);
  const pages = useReleaseTargetPages(enabled, access);
  const descriptor = resourceTypes.find(item => item.resourceType === resourceType);
  const adapter = useMemo(() => enabled && descriptor?.scopes.includes(metadataScope)
    ? releaseResourceAdapter(resourceType, metadataScope) : undefined, [enabled, descriptor, resourceType, metadataScope]);

  const loadResources = useMemo(() => adapter ? (pageNo: number, signal: AbortSignal) =>
    adapter.loadResources(pageNo, filter || undefined, signal) : undefined, [adapter, filter]);
  const resources = usePagedOptions<ReleaseResourceOption>(loadResources, optionId, filter ? 250 : 0);
  // Search results are transient. Only an explicit change of source may discard a committed version.
  const initial = preselect && initialSelection?.resourceType === resourceType
    && (initialSelection.metadataScope ?? 'APP') === metadataScope ? initialSelection : undefined;
  const match = initial && !selected ? resources.items.find(item => item.code === initial.resourceCode) : undefined;
  useEffect(() => {
    if (match) setSelected(match);
  }, [match]);
  const preselected = initial?.versionId;
  const loadVersions = useMemo(() => adapter && selected ? async (pageNo: number, signal: AbortSignal) => {
    const page = await adapter.loadVersions(selected, pageNo, signal);
    if (signal.aborted || pageNo !== 1 || !preselected || page.items.some(item => item.id === preselected)) return page;
    const exact = await adapter.loadExactVersion(selected, preselected, signal);
    return exact ? { ...page, items: [exact, ...page.items] } : page;
  } : undefined, [adapter, selected, preselected]);
  const versions = usePagedOptions<ReleaseVersionOption>(loadVersions, optionId);
  const ready = Boolean(selected && versions.items.some(item => item.id === versionId));
  const submission = useBundlePush(enabled && ready ? bundle?.bundleId : undefined,
    access.canPush ? pages.selected : undefined, 'wizard', access.owner, onPushed);
  const pending = creating.pending || submission.pending;

  useEffect(() => {
    if (!enabled) {
      changes.current = { requestedBundle: false, refreshTargets: false };
      setResourceTypes([]);
      setSelected(undefined);
      setPreselect(hasInitial);
      setKeyword(undefined);
      setVersionId(initialSelection?.versionId ?? '');
      setTargetCreateOpen(false);
      setBundle(undefined);
      setError(undefined);
      setCatalogError(undefined);
      return;
    }
    const controller = new AbortController();
    setCatalogError(undefined);
    void listReleaseResourceTypes(controller.signal).then(types => {
      if (controller.signal.aborted) return;
      setResourceTypes(types);
      const requested = types.find(item => item.resourceType === (initialSelection?.resourceType ?? 'REPORT_VERSION'));
      const scope = initialSelection?.metadataScope ?? 'APP';
      if (hasInitial && !requested?.scopes.includes(scope)) {
        setPreselect(false);
        setKeyword('');
        setVersionId('');
        setError('原资源类型或归属不可用，请重新选择资源和版本。');
      }
      const first = requested ?? types[0];
      if (first) {
        setResourceType(first.resourceType);
        setMetadataScope(first.scopes.includes(scope) ? scope : first.scopes[0]);
      }
    }).catch(caught => {
      if (!controller.signal.aborted) setCatalogError(messageOf(caught, '资源类型加载失败'));
    });
    return () => {
      controller.abort();
      requests.invalidate('create');
    };
  }, [enabled, reload, requests, initialSelection?.resourceType, initialSelection?.metadataScope,
    hasInitial, initialSelection?.versionId]);

  useEffect(() => {
    if (!canRegister || !canReadTargets) setTargetCreateOpen(false);
  }, [canRegister, canReadTargets]);

  function invalidateSource() {
    requests.invalidate('create');
    setBundle(undefined);
    pages.select(undefined);
    setError(undefined);
  }

  function resetResource() {
    invalidateSource();
    setSelected(undefined);
    setPreselect(false);
    setKeyword('');
    setVersionId('');
  }

  function createBundle() {
    if (!enabled || !ready || !appCode || !adapter || !selected || creating.isLocked() || submission.isLocked()) return;
    const root: ReleaseRootInput = {
      resourceType, metadataScope, ...(metadataScope === 'GLOBAL' ? {} : { appCode }),
      ...(metadataScope === 'TENANT' ? { tenantCode: selected.tenantCode } : {}),
      resourceCode: selected.code, localVersionId: versionId, originDomain: adapter.originDomain
    };
    const current = requests.begin('create');
    setError(undefined);
    void creating.run(async () => {
      if (!current()) return;
      try {
        // A lost receipt may still leave a new package in the source history.
        changes.current.requestedBundle = true;
        const created = await createReleaseBundle([root]);
        if (!current()) return;
        pages.select(undefined);
        setBundle(created);
      } catch (caught) {
        if (current()) setError(messageOf(caught, '发布包创建失败'));
      }
    });
  }

  return (
    <Drawer title="跨环境元数据发布" width={960} open={open} returnFocusTo={returnFocusTo}
      closable={!pending} maskClosable={!pending} keyboard={!pending} destroyOnClose
      onClose={() => { if (!creating.isLocked() && !submission.isLocked()) onClose(changes.current); }}>
      {!canCreate ? <Alert type="info" showIcon message={access.unavailable ?? '当前账号没有发布包创建权限。'} /> :
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <Steps size="small" current={submission.receipt ? 2 : bundle ? 1 : 0} items={[
          { title: '选择版本' }, { title: '检查依赖并推送' }, { title: '目标接收' }
        ]} />
        <Typography.Paragraph type="secondary">
          选择已发布的版本并生成发布包。推送后，请在目标环境配置依赖、预检并安装。
        </Typography.Paragraph>
        {catalogError && <Alert type="error" showIcon message={catalogError} action={
          <Button onClick={() => setReload(index => index + 1)}>重试加载资源类型</Button>} />}
        <Form scrollToFirstError={{ focus: true }} layout="vertical">
          <Form.Item label="资源类型">
            <Select aria-label="资源类型" value={descriptor ? resourceType : undefined}
              options={resourceTypes.map(item => ({ value: item.resourceType, label: releaseResourceLabel(item.resourceType) }))}
              onChange={value => {
                resetResource();
                setResourceType(value);
                const next = resourceTypes.find(item => item.resourceType === value);
                if (next) setMetadataScope(next.scopes.includes('APP') ? 'APP' : next.scopes[0]);
              }} />
          </Form.Item>
          <Form.Item label="资源归属">
            <Select aria-label="资源归属" value={metadataScope} disabled={!descriptor}
              options={descriptor?.scopes.map(value => ({ value, label: value === 'APP' ? '当前应用' : value === 'TENANT' ? '当前租户' : '全局' }))}
              onChange={value => { resetResource(); setMetadataScope(value); }} />
          </Form.Item>
          <Form.Item label="资源">
            <Select aria-label="资源" showSearch filterOption={false} disabled={!adapter}
              placeholder="选择需要发布的资源" value={selected?.code}
              labelRender={() => selected && resourceLabel(selected)}
              options={resources.items.map(item => ({ value: item.code, label: resourceLabel(item) }))}
              searchValue={keyword ?? ''} onSearch={setKeyword}
              onOpenChange={open => { if (!open) setKeyword(''); }}
              {...resourceSelectMenu({ resourceName: '资源', emptyText: '没有匹配的资源', loading: resources.loading,
                hasSelectable: resources.items.length > 0, retry: resources.retry, loadMore: resources.loadMore, loadMoreLabel: '加载更多资源' })}
              onChange={value => {
                invalidateSource();
                setPreselect(false);
                setSelected(resources.items.find(item => item.code === value));
                setVersionId('');
              }} />
          </Form.Item>
          <Form.Item label="已发布版本">
            <Select aria-label="已发布版本" disabled={!selected} placeholder="选择精确已发布版本" value={ready ? versionId : undefined}
              options={versions.items.map(version => ({ value: version.id, label: version.label }))}
              {...resourceSelectMenu({ resourceName: '发布版本', emptyText: '没有可发布的版本', loading: versions.loading,
                hasSelectable: versions.items.length > 0, retry: versions.retry, loadMore: versions.loadMore, loadMoreLabel: '加载更多版本' })}
              onChange={value => { invalidateSource(); setVersionId(value); }} />
          </Form.Item>
        </Form>
        {initial && selected && !versions.loading && !versions.retry && !ready && versionId &&
          <Alert type="warning" showIcon message="原版本不可发布，请重新选择已发布版本。" />}
        {error && <Alert type="error" showIcon message={error} />}
        <Button type="primary" loading={creating.pending} aria-busy={creating.pending}
          disabled={!ready || submission.pending} onClick={createBundle}>生成发布包并检查依赖</Button>
        {bundle && ready && <>
          <Descriptions size="small" bordered column={1}>
            <Descriptions.Item label="发布包 ID">{bundle.bundleId}</Descriptions.Item>
            <Descriptions.Item label="不可变摘要"><CopyableText code label="不可变摘要" value={bundle.bundle.bundleDigest} /></Descriptions.Item>
            <Descriptions.Item label="资源数量">{bundle.bundle.artifacts.length}</Descriptions.Item>
          </Descriptions>
          <ReleaseDependencyTable artifacts={bundle.bundle.artifacts} />
          {canReadTargets ? <Form layout="vertical">
            <Form.Item label="已登记目标" extra="只能选择当前应用已登记的目标环境。">
              <ReleaseTargetPicker pages={pages} disabled={creating.pending} />
            </Form.Item>
          </Form> : <Typography.Text type="secondary">当前账号没有目标环境查看权限，无法选择推送目标。</Typography.Text>}
          {canReadTargets && canRegister &&
            <Button disabled={pending} onClick={() => setTargetCreateOpen(true)}>登记目标环境</Button>}
        </>}
        <ReleasePushAction submission={submission} disabled={creating.pending} />
      </Space>}
      {enabled && canRegister && canReadTargets && <ReleaseTargetCreateModal open={targetCreateOpen} appCode={appCode}
        onClose={refresh => {
          setTargetCreateOpen(false);
          if (refresh) {
            changes.current.refreshTargets = true;
            pages.refresh();
          }
        }} onCreated={target => {
          pages.add(target);
          changes.current.refreshTargets = true;
        }} />}
    </Drawer>
  );
}

function resourceLabel(item: ReleaseResourceOption) {
  return `${item.label} (${item.displayCode ?? item.code})`;
}

function messageOf(value: unknown, fallback: string) {
  return value instanceof Error ? value.message : fallback;
}
