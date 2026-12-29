import { losesJsonNumberPrecision } from '../../../shared/utils/jsonNumber';

export type RendererConfigEditorMode = 'STRUCTURED' | 'JSON';

export type RendererConfigIssue = {
  path: string;
  message: string;
};

const SUPPORTED_SCHEMA_KEYS = new Set(['type', 'properties', 'required', 'enum', 'additionalProperties']);
const SUPPORTED_TYPES = new Set(['object', 'string', 'number', 'integer', 'boolean', 'null']);

export function rendererConfigEditorMode(schema: Record<string, unknown>): RendererConfigEditorMode {
  return isStructuredObjectSchema(schema, true) ? 'STRUCTURED' : 'JSON';
}

export function validateRendererConfig(schema: Record<string, unknown>, config: Record<string, unknown>): RendererConfigIssue[] {
  if (rendererConfigEditorMode(schema) !== 'STRUCTURED') return [];
  return validate(schema, config, '');
}

export function setRendererConfigValue(
  config: Record<string, unknown>,
  path: string,
  value: unknown
): Record<string, unknown> {
  const segments = path.split('.').filter(Boolean);
  if (segments.length === 0) return { ...config };
  return setNestedValue(config, segments, value);
}

export function deleteRendererConfigValue(
  config: Record<string, unknown>,
  path: string
): Record<string, unknown> {
  const segments = path.split('.').filter(Boolean);
  if (segments.length === 0) return { ...config };
  return deleteNestedValue(config, segments);
}

function isStructuredObjectSchema(value: unknown, root = false): value is Record<string, unknown> {
  if (!isRecord(value)) return false;
  if (Object.keys(value).some((key) => !SUPPORTED_SCHEMA_KEYS.has(key))) return false;
  const type = value.type;
  if (root && type !== 'object') return false;
  if ((value.properties !== undefined || value.required !== undefined || value.additionalProperties !== undefined) && type !== 'object') return false;
  if (type !== undefined && (typeof type !== 'string' || !SUPPORTED_TYPES.has(type))) return false;
  if (type === 'object' && value.additionalProperties !== false) return false;
  if (value.required !== undefined && (!Array.isArray(value.required) || value.required.some((item) => typeof item !== 'string'))) return false;
  if (value.additionalProperties !== undefined && typeof value.additionalProperties !== 'boolean') return false;
  if (value.enum !== undefined && (!Array.isArray(value.enum) || value.enum.some((item) => isRecord(item) || Array.isArray(item)))) return false;
  if (value.properties !== undefined) {
    if (!isRecord(value.properties)) return false;
    if (!Object.values(value.properties).every((property) => isStructuredObjectSchema(property))) return false;
  }
  return type !== 'array';
}

function validate(schema: Record<string, unknown>, value: unknown, path: string): RendererConfigIssue[] {
  const type = schema.type;
  if ((type === 'number' || type === 'integer') && losesJsonNumberPrecision(value)) {
    return [{ path, message: '超出可保证的数值精度，请调整数字' }];
  }
  if (typeof type === 'string' && !matchesType(type, value)) {
    return [{ path, message: `类型应为 ${type}` }];
  }
  const issues: RendererConfigIssue[] = [];
  const enumValues = schema.enum;
  if (Array.isArray(enumValues) && !enumValues.some((candidate) => Object.is(candidate, value))) {
    issues.push({ path, message: '值不在允许范围内' });
  }
  if (!isRecord(value)) return issues;

  const required = Array.isArray(schema.required) ? schema.required : [];
  required.forEach((field) => {
    if (typeof field === 'string' && !(field in value)) {
      issues.push({ path: joinPath(path, field), message: '必填字段不能为空' });
    }
  });
  const properties = isRecord(schema.properties) ? schema.properties : {};
  Object.entries(value).forEach(([field, fieldValue]) => {
    const propertySchema = properties[field];
    if (isRecord(propertySchema)) {
      issues.push(...validate(propertySchema, fieldValue, joinPath(path, field)));
    } else if (schema.additionalProperties === false) {
      issues.push({ path: joinPath(path, field), message: '不允许额外字段' });
    }
  });
  return issues;
}

function matchesType(type: string, value: unknown): boolean {
  switch (type) {
    case 'object': return isRecord(value);
    case 'string': return typeof value === 'string';
    case 'number': return typeof value === 'number' && Number.isFinite(value);
    case 'integer': return typeof value === 'number' && Number.isInteger(value);
    case 'boolean': return typeof value === 'boolean';
    case 'null': return value === null;
    default: return false;
  }
}

function setNestedValue(
  current: Record<string, unknown>,
  [segment, ...remaining]: string[],
  value: unknown
): Record<string, unknown> {
  if (segment === undefined) return { ...current };
  if (remaining.length === 0) return { ...current, [segment]: value };
  const existing = current[segment];
  return {
    ...current,
    [segment]: setNestedValue(isRecord(existing) ? existing : {}, remaining, value)
  };
}

function deleteNestedValue(
  current: Record<string, unknown>,
  [segment, ...remaining]: string[]
): Record<string, unknown> {
  if (segment === undefined) return { ...current };
  if (remaining.length === 0) {
    const updated = { ...current };
    delete updated[segment];
    return updated;
  }
  const existing = current[segment];
  if (!isRecord(existing)) return { ...current };
  return {
    ...current,
    [segment]: deleteNestedValue(existing, remaining)
  };
}

function joinPath(parent: string, child: string): string {
  return parent === '' ? child : `${parent}.${child}`;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}
