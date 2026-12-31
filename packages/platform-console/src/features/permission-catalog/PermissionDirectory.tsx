import { DownOutlined, LoadingOutlined, RightOutlined } from '@ant-design/icons';
import { Alert, Button, Space, Table, Tag, type InputRef } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { memo, useId, useMemo, useRef, useState } from 'react';

import type { IamPermission } from '../../shared/api/iamApi';
import { DirectorySearch } from '../../shared/design/DirectorySearch';
import { useNarrowContainer } from '../../shared/hooks/useNarrowContainer';
import { directoryFilter } from '../../shared/utils/directorySearch';
import { PermissionGate } from '../permissions/PermissionGate';
import type { PermissionEditTarget } from './PermissionEditor';
import { permissionTree, type PermissionNode } from './permissionTree';
import './PermissionDirectory.css';

function statusOf(permission: IamPermission) {
  return permission.status === 'ACTIVE' ? <Tag color="green">已启用</Tag> : <Tag>已停用</Tag>;
}
function apiKey(permission: IamPermission) {
  return permission.apiKeyEnabled ? <Tag color="green">允许</Tag> : <Tag>禁止</Tag>;
}

export const PermissionDirectory = memo(function PermissionDirectory({
  permissions, onEdit, refresh, loading, error
}: {
  permissions: IamPermission[];
  onEdit: (target: PermissionEditTarget) => void;
  refresh: () => Promise<void>;
  loading: boolean;
  error?: string;
}) {
  const { ref, narrow } = useNarrowContainer(940);
  const search = useRef<InputRef>(null);
  const directoryId = useId();
  const [keyword, setKeyword] = useState('');
  const [collapsed, setCollapsed] = useState<Set<string>>(() => new Set());
  const matches = useMemo(() => directoryFilter(permissions, keyword, row => [
    row.permissionCode, row.permissionName, row.resourceCode, row.actionCode
  ]), [keyword, permissions]);
  const { roots, groups } = useMemo(() => permissionTree(matches), [matches]);
  const expanded = groups.filter(key => !collapsed.has(key));

  function toggleAll(expand: boolean) {
    const unchanged = expand ? expanded.length === groups.length : !expanded.length;
    return <Button size="small" disabled={!groups.length} aria-disabled={unchanged}
      className={unchanged ? 'ant-btn-disabled' : undefined}
      onClick={() => { if (!unchanged) setCollapsed(new Set(expand ? [] : groups)); }}>
      {expand ? '全部展开' : '全部收起'}
    </Button>;
  }

  function edit(permission: IamPermission) {
    const id = `${directoryId}-edit-${permission.permissionId}`;
    return <PermissionGate permissions={['iam:permission:update']}>
      <Button id={id} size="small" aria-label={`编辑 ${permission.permissionCode}`} onClick={event => onEdit({
        permission,
        trigger: event.currentTarget,
        returnFocusTo: () => document.getElementById(id) ?? search.current?.input
      })}>编辑</Button>
    </PermissionGate>;
  }

  const columns: ColumnsType<PermissionNode> = narrow ? [
    { title: '权限点', key: 'summary', render: (_, { permission, permissionCode }) => permission
      ? <div className="permission-summary">
          <strong>{permission.permissionName}</strong>
          <span>{permissionCode}</span>
          <span>资源 {permission.resourceCode} · 动作 {permission.actionCode}</span>
          <Space wrap size={4}>
            {statusOf(permission)}
            <span>API Key {apiKey(permission)}</span>
            {edit(permission)}
          </Space>
        </div>
      : <strong>{permissionCode}</strong> }
  ] : [
    { title: '权限编码', dataIndex: 'permissionCode', width: '28%' },
    { title: '名称', key: 'name', render: (_, node) => node.permission?.permissionName },
    { title: '类型', key: 'type', width: 86, render: (_, node) => node.permission?.permissionType },
    { title: '资源', key: 'resource', render: (_, node) => node.permission?.resourceCode },
    { title: '动作', key: 'action', width: '11%', render: (_, node) => node.permission?.actionCode },
    { title: 'API Key', key: 'apiKey', width: 86, render: (_, { permission }) => permission && apiKey(permission) },
    { title: '状态', key: 'status', width: 92, render: (_, { permission }) => permission && statusOf(permission) },
    { title: '操作', key: 'actions', width: 82, render: (_, { permission }) => permission && edit(permission) }
  ];

  // Keep this directory's search and tree state through refresh and retry. Switching types remounts it.
  if (error) return <Alert type="error" showIcon message={error}
    action={<Button onClick={() => void refresh()}>重试</Button>} />;

  return <div ref={ref} className="permission-directory">
    <DirectorySearch inputRef={search} label="搜索权限点" loadingMessage={loading ? '正在加载权限点…' : undefined} placeholder="编码、名称、资源或动作" value={keyword}
      onChange={value => { setKeyword(value); setCollapsed(new Set()); }} count={matches.length} total={permissions.length}>
      {toggleAll(true)}
      {toggleAll(false)}
      {/* Remove the spinner with the loading message. An animated exit can wrap the toolbar after the rows appear. */}
      <Button icon={loading && <LoadingOutlined aria-hidden />} aria-disabled={loading} aria-busy={loading}
        onClick={() => { if (!loading) void refresh(); }}>刷新</Button>
    </DirectorySearch>
    {!loading && <Table<PermissionNode> columns={columns} size="small" rowKey="key" dataSource={roots} pagination={false} tableLayout="fixed"
      locale={{ emptyText: keyword.trim() ? '没有符合条件的权限点' : '暂无权限点' }}
      expandable={{
        expandedRowKeys: expanded,
        indentSize: narrow ? 10 : 16,
        rowExpandable: node => Boolean(node.children?.length),
        onExpand: (open, row) => setCollapsed(previous => {
          const next = new Set(previous);
          if (open) next.delete(row.key);
          else next.add(row.key);
          return next;
        }),
        expandIcon: ({ expanded: open, record, onExpand }) => record.children?.length
          ? <Button type="text" size="small" aria-expanded={open}
              aria-label={`${open ? '收起' : '展开'}分组 ${record.permissionCode}`}
              icon={open ? <DownOutlined aria-hidden /> : <RightOutlined aria-hidden />}
              onClick={event => onExpand(record, event)} />
          : null
      }} />}
  </div>;
});
