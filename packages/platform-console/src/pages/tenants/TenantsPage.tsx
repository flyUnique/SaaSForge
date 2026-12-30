import { Alert, Button, Card, Space, Tag, type InputRef } from 'antd';
import { useRef, useState } from 'react';

import { useAuth } from '../../features/auth/AuthProvider';
import { PermissionGate } from '../../features/permissions/PermissionGate';
import { TenantAppDrawer } from '../../features/tenant-management/TenantAppDrawer';
import { TenantEditor } from '../../features/tenant-management/TenantEditor';
import { TenantMemberDrawer } from '../../features/tenant-management/TenantMemberDrawer';
import {
  mountedAppNames, tenantErrorMessage, tenantStatuses, tenantTypes
} from '../../features/tenant-management/tenantPresentation';
import { deleteManagedTenant, listManagedTenants, type IamManagedTenant } from '../../shared/api/iamApi';
import { StaleAuthSessionError } from '../../shared/api/httpClient';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { DirectorySearch } from '../../shared/design/DirectorySearch';
import { useConfirmAction, useFeedback } from '../../shared/design/useFeedback';
import { useDirectory } from '../../shared/hooks/useDirectory';
import { useDrawerFocusReturn } from '../../shared/hooks/useDrawerFocusReturn';
import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { formatDateTime } from '../../shared/utils/dateTime';
import { directoryFilter } from '../../shared/utils/directorySearch';

type Panel = { kind: 'create' } | { kind: 'members' | 'apps' | 'edit'; tenant: IamManagedTenant };
const loadError = (error: unknown) => tenantErrorMessage(error, '租户列表加载失败，请重试。');

export function TenantsPage() {
  const { me, loadAvailableTenants } = useAuth();
  const { message } = useFeedback();
  const confirm = useConfirmAction();
  const { items, setItems, loading, error, refresh } = useDirectory(listManagedTenants, loadError);
  const [keyword, setKeyword] = useState('');
  const [panel, setPanel] = useState<Panel>();
  const search = useRef<InputRef>(null);
  const searchTarget = () => search.current?.input;
  const { captureOpener, returnFocusTo } = useDrawerFocusReturn(Boolean(panel), searchTarget);
  const visible = directoryFilter(items, keyword, tenant => [
    tenant.tenantName, tenant.tenantCode, tenantTypes[tenant.tenantType], tenantStatuses[tenant.status], mountedAppNames(tenant)
  ]);
  const tenant = panel && panel.kind !== 'create' ? panel.tenant : undefined;
  const current = Boolean(tenant && tenant.tenantId === me?.tenant.tenantId);
  const drawer = { onClose: () => setPanel(undefined), returnFocusTo };

  function open(trigger: HTMLElement, next: Panel) {
    captureOpener(trigger);
    setPanel(next);
  }

  function refreshTenantMenu() {
    void loadAvailableTenants().catch(error => {
      if (!(error instanceof StaleAuthSessionError)) message.warning('可切换租户刷新失败，请在顶栏重试。');
    });
  }

  function updated(row: IamManagedTenant) {
    refreshTenantMenu();
    setItems(list => list.map(item => item.tenantId === row.tenantId ? row : item));
  }

  async function remove(row: IamManagedTenant) {
    if (row.builtin || row.tenantId === me?.tenant.tenantId) return;
    const deleted = await confirm({
      title: `删除租户“${row.tenantName}”？`,
      content: `租户编码为 ${row.tenantCode}。仅无额外关联数据的租户可以删除，删除后无法恢复。`,
      danger: true, okText: '删除租户', cancelText: '取消', returnFocusTo: searchTarget,
      onConfirm: async () => { await deleteManagedTenant(row.tenantId); },
      getErrorMessage: failure => tenantErrorMessage(failure, '删除租户失败，请重试。')
    });
    if (deleted) {
      setItems(list => list.filter(item => item.tenantId !== row.tenantId));
      refreshTenantMenu();
      message.success('租户已删除');
    }
  }

  return <Space direction="vertical" size={16} style={{ width: '100%' }}>
    <ConsolePageHeader title="租户管理" primaryAction={<Space wrap>
      <Button loading={loading} onClick={() => void refresh()}>刷新</Button>
      <PermissionGate permissions={['iam:tenant:create']}>
        <Button type="primary" onClick={event => open(event.currentTarget, { kind: 'create' })}
          disabled={loading || Boolean(error)}>新建租户</Button>
      </PermissionGate>
    </Space>} />
    <Card className="directory-card" role="region" aria-label="租户列表" tabIndex={-1}>
      <Space direction="vertical" size={12} style={{ width: '100%' }}>
        {!error && <DirectorySearch inputRef={search} label="搜索租户" placeholder="名称、编码或应用" count={visible.length}
          loadingMessage={loading ? '正在加载租户…' : undefined}
          total={items.length} value={keyword} onChange={setKeyword} disabled={loading} />}
        {error ? <Alert type="error" showIcon message={error} action={<Button onClick={() => void refresh()}>重试</Button>} />
          : <ResponsiveTable<IamManagedTenant> rowKey="tenantId" size="small" loading={loading}
            dataSource={visible} pagination={false} showViewCount={false}
            loadingText="正在加载租户…"
            locale={{ emptyText: keyword.trim() ? '没有符合条件的租户' : '暂无租户' }}
            recordLayout={{ title: 'tenantName', status: 'status', fields: ['tenantCode', 'tenantType', 'apps'] }}
            columns={[
              { title: '编码', dataIndex: 'tenantCode' },
              { title: '名称', dataIndex: 'tenantName' },
              { title: '类型', dataIndex: 'tenantType', width: 100, render: (_, row) => tenantTypes[row.tenantType] },
              { title: '状态', dataIndex: 'status', width: 92, render: (_, row) =>
                <Tag color={row.status === 'ACTIVE' ? 'green' : row.status === 'SUSPENDED' ? 'orange' : 'default'}>
                  {tenantStatuses[row.status]}
                </Tag> },
              { title: '已挂载应用', dataIndex: 'apps', render: (_, row) => mountedAppNames(row) || '—' },
              { title: '更新时间', dataIndex: 'updatedAt', width: 164, render: formatDateTime },
              { title: '操作', key: 'actions', width: 238, render: (_, row) => <Space wrap>
                <Button size="small" onClick={event => open(event.currentTarget, { kind: 'apps', tenant: row })}>应用</Button>
                <Button size="small" onClick={event => open(event.currentTarget, { kind: 'members', tenant: row })}>成员</Button>
                <PermissionGate permissions={['iam:tenant:update']}>
                  <Button size="small" onClick={event => open(event.currentTarget, { kind: 'edit', tenant: row })}>编辑</Button>
                </PermissionGate>
                {!row.builtin && row.tenantId !== me?.tenant.tenantId &&
                  <PermissionGate permissions={['iam:tenant:delete']}>
                    <Button danger size="small" onClick={() => void remove(row)}>删除</Button>
                  </PermissionGate>}
              </Space> }
            ]} />}
      </Space>
    </Card>
    {panel?.kind === 'members' && <TenantMemberDrawer {...drawer} tenant={panel.tenant}
      protectedUserId={current ? me?.principal.principalId : undefined}
      onMembershipChange={userIds => {
        if (me && userIds.includes(me.principal.principalId)) refreshTenantMenu();
      }} />}
    {panel?.kind === 'apps' && <TenantAppDrawer tenant={panel.tenant} returnFocusTo={returnFocusTo}
      onClose={reload => { setPanel(undefined); if (reload) void refresh(); }}
      protectedAppId={current ? me?.app?.appId : undefined}
      onUpdated={row => { updated(row); setPanel({ kind: 'apps', tenant: row }); }} />}
    {(panel?.kind === 'edit' || panel?.kind === 'create') &&
      <TenantEditor {...drawer} tenant={tenant} current={current} onSaved={row => {
        if (tenant) updated(row);
        else {
          setKeyword('');
          setItems(list => [row, ...list]);
        }
        setPanel(undefined);
        message.success(tenant ? '租户已保存' : '租户已创建');
      }} />}
  </Space>;
}
