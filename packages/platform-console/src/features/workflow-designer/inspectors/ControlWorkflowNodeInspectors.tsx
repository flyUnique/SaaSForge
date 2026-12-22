import { useState } from 'react';
import { InstantField } from './InstantField';
import { useWorkflowDraftActions } from '../WorkflowFieldDraftContext';
import { WorkflowConditionEditor } from '../WorkflowConditionEditor';
import type { WorkflowNodeInspectorProps } from '../workflowNodeInspectorModel';
import {
  DynamicPortList,
  type DynamicPortEntry,
  InspectorSection,
  isRecord,
  JsonObjectField,
  numberValue,
  PositiveIntegerField,
  recordValue,
  replaceDynamicOutputPorts,
  SelectField,
  TextAreaField,
  TextField,
  textValue,
  updateConfigField,
  updateNestedConfigField
} from './WorkflowInspectorFields';

export function ConditionWorkflowNodeInspector(props: WorkflowNodeInspectorProps) {
  return <WorkflowConditionEditor {...props} />;
}

export function ForkWorkflowNodeInspector({
  node,
  editable,
  onChange,
  onRemovePort
}: WorkflowNodeInspectorProps) {
  const branches = branchRecords(node.config.branches);
  const entries = branchEntries(branches);
  function updateBranches(nextBranches: Array<Record<string, unknown>>) {
    const nextEntries = nextBranches.map((branch) => ({
      portKey: textValue(branch.portKey),
      label: textValue(branch.label) || textValue(branch.portKey)
    })).filter((entry) => entry.portKey);
    onChange(replaceDynamicOutputPorts(node, nextEntries, { branches: nextBranches }));
  }
  return (
    <InspectorSection title="分支配置" description="所有分支会同时启动；端口 Key 创建后保持稳定。">
      <DynamicPortList
        label="并行分支"
        entries={entries}
        editable={editable}
        addLabel="添加分支"
        onAdd={() => {
          const portKey = nextPortKey(entries.map((entry) => entry.portKey), 'branch');
          updateBranches([...branches, { portKey, label: `分支 ${entries.length + 1}` }]);
        }}
        onRename={(portKey, label) => updateBranches(branches.map((branch) => (
          branch.portKey === portKey ? { ...branch, label } : branch
        )))}
        onRemove={(portKey) => {
          if (onRemovePort) {
            onRemovePort(portKey);
            return;
          }
          updateBranches(branches.filter((branch) => branch.portKey !== portKey));
        }}
      />
    </InspectorSection>
  );
}

export function JoinWorkflowNodeInspector({ node, editable, onChange }: WorkflowNodeInspectorProps) {
  const mode = textValue(node.config.joinMode) || 'ALL';
  return (
    <InspectorSection title="汇聚配置" description="控制多个上游分支何时允许流程继续。">
      <SelectField
        label="汇聚模式"
        value={mode}
        disabled={!editable}
        options={[
          { value: 'ALL', label: '等待全部分支' },
          { value: 'ANY', label: '任一分支完成' },
          { value: 'N_OF', label: '满足指定数量' }
        ]}
        onChange={(value) => onChange(updateConfigField(node, 'joinMode', value))}
      />
      {mode === 'N_OF' ? (
        <PositiveIntegerField
          label="所需分支数"
          value={numberValue(node.config.requiredArrivals)}
          disabled={!editable}
          onChange={(value) => onChange(updateConfigField(node, 'requiredArrivals', value))}
        />
      ) : null}
    </InspectorSection>
  );
}

export function LoopWorkflowNodeInspector({
  node,
  editable,
  catalog,
  contract,
  onChange
}: WorkflowNodeInspectorProps) {
  const outputStrategy = textValue(node.config.outputStrategy) || 'LAST';
  return (
    <>
    <WorkflowConditionEditor node={node} editable={editable} contract={contract} onChange={onChange} />
    <InspectorSection title="循环配置" description="用双重上限防止失控循环，并声明迭代结果聚合方式。">
      <div className="workflow-inspector-grid">
        <PositiveIntegerField
          label="最大迭代次数"
          value={numberValue(node.config.maxIterations)}
          disabled={!editable}
          onChange={(value) => onChange(updateConfigField(node, 'maxIterations', value))}
        />
        <PositiveIntegerField
          label="最大节点执行数"
          value={numberValue(node.config.maxNodeExecutions)}
          disabled={!editable}
          onChange={(value) => onChange(updateConfigField(node, 'maxNodeExecutions', value))}
        />
      </div>
      <DurationField label="最长循环时间" fieldPath="maxElapsedTimeSeconds" value={numberValue(node.config.maxElapsedTimeSeconds)} disabled={!editable} onChange={value => onChange(updateConfigField(node, 'maxElapsedTimeSeconds', value))} />
      <SelectField
        label="输出策略"
        value={outputStrategy}
        disabled={!editable}
        options={[
          { value: 'LAST', label: '最后一次结果' },
          { value: 'COLLECT', label: '保留全部结果' },
          { value: 'REDUCE', label: '使用归并器' }
        ]}
        onChange={(value) => onChange(updateConfigField(node, 'outputStrategy', value))}
      />
      {outputStrategy === 'REDUCE' ? (
        <>
          <TextField
            label="归并器编码"
            value={textValue(node.config.reducerKey)}
            disabled={!editable}
            list={catalog?.loopReducerKeys}
            onChange={(value) => onChange(updateConfigField(node, 'reducerKey', value))}
          />
          <JsonObjectField
            label="归并器配置"
            value={recordValue(node.config.reducerConfig)}
            disabled={!editable}
            onChange={(value) => onChange(updateConfigField(node, 'reducerConfig', value))}
          />
        </>
      ) : null}
    </InspectorSection>
    </>
  );
}

export function WaitWorkflowNodeInspector({ node, editable, onChange, onRemovePort }: WorkflowNodeInspectorProps) {
  const drafts = useWorkflowDraftActions();
  const wait = recordValue(node.config.wait);
  const mode = textValue(wait.mode);
  const change = (patch: Record<string, unknown>) => onChange(updateConfigField(node, 'wait', { ...wait, ...patch }));
  return <InspectorSection title="等待配置" description="到达节点后开始等待，恢复时继续成功分支。">
    <SelectField label="等待方式" value={mode} disabled={!editable} options={[
      { value: 'SIGNAL', label: '外部信号' }, { value: 'DELAY', label: '延迟时长' }, { value: 'UNTIL', label: '指定时间' }
    ]} onChange={next => { drafts.clear('wait'); onChange(updateConfigField(node, 'wait', next === 'SIGNAL'
      ? { mode: next, signalType: '', inputSchema: { type: 'object', properties: {}, additionalProperties: false } }
      : next === 'DELAY' ? { mode: next, delaySeconds: 60 } : { mode: next, until: '' })); }} />
    {mode === 'SIGNAL' ? <>
      <TextField label="信号类型" value={textValue(wait.signalType)} disabled={!editable} onChange={signalType => change({ signalType })} description="运行时会为每个节点生成独立关联标识，并校验接收数据。重复信号不会重复推进流程。" />
      <JsonObjectField label="信号数据结构" fieldPath="wait.inputSchema" value={recordValue(wait.inputSchema)} disabled={!editable} onChange={inputSchema => change({ inputSchema })} description="声明 type、properties、required、additionalProperties 和 items；不支持的规则会阻止发布。" />
      <DurationField label="信号等待期限" fieldPath="wait.timeoutSeconds" value={numberValue(wait.timeoutSeconds)} disabled={!editable} onChange={value => {
        const next = { ...wait }; if (value === undefined) { delete next.timeoutSeconds; delete next.timeoutPort; } else next.timeoutSeconds = value;
        onChange(updateConfigField(node, 'wait', next));
      }} />
      <small>未设置期限时持续等待。</small>
      {numberValue(wait.timeoutSeconds) ? <TimeoutRoutingField node={node} editable={editable} timeoutPort={wait.timeoutPort} onChange={onChange} onRemovePort={onRemovePort} /> : null}
    </> : null}
    {mode === 'DELAY' ? <DurationField label="等待时长" fieldPath="wait.delaySeconds" value={numberValue(wait.delaySeconds)} disabled={!editable} onChange={delaySeconds => change({ delaySeconds })} /> : null}
    {mode === 'UNTIL' ? <InstantField label="恢复时间" fieldPath="wait.until" value={textValue(wait.until)} disabled={!editable} onChange={until => change({ until })} /> : null}
  </InspectorSection>;
}

export function ApprovalWorkflowNodeInspector({ node, editable, onChange, onRemovePort }: WorkflowNodeInspectorProps) {
  const drafts = useWorkflowDraftActions();
  const policy = recordValue(node.config.policy);
  const deadline = recordValue(node.config.deadline);
  const assignees = recordValue(node.config.assigneePolicy);
  const mode = textValue(policy.mode);
  const ids = Array.isArray(assignees.userIds) ? assignees.userIds : [];
  const serializedIds = ids.join('\n');
  const [editedIds, setEditedIds] = useState({ text: serializedIds, serialized: serializedIds });
  const rawIds = editedIds.serialized === serializedIds ? editedIds.text : serializedIds;
  const updateAssignees = (value: string) => {
    const userIds = [...new Set(value.split(/[\s,，]+/).filter(Boolean))];
    setEditedIds({ text: value, serialized: userIds.join('\n') });
    onChange(updateConfigField(node, 'assigneePolicy', { userIds }));
  };
  const explanation = mode === 'ALL_APPROVE' ? '所有人同意才通过，任一人拒绝即拒绝。'
    : mode === 'APPROVE_QUORUM' ? '同意达到指定人数即通过；剩余票数不足以达到目标时立即拒绝。'
    : '首个有效决定即结束审批，同意或拒绝都立即生效。';
  return <InspectorSection title="审批配置" description={explanation}>
    <SelectField label="审批模式" value={mode} disabled={!editable} options={[
      { value: 'FIRST_DECISION', label: '首个决定生效' }, { value: 'ALL_APPROVE', label: '全部同意' }, { value: 'APPROVE_QUORUM', label: '达到同意人数' }
    ]} onChange={next => { drafts.clear('policy'); onChange(updateConfigField(node, 'policy', { mode: next, ...(next === 'APPROVE_QUORUM' ? { requiredApprovals: 1 } : {}) })); }} />
    <TextAreaField label="审批用户 ID" value={rawIds} disabled={!editable} placeholder="每行一个后台用户 ID" description="明确指定审批人；同一用户只计一票，审批开始后名单固定。" onChange={updateAssignees} />
    <small>共 {new Set(ids).size} 位审批人</small>
    {mode === 'APPROVE_QUORUM' ? <PositiveIntegerField label="所需通过数" value={numberValue(policy.requiredApprovals)} disabled={!editable} onChange={value => onChange(updateNestedConfigField(node, 'policy', 'requiredApprovals', value))} /> : null}
    <SelectField label="期限方式" value={textValue(deadline.mode)} disabled={!editable} options={[{ value: 'RELATIVE', label: '进入节点后计时' }, { value: 'ABSOLUTE', label: '固定截止时间' }]} onChange={next => { drafts.clear('deadline'); onChange(updateConfigField(node, 'deadline', next === 'RELATIVE' ? { mode: next, seconds: 86400 } : { mode: next, at: '' })); }} />
    {deadline.mode === 'ABSOLUTE' ? <InstantField label="截止时间" fieldPath="deadline.at" value={textValue(deadline.at)} disabled={!editable} onChange={at => onChange(updateConfigField(node, 'deadline', { mode: 'ABSOLUTE', at }))} />
      : <DurationField label="审批期限" fieldPath="deadline.seconds" value={numberValue(deadline.seconds)} disabled={!editable} onChange={seconds => onChange(updateConfigField(node, 'deadline', { mode: 'RELATIVE', seconds }))} />}
    <TimeoutRoutingField node={node} editable={editable} timeoutPort={node.config.timeoutPort} onChange={onChange} onRemovePort={onRemovePort} />
    <small>请分别连接“通过”和“拒绝”分支。</small>
  </InspectorSection>;
}

function TimeoutRoutingField({ node, editable, timeoutPort, onChange, onRemovePort }: WorkflowNodeInspectorProps & { timeoutPort: unknown }) {
  return <SelectField label="超时处理" value={timeoutPort === 'timeout' ? 'BRANCH' : 'FAIL'} disabled={!editable} options={[{ value: 'FAIL', label: '停止执行并标记失败' }, { value: 'BRANCH', label: '继续超时分支' }]} onChange={value => {
    if (value === 'FAIL' && onRemovePort) { onRemovePort('timeout'); return; }
    const config = { ...node.config };
    const target = node.nodeType === 'WAIT' ? { ...recordValue(config.wait) } : config;
    if (value === 'BRANCH') target.timeoutPort = 'timeout'; else delete target.timeoutPort;
    if (node.nodeType === 'WAIT') config.wait = target;
    const ports = node.ports.filter(port => port.portKey !== 'timeout');
    if (value === 'BRANCH') ports.push({ portKey: 'timeout', label: '超时', direction: 'output' });
    onChange({ config, ports, extension: { ...node.extension, ports } });
  }} />;
}

function branchRecords(value: unknown): Array<Record<string, unknown>> {
  if (!Array.isArray(value)) {
    return [];
  }
  return value.filter(isRecord).map((branch) => ({ ...branch }));
}

function branchEntries(branches: Array<Record<string, unknown>>): DynamicPortEntry[] {
  return branches.flatMap(branch => {
    const portKey = textValue(branch.portKey);
    return portKey ? [{ portKey, label: textValue(branch.label) || portKey }] : [];
  });
}

function nextPortKey(existing: string[], prefix: string): string {
  const values = new Set(existing);
  let sequence = 1;
  while (values.has(`${prefix}-${sequence}`)) {
    sequence += 1;
  }
  return `${prefix}-${sequence}`;
}
import { DurationField } from './DurationField';
