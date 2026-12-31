import { formatDateTime } from '../../shared/utils/dateTime';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { lazyPage } from '../../shared/design/lazyPage';
import { directoryAccess } from '../../features/agent-console/directory/directoryAccess';
import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { ReloadOutlined } from '@ant-design/icons';
import { Alert, Button, Select, Space, Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';

import type {
  AgentDefinitionDetail,
  AgentDefinitionSummary,
  AgentMcpConnection,
  AgentMetadataScope,
  AgentReleaseDetail,
  AgentRunStatus,
  AgentSkillSummary
} from '../../entities/agent/types';
import { AgentApprovalDecisionDrawer } from '../../features/agent-console/AgentApprovalDecisionDrawer';
import { AgentConversationDrawer } from '../../features/agent-console/AgentConversationDrawer';
import {
  AgentCreateDrawer,
  type AgentCreateDrawerMode
} from '../../features/agent-console/AgentCreateDrawer';
import { AgentRunDetailDrawer } from '../../features/agent-console/AgentRunDetailDrawer';
import { useAgentRunDrawer } from '../../features/agent-console/useAgentRunDrawer';
import { useDrawerFocusReturn } from '../../shared/hooks/useDrawerFocusReturn';
import {
  CapabilitiesPanel,
  DefinitionsPanel,
  MoreButton,
  PoliciesPanel,
  SkillsMcpPanel
} from '../../features/agent-console/AgentManagementPanels';
import { DefinitionDetailDrawer } from '../../features/agent-console/DefinitionDetailDrawer';
import { McpConnectionDrawer } from '../../features/agent-console/McpConnectionDrawer';
import { McpDiscoveryDrawer } from '../../features/agent-console/McpDiscoveryDrawer';
import { PolicyEditorDrawer, type PolicyFormValues } from '../../features/agent-console/PolicyEditorDrawer';
import { RunCreateDrawer } from '../../features/agent-console/RunCreateDrawer';
import { SkillCreateDrawer } from '../../features/agent-console/SkillCreateDrawer';
import { SkillDetailDrawer } from '../../features/agent-console/SkillDetailDrawer';
import { restoreAgentThreadCreation } from '../../features/agent-console/agentSendConfirmation';
import { createIdempotencyKey } from '../../features/agent-console/createIdempotencyKey';
import { defaultPolicyForm, policyFormValues } from '../../features/agent-console/policyFormValues';
import { useAuth } from '../../features/auth/AuthProvider';
import { useConsoleMetadataScope, useConsoleTab } from '../../shared/hooks/useConsoleTab';
import { canWriteSkillScope } from '../../features/agent-console/skillAccess';
import { useAgentConsoleData } from '../../features/agent-console/useAgentConsoleData';
import { agentConsoleAccess, agentConsoleTabs, type AgentConsoleAccess } from '../../features/agent-console/agentConsoleAccess';
import { isAgentRunActive } from '../../features/agent-console/useAgentRunPolling';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { usePermission } from '../../features/permissions/usePermission';
import { cancelAgentRun, getAgentDefinition, publishAgentDefinitionRelease } from '../../shared/api/agentApi';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';

const ResourceDirectory = lazyPage(() => import('../../features/agent-console/directory/ResourceDirectory'));

const statuses: Record<AgentRunStatus, string> = {
  QUEUED: '排队中',
  RUNNING: '运行中',
  WAITING_APPROVAL: '待审批',
  CANCEL_REQUESTED: '取消中',
  CANCELLED: '已取消',
  SUCCEEDED: '成功',
  FAILED: '失败',
  EXPIRED: '已过期'
};

export function AgentConsolePage() {
  const auth = useAuth();
  const access = agentConsoleAccess(auth);
  const directories = directoryAccess(auth);
  const tabs = agentConsoleTabs(access, directories.kinds.length > 0);
  if (!tabs.length) {
    return <ConsolePageHeader title="Agent 控制台" status={<Alert type="warning" showIcon
      message="当前账号没有可用的 Agent 数据范围" description="请联系管理员核对当前应用和租户下的资源权限与数据范围。" />} />;
  }
  // Discard open editors, cursors and cached rows when this identity's Agent grants change.
  const identity = JSON.stringify([directories.identity, access,
    [...auth.permissionsSet].filter(code => code.startsWith('agent:')).sort()]);
  return <AgentConsoleSession key={identity} access={access} directories={directories} tabs={tabs} />;
}

function AgentConsoleSession({ access, directories, tabs }: {
  access: AgentConsoleAccess;
  directories: ReturnType<typeof directoryAccess>;
  tabs: string[];
}) {
  const { message, feedbackError } = usePageFeedback();
  const auth = useAuth();
  const { canReadRun, canRun, canCancel, canReadApproval, canDecide } = access;
  const canStart = canRun && access.canDefinitions;
  const [tab, setTab] = useConsoleTab(tabs, tabs[0]);
  const [capabilityScope, setCapabilityScope] = useConsoleMetadataScope();
  const [editorScope, setEditorScope] = useState<AgentMetadataScope>('TENANT');
  const [runStatuses, setRunStatuses] = useState<AgentRunStatus[]>([
    'QUEUED',
    'RUNNING',
    'WAITING_APPROVAL',
    'CANCEL_REQUESTED'
  ]);
  const [agentCreate, setAgentCreate] = useState<{
    mode: AgentCreateDrawerMode;
    definition?: AgentDefinitionSummary;
  }>();
  const [skillCreate, setSkillCreate] = useState<{ skill?: AgentSkillSummary }>();
  const [mcpEditor, setMcpEditor] = useState<AgentMcpConnection | 'new'>();
  const [mcpId, setMcpId] = useState<string>();
  const [skillId, setSkillId] = useState<string>();
  const [policyEditor, setPolicyEditor] = useState<{
    mode: 'create' | 'edit';
    initialValues: PolicyFormValues;
  }>();
  const navigate = useNavigate();
  const [search, setSearch] = useSearchParams();
  const [runOpen, setRunOpen] = useState(() => canRun && !search.has('thread') && !!restoreAgentThreadCreation());
  const runDrawer = useAgentRunDrawer();
  const [approvalId, setApprovalId] = useState<string>();
  const threadParam = search.get('thread');
  const threadId = threadParam && /^[1-9]\d{0,18}$/.test(threadParam) ? threadParam : undefined;
  const startButton = useRef<HTMLButtonElement>(null);
  const conversationFocus = useDrawerFocusReturn(Boolean(threadId) || runOpen, () => startButton.current);
  const [conversationHint, setConversationHint] = useState<{ threadId: string; runId: string }>();
  const [definitionDetail, setDefinitionDetail] = useState<AgentDefinitionDetail | null>(null);
  const [actionKey, setActionKey] = useState<string>();
  const definitionSelection = useRef(0);
  useEffect(() => {
    definitionSelection.current++;
    setDefinitionDetail(null);
    setSkillId(undefined);
    setActionKey(undefined);
  }, [tab]);
  const cancelKeys = useRef(new Map<string, string>());
  const canPublish = usePermission(['agent:definition:publish']);
  const canDiscover = usePermission(['agent:mcp:discover']);
  const canStageMcp = usePermission(['agent:mcp:publish', 'agent:capability:manage'], 'all')
    && access.canCapabilities && access.canMcp;
  const data = useAgentConsoleData({
    access,
    tab,
    // A runtime capability policy can target all versions visible to this tenant.
    capabilityScope: policyEditor ? 'TENANT' : agentCreate || skillCreate ? editorScope : capabilityScope,
    runStatuses,
    agentEditor: Boolean(agentCreate && agentCreate.mode !== 'alias'),
    skillEditor: Boolean(skillCreate),
    policyEditor: Boolean(policyEditor),
    runEditor: runOpen && canRun
  });
  async function openDefinition(id: string) {
    const version = ++definitionSelection.current;
    try {
      const detail = await getAgentDefinition(id);
      if (version === definitionSelection.current) setDefinitionDetail(detail);
    } catch (caught) {
      if (version === definitionSelection.current) void message.error(errorText(caught));
    }
  }
  async function publish(release: AgentReleaseDetail) {
    const version = definitionSelection.current;
    setActionKey(`release:publish:${release.releaseId}`);
    try {
      const result = await publishAgentDefinitionRelease(release.definitionId, release.releaseId, {
        metadataScope: release.metadataScope,
        expectedVersionNo: release.versionNo
      });
      if (version !== definitionSelection.current) return;
      setDefinitionDetail((old) =>
        old
          ? {
              ...old,
              releases: old.releases.map((item) => (item.releaseId === result.releaseId ? result : item))
            }
          : old
      );
      await data.definitions.refresh();
    } catch (caught) {
      if (version === definitionSelection.current) {
        void message.error(errorText(caught));
        await openDefinition(release.definitionId);
      }
    } finally {
      setActionKey(undefined);
    }
  }
  async function cancel(id: string) {
    const key = cancelKeys.current.get(id) ?? createIdempotencyKey('agent-cancel');
    cancelKeys.current.set(id, key);
    setActionKey(`cancel:${id}`);
    try {
      await cancelAgentRun(id, key);
      await data.runs.refresh();
    } catch (caught) {
      void message.error(errorText(caught));
    } finally {
      setActionKey(undefined);
    }
  }
  function openConversation(selectedThreadId: string, selectedRunId?: string) {
    setConversationHint(selectedRunId ? { threadId: selectedThreadId, runId: selectedRunId } : undefined);
    setSearch(current => {
      const next = new URLSearchParams(current);
      next.set('thread', selectedThreadId);
      return next;
    }, { replace: true });
  }

  function closeConversation() {
    setConversationHint(undefined);
    setSearch(current => {
      const next = new URLSearchParams(current);
      next.delete('thread');
      return next;
    }, { replace: true });
  }
  const runtime = (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Space wrap style={{ width: '100%' }} styles={{ item: { minWidth: 0, maxWidth: '100%' } }}>
        {canReadRun && <Select
          mode="multiple"
          aria-label="运行状态"
          value={runStatuses}
          options={Object.entries(statuses).map(([value, label]) => ({ value, label }))}
          onChange={setRunStatuses}
          placeholder="筛选运行状态"
          style={{ width: 360, maxWidth: '100%' }}
        />}
        {canStart && <Button ref={startButton} type="primary" onClick={event => {
          conversationFocus.captureOpener(event.currentTarget);
          setRunOpen(true);
        }}>
          发起 Agent Run
        </Button>}
      </Space>
      {!canReadRun && <Alert type="info" showIcon message="当前账号无法查看会话和运行记录"
        description={canStart ? '可以发起新运行并核对提交结果。' : '发起新运行还需要 Agent 定义读取权限和对应的数据范围。'} />}
      {canReadRun && <DataTableShell
        recordLayout={{ title: 'agent' }}
        title="我的会话"
        loading={data.threads.loading}
        columns={[
          {
            title: 'Agent', key: 'agent',
            render: (_, thread) =>
              data.definitions.items.find(
                (definition) => definition.definitionId === thread.agentDefinitionId
              )?.name ?? thread.agentDefinitionId
          },
          { title: '创建时间', dataIndex: 'createdAt', render: formatDateTime },
          {
            title: '操作', key: 'actions',
            render: (_, thread) => (
              <Button type="link" onClick={event => {
                conversationFocus.captureOpener(event.currentTarget);
                openConversation(thread.threadId);
              }}>
                继续对话
              </Button>
            )
          }
        ]}
        dataSource={data.threads.items.map((thread) => ({ ...thread, id: thread.threadId }))}
      />}
      {canReadRun && <MoreButton list={data.threads} label="加载更多会话" />}
      {canReadRun && <DataTableShell
        recordLayout={{ title: 'status', showTitleLabel: true }}
        title="Agent Run"
        loading={data.runs.loading}
        columns={[
          { title: '状态', key: 'status', render: (_, run) => statuses[run.status] },
          { title: '创建时间', dataIndex: 'createdAt', render: formatDateTime },
          { title: 'Trace', dataIndex: 'traceId' },
          {
            title: '操作', key: 'actions',
            render: (_, run) => (
              <Space>
                <Button type="link" onClick={event => {
                  conversationFocus.captureOpener(event.currentTarget);
                  runDrawer.open(run.runId, event.currentTarget);
                }}>
                  详情
                </Button>
                <Button type="link" onClick={event => {
                  conversationFocus.captureOpener(event.currentTarget);
                  openConversation(run.threadId, run.runId);
                }}>
                  会话
                </Button>
                {canCancel ? (
                  <Button
                    danger
                    type="link"
                    disabled={!isAgentRunActive(run.status)}
                    loading={actionKey === `cancel:${run.runId}`}
                    onClick={() => void cancel(run.runId)}
                  >
                    取消
                  </Button>
                ) : null}
              </Space>
            )
          }
        ]}
        dataSource={data.runs.items.map((run) => ({ ...run, id: run.runId }))}
      />}
      {canReadRun && <MoreButton list={data.runs} label="加载更多运行" />}
    </Space>
  );
  const approvals = (
    <Space direction="vertical" style={{ width: '100%' }}>
      <DataTableShell
        recordLayout={{ title: 'riskLevel', showTitleLabel: true, status: 'status' }}
        title="Agent 审批"
        loading={data.approvals.loading}
        columns={[
          { title: '风险', dataIndex: 'riskLevel' },
          { title: '状态', dataIndex: 'status' },
          {
            title: '进度', key: 'progress',
            render: (_, item) => `${item.acceptedDecisionCount}/${item.requiredDecisionCount}`
          },
          { title: '过期时间', dataIndex: 'expiresAt', render: formatDateTime },
          {
            title: '操作', key: 'actions',
            render: (_, item) => (
              <Button type="link" onClick={() => setApprovalId(item.approvalId)}>
                查看并审批
              </Button>
            )
          }
        ]}
        dataSource={data.approvals.items.map((item) => ({ ...item, id: item.approvalId }))}
      />
      <MoreButton list={data.approvals} label="加载更多审批" />
    </Space>
  );
  const referencesFooter = (
    <Space wrap>
      <MoreButton list={data.capabilities} label="加载更多可引用能力" />
      <MoreButton list={data.skills} label="加载更多可引用 Skill" />
    </Space>
  );
  const dependencyErrors = [data.capabilities.error, data.models.error, data.skills.error].filter(Boolean);
  return <>{feedbackError}{(
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <header>
        <Space direction="vertical" size={4}>
          <Space wrap>
            <Typography.Title level={1} className="console-workspace-heading" style={{ margin: 0 }}>Agent 控制台</Typography.Title>
            {tab !== 'directories' && (tab !== 'runs' || canReadRun) && <Button
              aria-label="刷新 Agent 控制台"
              icon={<ReloadOutlined aria-hidden="true" />}
              loading={data.loading}
              onClick={() => void data.refresh()}
              size="small"
              title="刷新当前页"
              type="text"
            >
              刷新
            </Button>}
          </Space>
          <Typography.Text type="secondary">{tab === 'directories'
            ? '启停前请先检查影响。目录状态与已发布版本分别管理。'
            : '列表显示已加载记录，使用“加载更多”继续查看。'}</Typography.Text>
        </Space>
      </header>
      {data.errors.length ? (
        <Alert
          type="warning"
          message="部分 Agent 数据加载失败"
          description={data.errors.map((error) => (
            <div key={error}>{error}</div>
          ))}
        />
      ) : null}
      <ConsoleTabs tabListLabel="Agent 控制台"
        activeKey={tab}
        onChange={setTab}
        items={[
          {
            key: 'definitions',
            label: '定义与发布',
            children: (
              <DefinitionsPanel
                list={data.definitions}
                onStudio={(id) => navigate(`/platform/agents/${id}/studio`)}
                onOpen={(id) => void openDefinition(id)}
                onCreate={(mode, definition) => {
                  setEditorScope(definition?.metadataScope ?? 'TENANT');
                  setAgentCreate({ mode, definition });
                }}
              />
            )
          },
          { key: 'runs', label: '运行调试', children: runtime },
          { key: 'approvals', label: '审批', children: approvals },
          {
            key: 'capabilities',
            label: '能力与模型',
            children: (
              <CapabilitiesPanel
                list={data.capabilities}
                models={data.models}
                metadataScope={capabilityScope}
                onScope={setCapabilityScope}
              />
            )
          },
          {
            key: 'skills-mcp',
            label: access.canSkills && access.canMcp ? 'Skill 与 MCP' : access.canSkills ? 'Skill' : 'MCP',
            children: (
              <SkillsMcpPanel
                skillOpen={Boolean(skillId)}
                skills={access.canSkills ? data.skills : undefined}
                mcp={access.canMcp ? data.mcp : undefined}
                onCreateSkill={(skill) => {
                  setEditorScope(skill?.metadataScope ?? 'TENANT');
                  setSkillCreate({ skill });
                }}
                onSkill={setSkillId}
                onEditMcp={(connection) => setMcpEditor(connection ?? 'new')}
                onDiscovery={setMcpId}
              />
            )
          },
          {
            key: 'directories', label: '资源与版本',
            children: tab === 'directories' && <ResourceDirectory key={directories.identity} access={directories}
              invalidate={kind => {
                if (kind === 'DEFINITION' || kind === 'ALIAS') void data.definitions.refresh();
                if (kind === 'CAPABILITY' || kind === 'MCP') void data.capabilities.refresh();
                if (kind === 'SKILL') void data.skills.refresh();
                if (kind === 'MCP') void data.mcp.refresh();
              }} />
          },
          {
            key: 'policies-usage',
            label: access.canPolicies && access.canUsage ? '策略与用量' : access.canPolicies ? '策略' : '用量',
            children: (
              <PoliciesPanel
                policies={access.canPolicies ? data.policies : undefined}
                platform={data.platform}
                usage={access.canUsage ? data.usage : undefined}
                onCreate={() =>
                  setPolicyEditor({
                    mode: 'create',
                    initialValues: defaultPolicyForm(data.platform.items[0])
                  })
                }
                onEdit={(policy) =>
                  setPolicyEditor({ mode: 'edit', initialValues: policyFormValues(policy) })
                }
              />
            )
          }
        ].filter(item => tabs.includes(item.key))}
      />
      {(agentCreate || skillCreate || policyEditor) && dependencyErrors.length ? (
        <Alert type="warning" message={dependencyErrors.join('；')} />
      ) : null}
      <AgentCreateDrawer
        referencesFooter={referencesFooter}
        onScopeChange={setEditorScope}
        open={Boolean(agentCreate)}
        mode={agentCreate?.mode ?? 'create'}
        definition={agentCreate?.definition}
        modelProfiles={data.models.items}
        capabilities={data.capabilities.items}
        skills={data.skills.items}
        canPublish={canPublish}
        onClose={(options) => {
          setAgentCreate(undefined);
          if (options?.refresh) void data.definitions.refresh();
        }}
        onCreated={data.definitions.refresh}
      />
      <SkillCreateDrawer
        allowApp={canWriteSkillScope(auth, 'APP')}
        referencesFooter={referencesFooter}
        onScopeChange={setEditorScope}
        open={Boolean(skillCreate)}
        mode={skillCreate?.skill ? 'release' : 'create'}
        skill={skillCreate?.skill}
        capabilities={data.capabilities.items}
        skills={data.skills.items}
        onClose={(options) => {
          setSkillCreate(undefined);
          if (options?.refresh) void data.skills.refresh();
        }}
        onCreated={data.skills.refresh}
      />
      <SkillDetailDrawer
        open={Boolean(skillId)}
        definitionId={skillId}
        allowManagement
        onClose={() => setSkillId(undefined)}
        onUpdated={data.skills.refresh}
      />
      <McpConnectionDrawer
        open={Boolean(mcpEditor)}
        connection={mcpEditor === 'new' ? undefined : mcpEditor}
        onClose={() => setMcpEditor(undefined)}
        onSaved={data.mcp.refresh}
      />
      <McpDiscoveryDrawer
        open={Boolean(mcpId) && access.canMcp}
        connectionId={mcpId}
        canDiscover={canDiscover}
        canStage={canStageMcp}
        onClose={() => setMcpId(undefined)}
        onUpdated={async () => {
          await data.mcp.refresh();
          await data.capabilities.refresh();
        }}
      />
      <PolicyEditorDrawer
        referencesFooter={
          <Space wrap>
            <MoreButton list={data.definitions} label="加载更多策略 Agent" />
            <MoreButton list={data.capabilities} label="加载更多策略能力" />
          </Space>
        }
        open={Boolean(policyEditor)}
        mode={policyEditor?.mode ?? 'create'}
        initialValues={policyEditor?.initialValues ?? defaultPolicyForm(data.platform.items[0])}
        definitions={data.definitions.items}
        capabilities={data.capabilities.items}
        loadDefinitionDetail={getAgentDefinition}
        onClose={() => setPolicyEditor(undefined)}
        onSaved={data.policies.refresh}
      />
      <RunCreateDrawer
        referencesFooter={access.canDefinitions && <MoreButton list={data.definitions} label="加载更多可运行 Agent" />}
        open={runOpen && canRun}
        definitions={access.canDefinitions ? data.definitions.items : undefined}
        onClose={() => setRunOpen(false)}
        onThreadReady={openConversation}
        onCreated={async (submission) => {
          openConversation(submission.threadId, submission.runId);
          await data.runs.refresh();
          await data.threads.refresh();
        }}
      />
      <AgentConversationDrawer
        open={Boolean(threadId) && !(runOpen && canRun)}
        threadId={threadId}
        initialRunId={conversationHint?.threadId === threadId ? conversationHint?.runId : undefined}
        canRead={canReadRun}
        canRun={canRun}
        canCancel={canCancel}
        canReadApproval={canReadApproval}
        canDecide={canDecide}
        onClose={closeConversation}
        returnFocusTo={conversationFocus.returnFocusTo}
        onTrace={runDrawer.open}
        onRunStatus={data.observeRun}
        onStartNew={canStart ? () => { closeConversation(); setRunOpen(true); } : undefined}
        onUpdated={async () => {
          await data.runs.refresh();
          await data.threads.refresh();
        }}
        onApprovalDecided={async () => {
          await data.approvals.refresh();
          await data.runs.refresh();
        }}
      />
      <AgentApprovalDecisionDrawer
        open={Boolean(approvalId)}
        approvalId={approvalId}
        canDecide={canDecide}
        onClose={() => setApprovalId(undefined)}
        onDecided={async () => {
          await data.approvals.refresh();
          await data.runs.refresh();
        }}
      />
      <DefinitionDetailDrawer
        detail={definitionDetail}
        actionKey={actionKey}
        onClose={() => {
          definitionSelection.current++;
          setDefinitionDetail(null);
        }}
        onPublish={publish}
        onPublished={() => { if (definitionDetail) void openDefinition(definitionDetail.definition.definitionId); void data.definitions.refresh(); }}
      />
      <AgentRunDetailDrawer
        {...runDrawer.drawer}
        onRunStatus={data.observeRun}
        onConversation={(selectedThreadId, selectedRunId) => {
          runDrawer.closeForConversation();
          openConversation(selectedThreadId, selectedRunId);
        }}
      />
    </Space>
  )}</>;
}
function errorText(caught: unknown) {
  return caught instanceof Error ? caught.message : '操作失败';
}
