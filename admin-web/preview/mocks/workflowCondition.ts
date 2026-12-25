import type { WorkflowDesignerField as Field } from '../../../packages/platform-console/src/entities/workflow/designerAnalysisTypes';
import type { WorkflowTemplateNode } from '../../../packages/platform-console/src/entities/workflow/types';
import { hasOwnBinding } from '../../../packages/platform-console/src/features/workflow-designer/workflowDataBinding';
import {
  isRecord,
  recordValue
} from '../../../packages/platform-console/src/features/workflow-designer/inspectors/WorkflowInspectorFields';
import { MockFailure, type Fields } from './runtime';
import { checkType, readField, requireSample } from './workflowData';

type Resolve = (field: unknown) => unknown;

// Interpret only the structured rule editor's operations. Never execute author text.
function matches(value: unknown, resolve: Resolve, depth = 0): boolean {
  requireSample(isRecord(value) && depth <= 32, '请检查条件组合');
  const { combinator, conditions, operator } = value;
  if (combinator) {
    requireSample(Array.isArray(conditions) && conditions.length > 0);
    const match = (child: unknown) => matches(child, resolve, depth + 1);
    if (combinator === 'AND') return conditions.every(match);
    if (combinator === 'OR') return conditions.some(match);
    requireSample(combinator === 'NOT' && conditions.length === 1);
    return !match(conditions[0]);
  }
  const left = resolve(value.field);
  if (operator === 'EXISTS') return left !== undefined;
  if (operator === 'NOT_EXISTS') return left === undefined;
  if (operator === 'IS_NULL') return left == null;
  if (operator === 'IS_NOT_NULL') return left != null;
  const right = hasOwnBinding(value, 'valueRef') ? resolve(value.valueRef) : value.value;
  requireSample(left !== undefined && right !== undefined, '请补齐条件引用的输入字段');
  if (operator === 'IN' || operator === 'NOT_IN') {
    requireSample(Array.isArray(right) && right.every((item) => typeof item === typeof left));
    return right.includes(left) === (operator === 'IN');
  }
  requireSample(right === null || typeof left === typeof right, '判断字段和比较值类型不一致');
  if (operator === 'EQUALS') return left === right;
  if (operator === 'NOT_EQUALS') return left !== right;
  if (operator === 'CONTAINS') {
    requireSample(typeof left === 'string' && typeof right === 'string');
    return left.includes(right);
  }
  requireSample(
    (typeof left === 'number' || typeof left === 'string') && (typeof right === 'number' || typeof right === 'string')
  );
  switch (operator) {
    case 'GREATER_THAN':
      return left > right;
    case 'GREATER_THAN_OR_EQUALS':
      return left >= right;
    case 'LESS_THAN':
      return left < right;
    case 'LESS_THAN_OR_EQUALS':
      return left <= right;
    default:
      throw new MockFailure('请检查条件比较方式');
  }
}

export function conditionPorts(
  node: WorkflowTemplateNode,
  input: Fields,
  fields: Field[],
  context: { flowCode: string; version: number; authoringDigest?: string }
) {
  const { rules, mode, defaultPort } = recordValue(node.config.condition);
  requireSample(
    Array.isArray(rules) && rules.length > 0 && (mode === 'EXCLUSIVE' || mode === 'INCLUSIVE'),
    '请配置判断规则'
  );
  const ordered = rules.map(recordValue).sort((a, b) => Number(a.priority) - Number(b.priority));
  const selected = new Set<string>();
  const { flowCode, version, authoringDigest: releaseDigest } = context;
  const workflow = { flowCode, version, nodeKey: node.nodeKey };
  for (const rule of ordered) {
    const { ruleKey, portKey } = rule;
    if (rule.authoringMode !== 'BUILDER')
      throw new MockFailure('本地原型仅支持可视化判断规则', 400, 'WORKFLOW_NATIVE_CONDITION_UNAVAILABLE');
    requireSample(typeof portKey === 'string' && portKey);
    const resolve = (path: unknown) => {
      requireSample(typeof path === 'string');
      if (!path.startsWith('input.')) {
        const value = readField({ workflow, evaluation: { releaseDigest, ruleKey } }, path);
        requireSample(value !== undefined && !isRecord(value), '条件引用的上下文字段不可用');
        return value;
      }
      const field = fields.find((candidate) => candidate.path === path.slice(6));
      requireSample(field && field.type !== 'OBJECT', '条件引用的输入字段未声明');
      const value = readField(input, field.path);
      if (value === undefined) requireSample(!field.required, '请补齐条件引用的输入字段');
      else checkType(value, field.type, field.elementType, field.nullable);
      return value;
    };
    if (matches(rule.builderDefinition, resolve)) {
      selected.add(portKey);
      if (mode === 'EXCLUSIVE') break;
    }
  }
  if (!selected.size && typeof defaultPort === 'string' && defaultPort) selected.add(defaultPort);
  requireSample(selected.size, '未匹配到有效的分支，请检查默认端口');
  return Array.from(selected);
}
