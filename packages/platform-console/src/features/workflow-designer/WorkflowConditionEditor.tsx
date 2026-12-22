import { Button } from 'antd';
import { useWorkflowDraftActions } from './WorkflowFieldDraftContext';
import type { WorkflowNodeInspectorProps } from './workflowNodeInspectorModel';
import { createNativeCondition, createNativeConditionRule } from './workflowNativeCondition';
import { InspectorSection, JsonObjectField, recordValue, SelectField, TextField, textValue, updateConfigField } from './inspectors/WorkflowInspectorFields';
import { defaultWorkflowValue, WorkflowTypedValueField } from './WorkflowTypedValueField';

const operators = [
  ['EQUALS', '等于'], ['NOT_EQUALS', '不等于'], ['GREATER_THAN', '大于'], ['GREATER_THAN_OR_EQUALS', '大于等于'],
  ['LESS_THAN', '小于'], ['LESS_THAN_OR_EQUALS', '小于等于'], ['CONTAINS', '包含文本'], ['IN', '属于列表'], ['NOT_IN', '不属于列表'],
  ['EXISTS', '存在'], ['NOT_EXISTS', '不存在'], ['IS_NULL', '为空'], ['IS_NOT_NULL', '不为空']
].map(([value, label]) => ({ value, label }));
const unary = new Set(['EXISTS', 'NOT_EXISTS', 'IS_NULL', 'IS_NOT_NULL']);

export function WorkflowConditionEditor({ node, editable, contract, onChange }: WorkflowNodeInspectorProps) {
  const drafts = useWorkflowDraftActions();
  const loop = node.nodeType === 'LOOP';
  const condition = recordValue(node.config.condition);
  const rules = Array.isArray(condition.rules) ? condition.rules.map(recordValue).sort((left, right) => Number(left.priority) - Number(right.priority)) : [];
  const ports = node.ports.filter(port => port.direction === 'output');
  const inputPaths = contract?.inputFields.map(field => `input.${field.path}`) ?? [];
  function update(patch: Record<string, unknown>) {
    const next = { ...condition, ...patch };
    if (Array.isArray(patch.rules)) next.rules = patch.rules.map((rule, index) => ({ ...recordValue(rule), priority: (index + 1) * 10 }));
    onChange(updateConfigField(node, 'condition', next));
  }
  function updateRule(index: number, patch: Record<string, unknown>) { update({ rules: rules.map((rule, current) => current === index ? { ...rule, ...patch } : rule) }); }
  return <InspectorSection title={loop ? '继续循环条件' : '判断配置'} description={loop ? '条件成立进入循环体，不成立走完成分支。' : '按优先级判断规则，没有规则命中时走默认分支。'}>
    {condition.schemaVersion !== 1 ? <Button htmlType="button" disabled={!editable} onClick={() => onChange(updateConfigField(node, 'condition', createNativeCondition(loop)))}>初始化判断规则</Button> : <>
      {!loop ? <SelectField label="匹配方式" value={textValue(condition.mode)} disabled={!editable} options={[{ value: 'EXCLUSIVE', label: '仅执行第一条命中分支' }, { value: 'INCLUSIVE', label: '执行全部命中分支' }]} onChange={mode => update({ mode })} /> : null}
      <SelectField label="默认分支" value={textValue(condition.defaultPort)} disabled={!editable || loop} options={ports.map(port => ({ value: port.portKey, label: port.label }))} onChange={defaultPort => update({ defaultPort })} />
      {rules.map((rule, index) => <fieldset key={textValue(rule.ruleKey)} className="workflow-condition-rule" data-workflow-field={`condition.rules[${index}]`} disabled={!editable}>
        <legend>规则 {index + 1}</legend>
        <SelectField label={`规则 ${index + 1} 输出分支`} value={textValue(rule.portKey)} disabled={!editable || loop} options={ports.filter(port => !loop || port.portKey === 'body').map(port => ({ value: port.portKey, label: port.label }))} onChange={portKey => updateRule(index, { portKey })} />
        {rule.authoringMode === 'BUILDER' ? <Predicate editable={editable} value={recordValue(rule.builderDefinition)} path={`condition.rules[${index}].builderDefinition`} inputs={inputPaths} label={`规则 ${index + 1}`} onChange={builderDefinition => updateRule(index, { builderDefinition })} />
          : <JsonObjectField label={`规则 ${index + 1} 表达式配置`} fieldPath={`condition.rules[${index}]`} value={rule} disabled={!editable} onChange={value => updateRule(index, value)} />}
        <Button htmlType="button" disabled={!editable} onClick={() => { drafts.removeArrayItem('condition.rules', index); update({ rules: rules.filter((_, current) => current !== index) }); }}>移除规则 {index + 1}</Button>
      </fieldset>)}
      <Button htmlType="button" disabled={!editable || rules.length >= 64} onClick={() => {
        let index = 1; while (rules.some(rule => rule.ruleKey === `rule_${index}`)) index++;
        update({ rules: [...rules, createNativeConditionRule(index, loop)] });
      }}>添加判断规则</Button>
      {!rules.length ? <p role="alert">请添加至少一条判断规则。</p> : null}
    </>}
  </InspectorSection>;
}

function Predicate({ value, path, inputs, label, onChange, editable, depth = 0 }: { value: Record<string, unknown>; path: string; inputs: string[]; label: string; depth?: number; editable: boolean; onChange: (value: Record<string, unknown>) => void }) {
  const drafts = useWorkflowDraftActions();
  const kind = textValue(value.combinator) || 'RULE';
  const children = Array.isArray(value.conditions) ? value.conditions.map(recordValue) : [];
  const operator = textValue(value.operator) || 'EQUALS';
  const type = typeof value.value === 'number' ? 'NUMBER' : typeof value.value === 'boolean' ? 'BOOLEAN' : 'STRING';
  return <div className="workflow-condition-predicate" data-workflow-field={path}>
    <SelectField disabled={!editable} label={`${label} 条件组合`} value={kind} options={[{ value: 'RULE', label: '单个条件' }, { value: 'AND', label: '全部满足' }, { value: 'OR', label: '任一满足' }, { value: 'NOT', label: '条件取反' }]} onChange={next => { drafts.clear(path); onChange(next === 'RULE' ? { field: '', operator: 'EQUALS', value: '' } : { combinator: next, conditions: [{ field: '', operator: 'EQUALS', value: '' }] }); }} />
    {kind !== 'RULE' ? <>
      {children.map((child, index) => <div key={index}><Predicate editable={editable} value={child} path={`${path}.conditions[${index}]`} label={`${label}.${index + 1}`} depth={depth + 1} inputs={inputs} onChange={next => onChange({ ...value, conditions: children.map((current, i) => i === index ? next : current) })} />
        {kind !== 'NOT' ? <Button htmlType="button" disabled={!editable} onClick={() => { drafts.removeArrayItem(`${path}.conditions`, index); onChange({ ...value, conditions: children.filter((_, i) => i !== index) }); }}>移除条件 {label}.{index + 1}</Button> : null}</div>)}
      {kind !== 'NOT' ? <Button htmlType="button" disabled={!editable || depth >= 7} onClick={() => onChange({ ...value, conditions: [...children, { field: '', operator: 'EQUALS', value: '' }] })}>添加子条件</Button> : null}
    </> : <>
      <TextField disabled={!editable} label={`${label} 判断字段`} value={textValue(value.field)} list={inputs} placeholder="例如 input.amount" onChange={field => onChange({ ...value, field })} />
      <SelectField disabled={!editable} label={`${label} 比较方式`} value={operator} options={operators} onChange={next => { drafts.clear(`${path}.value`); onChange({ field: value.field, operator: next, ...(unary.has(next) ? {} : ['IN', 'NOT_IN'].includes(next) ? { valueRef: '' } : { value: value.value ?? '' }) }); }} />
      {!unary.has(operator) ? ['IN', 'NOT_IN'].includes(operator) ? <TextField disabled={!editable} label={`${label} 列表字段`} value={textValue(value.valueRef)} list={inputs} onChange={valueRef => onChange({ ...value, valueRef })} /> : <>
        <SelectField disabled={!editable} label={`${label} 比较值类型`} value={type} options={[{ value: 'STRING', label: '文本' }, { value: 'NUMBER', label: '数字' }, { value: 'BOOLEAN', label: '布尔值' }]} onChange={next => { drafts.clear(`${path}.value`); onChange({ ...value, value: defaultWorkflowValue(next) }); }} />
        <WorkflowTypedValueField disabled={!editable} label={`${label} 比较值`} fieldPath={`${path}.value`} type={type} value={value.value} onChange={next => onChange({ ...value, value: next })} />
      </> : null}
    </>}
  </div>;
}
