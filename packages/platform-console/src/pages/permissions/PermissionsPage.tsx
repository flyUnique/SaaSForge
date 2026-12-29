import { useConsoleTab } from '../../shared/hooks/useConsoleTab';
import { Card, Space } from 'antd';
import { useCallback, useState } from 'react';

import { PermissionDirectory } from '../../features/permission-catalog/PermissionDirectory';
import { PermissionEditor, type PermissionEditTarget } from '../../features/permission-catalog/PermissionEditor';
import { listPermissions, type IamPermission } from '../../shared/api/iamApi';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { useFeedback } from '../../shared/design/useFeedback';
import { useDirectory } from '../../shared/hooks/useDirectory';

type PermissionType = IamPermission['permissionType'];
const permissionTypes: PermissionType[] = ['API', 'MENU', 'BUTTON', 'DATA', 'FILE'];
const loadError = () => '权限点加载失败';

export function PermissionsPage() {
  const [active, setActive] = useConsoleTab<PermissionType>(permissionTypes, 'API');
  return <Space direction="vertical" size={16} style={{ width: '100%' }}>
    <ConsolePageHeader title="权限管理" />
    <Card className="directory-card">
      <ConsoleTabs tabListLabel="权限目录" activeKey={active} onChange={key => setActive(key as PermissionType)}
        items={permissionTypes.map(type => ({
          key: type, label: type,
          children: active === type && <PermissionCatalog key={type} permissionType={type} />
        }))} />
    </Card>
  </Space>;
}

function PermissionCatalog({ permissionType }: { permissionType: PermissionType }) {
  const load = useCallback(() => listPermissions({ permissionType }), [permissionType]);
  const { items, setItems, error, loading, refresh } = useDirectory(load, loadError);
  const { message } = useFeedback();
  const [editing, setEditing] = useState<PermissionEditTarget>();
  return <>
    <PermissionDirectory permissions={items} onEdit={setEditing} refresh={refresh} loading={loading} error={error} />
    {editing && <PermissionEditor {...editing} onClose={() => setEditing(undefined)} onSaved={saved => {
      setItems(previous => previous.map(item => item.permissionId === saved.permissionId ? saved : item));
      setEditing(undefined);
      message.success('权限点已保存');
    }} />}
  </>;
}
