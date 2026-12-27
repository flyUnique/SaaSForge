import { Alert, Button, Descriptions, Input, type InputRef, Space, Spin } from 'antd';
import { createRef, useCallback, useEffect, useState } from 'react';
import type { Credential, CredentialBindingSummary, CredentialRecordScope } from '../../entities/credential/types';
import { credentialPermissions } from '../../iam/consoleMenuCatalog';
import {
  credentialHistory, getCredential, listCredentialBindings, renameCredential, unbindCredential
} from '../../shared/api/credentialApi';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { DetailDrawer, type DrawerFocusReturnTarget } from '../../shared/design/DetailDrawer';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { usePermission } from '../permissions/usePermission';
import { renderCredentialStatus } from './CredentialFilters';
import { CredentialBindings, CredentialHistory } from './CredentialHistory';
import { OAuthCredentialPanel, type OAuthEditorState } from './OAuthCredentialPanel';

type Props = {
  initial: Credential;
  scope: CredentialRecordScope;
  onClose: () => void;
  returnFocusTo: DrawerFocusReturnTarget;
  onUpdated: () => Promise<void>;
};

type Snapshot = {
  record: Credential;
  versions: Record<string, unknown>[];
  actions: Record<string, unknown>[];
  bindings: CredentialBindingSummary[];
};

export function CredentialDetailDrawer({ initial, scope, onClose, onUpdated, returnFocusTo }: Props) {
  const permissions = credentialPermissions(scope);
  const canWrite = usePermission([permissions.write]);
  const canBind = usePermission([permissions.bind]);
  const canReadSites = usePermission(['external-automation:account:read']);
  const canReadTargets = usePermission(['metadata-release:target:read']);
  const requests = useRequestEpoch();
  const lock = useSubmissionLock();
  const confirm = useConfirmAction();
  const [detail, setDetail] = useState<Snapshot>();
  const [error, setError] = useState(false);
  const [loading, setLoading] = useState(true);
  const [oauth, setOAuth] = useState<OAuthEditorState>({ dirty: false, pending: false });
  const editor = useEditorInteraction({
    open: true, identity: initial.id, busy: oauth.pending, isDirty: () => oauth.dirty, onClose
  });
  // The OAuth editor already registers its own dirty/pending navigation blocker.
  const guardAction = lock.pending && !oauth.dirty && !oauth.pending;
  const navigation = useDraftNavigationGuard(false, undefined, { pending: guardAction });
  const record = detail?.record ?? initial;

  const load = useCallback(async () => {
    const current = requests.begin('detail');
    setLoading(true);
    setError(false);
    try {
      const [next, versions, actions, bindings] = await Promise.all([
        getCredential(initial.id, scope),
        credentialHistory(initial.id, 'versions', scope),
        credentialHistory(initial.id, 'actions', scope),
        listCredentialBindings(initial.id, scope)
      ]);
      if (next.id !== initial.id) throw new Error('凭据标识不一致');
      if (current()) setDetail({ record: next, versions, actions, bindings });
    } catch {
      if (current()) setError(true);
    } finally {
      if (current()) setLoading(false);
    }
  }, [initial.id, requests, scope]);

  useEffect(() => { void load(); }, [load]);

  function rename() {
    const input = createRef<InputRef>();
    let name = record.name;
    void confirm({
      title: '修改凭据名称', okText: '保存名称',
      getErrorMessage: () => name.trim() ? '操作失败，请重试' : '请输入凭据名称',
      content: <Input ref={input} aria-label="凭据名称" defaultValue={name} onChange={event => { name = event.target.value; }} maxLength={128} />,
      onConfirm: () => lock.run(async () => {
        if (!name.trim()) {
          input.current?.focus();
          throw new Error('请输入凭据名称');
        }
        const current = requests.begin('rename');
        await renameCredential(record.id, name.trim(), record.versionNo, scope);
        if (current()) await load();
        await onUpdated();
      })
    });
  }

  function unbind(binding: CredentialBindingSummary, returnFocusTo: () => HTMLElement | null) {
    void confirm({
      returnFocusTo,
      title: '解除资源绑定？', danger: true, okText: '确认解绑',
      content: `解除后，资源 ${binding.consumer.id} 将无法使用此凭据。`,
      onConfirm: () => lock.run(async () => {
        const current = requests.begin('unbind');
        await unbindCredential(binding);
        if (current()) await load();
      })
    });
  }

  const busy = loading || oauth.pending || lock.pending;
  return (
    <DetailDrawer open returnFocusTo={returnFocusTo} aria-label={record.name} title={record.name} width={736}
      onClose={() => void editor.close()} closable={!oauth.pending} keyboard={!oauth.pending} maskClosable={!oauth.pending}>
      {navigation.hasRouter && <DraftRouteGuard blocked={false} pending={guardAction} />}
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <Space wrap>
          <Button loading={loading} disabled={oauth.pending || lock.pending} onClick={() => void load()}>刷新详情</Button>
          {canWrite && record.status !== 'REVOKED' &&
            <Button disabled={busy || error} onClick={rename}>修改名称</Button>}
        </Space>
        {error && <Alert type={detail ? 'warning' : 'error'} message="详情加载失败，请重试。"
          description={detail ? '仍显示上次加载的记录。' : undefined} showIcon />}
        <Descriptions column={1} items={[
          { key: 'code', label: '编码', children: record.code },
          { key: 'id', label: '凭据 ID', children: record.id },
          { key: 'status', label: '状态', children: renderCredentialStatus(record.status) },
          { key: 'version', label: '当前材料版本', children: record.currentVersion },
          ...(record.cloudVendor ? [{ key: 'cloudVendor', label: '云厂商', children: record.cloudVendor }] : [])
        ]} />
        {loading && !detail && <Spin aria-label="加载凭据详情" />}
        {detail && <ConsoleTabs tabListLabel="凭据详情" items={[
          { key: 'versions', label: '版本', children: <CredentialHistory events={detail.versions} type="versions" /> },
          { key: 'bindings', label: '资源绑定', children:
            <CredentialBindings
              rows={detail.bindings.filter(row => {
                if (row.consumer.type === 'EXTERNAL_SITE_ACCOUNT') return canReadSites;
                if (row.consumer.type === 'METADATA_RELEASE_TARGET') return scope === 'app' && canReadTargets;
                return true;
              })}
              onUnbind={scope === 'tenant' && canBind ? unbind : undefined}
              pending={busy || error}
            /> },
          { key: 'actions', label: '动作历史', children: <CredentialHistory events={detail.actions} type="actions" /> },
          ...(scope === 'tenant' && record.kind === 'OAUTH2_CLIENT' ? [{
            key: 'oauth', label: 'OAuth2',
            children: <OAuthCredentialPanel onEditorChange={setOAuth} credential={record} onChanged={async () => {
              await load();
              await onUpdated();
            }} />
          }] : [])
        ]} />}
      </Space>
    </DetailDrawer>
  );
}
