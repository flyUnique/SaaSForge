import { Alert, Button, Space, Tag } from 'antd';
import { useId, useRef, useState } from 'react';
import { usePermission } from '../permissions/usePermission';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { listIamApps, listManagedTenants, updateManagedTenant, type IamAppCatalogItem, type IamManagedTenant } from '../../shared/api/iamApi';
import { DetailDrawer, type DrawerFocusReturnTarget } from '../../shared/design/DetailDrawer';
import { DirectorySearch } from '../../shared/design/DirectorySearch';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { useDirectory } from '../../shared/hooks/useDirectory';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { directoryFilter } from '../../shared/utils/directorySearch';
import { focusOverlayButtonOnMouseDown, restoreOverlayFocus } from '../../shared/utils/overlayFocus';
import { useBindingFocus } from './useBindingFocus';
import { TenantBatchActions } from './TenantBatchActions';
import { activeAppIds, tenantErrorMessage } from './tenantPresentation';

type AppRow = IamAppCatalogItem & { bound: boolean };

const updateError = (reason: unknown) => tenantErrorMessage(reason, '未能确认应用绑定结果，请核对当前状态。');
const loadError = (error: unknown) => tenantErrorMessage(error, '应用列表加载失败，请重试。');

export function TenantAppDrawer({ tenant, protectedAppId, onUpdated, onClose, returnFocusTo }: {
  tenant: IamManagedTenant; protectedAppId?: string;
  onUpdated: (row: IamManagedTenant) => void; onClose: (reload: boolean) => void; returnFocusTo: DrawerFocusReturnTarget;
}) {
  const { items: apps, loading, error, refresh } = useDirectory(listIamApps, loadError);
  const [keyword, setKeyword] = useState('');
  const [selection, setSelection] = useState<string[]>([]);
  const reloadButton = useRef<HTMLButtonElement>(null);
  const group = useId();
  const appCheckboxId = (app: AppRow) => `${group}-app-${app.appId}`;
  const [unverified, setUnverified] = useState(false);
  const confirm = useConfirmAction();
  const requests = useRequestEpoch();
  const submission = useSubmissionLock();
  const canChange = usePermission(['iam:tenant:update']);
  const { hasRouter } = useDraftNavigationGuard(false, undefined, { pending: submission.pending });
  const { pending } = submission;
  const { feedbackError, message, clearError } = usePageFeedback();
  const currentIds = new Set(activeAppIds(tenant));
  const visible = directoryFilter(apps, keyword, app => [app.appName, app.appCode])
    .map(app => ({ ...app, bound: currentIds.has(app.appId) }));
  const captureBind = useBindingFocus(pending);
  const protectedApp = (app: AppRow) => app.bound && app.appId === protectedAppId;
  const selected = visible.filter(app => selection.includes(app.appId) && !protectedApp(app));
  const bound = selected.filter(app => app.bound);
  const unbound = selected.filter(app => !app.bound);

  // The update replaces the entire app list. Never send the previous snapshot after an ambiguous response.
  async function reloadBindings() {
    const current = requests.begin('bindings');
    setSelection([]);
    try {
      const tenants = await listManagedTenants();
      if (!current()) return;
      const latest = tenants.find(row => row.tenantId === tenant.tenantId);
      if (latest) {
        onUpdated(latest);
        setUnverified(false);
        return;
      }
    } catch {
      if (!current()) return;
    }
    setUnverified(true);
  }

  function change(rows: AppRow[], bind: boolean) {
    return submission.run(async () => {
      if (!canChange || unverified) return;
      if (!rows.length || rows.some(app => !visible.includes(app) || app.bound === bind || protectedApp(app))) return;
      const current = requests.begin('apps');
      const next = new Set(currentIds);
      for (const app of rows) {
        if (bind) next.add(app.appId);
        else next.delete(app.appId);
      }
      clearError();
      try {
        const updated = await updateManagedTenant(tenant.tenantId, {
          tenantName: tenant.tenantName,
          tenantType: tenant.tenantType,
          status: tenant.status,
          appIds: [...next]
        });
        if (!current()) return;
        if (updated.tenantId !== tenant.tenantId) throw new Error('租户信息不匹配');
        setSelection([]);
        onUpdated(updated);
        message.success(`已${bind ? '绑定' : '解绑'} ${rows.length} 个应用`);
      } catch (error) {
        if (!current()) return;
        message.error(updateError(error));
        await reloadBindings();
        if (!bind && current()) throw error;
      }
    });
  }

  function confirmUnbind(rows: AppRow[], title: string) {
    void confirm({
      title, content: `解绑后租户“${tenant.tenantName}”将无法使用所选应用。`,
      okText: '确认解绑', danger: true, canRetry: () => false, getErrorMessage: updateError,
      returnFocusTo: () => reloadButton.current ?? document.getElementById(appCheckboxId(rows[0])),
      onConfirm: () => change(rows, false)
    });
  }

  return <DetailDrawer title={`${tenant.tenantName} · 应用`} open returnFocusTo={returnFocusTo}
    closable={!pending} onClose={() => { if (!submission.isLocked()) onClose(unverified); }} width={640}>
    {hasRouter && <DraftRouteGuard blocked={false} pending={pending} />}
    <Space direction="vertical" size={12} style={{ width: '100%' }}>
      {!error && !unverified && <DirectorySearch label="编码或名称" placeholder="搜索应用编码或名称" disabled={pending || loading}
        loadingMessage={loading ? '正在加载应用…' : undefined}
        value={keyword} onChange={value => { setKeyword(value); setSelection([]); }} count={visible.length} total={apps.length} />}
      {feedbackError}
      {unverified && <Alert type="warning" showIcon message="无法核对最新绑定，已暂停更改。"
        action={<Button ref={reloadButton} loading={pending} onClick={() => void submission.run(reloadBindings)}>重新读取绑定</Button>} />}
      {error && <Alert showIcon type="error" message={error} action={<Button onClick={() => void refresh()}>重试</Button>} />}
      {canChange && !error && !unverified && (
        <TenantBatchActions status={`已选 ${selected.length} 个应用`} pending={pending}
          bound={bound.length} unbound={unbound.length}
          onClear={() => {
            if (selected.length) restoreOverlayFocus(() => document.getElementById(appCheckboxId(selected[0])));
            setSelection([]);
          }}
          onBind={() => {
            captureBind(() => reloadButton.current ?? document.getElementById(appCheckboxId(unbound[0])));
            void change(unbound, true);
          }}
          onUnbind={() => confirmUnbind(bound, `解绑选中的 ${bound.length} 个应用？`)} />
      )}
      {!error && !unverified && <ResponsiveTable<AppRow> loading={loading} rowKey="appId" size="small" recordLayout={{ title: 'appName', status: 'bound' }}
        pagination={false} showViewCount={false} dataSource={visible} locale={{ emptyText: loading ? <span role="status">正在加载应用…</span> : keyword.trim() ? '没有符合条件的应用' : '暂无应用' }}
        rowSelection={canChange ? {
          selectedRowKeys: selection,
          onChange: keys => setSelection(keys.map(String)),
          getCheckboxProps: app => ({ id: appCheckboxId(app), 'aria-label': `选择 ${app.appName}（${app.appCode}）`,
            disabled: pending || protectedApp(app) })
        } : undefined}
        columns={[
          { title: '编码', dataIndex: 'appCode' },
          { title: '名称', dataIndex: 'appName' },
          { title: '状态', dataIndex: 'bound', render: value => <Tag color={value ? 'green' : 'default'}>{value ? '已绑定' : '未绑定'}</Tag> },
          { title: '操作', key: 'actions', hidden: !canChange, render: (_, app) => canChange && (
              protectedApp(app) ? <Button danger disabled size="small" title="不能解绑当前租户正在使用的应用">解绑</Button>
                : app.bound ? <Button key="unbind" danger size="small" disabled={pending} onMouseDown={focusOverlayButtonOnMouseDown}
                    onClick={() => confirmUnbind([app], `解绑 ${app.appName}？`)}>解绑</Button>
                  : <Button key="bind" size="small" disabled={pending} onMouseDown={focusOverlayButtonOnMouseDown}
                    onClick={() => {
                      captureBind(() => reloadButton.current ?? document.getElementById(appCheckboxId(app)));
                      void change([app], true);
                    }}>绑定</Button>
          ) }
        ]} />}
    </Space>
  </DetailDrawer>;
}
