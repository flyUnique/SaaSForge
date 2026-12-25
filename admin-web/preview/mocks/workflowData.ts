import type { WorkflowDesignerField as Field } from '../../../packages/platform-console/src/entities/workflow/designerAnalysisTypes';
import type {
  WorkflowGraphEdge,
  WorkflowTemplateDraftInput
} from '../../../packages/platform-console/src/entities/workflow/types';
import {
  hasOwnBinding,
  mappingEntry
} from '../../../packages/platform-console/src/features/workflow-designer/workflowDataBinding';
import {
  isRecord,
  recordValue
} from '../../../packages/platform-console/src/features/workflow-designer/inspectors/WorkflowInspectorFields';
import { type Fields, MockFailure } from './runtime';

export function requireSample(valid: unknown, message = '样例输入与所选节点或映射的字段定义不匹配'): asserts valid {
  if (!valid) throw new MockFailure(message);
}

function pathParts(path: unknown) {
  // Use the same path and reserved-name checks as the production mapping inspector.
  requireSample(
    typeof path === 'string' && mappingEntry({ source: '$.' + path, required: true }),
    '工作流字段路径无效'
  );
  return path.split('.');
}

export function readField(input: Fields, path: unknown): unknown {
  let value: unknown = input;
  for (const key of pathParts(path)) {
    if (!isRecord(value) || !hasOwnBinding(value, key)) return undefined;
    value = value[key];
  }
  return value;
}

export function checkType(value: unknown, type: unknown, elementType?: unknown, nullable = false) {
  if (value === null && nullable) return;
  if (type === 'LIST') {
    requireSample(Array.isArray(value) && elementType);
    for (const item of value) checkType(item, elementType);
    return;
  }
  requireSample(
    type === 'OBJECT'
      ? isRecord(value)
      : type === 'STRING'
        ? typeof value === 'string'
        : type === 'NUMBER'
          ? Number.isFinite(value)
          : type === 'BOOLEAN' && typeof value === 'boolean'
  );
}

export function startFields(template: WorkflowTemplateDraftInput): Field[] {
  const start = template.nodes.find((node) => node.nodeType === 'START');
  const declaration = start?.config.startInput as { fields?: Field[] } | undefined;
  return (declaration?.fields ?? []).map((field) => ({
    ...field,
    elementType: field.elementType ?? null
  }));
}

function bindings(edge: WorkflowGraphEdge, fields: Field[]) {
  const paths = Object.keys(edge.inputMapping);
  return paths.map((path) => {
    const entry = mappingEntry(edge.inputMapping[path]);
    const parts = pathParts(path);
    requireSample(entry && !paths.some((other) => other.startsWith(path + '.')), '请检查映射路径和来源字段');
    const name = entry.source.slice(2);
    const field =
      entry.source === '$'
        ? {
            type: 'OBJECT' as const,
            required: true,
            nullable: false,
            enumValues: []
          }
        : fields.find((item) => item.path === name);
    requireSample(field, '映射来源字段未声明');
    const target: Field = {
      ...field,
      path,
      label: path,
      required: entry.required,
      nullable: !entry.required || !field.required || field.nullable
    };
    return { parts, name, target };
  });
}

export function mapInput(edge: WorkflowGraphEdge, input: Fields, fields: Field[]) {
  if (!Object.keys(edge.inputMapping).length) return input;
  const output: Fields = {};
  for (const { parts, name, target } of bindings(edge, fields)) {
    const value = name ? readField(input, name) : input;
    requireSample(value !== undefined || !target.required, '请补齐必需的映射来源字段');
    checkType(value ?? null, target.type, target.elementType, target.nullable);
    let parent = output;
    for (const part of parts.slice(0, -1)) {
      if (!hasOwnBinding(parent, part)) parent[part] = {};
      parent = parent[part] as Fields;
    }
    parent[parts[parts.length - 1]] = value ?? null;
  }
  return output;
}

// Derive candidates along actual incoming edges. Never expose unrelated START fields
// across a custom mapping, a cycle, or an executor with no declared output.
export function workflowFields(draft: WorkflowTemplateDraftInput) {
  const { edges } = draft.graphDefinition;
  const inputs = new Map<string, Field[] | undefined>();
  const start = startFields(draft).map((field) => ({
    ...field,
    label: field.path,
    enumValues: []
  }));
  function input(key: string): Field[] | undefined {
    if (inputs.has(key)) return inputs.get(key);
    inputs.set(key, undefined);
    const incoming = edges.filter((row) => row.targetNodeKey === key);
    const fields = draft.nodes.some((row) => row.nodeKey === key && row.nodeType === 'START')
      ? start
      : incoming.length === 1
        ? target(incoming[0])
        : undefined;
    inputs.set(key, fields);
    return fields;
  }
  function source(edge: WorkflowGraphEdge) {
    const node = draft.nodes.find((row) => row.nodeKey === edge.sourceNodeKey);
    return node && ['START', 'CONDITION', 'FORK', 'LOOP'].includes(node.nodeType) ? input(node.nodeKey) : undefined;
  }
  function target(edge: WorkflowGraphEdge) {
    const fields = source(edge);
    if (!fields || !Object.keys(edge.inputMapping).length) return fields;
    try {
      return bindings(edge, fields).map((item) => item.target);
    } catch (error) {
      if (error instanceof MockFailure) return undefined;
      throw error;
    }
  }
  return { input, source, target };
}

export function endOutput(config: Fields, input: Fields, fields: Field[]) {
  if (config.end == null) return input;
  const end = recordValue(config.end);
  if (end.mode === 'PASS_THROUGH') return input;
  requireSample(
    end.mode === 'CUSTOM' && Array.isArray(end.fields) && end.fields.length > 0 && end.fields.length <= 128,
    '请检查结束节点的输出字段'
  );
  const output: Fields = {};
  for (const field of end.fields) {
    requireSample(
      isRecord(field) &&
        typeof field.name === 'string' &&
        pathParts(field.name).length === 1 &&
        !hasOwnBinding(output, field.name),
      '请检查输出名称是否有效且唯一'
    );
    let value = field.value;
    if (field.source === 'INPUT_FIELD') {
      const source = fields.find((item) => item.path === field.path);
      requireSample(
        source?.required &&
          source.type === field.type &&
          (source.elementType ?? null) === (field.elementType ?? null) &&
          (!source.nullable || field.nullable === true),
        '结束输出引用的字段未声明或类型、空值设置不一致'
      );
      value = readField(input, field.path);
      requireSample(value !== undefined, '请补齐结束输出引用的输入字段');
    } else requireSample(field.source === 'CONSTANT');
    checkType(value, field.type, field.elementType, field.nullable === true);
    output[field.name] = value;
  }
  return output;
}

export function toolArguments(config: Fields, input: Fields) {
  if (!hasOwnBinding(config, 'arguments') && config.argumentRefs == null) return input;
  requireSample(
    (config.arguments == null || isRecord(config.arguments)) &&
      (config.argumentRefs == null || isRecord(config.argumentRefs))
  );
  const refs = Object.entries(recordValue(config.argumentRefs)).map(([key, ref]) => {
    requireSample(
      key.trim() && typeof ref === 'string' && ref.trim() && hasOwnBinding(input, ref.trim()),
      '请提供引用的顶层输入字段'
    );
    return [key.trim(), input[ref.trim()]];
  });
  return { ...recordValue(config.arguments), ...Object.fromEntries(refs) };
}
