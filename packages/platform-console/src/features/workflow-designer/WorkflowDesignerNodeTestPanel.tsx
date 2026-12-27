import { JsonValueEditor } from '../../shared/ui/JsonEditor/JsonValueEditor';
import type { JsonEntry } from '../../shared/ui/JsonEditor/jsonObjectEditorModel';
import { workflowDesignerReason } from './workflowDesignerReason';
import { Alert, Button, Input, Select, Space, Tag, Typography } from 'antd';
import { useEffect, useMemo, useRef, useState } from 'react';

import type { WorkflowDesignerAnalysis, WorkflowDesignerNodeTestRequest, WorkflowDesignerNodeTestResult, WorkflowDesignerTestMode } from '../../entities/workflow/designerAnalysisTypes';
import { getWorkflowDesignerNodeTest, testWorkflowDesignerNode } from '../../shared/api/workflowDesignerAnalysisApi';
import { useAuth } from '../auth/AuthProvider';
import { usePermission } from '../permissions/usePermission';
import type { WorkflowDesignerDocument, WorkflowDesignerSelection } from './workflowDesignerModel';
import { toTemplateDraft } from './workflowGraphMapper';
import { parseWorkflowSampleInput, workflowSampleFingerprint, workflowSampleIdempotencyKey, workflowSampleRequest } from './workflowDesignerSampleState';
import './WorkflowDesignerNodeTestPanel.css';

export type WorkflowDesignerNodeTestPanelProps = {
  document: WorkflowDesignerDocument;
  selection: WorkflowDesignerSelection;
  analysis?: WorkflowDesignerAnalysis;
  onFocusNode?: (nodeKey: string) => void;
};

const modeLabels: Record<WorkflowDesignerTestMode, string> = {
  CONDITION: '判断规则测试', ARGUMENTS: '参数解析样例', MAPPING: '映射样例检查', SAMPLE_OUTPUT: '输出样例预览', TOOL: '只读工具测试'
};
const modeDescriptions: Record<WorkflowDesignerTestMode, string> = {
  CONDITION: '使用与正式运行相同的条件引擎，根据样例输入计算实际选中的分支；不推进真实流程。',
  ARGUMENTS: '样例输入表示当前节点收到的输入数据；结合已配置的固定值与输入引用解析工具参数。不执行节点能力，也不运行上游步骤。',
  MAPPING: '仅检查所选连线的映射样例；不执行节点能力，也不运行上游步骤。样例输入表示来源端口的输出。',
  SAMPLE_OUTPUT: '仅预览你提供的输出样例；不校验真实输出契约，不执行节点能力，也不运行上游步骤，不提交表单或审批。',
  TOOL: '仅测试服务端明确允许的当前只读工具；不运行上游步骤，不推进真实工作流实例。'
};

type TestAttempt = {
  generation: number;
  fingerprint: string;
  request: WorkflowDesignerNodeTestRequest;
  templateId: string;
  authoringDigest: string;
  phase: 'SUBMITTING' | 'POLLING' | 'REQUEST_ERROR' | 'POLL_ERROR' | 'DONE';
  jobId?: string;
};
type SampleResult = { attempt: TestAttempt; result: WorkflowDesignerNodeTestResult };

export function WorkflowDesignerNodeTestPanel(props: WorkflowDesignerNodeTestPanelProps) {
  const auth = useAuth();
  const canEdit = usePermission(['workflow:template:edit']);
  if (!canEdit) return <Typography.Text type="secondary">无样例检查权限，需要工作流模板编辑权限</Typography.Text>;
  if (auth.isInitializing || auth.isSwitchingTenant) return <Typography.Text type="secondary">会话切换中，样例检查已暂停</Typography.Text>;
  const sessionKey = JSON.stringify([auth.sessionVersion, auth.me?.app?.appId, auth.me?.tenant.tenantId, auth.me?.principal.principalId]);
  return <NodeTestSession key={sessionKey} {...props} />;
}

function NodeTestSession({ document, selection, analysis, onFocusNode }: WorkflowDesignerNodeTestPanelProps) {
  const [input, setInput] = useState('{}');
  const [structuredDraft, setStructuredDraft] = useState<JsonEntry>();
  const [structuredError, setStructuredError] = useState<string>();
  const [selectedMode, setSelectedMode] = useState<WorkflowDesignerTestMode>();
  const [attempt, setAttempt] = useState<TestAttempt>();
  const [lastResult, setLastResult] = useState<SampleResult>();
  const activeRef = useRef<TestAttempt>();
  const retainedRequestRef = useRef<{ fingerprint: string; request: WorkflowDesignerNodeTestRequest }>();
  const generationRef = useRef(0);
  const mountedRef = useRef(true);
  const timerRef = useRef<ReturnType<typeof setTimeout>>();
  const draftFingerprint = useMemo(() => {
    const draft = toTemplateDraft(document);
    return workflowSampleFingerprint({
      flowCode: document.flowCode, version: document.version,
      draft: { ...draft, graphDefinition: { ...draft.graphDefinition, designerPayload: {} } }
    });
  }, [document]);
  const analysisBindingRef = useRef({ analysis, draftFingerprint });
  if (analysisBindingRef.current.analysis !== analysis) analysisBindingRef.current = { analysis, draftFingerprint };
  const currentAnalysis = analysis?.flowCode === document.flowCode && analysis.version === document.version
    && analysisBindingRef.current.draftFingerprint === draftFingerprint ? analysis : undefined;
  const selectedContract = selection.type === 'node'
    ? currentAnalysis?.nodes.find(node => node.nodeKey === selection.nodeKey)
    : selection.type === 'edge' ? currentAnalysis?.edges.find(edge => edge.edgeKey === selection.edgeKey) : undefined;
  const endPreview = selection.type === 'node' && document.nodes.some(node => node.nodeKey === selection.nodeKey && node.nodeType === 'END');
  const modes = selectedContract?.testModes ?? [];
  const mode = selectedMode && modes.includes(selectedMode) ? selectedMode : modes[0];
  const parsedInput = useMemo(() => parseWorkflowSampleInput(input), [input]);
  const currentRequest = mode && !structuredError && parsedInput.value ? workflowSampleRequest(document, selection, mode, parsedInput.value) : undefined;
  const currentFingerprint = currentRequest ? workflowSampleFingerprint({ draftFingerprint, selection, mode, sampleInput: parsedInput.value }) : undefined;
  const sameAttempt = attempt?.fingerprint === currentFingerprint;
  const busy = sameAttempt && (attempt?.phase === 'SUBMITTING' || attempt?.phase === 'POLLING' || attempt?.phase === 'POLL_ERROR');
  const staleResult = Boolean(lastResult && lastResult.attempt.fingerprint !== currentFingerprint);
  const selectionLabel = selection.type === 'node' ? `节点 ${selection.nodeKey}` : selection.type === 'edge' ? `连线 ${selection.edgeKey}` : '未选择节点或连线';
  const unsupportedReason = selection.type === 'none' ? '选择一个节点或连线查看服务端支持的样例检查方式'
    : !currentAnalysis ? '等待当前草稿的服务端分析后再检查样例'
      : workflowDesignerReason(selectedContract?.unavailableReason) ?? '服务端暂未提供该节点或连线的样例检查能力';

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      generationRef.current += 1;
      clearTimeout(timerRef.current);
    };
  }, []);

  function isCurrent(candidate: TestAttempt) {
    return mountedRef.current && generationRef.current === candidate.generation;
  }
  function updateAttempt(next: TestAttempt) {
    activeRef.current = next;
    setAttempt(next);
  }
  function acceptResult(candidate: TestAttempt, result: WorkflowDesignerNodeTestResult) {
    if (!isCurrent(candidate)) return;
    if (result.mode !== candidate.request.mode || result.nodeKey !== candidate.request.nodeKey || result.edgeKey !== candidate.request.edgeKey
      || result.templateId !== candidate.templateId || result.authoringDigest !== candidate.authoringDigest
      || (candidate.jobId && result.jobId !== candidate.jobId)) {
      throw new Error('Sample result belongs to another draft or target');
    }
    if (result.status === 'QUEUED' && !result.jobId) throw new Error('Queued sample has no job reference');
    const next: TestAttempt = { ...candidate, phase: result.status === 'QUEUED' ? 'POLLING' : 'DONE', jobId: result.jobId ?? candidate.jobId };
    updateAttempt(next);
    setLastResult({ attempt: next, result });
    if (result.status === 'QUEUED' && result.jobId) {
      timerRef.current = setTimeout(() => { void pollResult(next); }, 1500);
    }
  }
  async function pollResult(candidate: TestAttempt) {
    if (!candidate.jobId || !isCurrent(candidate)) return;
    updateAttempt({ ...candidate, phase: 'POLLING' });
    try {
      const result = await getWorkflowDesignerNodeTest(candidate.jobId);
      acceptResult(candidate, result);
    } catch {
      if (isCurrent(candidate)) updateAttempt({ ...candidate, phase: 'POLL_ERROR' });
    }
  }
  async function runSample() {
    if (!currentRequest || !currentFingerprint || !currentAnalysis || !modes.includes(currentRequest.mode)) return;
    const active = activeRef.current;
    if (active?.fingerprint === currentFingerprint && ['SUBMITTING', 'POLLING', 'POLL_ERROR'].includes(active.phase)) return;
    clearTimeout(timerRef.current);
    if (retainedRequestRef.current?.fingerprint !== currentFingerprint) retainedRequestRef.current = {
      fingerprint: currentFingerprint, request: { ...currentRequest, idempotencyKey: workflowSampleIdempotencyKey() }
    };
    const next: TestAttempt = {
      generation: ++generationRef.current, fingerprint: currentFingerprint, request: retainedRequestRef.current.request,
      templateId: currentAnalysis.templateId, authoringDigest: currentAnalysis.authoringDigest, phase: 'SUBMITTING'
    };
    updateAttempt(next);
    try {
      const result = await testWorkflowDesignerNode(next.request);
      acceptResult(next, result);
    } catch {
      if (isCurrent(next)) updateAttempt({ ...next, phase: 'REQUEST_ERROR' });
    }
  }

  return <section className="workflow-node-test-panel" aria-label="受控样例检查">
    <div className="workflow-node-test-heading">
      <Typography.Text strong>受控样例检查</Typography.Text>
      <Tag>{selectionLabel}</Tag>
      <Typography.Text type="secondary">样例结果不会写入节点配置或运行实例</Typography.Text>
    </div>
    {!modes.length ? <Alert showIcon type="info" message={unsupportedReason} /> : null}
    {modes.length && mode ? <>
      <div className="workflow-node-test-mode"><span>样例检查方式</span>
        <Select aria-label="样例检查方式" value={mode} onChange={setSelectedMode} style={{ width: '100%' }}
          placeholder="请选择样例检查方式" notFoundContent="暂无可用检查方式" options={modes.map(value => ({ value, label: modeLabels[value] }))} />
      </div>
      <Alert showIcon type={mode === 'TOOL' ? 'warning' : 'info'} message={mode === 'SAMPLE_OUTPUT' && endPreview ? '按结束字段配置计算样例输入，检查字段引用、类型和空值；不会创建或推进流程实例。' : modeDescriptions[mode]} />
    </> : null}
    {!parsedInput.error ? <JsonValueEditor label="样例输入" kind="object" value={parsedInput.value}
      draft={structuredDraft} onChange={(value) => setInput(JSON.stringify(value, null, 2))}
      onDraftChange={(draft, error) => { setStructuredDraft(draft); setStructuredError(error); }} /> : null}
    <details><summary>粘贴样例 JSON</summary>
    <div className="workflow-node-test-input"><span>样例输入 JSON</span>
      <Input.TextArea aria-label="样例输入 JSON" value={input} autoSize={{ minRows: 4, maxRows: 12 }} onChange={event => { setInput(event.target.value); setStructuredDraft(undefined); setStructuredError(undefined); }} spellCheck={false} />
    </div>
    </details>
    {parsedInput.error ? <Alert showIcon type="error" message={parsedInput.error} /> : null}
    {modes.length ? <Space wrap>
      <Button type="primary" disabled={Boolean(busy || parsedInput.error || structuredError)} onClick={() => { void runSample(); }}>检查样例</Button>
      <Typography.Text type="secondary">使用点击时的草稿与输入快照；不运行上游节点</Typography.Text>
    </Space> : null}
    {attempt?.phase === 'SUBMITTING' ? <Typography.Text role="status">正在检查样例：{attempt.request.nodeKey ?? attempt.request.edgeKey}</Typography.Text> : null}
    {attempt?.phase === 'POLLING' ? <Typography.Text role="status">样例任务等待完成 · {attempt.jobId}</Typography.Text> : null}
    {attempt?.phase === 'REQUEST_ERROR' ? <Alert showIcon type="error" message="请求结果暂时未知；输入已保留。使用相同样例重试会复用原请求标识。" /> : null}
    {attempt?.phase === 'POLL_ERROR' ? <Alert showIcon type="error" message={`样例任务 ${attempt.jobId} 查询失败；可继续查询原任务，不重复执行`} action={
      <Button size="small" onClick={() => { const active = activeRef.current; if (active?.phase === 'POLL_ERROR') void pollResult(active); }}>重试查询</Button>
    } /> : null}
    {lastResult ? <div className="workflow-node-test-result">
      <Alert showIcon type={staleResult ? 'warning' : lastResult.result.status === 'SUCCEEDED' && lastResult.result.mode !== 'SAMPLE_OUTPUT' ? 'success' : lastResult.result.status === 'FAILED' ? 'error' : 'info'}
        message={staleResult ? '旧样例结果：当前草稿、选择或输入已变化，不能作为当前样例通过依据'
          : lastResult.result.status === 'SUCCEEDED' ? (lastResult.result.mode === 'SAMPLE_OUTPUT' ? (endPreview ? '结束输出计算完成' : '当前输出样例已预览；未执行能力，也未验证真实输出契约') : '当前样例检查通过')
            : lastResult.result.status === 'QUEUED' ? '当前样例尚未完成'
              : lastResult.result.status === 'UNSUPPORTED' ? '服务端不支持本次样例检查' : '当前样例检查未通过'} />
      <Typography.Text strong>样例快照：{lastResult.attempt.request.flowCode} · v{lastResult.attempt.request.version} · {lastResult.attempt.request.nodeKey ?? lastResult.attempt.request.edgeKey} · {modeLabels[lastResult.result.mode]}</Typography.Text>
      {lastResult.result.unavailableReason ? <Typography.Text type="warning">{workflowDesignerReason(lastResult.result.unavailableReason)}</Typography.Text> : null}
      {lastResult.result.selectedPorts.length ? <Typography.Text>样例选中端口：{lastResult.result.selectedPorts.join('、')}</Typography.Text> : null}
      <div className="workflow-node-test-result-grid">
        <div><Typography.Text strong>本次提交的样例输入</Typography.Text><pre>{JSON.stringify(lastResult.attempt.request.sampleInput, null, 2)}</pre></div>
        <div><Typography.Text strong>样例输出</Typography.Text><pre>{JSON.stringify(lastResult.result.output, null, 2)}</pre></div>
      </div>
      {lastResult.result.diagnostics.map((diagnostic, index) => <div key={`${diagnostic.code}-${index}`}>
        <Typography.Text type="danger">{diagnostic.message}{diagnostic.field ? `（${diagnostic.field}）` : ''}</Typography.Text>
        {!staleResult && diagnostic.nodeKey && onFocusNode ? <Button type="link" size="small" onClick={() => { if (diagnostic.nodeKey) onFocusNode(diagnostic.nodeKey); }}>定位节点</Button> : null}
      </div>)}
      <details><summary>查看本次冻结的草稿</summary><pre>{JSON.stringify(lastResult.attempt.request.draft, null, 2)}</pre></details>
    </div> : null}
  </section>;
}
