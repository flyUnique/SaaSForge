import { Button, Checkbox, Select } from 'antd';
import { useWorkflowFieldDraft } from './WorkflowFieldDraftContext';
import { workflowDesignerReason } from './workflowDesignerReason';
import { useState } from 'react';
import type { WorkflowGraphEdge } from '../../entities/workflow/types';
import type {
  WorkflowDesignerEdgeContract,
  WorkflowDesignerField
} from '../../entities/workflow/designerAnalysisTypes';
import { InspectorSection, JsonObjectField } from './inspectors/WorkflowInspectorFields';
import { hasOwnBinding, mappingEntry } from './workflowDataBinding';
import './WorkflowDataEditors.css';

type Props = {
  edge: WorkflowGraphEdge;
  nodes: Array<{
    nodeKey: string;
    nodeName: string;
    ports: Array<{ portKey: string; label: string }>;
  }>;
  contract?: WorkflowDesignerEdgeContract;
  editable: boolean;
  onChange: (patch: Partial<WorkflowGraphEdge>) => void;
  onFocusNode?: (nodeKey: string) => void;
};
export function WorkflowEdgeInspector({
  edge,
  nodes,
  contract,
  editable,
  onChange,
  onFocusNode
}: Props) {
  const pending = useWorkflowFieldDraft('inputMapping.new');
  const restored = pending.draft ? JSON.parse(pending.draft.raw) as { target: string; source: string } : undefined;
  const [adding, setAdding] = useState(Boolean(restored));
  const [target, setTarget] = useState(restored?.target ?? '');
  const [source, setSource] = useState(restored?.source ?? '');
  function editMapping(nextTarget: string, nextSource: string) {
    setTarget(nextTarget); setSource(nextSource);
    pending.setDraft({ raw: JSON.stringify({ target: nextTarget, source: nextSource }), error: '字段映射尚未确认' });
  }
  const from = nodes.find((node) => node.nodeKey === edge.sourceNodeKey);
  const to = nodes.find((node) => node.nodeKey === edge.targetNodeKey);
  const unknown = Object.keys(edge.inputMapping).filter(
    (path) => !mappingEntry(edge.inputMapping[path])
  );
  const targetField = contract?.targetFields.find((field) => field.path === target);
  function setEntry(path: string, next: unknown) {
    const inputMapping = { ...edge.inputMapping };
    if (next === undefined) delete inputMapping[path];
    else inputMapping[path] = next;
    onChange({ inputMapping });
  }
  return (
    <div className="workflow-edge-inspector">
      <div className="workflow-edge-inspector__route">
        <Button data-workflow-field="sourceNodeKey" onClick={() => onFocusNode?.(edge.sourceNodeKey)}>
          {from?.nodeName || edge.sourceNodeKey}
        </Button>
        <span>→</span>
        <Button data-workflow-field="targetNodeKey" onClick={() => onFocusNode?.(edge.targetNodeKey)}>
          {to?.nodeName || edge.targetNodeKey}
        </Button>
      </div>
      <small>
        路径：
        {from?.ports.find((port) => port.portKey === edge.sourcePort)?.label || edge.sourcePort}
      </small>
      {!contract ? (
        <p className="workflow-data-editor__notice">正在获取字段契约，已有映射仍已保留。</p>
      ) : !contract.runtimeAvailable || !contract.available ? (
        <p className="workflow-data-editor__notice">
          {workflowDesignerReason(contract.unavailableReason) ||
            '该映射尚不可用于运行，检查通过前无法发布。'}
        </p>
      ) : null}
      <InspectorSection title="字段传递" fieldPath="inputMapping">
        {Object.keys(edge.inputMapping).length === 0 ? (
          <p className="workflow-data-editor__notice">
            当前完整传递来源节点输出。配置映射后，只传递明确选择的字段。
          </p>
        ) : null}
        {Object.entries(edge.inputMapping).map(([path, raw]) => {
          const entry = mappingEntry(raw);
          if (!entry) return null;
          const field = contract?.targetFields.find((candidate) => candidate.path === path);
          return (
            <div
              key={path}
              className="workflow-edge-inspector__mapping"
              data-workflow-field={`inputMapping.${path}`}
            >
              <strong>
                {field?.label || path} ← {entry.source.replace(/^\$\.?/, '') || '全部输出'}
              </strong>
              <div className="workflow-edge-inspector__field">
                来源字段
                <Select aria-label={`${path}来源字段`} value={entry.source} disabled={!editable || !contract?.available}
                  style={{ width: '100%' }} showSearch optionFilterProp="label" placeholder="请选择来源字段" notFoundContent="暂无来源字段"
                  options={[
                    ...(!contract?.sourceFields.some(candidate => `$.${candidate.path}` === entry.source) ? [{ value: entry.source, label: `${entry.source} · 请检查来源`, disabled: true }] : []),
                    ...(contract?.sourceFields.map(candidate => ({ value: `$.${candidate.path}`, label: `${candidate.label || candidate.path}${!mappingCompatible(field, candidate) ? ' · 类型或空值约束不匹配' : ''}`, disabled: !mappingCompatible(field, candidate) })) ?? [])
                  ]} onChange={source => setEntry(path, { ...entry, source })} />
              </div>
              <Checkbox aria-label={`${path}来源缺失时阻止执行`} checked={entry.required} disabled={!editable}
                onChange={event => setEntry(path, { ...entry, required: event.target.checked })}>来源缺失时阻止执行</Checkbox>
              {editable ? (
                <Button onClick={() => setEntry(path, undefined)}>
                  删除映射 {path}
                </Button>
              ) : null}
            </div>
          );
        })}
        {unknown.length ? (
          <p className="workflow-data-editor__notice">
            存在无法解析的映射：{unknown.join('、')}。请在高级配置中检查。
          </p>
        ) : null}
        {editable && contract?.available ? (
          <Button onClick={() => { setAdding(true); editMapping(target, source); }}>
            添加字段映射
          </Button>
        ) : null}
        {adding ? (
          <div className="workflow-edge-inspector__mapping" data-workflow-field="inputMapping.new">
            <div className="workflow-edge-inspector__field">
              目标字段
              <Select aria-label="新映射目标字段" aria-invalid={!target} value={target || undefined} disabled={!editable} style={{ width: '100%' }}
                showSearch optionFilterProp="label" placeholder="请选择目标" notFoundContent="暂无可映射目标字段"
                options={contract?.targetFields.filter(field => !hasOwnBinding(edge.inputMapping, field.path)).map(field => ({ value: field.path, label: field.label || field.path }))}
                onChange={next => editMapping(next, '')} />
            </div>
            <div className="workflow-edge-inspector__field">
              来源字段
              <Select aria-label="新映射来源字段" aria-invalid={Boolean(target) && !source} value={source || undefined} disabled={!editable} style={{ width: '100%' }}
                showSearch optionFilterProp="label" placeholder="请选择来源" notFoundContent="暂无来源字段"
                options={contract?.sourceFields.map(field => ({ value: `$.${field.path}`, disabled: !mappingCompatible(targetField, field), label: `${field.label || field.path}${!mappingCompatible(targetField, field) ? ' · 类型或空值约束不匹配' : ''}` }))}
                onChange={next => editMapping(target, next)} />
            </div>
            <Button
              disabled={
                !editable ||
                !target ||
                !source ||
                !mappingCompatible(
                  targetField,
                  contract?.sourceFields.find((field) => `$.${field.path}` === source)
                )
              }
              onClick={() => {
                setEntry(target, { source, required: true });
                pending.setDraft(undefined);
                setAdding(false);
                setTarget('');
                setSource('');
              }}
            >
              确认字段映射
            </Button>
            <Button
              onClick={() => {
                pending.setDraft(undefined);
                setAdding(false);
                setTarget('');
                setSource('');
              }}
            >
              取消
            </Button>
          </div>
        ) : null}
      </InspectorSection>
      <details>
        <summary>高级配置</summary>
        <small>连线标识：{edge.edgeKey}</small>
        <JsonObjectField
          label="输入映射 JSON"
          value={edge.inputMapping}
          disabled={!editable}
          onChange={(inputMapping) => onChange({ inputMapping })}
        />
      </details>
    </div>
  );
}
function mappingCompatible(
  target: WorkflowDesignerField | undefined,
  source: WorkflowDesignerField | undefined
) {
  return Boolean(
    target &&
      source &&
      target.type === source.type &&
      (target.type !== 'LIST' || target.elementType === source.elementType) &&
      (target.nullable || (!source.nullable && source.required))
  );
}
