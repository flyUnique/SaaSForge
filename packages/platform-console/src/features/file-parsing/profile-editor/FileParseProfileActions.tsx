import { ActionPopconfirm } from '../../../shared/design/ActionPopconfirm';
import { Button, Dropdown, Space, Tooltip } from 'antd';
import type { ReactNode } from 'react';
import type { MenuProps } from 'antd';
import { CheckCircleOutlined, DownOutlined, EditOutlined } from '@ant-design/icons';
import { useConfirmAction } from '../../../shared/design/useFeedback';

export function FileParseProfileActions({ busy, dirty, invalid, hasDraft, canWrite, canPublish, canDisable, canCreateDraft, active, action,
  onRefresh, onHistory, onCreateDraft, onValidate, onPublish, onToggle, saveAction }: {
  busy: boolean; dirty: boolean; invalid: boolean; hasDraft: boolean; canWrite: boolean; canPublish: boolean; canDisable: boolean; canCreateDraft: boolean;
  active: boolean; action?: string; saveAction?: ReactNode; onRefresh: () => void; onHistory: () => void; onCreateDraft: () => Promise<void>;
  onValidate: () => Promise<void>; onPublish: () => Promise<void>; onToggle: (enabled: boolean) => Promise<void>;
}) {
  const confirm = useConfirmAction();
  const items: MenuProps['items'] = [
    { key: 'refresh', label: '刷新配置' }, { key: 'history', label: '版本历史' },
    ...(canDisable ? [{ type: 'divider' as const }, { key: 'toggle', label: active ? '停用配置' : '启用配置', danger: active }] : [])
  ];
  return <Space wrap className="file-parse-profile-header-actions">
    {canCreateDraft && <Button icon={<EditOutlined />} disabled={busy} loading={action === 'create-draft'} onClick={() => void onCreateDraft()}>创建草稿</Button>}
    {hasDraft && canWrite && <Tooltip title={dirty ? '请先保存当前修改，再校验已保存草稿' : undefined}><Button aria-label="校验草稿" icon={<CheckCircleOutlined />} disabled={busy || dirty} loading={action === 'validate-draft'} onClick={() => void onValidate()}>校验草稿</Button></Tooltip>}
    {saveAction}
    {hasDraft && canPublish && <ActionPopconfirm disabled={busy || dirty || invalid} title="确认发布草稿？" description="发布后会成为该 profile 的当前版本，运行时读取新版本。" okText="发布" cancelText="取消" onConfirm={onPublish}>
      <Button disabled={busy || dirty || invalid} loading={action === 'publish-draft'}>发布</Button>
    </ActionPopconfirm>}
    <Dropdown trigger={['click']} menu={{ items, onClick: ({ key }) => {
      if (key === 'refresh') onRefresh();
      if (key === 'history') onHistory();
      if (key === 'toggle') {
        if (!active) { void onToggle(true); return; }
        void confirm({ title: '确认停用该配置？', okText: '停用', danger: true, onConfirm: () => onToggle(false) });
      }
    } }}><Button className="file-parse-profile-more-actions" aria-label="更多操作" title="更多操作" icon={<DownOutlined />} iconPosition="end" disabled={busy}><span>更多</span></Button></Dropdown>
  </Space>;
}
