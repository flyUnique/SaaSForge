import { ActionPopconfirm } from '../../../shared/design/ActionPopconfirm';
import { Button, Space, Tooltip } from 'antd';
import { useRef, type ReactNode } from 'react';
import { ActionMenu } from '../../../shared/design/ActionMenu';
import { CheckCircleOutlined, DownOutlined, EditOutlined } from '@ant-design/icons';
import { useConfirmAction } from '../../../shared/design/useFeedback';

export function FileParseProfileActions({ busy, dirty, invalid, hasDraft, canWrite, canPublish, canDisable, canCreateDraft, active, canEnable, action,
  onRefresh, onHistory, onCreateDraft, onValidate, onPublish, onToggle, saveAction }: {
  busy: boolean; dirty: boolean; invalid: boolean; hasDraft: boolean; canWrite: boolean; canPublish: boolean; canDisable: boolean; canCreateDraft: boolean;
  active: boolean; canEnable: boolean; action?: string; saveAction?: ReactNode; onRefresh: () => void; onHistory: () => void; onCreateDraft: () => Promise<void>;
  onValidate: () => Promise<void>; onPublish: () => Promise<void>; onToggle: (enabled: boolean) => Promise<void>;
}) {
  const confirm = useConfirmAction();
  const create = useRef<HTMLButtonElement>(null);
  function toggle() {
    if (!active) { void onToggle(true); return; }
    void confirm({ title: '确认停用该配置？', okText: '停用', danger: true, onConfirm: () => onToggle(false) });
  }
  return <Space wrap className="file-parse-profile-header-actions">
    {canCreateDraft && <Button ref={create} icon={<EditOutlined aria-hidden />} aria-label="创建草稿" disabled={busy} loading={action === 'create-draft'} onClick={() => void onCreateDraft()}>创建草稿</Button>}
    {hasDraft && canWrite && <Tooltip title={dirty ? '请先保存当前修改，再校验已保存草稿' : undefined}><Button aria-label="校验草稿" icon={<CheckCircleOutlined />} disabled={busy || dirty} loading={action === 'validate-draft'} onClick={() => void onValidate()}>校验草稿</Button></Tooltip>}
    {saveAction}
    {hasDraft && canPublish && <ActionPopconfirm returnFocusTo={() => create.current} disabled={busy || dirty || invalid} title="确认发布草稿？" description="发布后会成为该 profile 的当前版本，运行时读取新版本。" okText="发布" cancelText="取消" onConfirm={onPublish}>
      <Button disabled={busy || dirty || invalid} loading={action === 'publish-draft'}>发布</Button>
    </ActionPopconfirm>}
    <ActionMenu className="file-parse-profile-more-actions" aria-label="更多操作" title="更多操作"
      icon={<DownOutlined />} iconPosition="end" disabled={busy} items={[
        { key: 'refresh', label: '刷新配置', onClick: onRefresh },
        { key: 'history', label: '版本历史', onClick: onHistory },
        ...(canDisable ? [
          { type: 'divider' as const, key: 'status' },
          { key: 'toggle', label: active ? '停用配置' : canEnable ? '启用配置' : '启用配置（需先发布）',
            disabled: !active && !canEnable, danger: active, onClick: toggle }
        ] : [])
      ]}><span>更多</span></ActionMenu>
  </Space>;
}
