import { parseJsonSource, type JsonSourceNode } from '../../utils/jsonSource';
import type { JsonEntry } from './jsonObjectEditorModel';

/** Convert only strings/booleans; numeric rows are always the authoritative token. */
export function jsonSourceToEntry(node: JsonSourceNode, key?: string): JsonEntry {
  const first = node.literal[0];
  if (first === '{' || first === '[') return {
    key, type: first === '{' ? 'OBJECT' : 'ARRAY',
    children: node.entries.map(entry => jsonSourceToEntry(entry.value, first === '{' ? entry.key : undefined))
  };
  if (first === '"') return { key, type: 'STRING', value: JSON.parse(node.literal) as string };
  if (node.literal === 'null') return { key, type: 'NULL' };
  if (node.literal === 'true' || node.literal === 'false') return { key, type: 'BOOLEAN', value: node.literal };
  return { key, type: 'NUMBER', value: node.literal };
}

export function hasSourceDraft(entry?: JsonEntry): boolean {
  return Boolean(entry?.sourceDraft || entry?.children?.some(hasSourceDraft));
}

export function jsonEntryToSource(entry: JsonEntry): string {
  if (entry.sourceDraft) throw new Error(entry.sourceDraft.error);
  switch (entry.type) {
    case 'OBJECT': {
      const seen = new Set<string>();
      return `{${(entry.children ?? []).map(child => {
        if (child.key === undefined) throw new Error('请输入配置 key');
        if (seen.has(child.key)) throw new Error('配置 key 不能重复');
        seen.add(child.key);
        return `${JSON.stringify(child.key)}:${jsonEntryToSource(child)}`;
      }).join(',')}}`;
    }
    case 'ARRAY': return `[${(entry.children ?? []).map(jsonEntryToSource).join(',')}]`;
    case 'NULL': return 'null';
    case 'BOOLEAN':
      if (entry.value !== 'true' && entry.value !== 'false') throw new Error('请选择布尔值');
      return entry.value;
    case 'NUMBER': {
      const value = entry.value?.trim() ?? '';
      if (!/^-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?$/.test(value)) throw new Error('请输入完整的 JSON 数字');
      return value;
    }
    default: return JSON.stringify(entry.value ?? '');
  }
}

export function sourceEditorEntry(source: string): JsonEntry {
  return jsonSourceToEntry(parseJsonSource(source));
}
