import { Alert, Button, Divider, Form, Input, InputNumber, Select, Space, Typography } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';
import { normalizeTextBudget } from '../../entities/agent/budget';
import type { AgentCapability, AgentCapabilityExecutionTarget, AgentMetadataScope } from '../../entities/agent/types';
import { listAgentCapabilityPublicationTargets, stageAgentCapability, type AgentCapabilityPublicationResult,
  type StageAgentCapabilityRequest } from '../../shared/api/agentCapabilityPublicationApi';
import { DetailDrawer } from '../../shared/design/DetailDrawer';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { JsonObjectEditor, type JsonObjectEditorHandle } from '../../shared/ui/JsonEditor/JsonObjectEditor';
import { useAuth } from '../auth/AuthProvider';
import { MetadataVersionsAction } from '../metadata-change/MetadataVersionsAction';
import { parseBudgetInput, positiveIntegerBudgetRule, textBudgetRule } from './agentBudgetFormRules';
import { approvalModeLabels, classificationLabels, enumOptions, riskLabels } from './agentEnumLabels';

type Values = Pick<StageAgentCapabilityRequest, 'code' | 'name' | 'version'> & Omit<StageAgentCapabilityRequest['specification'],
  'inputSchema' | 'outputSchema' | 'retryPolicyPayload' | 'costModelPayload'>;
const objectSchema = { type: 'object' };
const emptyObject = {};
const targetLabels: Record<AgentCapabilityExecutionTarget, string> = {
  LOCAL_TRUSTED: '本地已注册处理器', MCP: 'MCP', MANAGED_FUNCTION: '托管函数', SANDBOX: 'Sandbox', WORKFLOW: '工作流'
};

export function CapabilityStageDrawer({ open, metadataScope, capabilities, onClose, onUpdated }: {
  open: boolean; metadataScope: AgentMetadataScope; capabilities: AgentCapability[];
  onClose: () => void; onUpdated: () => void | Promise<void>;
}) {
  const auth = useAuth();
  const [form] = Form.useForm<Values>();
  const [targets, setTargets] = useState<AgentCapabilityExecutionTarget[]>([]);
  const [loading, setLoading] = useState(false);
  const [catalogError, setCatalogError] = useState<string>();
  const [result, setResult] = useState<AgentCapabilityPublicationResult>();
  const input = useRef<JsonObjectEditorHandle>(null);
  const output = useRef<JsonObjectEditorHandle>(null);
  const retry = useRef<JsonObjectEditorHandle>(null);
  const cost = useRef<JsonObjectEditorHandle>(null);
  const requests = useRequestEpoch();
  const editor = useEditorInteraction({ open, identity: metadataScope, onClose });
  const permissions = Array.from(new Set([...auth.permissionsSet, ...capabilities.flatMap(item => item.requiredPermissions)]))
    .filter(code => !code.includes('*')).sort();
  const compensation = capabilities.filter(item => item.status === 'ACTIVE' && (item.metadataScope === metadataScope || item.metadataScope === 'APP'));
  const loadTargets = useCallback(async () => {
    const current = requests.begin('targets'); setLoading(true); setCatalogError(undefined); setTargets([]);
    try {
      const next = await listAgentCapabilityPublicationTargets();
      if (!current()) return;
      setTargets(next);
      if (next.length === 1) form.setFieldValue('executionTarget', next[0]);
    } catch (error) { if (current()) setCatalogError(error instanceof Error ? error.message : '执行目标目录加载失败'); }
    finally { if (current()) setLoading(false); }
  }, [form, requests]);
  useEffect(() => {
    setResult(undefined);
    if (open) { form.resetFields(); void loadTargets(); }
    return () => { requests.invalidate('targets'); };
  }, [open, metadataScope, form, loadTargets, requests]);

  async function submit() {
    if (loading || catalogError || !targets.length || result) return;
    await editor.submit(async current => {
      const values = await form.validateFields();
      if (!targets.includes(values.executionTarget)) throw new Error('请选择目录中的可用执行目标');
      try {
        const next = await stageAgentCapability({ metadataScope, code: values.code.trim(), name: values.name.trim(), version: values.version,
          specification: { executionTarget: values.executionTarget, dataClassification: values.dataClassification,
            requiredPermissions: values.requiredPermissions, allowedPrincipalTypes: values.allowedPrincipalTypes,
            allowedAuthenticationMethods: values.allowedAuthenticationMethods, audiences: [...new Set(values.audiences.map(value => value.trim()))],
            riskLevel: values.riskLevel, minimumApprovalMode: values.minimumApprovalMode, idempotencyMode: values.idempotencyMode,
            timeoutMillis: values.timeoutMillis, maxInputBytes: values.maxInputBytes, maxOutputBytes: values.maxOutputBytes,
            compensationCapabilityVersionId: values.compensationCapabilityVersionId,
            inputSchema: input.current!.validate(), outputSchema: output.current!.validate(),
            retryPolicyPayload: retry.current!.validate(), costModelPayload: cost.current!.validate() } });
        if (current()) { setResult(next); editor.markClean(); }
      } catch (error) { if (current()) editor.setError(error instanceof Error ? error.message : '暂存失败，输入已保留'); }
    }, form);
  }
  return <DetailDrawer open={open} title={`暂存能力版本 · ${metadataScope === 'APP' ? 'App 共享' : '当前租户'}`} width={850}
    onClose={() => void editor.close()} destroyOnHidden maskClosable={!editor.pending} keyboard={!editor.pending} closable={!editor.pending}>
    <Space direction="vertical" style={{ width: '100%' }}>
      <Alert type="info" showIcon message="仅可暂存服务端已注册处理器支持的能力。MCP 工具请使用连接发现中的专用暂存入口。暂存完成后，从版本历史单独发布。" />
      {editor.error && <Alert type="error" showIcon message={editor.error} />}
      {result ? <>
        <Alert type="success" showIcon message={`已暂存 ${result.capabilityCode} v${result.capabilityVersion}，尚未发布`}
          description={`版本 ID：${result.versionId}`} />
        <MetadataVersionsAction identity={{ scope: result.metadataScope, resourceType: 'AGENT_CAPABILITY', resourceKey: result.capabilityCode }}
          label="查看并发布暂存版本" onPublished={() => void onUpdated()} />
      </> : <>
        {catalogError && <Alert type="error" message={catalogError} action={<Button onClick={() => void loadTargets()}>重试执行目标</Button>} />}
        {!loading && !catalogError && !targets.length && <Alert type="warning" message="尚未注册可暂存的执行处理器，请先配置服务端扩展。" />}
        <Form form={form} layout="vertical" onValuesChange={editor.markDirty} disabled={editor.pending}
          initialValues={{ version: 1, dataClassification: 'INTERNAL', requiredPermissions: [], allowedPrincipalTypes: ['SYS_USER'],
            allowedAuthenticationMethods: ['BEARER'], audiences: ['agent-runtime'], riskLevel: 'READ_ONLY', minimumApprovalMode: 'NONE',
            idempotencyMode: 'IDEMPOTENT', timeoutMillis: '30000', maxInputBytes: '1048576', maxOutputBytes: '1048576' }}>
          <Typography.Title level={5}>能力标识</Typography.Title>
          <Form.Item name="code" label="能力编码" extra="填写服务端处理器已注册支持的稳定编码" rules={[{ required: true }, { pattern: /^[A-Za-z][A-Za-z0-9._-]{0,139}$/, message: '编码须以字母开头，仅含字母、数字、点、横线或下划线' }]}><Input /></Form.Item>
          <Form.Item name="name" label="能力名称" rules={[{ required: true, whitespace: true, max: 200 }]}><Input /></Form.Item>
          <Form.Item name="version" label="能力版本" rules={[positiveIntegerBudgetRule]}>
            <InputNumber min={1} changeOnBlur={false} onInput={value => form.setFields([{ name: 'version', value: parseBudgetInput(value) }])} />
          </Form.Item>
          <Form.Item name="executionTarget" label="执行目标" rules={[{ required: true }]}><Select loading={loading}
            disabled={loading || Boolean(catalogError) || editor.pending} options={targets.map(value => ({ value, label: targetLabels[value] }))} /></Form.Item>
          <Divider />
          <Typography.Title level={5}>输入与输出</Typography.Title>
          <Typography.Text>输入 JSON Schema</Typography.Text>
          <JsonObjectEditor ref={input} value={objectSchema} ariaLabelPrefix="能力输入Schema" onEdit={editor.markDirty} disabled={editor.pending} />
          <Typography.Text>输出 JSON Schema</Typography.Text>
          <JsonObjectEditor ref={output} value={objectSchema} ariaLabelPrefix="能力输出Schema" onEdit={editor.markDirty} disabled={editor.pending} />
          <Divider />
          <Typography.Title level={5}>权限与治理</Typography.Title>
          <Form.Item name="dataClassification" label="数据分级" rules={[{ required: true }]}><Select options={enumOptions(classificationLabels)} /></Form.Item>
          <Form.Item name="requiredPermissions" label="所需权限" extra="从当前授权与已注册能力的权限目录选择"
            rules={[{ required: true, type: 'array', min: 1, message: '请至少选择一项所需权限' }]}>
            <Select mode="multiple" showSearch options={permissions.map(value => ({ value, label: value }))} />
          </Form.Item>
          <Form.Item name="allowedPrincipalTypes" label="允许主体" rules={[{ required: true, type: 'array', min: 1 }]}><Select mode="multiple" options={['SYS_USER', 'CUSTOMER', 'GRANT', 'ANONYMOUS', 'SYSTEM'].map(value => ({ value, label: value }))} /></Form.Item>
          <Form.Item name="allowedAuthenticationMethods" label="允许认证方式" rules={[{ required: true, type: 'array', min: 1 }]}><Select mode="multiple" options={['BEARER', 'API_KEY'].map(value => ({ value, label: value }))} /></Form.Item>
          <Form.Item name="audiences" label="受众" rules={[{ required: true, type: 'array', min: 1, message: '请至少填写一个受众' },
            { type: 'array', defaultField: { type: 'string', whitespace: true, message: '受众不能只包含空白字符' } }]}><Select mode="tags" /></Form.Item>
          <Form.Item name="riskLevel" label="风险级别" rules={[{ required: true }]}><Select options={enumOptions(riskLabels)} /></Form.Item>
          <Form.Item name="minimumApprovalMode" label="最低审批要求" rules={[{ required: true }]}><Select options={enumOptions(approvalModeLabels)} /></Form.Item>
          <Form.Item name="idempotencyMode" label="幂等要求" rules={[{ required: true }]}><Select options={['IDEMPOTENT', 'IDEMPOTENCY_KEY_REQUIRED', 'NON_IDEMPOTENT'].map(value => ({ value, label: value }))} /></Form.Item>
          <Form.Item name="compensationCapabilityVersionId" label="补偿能力版本"><Select allowClear showSearch optionFilterProp="label"
            options={compensation.map(item => ({ value: item.capabilityVersionId, label: `${item.capabilityCode} v${item.capabilityVersion} · ${item.metadataScope}` }))} /></Form.Item>
          <Divider />
          <Typography.Title level={5}>执行限制</Typography.Title>
          <Form.Item name="timeoutMillis" label="超时（毫秒）" rules={[textBudgetRule]} normalize={normalizeTextBudget}><Input inputMode="numeric" /></Form.Item>
          <Form.Item name="maxInputBytes" label="最大输入（字节）" rules={[textBudgetRule]} normalize={normalizeTextBudget}><Input inputMode="numeric" /></Form.Item>
          <Form.Item name="maxOutputBytes" label="最大输出（字节）" rules={[textBudgetRule]} normalize={normalizeTextBudget}><Input inputMode="numeric" /></Form.Item>
          <Typography.Text>重试策略</Typography.Text><JsonObjectEditor ref={retry} value={emptyObject} ariaLabelPrefix="能力重试策略" onEdit={editor.markDirty} disabled={editor.pending} />
          <Typography.Text>计费配置</Typography.Text><JsonObjectEditor ref={cost} value={emptyObject} ariaLabelPrefix="能力计费配置" onEdit={editor.markDirty} disabled={editor.pending} />
        </Form>
        <Button type="primary" onClick={() => void submit()} loading={editor.pending}
          disabled={loading || Boolean(catalogError) || !targets.length}>暂存版本</Button>
      </>}
    </Space>
  </DetailDrawer>;
}
