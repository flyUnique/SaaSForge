import { mcpToolLimits, normalizeTextBudget, validMcpToolLimit } from '../../entities/agent/budget';
import { parseBudgetInput, positiveIntegerBudgetRule } from './agentBudgetFormRules';
import { mcpAvailability } from './mcpAvailability';
import { MetadataVersionsAction } from '../metadata-change/MetadataVersionsAction';
import { usePermission } from '../permissions/usePermission';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { Alert, Button, Form, Input, InputNumber, Select, Space, Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';

import type { AgentMcpConnection, StageAgentMcpToolRequest } from '../../entities/agent/types';
import {
  discoverAgentMcpConnection,
  getAgentMcpConnection,
  stageAgentMcpTool
} from '../../shared/api/agentApi';
import { isAgentMutationRejected } from './mutationOutcome';
import { approvalModeLabels, classificationLabels, enumOptions, riskLabels } from './agentEnumLabels';

export function McpDiscoveryDrawer({
  open,
  connectionId,
  canDiscover,
  canStage,
  onClose,
  onUpdated
}: {
  open: boolean;
  connectionId?: string;
  canDiscover: boolean;
  canStage: boolean;
  onClose: () => void;
  onUpdated: () => void | Promise<void>;
}) {
  const [connection, setConnection] = useState<AgentMcpConnection>();
  const [error, setError] = useState<string>();
  const canPublish = usePermission(['agent:capability:publish']);
  const [busy, setBusy] = useState(false);
  const [form] = Form.useForm<StageAgentMcpToolRequest>();
  const generation = useRef(0);
  const publication = useRef<StageAgentMcpToolRequest>();
  const [candidate, setCandidate] = useState<Awaited<ReturnType<typeof stageAgentMcpTool>>>();
  const [activated, setActivated] = useState(false);
  const editor = useEditorInteraction({ open, busy, identity: connectionId, onClose });
  useEffect(() => {
    const version = ++generation.current;
    setConnection(undefined);
    setError(undefined);
    setBusy(false);
    publication.current = undefined;
    setCandidate(undefined);
    setActivated(false);
    if (open) form.resetFields();
    if (open && connectionId)
      void getAgentMcpConnection(connectionId)
        .then((result) => {
          if (generation.current === version) setConnection(result);
        })
        .catch((caught: unknown) => {
          if (generation.current === version) setError(message(caught));
        });
    return () => {
      generation.current = version + 1;
    };
  }, [open, connectionId, form]);
  const snapshot = connection?.recentDiscovery;
  const tools = (snapshot?.toolsPayload ?? []).filter(
    (tool): tool is Record<string, unknown> =>
      Boolean(tool) && typeof tool === 'object' && !Array.isArray(tool)
  );
  async function discover() {
    if (!connectionId || !canDiscover) return;
    const version = generation.current;
    setBusy(true);
    setError(undefined);
    try {
      const result = await discoverAgentMcpConnection(connectionId);
      if (generation.current !== version) return;
      setConnection((old) => (old ? { ...old, recentDiscovery: result, discoveryCurrent: false } : old));
      const latest = await getAgentMcpConnection(connectionId);
      if (generation.current !== version) return;
      setConnection(latest);
      await onUpdated();
    } catch (caught) {
      if (generation.current === version) setError(message(caught));
    } finally {
      if (generation.current === version) setBusy(false);
    }
  }
  function stage() {
    if (!connectionId || !snapshot || !canStage || candidate || !connection?.discoveryCurrent) return;
    return editor.submit(async current => {
      const values = publication.current ?? (await form.validateFields());
      if (!current()) return;
      publication.current ??= { ...values, capabilityCode: values.capabilityCode.trim(),
        capabilityName: values.capabilityName.trim(), snapshotId: snapshot.snapshotId };
      setError(undefined);
      try {
        const result = await stageAgentMcpTool(connectionId, publication.current);
        if (!current()) return;
        editor.markClean();
        setCandidate(result);
      } catch (caught) {
        if (!current()) return;
        if (isAgentMutationRejected(caught)) publication.current = undefined;
        setError(message(caught));
        return;
      }
      await refresh(current);
    }, form);
  }

  async function refresh(current: () => boolean) {
    try { await onUpdated(); }
    catch { if (current()) setError('版本已保存，列表刷新失败。请在能力目录刷新列表。'); }
  }

  return (
    <Drawer maskClosable={!editor.pending} keyboard={!editor.pending} closable={!editor.pending} title="MCP 发现与工具暂存" open={open} width={840} onClose={() => void editor.close()} destroyOnHidden>
      {editor.error && <Alert type="error" showIcon message={editor.error} />}
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        {error ? <Alert type="error" message={error} /> : null}
        <Typography.Title level={5}>{connection?.connectionName}</Typography.Title>
        {connection && (connection.unavailableReason || connection.status === 'DISABLED') ? (
          <Alert type="warning" message={mcpAvailability(connection)} />
        ) : null}
        <Button
          onClick={() => void discover()}
          loading={busy}
          disabled={
            !canDiscover || editor.pending ||
            connection?.status !== 'ACTIVE' ||
            connection.unavailableReason === 'MCP_CLIENT_UNAVAILABLE' ||
            connection.transport !== 'STREAMABLE_HTTP' ||
            Boolean(publication.current)
          }
        >
          执行发现
        </Button>
        {snapshot ? (
          <>
            <Typography.Text>
              发现状态：{snapshot.discoveryStatus} · {snapshot.discoveredAt}
            </Typography.Text>
            {snapshot.failureCode ? (
              <Alert type="error" message={snapshot.failureCode} description={snapshot.failureMessage} />
            ) : null}
            <Typography.Text>
              {connection?.discoveryCurrent
                ? '发现结果与当前连接配置一致'
                : '发现结果已失效，请重新发现后再暂存'}
            </Typography.Text>
            <pre style={{ whiteSpace: 'pre-wrap', maxHeight: 300, overflow: 'auto' }}>
              {JSON.stringify(
                {
                  tools: snapshot.toolsPayload,
                  resources: snapshot.resourcesPayload,
                  prompts: snapshot.promptsPayload
                },
                null,
                2
              )}
            </pre>
          </>
        ) : (
          <Typography.Text>尚无发现记录</Typography.Text>
        )}
        {candidate && <Space direction="vertical">
          <Alert type="success" showIcon message={activated
            ? `已发布 ${candidate.capabilityCode} v${candidate.capabilityVersion}`
            : `已暂存 ${candidate.capabilityCode} v${candidate.capabilityVersion}，尚未发布`}
            description={`版本 ID ${candidate.capabilityVersionId}。发布后还需由 Agent 显式绑定该版本。`} />
          <MetadataVersionsAction identity={{ scope: 'TENANT', resourceType: 'AGENT_CAPABILITY', resourceKey: candidate.capabilityCode }}
            label={canPublish && !activated ? '查看并发布暂存版本' : '查看版本历史'}
            onPublished={id => {
              if (id === candidate.capabilityVersionId) setActivated(true);
              const version = generation.current;
              void refresh(() => version === generation.current);
            }} />
        </Space>}
        <div
          style={{
            display:
              !candidate && canStage && snapshot?.discoveryStatus === 'SUCCEEDED' && connection?.status === 'ACTIVE' && connection.discoveryCurrent
                ? 'block'
                : 'none'
          }}
        >
          <Typography.Title level={5}>选择工具并声明治理规则</Typography.Title>
          <Alert type="info" showIcon message="暂存会固定当前发现的工具和治理规则。发布时将重新校验连接、凭据和发现结果。" />
          {publication.current && !candidate && !editor.pending && <Alert type="warning" showIcon
            message="暂存结果待核对。将使用原工具、原版本和原治理规则重试，同一版本不会重复创建。" />}
          <Form scrollToFirstError={{ focus: true }} onValuesChange={editor.markDirty} form={form} layout="vertical" disabled={editor.pending || Boolean(publication.current)}>
            <Form.Item label="发现工具" name="toolName" rules={[{ required: true }]}>
              <Select
                options={tools
                  .filter((tool) => typeof tool.name === 'string')
                  .map((tool) => ({ value: String(tool.name), label: String(tool.name) }))}
              />
            </Form.Item>
            <Form.Item label="能力编码" name="capabilityCode" rules={[{ required: true }, { pattern: /^[A-Za-z][A-Za-z0-9._-]{0,139}$/, message: '编码须以字母开头，仅含字母、数字、点、横线或下划线，最多 140 字' }]}>
              <Input />
            </Form.Item>
            <Form.Item label="能力名称" name="capabilityName" rules={[{ required: true, whitespace: true, max: 200 }]}>
              <Input />
            </Form.Item>
            <Form.Item label="能力版本" name="capabilityVersion" rules={[positiveIntegerBudgetRule]}>
              <InputNumber min={1} changeOnBlur={false}
                onInput={value => form.setFields([{ name: 'capabilityVersion', value: parseBudgetInput(value) }])} />
            </Form.Item>
            <Form.Item
              label="所需权限"
              name="requiredPermissions"
              rules={[{ required: true, type: 'array', min: 1, message: '请至少填写一项所需权限' },
                { type: 'array', defaultField: { type: 'string', whitespace: true, message: '权限不能只包含空白字符' } }]}
            >
              <Select mode="tags" tokenSeparators={[',']} />
            </Form.Item>
            <Form.Item label="工具风险" name="riskLevel" rules={[{ required: true }]}>
              <Select options={enumOptions(riskLabels)} />
            </Form.Item>
            <Form.Item label="工具审批下限" name="minimumApprovalMode" rules={[{ required: true }]}>
              <Select options={enumOptions(approvalModeLabels)} />
            </Form.Item>
            <Form.Item label="幂等模式" name="idempotencyMode" rules={[{ required: true }]}>
              <Select
                options={['IDEMPOTENT', 'IDEMPOTENCY_KEY_REQUIRED', 'NON_IDEMPOTENT'].map((value) => ({
                  value,
                  label: value
                }))}
              />
            </Form.Item>
            <Form.Item label="数据分级" name="dataClassification" rules={[{ required: true }]}>
              <Select options={enumOptions(classificationLabels)} />
            </Form.Item>
            {mcpToolLimits.map(({ name, label, max }) => (
              <Form.Item key={name} label={label} name={name} normalize={normalizeTextBudget}
                rules={[{ required: true, validator: async (_, value) => {
                  if (!validMcpToolLimit(value, max)) throw new Error(`请输入 1 到 ${max} 之间的整数`);
                } }]}>
                <Input inputMode="numeric" />
              </Form.Item>
            ))}
          </Form>
          <Button type="primary" loading={editor.pending} onClick={() => void stage()}>
            {publication.current ? '核对暂存结果' : '暂存所选工具'}
          </Button>
        </div>
      </Space>
    </Drawer>
  );
}
function message(caught: unknown) {
  return caught instanceof Error ? caught.message : 'MCP 操作失败';
}
