import { formatDateTime } from '../../shared/utils/dateTime';
import { Button, Space, Switch, Tag, Typography } from 'antd';
import { useId, useLayoutEffect, useRef, type ReactNode } from 'react';
import { focusDrawerResult } from '../../shared/utils/overlayFocus';
import type { AgentStudioSchedule, AgentStudioVersionHistory } from '../../entities/agent-studio/types';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';

type Release = AgentStudioVersionHistory['releases'][number];
export function AgentStudioVersions({ releases, loading, error, onRetry, actions }: {
  releases: Release[]; loading: boolean; error?: string; onRetry: () => void; actions: (release: Release) => ReactNode;
}) {
  return <DataTableShell recordLayout={{ title: 'releaseNo', showTitleLabel: true, status: 'status', fields: ['releaseId', 'configuration', 'createdAt'] }} title="发布版本" ariaLabel="Agent 发布版本" dataSource={releases.map(row => ({ ...row, id: row.releaseId }))}
    loading={loading} error={error} onRetry={onRetry} emptyText="尚未生成版本" columns={[
      { title: '版本', dataIndex: 'releaseNo', width: 90 },
      { title: 'Release ID', dataIndex: 'releaseId', width: 200 },
      { title: '状态', dataIndex: 'status', render: status => <Tag color={status === 'ACTIVE' ? 'green' : undefined}>{status}</Tag> },
      { title: '配置', key: 'configuration', render: (_, row) => <Space direction="vertical" size={0}><span>{row.content.modelProfileCode}</span><Typography.Text type="secondary">{row.capabilityBindings.length} 个工具 · {row.skillBindings.length} 个技能</Typography.Text></Space> },
      { title: '内容摘要', dataIndex: 'contentHash', render: hash => <Typography.Text code>{hash?.slice(0, 16)}</Typography.Text> },
      { title: '创建时间', dataIndex: 'createdAt', width: 180, render: formatDateTime },
      { title: '操作', key: 'actions', render: (_, row) => <Space wrap>{actions(row)}</Space> }
    ]} />;
}

export function AgentStudioSchedules({ schedules, loading, error, onRetry, onCreate, canManage, pending, change, onToggle }: {
  schedules: AgentStudioSchedule[]; loading: boolean; error?: string; onRetry: () => void; onCreate: () => void;
  change?: { bindingId: string; error?: string };
  canManage: boolean; pending: boolean; onToggle: (row: AgentStudioSchedule, enabled: boolean) => void;
}) {
  const source = useRef<HTMLElement>();
  const errorId = useId();
  useLayoutEffect(() => {
    if (pending || !source.current) return;
    focusDrawerResult(source.current);
    source.current = undefined;
  }, [pending, change, schedules]);

  function scheduleControl(row: AgentStudioSchedule) {
    const current = change?.bindingId === row.bindingId ? change : undefined;
    return <Space direction="vertical" size={4}>
      <Switch size="small" checked={row.status === 'ENABLED'} disabled={!canManage || pending}
        loading={pending && Boolean(current) && !current?.error} aria-label={`${row.name}启停`}
        aria-describedby={current?.error ? errorId : undefined}
        onChange={(enabled, event) => {
          source.current = event.currentTarget;
          onToggle(row, enabled);
        }} />
      {current?.error && <Typography.Text id={errorId} type="danger" role="alert">{current.error}</Typography.Text>}
    </Space>;
  }
  return <DataTableShell recordLayout={{ title: 'name', status: 'status', fields: ['aliasName', 'cronExpression', 'nextTriggerAt'] }} title="定时运行" ariaLabel="Agent 运行计划" dataSource={schedules.map(row => ({ ...row, id: row.bindingId }))}
    loading={loading} error={error} onRetry={onRetry} emptyText="暂无运行计划" toolbar={canManage && <Button type="primary" disabled={pending} onClick={onCreate}>新建运行计划</Button>} columns={[
      { title: '名称', dataIndex: 'name', width: 180 }, { title: '运行别名', dataIndex: 'aliasName', width: 120 },
      { title: 'Cron 表达式', dataIndex: 'cronExpression', width: 170 }, { title: '时区', dataIndex: 'timezone', width: 180 },
      { title: '状态', dataIndex: 'status', render: status => <Tag color={status === 'ENABLED' ? 'green' : undefined}>{status === 'ENABLED' ? '已启用' : '已停用'}</Tag> },
      { title: '下次触发', dataIndex: 'nextTriggerAt', width: 180, render: formatDateTime },
      { title: '操作', key: 'actions', render: (_, row) => scheduleControl(row) }
    ]} />;
}
