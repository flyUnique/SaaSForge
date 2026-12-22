import type { JsonSourceNode } from './jsonSource';

const sourceKey: unique symbol = Symbol('json-schema-source');
type SourceSchema = Record<string, unknown> & { [sourceKey]?: JsonSourceNode };
/** Non-enumerable authoring metadata. Schema literals retain their wire tokens and never enter transport output. */
export function parseJsonSchemaSource(
  source: JsonSourceNode
): Record<string, unknown> {
  const schema: unknown = JSON.parse(source.literal);
  if (!object(schema)) throw new Error('Schema must be an object');
  function attach(value: Record<string, unknown>, node: JsonSourceNode) {
    Object.defineProperty(value, sourceKey, { value: node });
    if (object(value.properties))
      for (const [key, child] of Object.entries(value.properties)) {
        const childSource = node.children.properties?.children[key];
        if (object(child) && childSource) attach(child, childSource);
      }
    if (object(value.items) && node.children.items)
      attach(value.items, node.children.items);
    if (Array.isArray(value.oneOf))
      value.oneOf.forEach((variant, index) => {
        const variantSource = node.children.oneOf?.entries[index]?.value;
        if (object(variant) && variantSource) attach(variant, variantSource);
      });
  }
  attach(schema, source);
  return schema;
}
export function jsonSchemaSource(
  schema: Record<string, unknown>
): JsonSourceNode | undefined {
  return (schema as SourceSchema)[sourceKey];
}
function object(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value);
}
