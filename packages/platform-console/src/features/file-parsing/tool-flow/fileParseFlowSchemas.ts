import type {
  FileParseFlowBinding,
  FileParseFlowDefinition,
  FileParseFlowNode
} from '../../../entities/file-parsing/toolFlowTypes';
import type { FileParseToolOption } from '../../../shared/api/fileParsingToolFlowApi';
import {
  schemaObject,
  schemaProperties,
  schemaRequired,
  schemaType,
  type JsonSchema
} from '../../../shared/ui/JsonEditor/jsonSchemaEditorModel';
import type { JsonSourceNode } from '../../../shared/utils/jsonSource';
import { decimalParts } from '../../../shared/utils/jsonNumber';

// Literal tokens stay local to the editor. Only native descriptors can declare trusted ports.
const literal = Symbol('flow-constant');
type ConstantSchema = JsonSchema & { [literal]?: JsonSourceNode };

export function flowConstant(schema: ConstantSchema) {
  return schema[literal];
}

function constantSchema(value: JsonSourceNode): JsonSchema {
  const { entries, literal: token } = value;
  let schema: JsonSchema;
  if (token.startsWith('{')) {
    const properties = Object.fromEntries(
      entries.map((entry) => [entry.key, constantSchema(entry.value)])
    );
    schema = {
      type: 'object',
      properties,
      required: Object.keys(properties),
      additionalProperties: false
    };
  } else if (token.startsWith('[')) {
    schema = {
      type: 'array',
      items: entries.length ? constantSchema(entries[0].value) : { type: 'null' },
      minItems: entries.length,
      maxItems: entries.length
    };
  } else if (token.startsWith('"')) schema = { type: 'string' };
  else if (token === 'null') schema = { type: 'null' };
  else if (token === 'true' || token === 'false') schema = { type: 'boolean' };
  else schema = { type: decimalParts(token).power >= 0 ? 'integer' : 'number' };
  return Object.defineProperty(schema, literal, { value });
}

export type FlowSchemaSource = { id: string; schema?: JsonSchema };
export type FlowBindingContext = {
  stageInput?: JsonSchema;
  nodes: FlowSchemaSource[];
  loops: FlowSchemaSource[];
  outputs: Record<string, JsonSchema | undefined>;
};
/** Mirrors lexical visibility, not the server's type/provenance compiler. Unknown schemas stay unknown. */
export function flowBindingContext(
  flow: FileParseFlowDefinition,
  selected: string,
  tools: FileParseToolOption[],
  stageInput?: JsonSchema
): FlowBindingContext {
  const outputs: FlowBindingContext['outputs'] = Object.create(null);
  let result: FlowBindingContext = {
    stageInput,
    nodes: [],
    loops: [],
    outputs
  };
  function bindingSchema(
    binding: FileParseFlowBinding,
    nodes: FlowSchemaSource[],
    loops: FlowSchemaSource[]
  ): JsonSchema | undefined {
    if (binding.type === 'EVAL')
      return { type: binding.resultType.toLowerCase() };
    if (binding.type === 'CONSTANT') return constantSchema(binding.value);
    const source =
      binding.from === 'STAGE_INPUT'
        ? stageInput
        : binding.from === 'NODE_OUTPUT'
          ? nodes.find((node) => node.id === binding.node)?.schema
          : (binding.loop
              ? loops.find((loop) => loop.id === binding.loop)
              : loops.at(-1)
            )?.schema;
    return source ? schemaAtPointer(source, binding.pointer) : undefined;
  }
  function visit(
    node: FileParseFlowNode,
    nodes: FlowSchemaSource[],
    loops: FlowSchemaSource[]
  ): JsonSchema | undefined {
    if (node.id === selected) result = { stageInput, nodes, loops, outputs };
    let output: JsonSchema | undefined;
    switch (node.type) {
      case 'TOOL':
        output = tools.find(
          (tool) =>
            tool.descriptor.code === node.tool.code &&
            tool.descriptor.version === node.tool.version
        )?.descriptor.outputSchema;
        break;
      case 'SEQUENCE': {
        const completed = [...nodes];
        for (const child of node.steps)
          completed.push({
            id: child.id,
            schema: visit(child, [...completed], loops)
          });
        if (node.id === selected)
          result = { stageInput, nodes: completed, loops, outputs };
        output = bindingSchema(node.yield, completed, loops);
        break;
      }
      case 'PARALLEL': {
        const properties: Record<string, JsonSchema> = Object.create(null);
        for (const branch of node.branches) {
          const value = visit(branch.body, nodes, loops);
          if (value) properties[branch.code] = value;
        }
        if (Object.keys(properties).length === node.branches.length)
          output = {
            type: 'object',
            properties,
            required: Object.keys(properties),
            additionalProperties: false
          };
        break;
      }
      case 'SWITCH': {
        const values = [...node.cases, node.default].map((branch) =>
          visit(branch.body, nodes, loops)
        );
        // The backend verifies compatibility of all alternatives before publishing.
        output = values.every(Boolean) ? values[0] : undefined;
        break;
      }
      case 'FALLBACK': {
        const values = node.attempts.map((attempt) =>
          visit(attempt.body, nodes, loops)
        );
        output = values.every(Boolean) ? values[0] : undefined;
        break;
      }
      case 'FOREACH': {
        const collection = bindingSchema(node.items, nodes, loops);
        const itemSchema =
          collection && schemaType(collection) === 'array'
            ? schemaObject(collection.items)
            : undefined;
        const value = visit(node.body, nodes, [
          ...loops,
          { id: node.id, schema: itemSchema }
        ]);
        if (value)
          output = {
            type: 'object',
            additionalProperties: false,
            required: ['collectionDigest', 'items'],
            properties: {
              collectionDigest: { type: 'string' },
              items: {
                type: 'array',
                maxItems: node.maximumItems ?? collection?.maxItems,
                items: {
                  type: 'object',
                  additionalProperties: false,
                  required:
                    node.failurePolicy === 'REQUIRE_ALL'
                      ? ['itemKey', 'order', 'outcome', 'value']
                      : ['itemKey', 'order', 'outcome'],
                  properties: {
                    itemKey: { type: 'string' },
                    order: { type: 'integer' },
                    outcome: { type: 'string' },
                    value,
                    errorRef: { type: 'string' }
                  }
                }
              }
            }
          };
      }
    }
    outputs[node.id] = output;
    return output;
  }
  visit(flow.body, [], []);
  return result;
}
export function schemaAtPointer(
  schema: JsonSchema,
  pointer: string
): JsonSchema | undefined {
  if (!pointer) return schema;
  if (!pointer.startsWith('/') || /~(?![01])/.test(pointer)) return undefined;
  let current: JsonSchema | undefined = schema;
  for (const escaped of pointer.slice(1).split('/')) {
    const token = escaped.replace(/~1/g, '/').replace(/~0/g, '~');
    if (schemaType(current) === 'object') {
      const fields = schemaProperties(current);
      current = Object.prototype.hasOwnProperty.call(fields, token)
        ? fields[token]
        : undefined;
    } else if (
      schemaType(current) === 'array' &&
      /^(0|[1-9][0-9]{0,4})$/.test(token) &&
      (typeof current.maxItems !== 'number' || Number(token) < current.maxItems)
    ) {
      const value = flowConstant(current)?.entries[Number(token)]?.value;
      current = value ? constantSchema(value) : schemaObject(current.items);
    } else return undefined;
    if (!current) return undefined;
  }
  return current;
}
export type SchemaPointerChoice = {
  tokens: Array<string | null>;
  pointer: string;
  schema: JsonSchema;
  optional: boolean;
};
export const escapePointerToken = (token: string) =>
  token.replace(/~/g, '~0').replace(/\//g, '~1');
export function schemaPointerChoices(
  schema: JsonSchema
): SchemaPointerChoice[] {
  const choices: SchemaPointerChoice[] = [];
  function walk(
    current: JsonSchema,
    tokens: Array<string | null>,
    optional: boolean
  ) {
    if (tokens.length > 24 || choices.length >= 512) return;
    choices.push({
      tokens,
      pointer: tokens.length
        ? '/' +
          tokens
            .map((token) =>
              token === null ? '{index}' : escapePointerToken(token)
            )
            .join('/')
        : '',
      schema: current,
      optional
    });
    const nullable =
      Array.isArray(current.type) && current.type.includes('null');
    if (schemaType(current) === 'object')
      for (const [key, value] of Object.entries(schemaProperties(current)))
        walk(
          value,
          [...tokens, key],
          optional || nullable || !schemaRequired(current).includes(key)
        );
    if (schemaType(current) === 'array' && current.maxItems !== 0)
      walk(
        schemaObject(current.items),
        [...tokens, null],
        optional || nullable || !current.minItems
      );
  }
  walk(schema, [], false);
  return choices;
}
