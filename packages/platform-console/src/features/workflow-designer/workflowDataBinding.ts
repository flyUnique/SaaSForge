import { workflowDesignerReason } from './workflowDesignerReason';
import { isRecord, recordValue } from './inspectors/WorkflowInspectorFields';

export type WorkflowBindingField = {
  path: string;
  label?: string;
  type: string;
  elementType?: string | null;
  required: boolean;
  nullable: boolean;
  description?: string | null;
  enumValues?: unknown[];
  integer?: boolean;
};

export type WorkflowBindingSource = WorkflowBindingField & {
  referenceKey?: string | null;
  sourceNodeKey?: string;
  sourcePort?: string | null;
  available: boolean;
  reason?: string | null;
  argumentReference?: boolean;
  exposable?: boolean;
};

/** Top-level arguments match WorkflowNodeArgumentResolver's exact-key contract. */
export function argumentFields(schema: Record<string, unknown>): WorkflowBindingField[] {
  if (
    schema.type !== 'object' ||
    !isRecord(schema.properties) ||
    schema.oneOf ||
    schema.anyOf ||
    schema.allOf
  )
    return [];
  return Object.entries(schema.properties).flatMap(([path, value]) => {
    if (!isRecord(value)) return [];
    const types = Array.isArray(value.type) ? value.type : [value.type];
    const type = types.find((item) => item !== 'null');
    const fieldType = (
      {
        string: 'STRING',
        number: 'NUMBER',
        integer: 'NUMBER',
        boolean: 'BOOLEAN',
        object: 'OBJECT',
        array: 'LIST'
      } as Record<string, string>
    )[String(type)];
    if (!fieldType) return [];
    return [
      {
        path,
        label: typeof value.title === 'string' ? value.title : path,
        type: fieldType,
        integer: type === 'integer',
        required: Array.isArray(schema.required) && schema.required.includes(path),
        nullable: types.includes('null'),
        description: typeof value.description === 'string' ? value.description : undefined,
        enumValues: Array.isArray(value.enum) ? value.enum : undefined
      }
    ];
  });
}

export function bindingConfig(
  config: Record<string, unknown>,
  path: string,
  binding: { mode: 'fixed' | 'reference' | 'unset'; value?: unknown }
): Record<string, unknown> {
  const argumentsValue = { ...recordValue(config.arguments) };
  const refs = { ...recordValue(config.argumentRefs) };
  delete argumentsValue[path];
  delete refs[path];
  // Explicit argument references determine the complete invocation input.
  return { ...config, arguments: binding.mode === 'fixed' ? { ...argumentsValue, [path]: binding.value } : argumentsValue,
    argumentRefs: binding.mode === 'reference' ? { ...refs, [path]: binding.value } : refs };
}

export function bindingCompatibility(
  target: WorkflowBindingField,
  source: WorkflowBindingSource
): string | undefined {
  if (!source.available) return workflowDesignerReason(source.reason) || '当前路径不保证产生该字段';
  if (source.exposable === false) return '该字段不可引用';
  if (
    source.argumentReference === false ||
    (source.referenceKey == null && source.path.includes('.'))
  )
    return '工具仅支持顶层输入，请先映射为顶层字段';
  if (
    target.type !== source.type ||
    (target.type === 'LIST' && target.elementType && source.elementType !== target.elementType)
  )
    return '字段类型不匹配';
  if (!source.required) return '来源可能缺失，无法保证参数引用可解析';
  if (!target.nullable && source.nullable) return '来源可能为空';
  return undefined;
}

export function mappingEntry(value: unknown): { source: string; required: boolean } | undefined {
  if (
    !isRecord(value) ||
    Object.keys(value).length !== 2 ||
    typeof value.required !== 'boolean' ||
    typeof value.source !== 'string'
  )
    return undefined;
  if (!/^\$(?:\.[A-Za-z_][A-Za-z0-9_]*)*$/.test(value.source)) return undefined;
  if (
    value.source.split('.').some((part) => ['__proto__', 'prototype', 'constructor'].includes(part))
  )
    return undefined;
  return { source: value.source, required: value.required };
}

export function hasOwnBinding(value: object, key: string): boolean {
  return Object.prototype.hasOwnProperty.call(value, key);
}
