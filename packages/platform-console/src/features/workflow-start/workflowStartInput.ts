import type { WorkflowStartField, WorkflowStartPreview } from '../../shared/api/workflowManualStartApi';
import { jsonArrayItemRanges } from '../../shared/utils/jsonFormatting';
import { canSerializeJsonNumber } from '../../shared/utils/jsonNumber';

export type StartValues = Record<string, string | null | undefined>;
export class StartFieldError extends Error {
  constructor(readonly path: string, message: string, readonly selection?: readonly [number, number]) {
    super(message);
  }
}
const typeLabels = { BOOLEAN: '布尔值', NUMBER: '数字', STRING: '文本', LIST: '列表' };
export const maxListItems = 128;
export const maxStringBytes = 4096;
const maxEntries = 512;
const maxInputBytes = 32768;
const utf8 = new TextEncoder();
export const fieldType = (field: WorkflowStartField) => field.elementType
  ? typeLabels[field.elementType] + '列表' : typeLabels[field.type];

type StartDeclaration = Pick<WorkflowStartPreview, 'flowCode' | 'metadataScope' | 'fields'>;

export function incompatibleStartPaths(previous: StartDeclaration, next: StartDeclaration, draft: StartValues) {
  const fields = new Map(next.fields.map(field => [field.path, field]));
  const sameFlow = previous.flowCode === next.flowCode && previous.metadataScope === next.metadataScope;
  return previous.fields.filter(({ path, type, elementType }) => {
    if (!Object.prototype.hasOwnProperty.call(draft, path) || draft[path] === undefined || draft[path] === '') return false;
    const field = fields.get(path);
    return !sameFlow || !field || field.type !== type
      || field.elementType !== elementType || (draft[path] === null && !field.nullable);
  }).map(field => field.path);
}

function isScalar(value: unknown, type: WorkflowStartField['type'] | null) {
  if (type === 'STRING') return typeof value === 'string' && utf8.encode(value).length <= maxStringBytes;
  if (type === 'BOOLEAN') return typeof value === 'boolean';
  return type === 'NUMBER' && typeof value === 'number';
}

function requireExactNumber(source: string, value: number, path: string, item?: { index: number; selection: [number, number] }) {
  if (!canSerializeJsonNumber(source, value)) {
    const label = item ? path + ' 第 ' + (item.index + 1) + ' 项' : path;
    throw new StartFieldError(path, label + ' 超出可保证的数值精度，请调整后重试', item?.selection);
  }
}

function parseValue(field: WorkflowStartField, raw: string | null | undefined) {
  if (raw === null && field.nullable) return null;
  if (raw == null || raw === '') {
    if (field.required) throw new StartFieldError(field.path, '请填写 ' + field.path);
    return undefined;
  }
  const invalid = new StartFieldError(field.path, field.path + ' 需要有效的' + fieldType(field)
    + (field.type === 'LIST' ? `，请使用不超过 ${maxListItems} 项的 JSON 数组` : ''));
  if (field.type === 'STRING') {
    if (!isScalar(raw, field.type)) throw new StartFieldError(field.path, `${field.path} 不能超过 ${maxStringBytes} 字节`);
    return raw;
  }
  let value: unknown;
  try { value = JSON.parse(raw); } catch { throw invalid; }
  if (field.type === 'LIST') {
    if (!Array.isArray(value) || !field.elementType) throw invalid;
    if (value.length > maxListItems) {
      throw new StartFieldError(field.path, `${field.path} 已有 ${value.length} 项，最多 ${maxListItems} 项`);
    }
    // Only numbers need the original spelling on the success path.
    const ranges = field.elementType === 'NUMBER' ? jsonArrayItemRanges(raw) : undefined;
    for (let index = 0; index < value.length; index++) {
      const item = value[index];
      if (!isScalar(item, field.elementType)) {
        const reason = field.elementType === 'STRING' && typeof item === 'string'
          ? `不能超过 ${maxStringBytes} 字节` : '需要' + typeLabels[field.elementType];
        throw new StartFieldError(field.path, `${field.path} 第 ${index + 1} 项${reason}`,
          (ranges ?? jsonArrayItemRanges(raw))[index]);
      }
      if (ranges) {
        const selection = ranges[index];
        requireExactNumber(raw.slice(...selection), item, field.path, { index, selection });
      }
    }
    return value;
  }
  if (isScalar(value, field.type)) {
    if (typeof value === 'number') requireExactNumber(raw, value, field.path);
    return value;
  }
  throw invalid;
}

export function buildStartInput(fields: WorkflowStartField[], draft: StartValues) {
  const root: Record<string, unknown> = Object.create(null);
  let entries = 0;
  for (const field of fields) {
    const value = parseValue(field, Object.prototype.hasOwnProperty.call(draft, field.path) ? draft[field.path] : undefined);
    if (value === undefined) continue;
    const segments = field.path.split('.');
    let cursor = root;
    for (const key of segments.slice(0, -1)) {
      if (!Object.prototype.hasOwnProperty.call(cursor, key)) {
        entries++;
        cursor[key] = Object.create(null);
      }
      cursor = cursor[key] as Record<string, unknown>;
    }
    entries += 1 + (Array.isArray(value) ? value.length : 0);
    if (entries > maxEntries) {
      throw new Error(`计入 ${field.path} 后累计 ${entries} 项，最多 ${maxEntries} 项，含嵌套字段和列表元素。请减少列表元素或选填内容。`);
    }
    cursor[segments[segments.length - 1]] = value;
  }
  const bytes = utf8.encode(JSON.stringify(root)).length;
  if (bytes > maxInputBytes) {
    throw new Error(`启动参数共 ${bytes} 字节，最多 ${maxInputBytes} 字节（32 KB）。请缩短文本或减少列表元素。`);
  }
  return root;
}
