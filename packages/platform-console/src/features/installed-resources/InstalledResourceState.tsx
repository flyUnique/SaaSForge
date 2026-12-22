import { Space, Tag, Tooltip, Typography } from 'antd';

import type { InstalledResourceStatus } from '../../shared/api/installedResourceApi';
import { PermissionGate } from '../permissions/PermissionGate';

export function InstalledResourceState({ status, report = false }: {
  status: InstalledResourceStatus;
  report?: boolean;
}) {
  const formalLabel = status.applicationStatus === 'APPLIED' ? '已正式应用'
    : status.applicationStatus === 'REVERTED' ? '已撤回正式应用'
      : status.applicationStatus === 'LOCAL_CHANGED' ? '本地版本已更新' : undefined;
  const label = formalLabel ?? (report
    ? status.managed
      ? status.routeStatus === 'PAUSED' ? '路由已暂停' : '路由已启用'
      : '已安装·待启用'
    : '已安装·随报表使用');
  return (
    <Space direction="vertical" size={2}>
      <Tag color={status.applicationStatus === 'APPLIED' || (status.managed && status.routeStatus === 'ACTIVE') ? 'green' : 'blue'}>{label}</Tag>
      {report && <Typography.Text type="secondary">{formalLabel ? (status.managed ? '本地稳定版本 · 另有版本路由' : '使用本地发布状态') : '版本路由管理'}</Typography.Text>}
      <Tooltip title={formalLabel ? '正式应用记录与本地启用、发布状态分别展示；后续本地修改会正常生效。' : '最近一次关联安装的记录；实际使用版本由版本路由按租户选择。'}>
        <Typography.Text type="secondary">{status.installationState === 'READY' ? '最近安装：就绪' : `最近安装：${installationLabel(status.installationState)}`}</Typography.Text>
      </Tooltip>
      <PermissionGate permissions={['metadata-release:installation:read']}>
        <a href={`/platform/metadata-releases/installations/${encodeURIComponent(status.installationId)}`}>发布中心</a>
      </PermissionGate>
    </Space>
  );
}

function installationLabel(state: InstalledResourceStatus['installationState']) {
  return ({ RECEIVED: '已接收', PREFLIGHTING: '检查中', BINDING_REQUIRED: '待配置', READY_TO_INSTALL: '待安装',
    INSTALLING: '安装中', READY: '就绪', BLOCKED: '受阻', FAILED: '失败' })[state];
}
