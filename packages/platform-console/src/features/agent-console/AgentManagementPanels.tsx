import { scopeLabels, stateLabels } from './agentEnumLabels';
import { mcpAvailability } from './mcpAvailability';
import { useRef, useState } from 'react';
import { SkillPendingOperations } from './SkillPendingOperations';
import { canWriteSkillScope } from './skillAccess';
import { useAuth } from '../auth/AuthProvider';
import { CapabilityStageDrawer } from './CapabilityStageDrawer';
import { MetadataVersionsAction } from '../metadata-change/MetadataVersionsAction';
import { Button, Select, Space, Typography } from 'antd';

import type {
  AgentCapability,
  AgentDefinitionSummary,
  AgentMcpConnection,
  AgentMetadataScope,
  AgentModelProfile,
  AgentPolicy,
  AgentSkillSummary,
  AgentUsageRow
} from '../../entities/agent/types';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { PermissionGate } from '../permissions/PermissionGate';
import type { AgentCreateDrawerMode } from './AgentCreateDrawer';
import type { ConsoleList } from './useAgentConsoleData';

export function MoreButton<T>({ list, label }: { list: ConsoleList<T>; label: string }) {
  if (!list.items.length && (list.error || list.loading)) return null;
  return (
    <Space>
      <Typography.Text type="secondary">已加载 {list.items.length} 条</Typography.Text>
      <Button disabled={!list.cursor || list.loading} onClick={() => void list.loadMore()}>
        {label}
      </Button>
    </Space>
  );
}

export function DefinitionsPanel({
  list,
  onOpen,
  onStudio,
  onCreate
}: {
  list: ConsoleList<AgentDefinitionSummary>;
  onOpen: (id: string) => void;
  onStudio: (id: string) => void;
  onCreate: (mode: AgentCreateDrawerMode, definition?: AgentDefinitionSummary) => void;
}) {
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <DataTableShell
        recordLayout={{ title: 'name', status: 'status', fields: ['code', 'metadataScope', 'lastReleaseNo'] }}
        title="Agent Definition"
        loading={list.loading}
        emptyText={list.error ? '读取失败，请刷新后重试' : undefined}
        toolbar={
          <PermissionGate permissions={['agent:definition:manage']}>
            <Button type="primary" onClick={() => onCreate('create')}>
              创建 Agent
            </Button>
          </PermissionGate>
        }
        columns={[
          { title: '名称', dataIndex: 'name' },
          { title: '编码', dataIndex: 'code' },
          { title: '范围', dataIndex: 'metadataScope', render: (value: AgentMetadataScope) => scopeLabels[value] },
          { title: '状态', dataIndex: 'status', render: (value: string) => stateLabels[value] ?? value },
          { title: '最新版本编号', dataIndex: 'lastReleaseNo' },
          {
            title: '操作', key: 'actions',
            render: (_, item) => (
              <Space>
                <MetadataVersionsAction identity={{ scope: item.metadataScope, resourceType: 'AGENT_RELEASE', resourceKey: item.definitionId }} onPublished={() => void list.refresh()} />
                {item.studioAvailable ? (
                  <Button type="link" onClick={() => onStudio(item.definitionId)}>
                    打开工作室
                  </Button>
                ) : (
                  <Typography.Text type="secondary">工作室未启用</Typography.Text>
                )}
                <Button type="link" onClick={() => onOpen(item.definitionId)}>
                  查看
                </Button>
                <PermissionGate permissions={['agent:definition:manage']}>
                  <Button type="link" onClick={() => onCreate('release', item)}>
                    新建 Release
                  </Button>
                  <Button type="link" onClick={() => onCreate('alias', item)}>
                    绑定 Alias
                  </Button>
                </PermissionGate>
              </Space>
            )
          }
        ]}
        dataSource={list.items.map((item) => ({ ...item, id: item.definitionId }))}
      />
      <MoreButton list={list} label="加载更多定义" />
    </Space>
  );
}

export function CapabilitiesPanel({
  list,
  models,
  metadataScope,
  onScope
}: {
  list: ConsoleList<AgentCapability>;
  models: ConsoleList<AgentModelProfile>;
  metadataScope: AgentMetadataScope;
  onScope: (value: AgentMetadataScope) => void;
}) {
  const [staging, setStaging] = useState(false);
  const auth = useAuth();
  const admin = auth.me?.tenant?.tenantType === 'ADMIN';
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Select
        aria-label="能力范围"
        value={metadataScope}
        onChange={onScope}
        options={['TENANT', 'APP'].map((value) => ({ value, label: value }))}
        style={{ width: 180 }}
      />
      <DataTableShell
        recordLayout={{ title: 'capabilityCode', status: 'riskLevel', fields: ['capabilityVersion', 'executionTarget', 'minimumApprovalMode'], actions: ['history'] }}
        title="Capability Catalog"
        toolbar={admin && <PermissionGate permissions={['agent:capability:manage']}><Button type="primary" disabled={list.loading}
          onClick={() => setStaging(true)}>暂存能力版本</Button></PermissionGate>}
        loading={list.loading}
        emptyText={list.error ? '读取失败，请刷新后重试' : undefined}
        columns={[
          { title: '能力', dataIndex: 'capabilityCode' },
          { title: '版本', dataIndex: 'capabilityVersion' },
          { title: '执行目标', dataIndex: 'executionTarget' },
          { title: '风险', dataIndex: 'riskLevel' },
          { title: '审批', dataIndex: 'minimumApprovalMode' },
          { title: '历史', key: 'history', render: (_, item) => <MetadataVersionsAction identity={{ scope: item.metadataScope, resourceType: 'AGENT_CAPABILITY', resourceKey: item.capabilityCode }} onPublished={() => void list.refresh()} /> },
          { title: '权限', key: 'permissions', render: (_, item) => item.requiredPermissions.join(', ') }
        ]}
        dataSource={list.items.map((item) => ({ ...item, id: item.capabilityVersionId }))}
      />
      <MoreButton list={list} label="加载更多能力" />
      {staging && admin && <PermissionGate permissions={['agent:capability:manage']}><CapabilityStageDrawer open={staging} metadataScope={metadataScope}
        capabilities={list.items} onClose={() => setStaging(false)} onUpdated={list.refresh} /></PermissionGate>}
      <DataTableShell
        recordLayout={{ title: 'code' }}
        title="Model Profile"
        loading={models.loading}
        emptyText={models.error ? '读取失败，请刷新后重试' : undefined}
        columns={[
          { title: '模型', dataIndex: 'code' },
          { title: '输入 Token', dataIndex: 'maxInputTokens' },
          { title: '输出 Token', dataIndex: 'maxOutputTokens' }
        ]}
        dataSource={models.items.map((item) => ({ ...item, id: item.code }))}
      />
    </Space>
  );
}

export function SkillsMcpPanel({
  skillOpen,
  skills,
  mcp,
  onCreateSkill,
  onSkill,
  onEditMcp,
  onDiscovery
}: {
  skillOpen?: boolean;
  skills?: ConsoleList<AgentSkillSummary>;
  mcp?: ConsoleList<AgentMcpConnection>;
  onCreateSkill: (skill?: AgentSkillSummary) => void;
  onSkill: (id: string) => void;
  onEditMcp: (connection?: AgentMcpConnection) => void;
  onDiscovery: (id: string) => void;
}) {
  const auth = useAuth();
  const skillTable = useRef<HTMLDivElement>(null);
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      {skills && !skillOpen && <SkillPendingOperations refresh={skills.refresh} result={skillTable} />}
      {skills && <DataTableShell
        regionRef={skillTable}
        recordLayout={{ title: 'skillName', status: 'metadataScope' }}
        title="Agent Skill"
        loading={skills.loading}
        emptyText={skills.error ? '读取失败，请刷新后重试' : undefined}
        toolbar={
          canWriteSkillScope(auth, 'TENANT') && <PermissionGate permissions={['agent:skill:manage']}>
            <Button type="primary" onClick={() => onCreateSkill()}>
              创建 Skill
            </Button>
          </PermissionGate>
        }
        columns={[
          { title: '名称', dataIndex: 'skillName' },
          { title: '编码', dataIndex: 'skillCode' },
          { title: '范围', dataIndex: 'metadataScope', render: (value: AgentMetadataScope) => scopeLabels[value] },
          {
            title: '操作', key: 'actions',
            render: (_, item) => (
              <Space>
                <MetadataVersionsAction identity={{ scope: item.metadataScope, resourceType: 'AGENT_SKILL_RELEASE', resourceKey: item.definitionId }} onPublished={() => void skills.refresh()} />
                <Button type="link" onClick={() => onSkill(item.definitionId)}>
                  版本与正文
                </Button>
                {canWriteSkillScope(auth, item.metadataScope) && <PermissionGate permissions={['agent:skill:manage']}>
                  <Button type="link" onClick={() => onCreateSkill(item)}>
                    新建 Release
                  </Button>
                </PermissionGate>}
              </Space>
            )
          }
        ]}
        dataSource={skills.items.map((item) => ({ ...item, id: item.definitionId }))}
      />}
      {skills && <MoreButton list={skills} label="加载更多 Skill" />}
      {mcp && <DataTableShell
        recordLayout={{ title: 'connectionName', status: 'status' }}
        title="MCP 连接"
        loading={mcp.loading}
        emptyText={mcp.error ? '读取失败，请刷新后重试' : undefined}
        toolbar={
          <PermissionGate permissions={['agent:mcp:manage']}>
            <Button type="primary" onClick={() => onEditMcp()}>
              新建 MCP
            </Button>
          </PermissionGate>
        }
        columns={[
          { title: '名称', dataIndex: 'connectionName' },
          { title: '编码', dataIndex: 'connectionCode' },
          { title: '传输', dataIndex: 'transport' },
          { title: '状态', key: 'status', render: (_, item) => item.status === 'ACTIVE' ? '已启用' : '已停用' },
          {
            title: '可用情况', key: 'availability',
            render: (_, item) =>
              mcpAvailability(item)
          },
          {
            title: '操作', key: 'actions',
            render: (_, item) => (
              <Space>
                <PermissionGate permissions={['agent:mcp:manage']}>
                  <Button type="link" onClick={() => onEditMcp(item)}>
                    编辑
                  </Button>
                </PermissionGate>
                <Button type="link" onClick={() => onDiscovery(item.connectionId)}>
                  发现与暂存
                </Button>
              </Space>
            )
          }
        ]}
        dataSource={mcp.items.map((item) => ({ ...item, id: item.connectionId }))}
      />}
      {mcp && <MoreButton list={mcp} label="加载更多 MCP" />}
    </Space>
  );
}

export function PoliciesPanel({
  policies,
  platform,
  usage,
  onCreate,
  onEdit
}: {
  policies?: ConsoleList<AgentPolicy>;
  platform: ConsoleList<AgentPolicy>;
  usage?: ConsoleList<AgentUsageRow>;
  onCreate: () => void;
  onEdit: (policy: AgentPolicy) => void;
}) {
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      {policies && <Typography.Paragraph type="secondary">治理编辑器保存时会立即发布新策略并退役旧版，执行停用与限制立即生效。历史策略不能重新激活。</Typography.Paragraph>}
      {policies && <DataTableShell
        recordLayout={{ title: 'policy', status: 'execution', fields: ['scope', 'risk'], actions: ['history', 'actions'] }}
        title="Agent 策略"
        loading={policies.loading || platform.loading}
        emptyText={policies.error || platform.error ? '读取失败，请刷新后重试' : undefined}
        toolbar={
          <PermissionGate permissions={['agent:policy:manage']}>
            <Button type="primary" onClick={onCreate}>
              新建策略
            </Button>
          </PermissionGate>
        }
        columns={[
          { title: '策略', key: 'policy', render: (_, item) => (item.platform ? '平台硬策略' : item.policyCode) },
          { title: '范围', key: 'scope', render: (_, item) => (item.platform ? 'PLATFORM' : [item.targetScope, item.scopeRefId].filter(Boolean).join(' / ')) },
          { title: '版本历史', key: 'history', render: (_, item) => !item.platform && item.targetScope && <MetadataVersionsAction
            identity={{ scope: item.targetScope === 'APP' ? 'APP' : 'TENANT', resourceType: 'AGENT_POLICY',
              resourceKey: [item.targetScope, item.scopeRefId, item.policyCode].filter(Boolean).join(':') }}
            onPublished={() => void policies.refresh()} /> },
          { title: '执行', key: 'execution', render: (_, item) => (item.content.executionEnabled ? '启用' : '停用') },
          { title: '工具调用', key: 'toolCalls', render: (_, item) => item.content.maxToolCalls },
          { title: '写操作', key: 'writes', render: (_, item) => item.content.maxWriteActions },
          { title: '风险', key: 'risk', render: (_, item) => item.content.minimumRiskLevel },
          {
            title: '操作', key: 'actions',
            render: (_, item) => (
              <PermissionGate permissions={['agent:policy:manage']}>
                <Button type="link" disabled={item.platform} onClick={() => onEdit(item)}>
                  编辑
                </Button>
              </PermissionGate>
            )
          }
        ]}
        dataSource={[...platform.items, ...policies.items].map((item) => ({
          ...item,
          id: item.policyId ?? 'platform'
        }))}
      />}
      {policies && <MoreButton list={policies} label="加载更多策略" />}
      {usage && <DataTableShell
        recordLayout={{ title: 'usageCode', showTitleLabel: true, fields: ['capability', 'totalAmount', 'budgetUnit', 'entryCount'] }}
        title="Agent 用量（最多 100 个汇总分组）"
        loading={usage.loading}
        emptyText={usage.error ? '读取失败，请刷新后重试' : undefined}
        columns={[
          { title: '定义', dataIndex: 'definitionId' },
          { title: '能力', key: 'capability', render: (_, item) => item.capability?.code },
          { title: '用量项', dataIndex: 'usageCode' },
          { title: '单位', dataIndex: 'budgetUnit' },
          { title: '用量', dataIndex: 'totalAmount' },
          { title: '记录数', dataIndex: 'entryCount' }
        ]}
        dataSource={usage.items.map((item, index) => ({ ...item, id: String(index) }))}
      />}
    </Space>
  );
}
