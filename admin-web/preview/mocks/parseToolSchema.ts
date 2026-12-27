import { schemaEntryErrors } from '../../../packages/platform-console/src/shared/ui/JsonEditor/jsonSchemaEditorModel';
import { sourceEditorEntry } from '../../../packages/platform-console/src/shared/ui/JsonEditor/jsonSourceEditorModel';
import { parseJsonSchemaSource } from '../../../packages/platform-console/src/shared/utils/jsonSchemaSource';
import { parseJsonSource } from '../../../packages/platform-console/src/shared/utils/jsonSource';
import { at } from './goldenComparison';
import { MockFailure, objectValue, type Fields } from './runtime';

const single = [
  'additionalProperties',
  'unevaluatedProperties',
  'unevaluatedItems',
  'propertyNames',
  'contains',
  'items',
  'not',
  'if',
  'then',
  'else',
  'additionalItems',
  'contentSchema'
];
const lists = ['allOf', 'anyOf', 'oneOf', 'prefixItems'];
const maps = ['properties', 'patternProperties', 'dependentSchemas', '$defs', 'definitions'];

// ToolDebugSchema visits schema positions only. A $ref in an example or a const is data.
export function localToolSchema(value: unknown, label: string) {
  const schema = objectValue(value, label);
  const nodes = new Map<unknown, unknown[]>();
  const anchors = new Map<string, Fields>();
  function invalid(): never {
    throw new MockFailure(label + '仅支持有效的本地 JSON Schema，不能引用外部结构、缺失节点或循环引用');
  }
  function collect(node: unknown, depth: number) {
    if (depth > 64 || nodes.size > 5000) invalid();
    if (nodes.has(node)) return;
    const children: unknown[] = [];
    nodes.set(node, children);
    if (typeof node === 'boolean') return;
    const part = objectValue(node, label);
    if ('$id' in part || '$vocabulary' in part) invalid();
    if ('$schema' in part && part.$schema !== 'https://json-schema.org/draft/2020-12/schema') invalid();
    for (const key of ['$anchor', '$dynamicAnchor']) {
      if (!(key in part)) continue;
      const name = part[key];
      if (typeof name !== 'string' || !/^[A-Za-z][A-Za-z0-9._:-]{0,127}$/.test(name) || anchors.has(name)) invalid();
      anchors.set(name, part);
    }
    for (const key of single) if (key in part) children.push(part[key]);
    for (const key of lists) {
      if (!(key in part)) continue;
      const entries = part[key];
      if (!Array.isArray(entries)) invalid();
      for (const item of entries) children.push(item);
    }
    for (const key of maps)
      if (key in part) for (const item of Object.values(objectValue(part[key], label))) children.push(item);
    for (const child of children) collect(child, depth + 1);
  }
  collect(schema, 0);
  for (const [node, children] of nodes) {
    if (typeof node === 'boolean') continue;
    const part = node as Fields;
    for (const key of ['$ref', '$dynamicRef', '$recursiveRef']) {
      if (!(key in part)) continue;
      const ref = part[key];
      if (typeof ref !== 'string' || !ref.startsWith('#') || /[\s#]/.test(ref.slice(1))) invalid();
      let pointer: string;
      try {
        pointer = decodeURIComponent(ref.slice(1));
      } catch {
        invalid();
      }
      const target = !pointer ? schema : pointer.startsWith('/') ? at(schema, pointer) : anchors.get(pointer);
      if (!nodes.has(target)) invalid();
      children.push(target);
    }
  }
  // A node on the current path has infinite height until all its descendants are resolved.
  const heights = new Map<unknown, number>();
  function height(node: unknown, depth: number): number {
    if (depth > 64) invalid();
    if (heights.has(node)) return heights.get(node)!;
    heights.set(node, Infinity);
    let max = 0;
    for (const child of nodes.get(node)!) max = Math.max(max, 1 + height(child, depth + 1));
    if (max > 64) invalid();
    heights.set(node, max);
    return max;
  }
  height(schema, 0);
  return schema;
}

export function checkToolInput(schema: Fields, value: unknown, label: string) {
  const contract = parseJsonSchemaSource(parseJsonSource(JSON.stringify(schema)));
  const [problem] = schemaEntryErrors(contract, sourceEditorEntry(JSON.stringify(value)), label);
  if (problem) throw new MockFailure(problem);
}
