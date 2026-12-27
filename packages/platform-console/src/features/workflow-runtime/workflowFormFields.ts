import type { WorkflowRunForm } from '../../entities/workflow/types';
import { parseIsoInstant, parseLocalDateTime } from '../../shared/utils/dateTime';
import { canSerializeJsonNumber, decimalParts } from '../../shared/utils/jsonNumber';

type Field = {
  key: string; label: string; type: string; required?: boolean; options?: readonly string[];
  defaultValue?: unknown; minLength?: number; maxLength?: number; minimum?: number; maximum?: number; decimalScale?: number;
  visibleWhen?: Condition[]; requiredWhen?: Condition[];
};
type Condition = { field: string; operator: string; value?: unknown };

export class WorkflowFieldError extends Error {
  constructor(readonly key: string, message: string) { super(message); }
}

export function fieldsFrom(view?: WorkflowRunForm): Field[] {
  return Array.isArray(view?.formConfig.fields) ? view.formConfig.fields.filter((field): field is Field => Boolean(field) && typeof field === 'object' && typeof field.key === 'string' && typeof field.label === 'string' && typeof field.type === 'string') : [];
}

export function matches(conditions: Condition[] | undefined, data: Record<string, unknown>) {
  return !conditions?.length || conditions.every(condition => {
    const value = data[condition.field];
    if (condition.operator === 'EQUALS') return value === condition.value;
    if (condition.operator === 'NOT_EQUALS') return value !== condition.value;
    if (condition.operator === 'CONTAINS') return Array.isArray(value) ? value.includes(condition.value) : typeof value === 'string' && value.includes(String(condition.value));
    if (condition.operator === 'NOT_EMPTY') return !isEmptyConditionValue(value);
    return false;
  });
}

function isEmptyConditionValue(value: unknown) {
  if (value == null) return true;
  if (typeof value === 'string') return value.trim().length === 0;
  if (Array.isArray(value)) return value.length === 0;
  if (typeof value === 'object') return Object.keys(value).length === 0;
  return false;
}

export function requiredField(field: Field, data: Record<string, unknown>) {
  return Boolean(field.required || (field.requiredWhen?.length && matches(field.requiredWhen, data)));
}

// Conditions use the same typed values as the submitted payload. Keep raw numeric
// tokens in the editor until the user submits, so precision loss is detectable.
export function conditionValues(fields: Field[], data: Record<string, unknown>) {
  const values = { ...data };
  for (const field of fields) {
    const value = values[field.key] ?? field.defaultValue;
    values[field.key] = (field.type === 'INTEGER' || field.type === 'DECIMAL') && typeof value === 'string' && value !== ''
      ? Number(value) : value;
  }
  return values;
}

function checkedNumber(field: Field, value: unknown) {
  const token = String(value).trim();
  const number = Number(token);
  if (!/^[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?$/.test(token) || !Number.isFinite(number)
      || (field.type === 'INTEGER' && !Number.isInteger(number))) {
    throw new WorkflowFieldError(field.key, `请检查${field.label}的数值`);
  }
  if (!canSerializeJsonNumber(token, number)) {
    throw new WorkflowFieldError(field.key, `${field.label}超出可保证的数值精度`);
  }
  if (field.decimalScale != null && -decimalParts(token).power > field.decimalScale) {
    throw new WorkflowFieldError(field.key, `${field.label}最多保留 ${field.decimalScale} 位小数`);
  }
  if (field.minimum != null && number < field.minimum) {
    throw new WorkflowFieldError(field.key, `${field.label}不能小于 ${field.minimum}`);
  }
  if (field.maximum != null && number > field.maximum) {
    throw new WorkflowFieldError(field.key, `${field.label}不能大于 ${field.maximum}`);
  }
  return number;
}

function checkedValue(field: Field, value: unknown) {
  const invalid = (message: string) => new WorkflowFieldError(field.key, field.label + message);
  if (field.type === 'INTEGER' || field.type === 'DECIMAL') return checkedNumber(field, value);
  if (field.type === 'JSON_OBJECT' && (!value || typeof value !== 'object' || Array.isArray(value))) throw invalid('必须是有效的对象');
  if ((field.type === 'TEXT' || field.type === 'TEXTAREA') && typeof value === 'string' && value.trim()) {
    if (field.minLength != null && value.length < field.minLength) throw invalid(`至少填写 ${field.minLength} 个字符`);
    if (field.maxLength != null && value.length > field.maxLength) throw invalid(`最多填写 ${field.maxLength} 个字符`);
  }
  if (field.type === 'FILE_REF' && isEmptyConditionValue(value)) throw invalid('请填写有效的文件引用');
  if (field.type === 'DATE' && !parseLocalDateTime(String(value), 'YYYY-MM-DD')) throw invalid('请填写有效日期');
  if (field.type === 'DATETIME') {
    // OffsetDateTime accepts whole minutes too. Check without altering the original offset.
    const iso = String(value).replace(/(T\d{2}:\d{2})(?=Z|[+-])/, '$1:00').replace(/([+-]\d{2})$/, '$1:00');
    if (!parseIsoInstant(iso) || /[+-](?:18:(?!00)|19:|2\d:)/.test(iso)) throw invalid('请填写带时区的有效日期时间');
  }
  if (field.options?.length && (field.type === 'SELECT' || field.type === 'MULTI_SELECT')) {
    const choices = Array.isArray(value) ? value : [value];
    if (choices.some(choice => !field.options?.includes(choice))) throw invalid('请重新选择有效选项');
  }
  return value;
}

export function formPayload(fields: Field[], data: Record<string, unknown>, submitting: boolean) {
  const conditions = conditionValues(fields, data);
  const payload: Record<string, unknown> = {};
  for (const field of fields) {
    if (!matches(field.visibleWhen, conditions)) continue;
    const value = data[field.key] ?? field.defaultValue;
    if (submitting && requiredField(field, conditions) && isEmptyConditionValue(value)) {
      throw new WorkflowFieldError(field.key, `请填写${field.label}`);
    }
    if (value === undefined || value === '' || (Array.isArray(value) && value.length === 0)) continue;
    payload[field.key] = checkedValue(field, value);
  }
  return payload;
}
