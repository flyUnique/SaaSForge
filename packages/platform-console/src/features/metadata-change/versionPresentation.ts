import { formatJsonWhitespace } from '../../shared/utils/jsonFormatting';
import { parseJsonSource, type JsonSourceNode } from '../../shared/utils/jsonSource';
import type { MetadataRevision, MetadataVersionPresentation } from '../../entities/metadata-change/types';

export function versionLabel(revision: MetadataRevision): string {
  return revision.versionLabel || `版本 ${revision.versionNo}`;
}

export function fieldLabel(path: string, presentation?: MetadataVersionPresentation): string {
  let prefix = '';
  let label = '';
  for (const field of presentation?.fields ?? []) {
    if (field.path === path) return field.label;
    if (field.path.length > prefix.length && path.startsWith(field.path + '/')) {
      prefix = field.path;
      label = field.label;
    }
  }
  if (path === '') return '内容';
  const parts = path.slice(prefix.length + 1).split('/').map(part => part.replace(/~1/g, '/').replace(/~0/g, '~'));
  if (prefix) parts.unshift(label);
  return parts.join(' / ');
}

export function formatField(value: unknown, path: string, presentation?: MetadataVersionPresentation, overview = false): string {
  if (value === null) return '空值';
  if (value === undefined) return '（不存在）';
  const field = presentation?.fields?.find(field => field.path === path);
  const formatter = (overview ? field?.summarizeValue : undefined) ?? field?.formatValue;
  if (formatter) return formatter(value instanceof ExactJsonNumber ? value.literal : value);
  if (value instanceof ExactJsonNumber) return value.literal;
  if (typeof value === 'boolean') return value ? '是' : '否';
  if (typeof value === 'string') return value || '（空文本）';
  if (typeof value === 'object') return formatJsonWhitespace(serializeExactValue(value));
  return String(value);
}

export function parseContent(json: string): { value: unknown; formatted: string; valid: boolean } {
  try { const tree = parseJsonSource(json); return { value: exactValue(tree), formatted: formatJsonWhitespace(json), valid: true }; }
  catch { return { value: json, formatted: json, valid: false }; }
}

export function contentFields(value: unknown, presentation?: MetadataVersionPresentation): Array<{ path: string; label: string; value: string }> {
  const fields: Array<{ path: string; label: string; value: string }> = [];
  function visit(item: unknown, path: string) {
    if (item !== null && typeof item === 'object' && !(item instanceof ExactJsonNumber) && !Array.isArray(item)
        && Object.keys(item).length > 0 && !presentation?.fields?.some(field => field.path === path)) {
      for (const [key, child] of Object.entries(item)) visit(child, `${path}/${key.replace(/~/g, '~0').replace(/\//g, '~1')}`);
    } else fields.push({ path, label: fieldLabel(path, presentation), value: formatField(item, path, presentation, true) });
  }
  visit(value, '');
  const order = presentation?.fields?.map(field => field.path) ?? [];
  return fields.sort((left, right) => {
    const a = order.indexOf(left.path), b = order.indexOf(right.path);
    return (a < 0 ? order.length : a) - (b < 0 ? order.length : b);
  });
}

export function chronologicalVersions(versions: MetadataRevision[]): MetadataRevision[] {
  return [...versions].sort((left, right) => {
    const a = left.versionNo, b = right.versionNo;
    return a.length - b.length || a.localeCompare(b);
  });
}

/** Numbers that cannot be represented as an identical safe integer remain source tokens. */
class ExactJsonNumber {
  constructor(readonly literal: string) {}
}

function exactValue(node: JsonSourceNode): unknown {
  const first = node.literal[0];
  if (first === '{') return Object.fromEntries(Object.entries(node.children).map(([key, child]) => [key, exactValue(child)]));
  if (first === '[') return Object.values(node.children).map(exactValue);
  if (/^-?[0-9]/.test(node.literal)) {
    const number = Number(node.literal);
    return Number.isSafeInteger(number) && String(number) === node.literal ? number : new ExactJsonNumber(node.literal);
  }
  return JSON.parse(node.literal) as unknown;
}

function serializeExactValue(value: unknown): string {
  if (value instanceof ExactJsonNumber) return value.literal;
  if (Array.isArray(value)) return `[${value.map(serializeExactValue).join(',')}]`;
  if (value !== null && typeof value === 'object') {
    return `{${Object.entries(value).map(([key, child]) => `${JSON.stringify(key)}:${serializeExactValue(child)}`).join(',')}}`;
  }
  return JSON.stringify(value) ?? 'null';
}
