import type {
  FileParseFlowAcceptance,
  FileParseFlowBinding,
  FileParseFlowBranch,
  FileParseFlowContentReason,
  FileParseFlowDefinition,
  FileParseFlowEval,
  FileParseFlowNode,
  FileParseFlowReference
} from '../../entities/file-parsing/toolFlowTypes';
import { parseJsonSource, type JsonSourceNode } from '../utils/jsonSource';
import { decimalParts } from '../utils/jsonNumber';
import { maxInt32 } from '../utils/int32';
import * as w from './wire';

export type {
  FileParseFlowDefinition,
  FileParseFlowNode,
  FileParseFlowBinding,
  FileParseFlowEval
} from '../../entities/file-parsing/toolFlowTypes';
const nodeId = (value: unknown) =>
  matching(value, /^[a-z][a-z0-9._-]{0,63}$/, 'node identity');
const toolCode = (value: unknown) =>
  matching(value, /^[a-z][a-z0-9._-]{0,127}$/, 'Tool code');
const version = (value: unknown) =>
  matching(value, /^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$/, 'exact version');
const portName = (value: unknown) =>
  matching(value, /^[A-Za-z_][A-Za-z0-9_]{0,63}$/, 'port name');
const nodeType = w.oneOf([
  'TOOL',
  'SEQUENCE',
  'SWITCH',
  'PARALLEL',
  'FOREACH',
  'FALLBACK'
] as const);
const contentReason = w.oneOf(['FIELD_MISSING', 'AMBIGUOUS_LAYOUT'] as const);
const pointer = (value: unknown) => {
  const text = w.string(value);
  if (
    text.length > 2048 ||
    (text !== '' && !text.startsWith('/')) ||
    /~(?![01])/.test(text)
  )
    fail('JSON pointer');
  return text;
};

function fail(field: string): never {
  throw new w.WireContractError(`Tool Flow ${field}`);
}
function matching(value: unknown, pattern: RegExp, field: string) {
  const text = w.string(value);
  if (!pattern.test(text)) fail(field);
  return text;
}
function object(node: JsonSourceNode): Record<string, JsonSourceNode> {
  if (node.literal[0] !== '{') fail('object');
  return node.children;
}
function closed(
  node: JsonSourceNode,
  required: string[],
  optional: string[] = []
) {
  const fields = object(node),
    allowed = new Set([...required, ...optional]);
  if (
    required.some(
      (key) => !Object.prototype.hasOwnProperty.call(fields, key)
    ) ||
    Object.keys(fields).some((key) => !allowed.has(key))
  )
    fail('fields');
  return fields;
}
function field<T>(node: JsonSourceNode, name: string, parser: w.Parser<T>): T {
  const value = object(node)[name];
  if (!value) fail(name);
  return parser(JSON.parse(value.literal) as unknown);
}
function list(node: JsonSourceNode, maximum = 256) {
  if (node.literal[0] !== '[' || node.entries.length > maximum)
    fail('bounded list');
  return node.entries.map((value) => value.value);
}
export const flowNodeLimits = { maxAttempts: 3, parallelism: 32, maximumItems: 10000 } as const;

function integerBetween(minimum: number, maximum: number): w.Parser<number> {
  return (value) => {
    const n = w.integer(value);
    if (n < minimum || n > maximum) fail('integer range');
    return n;
  };
}
function map<T>(
  node: JsonSourceNode,
  parse: (value: JsonSourceNode) => T
): Record<string, T> {
  const values = Object.entries(object(node));
  if (values.length > 512) fail('port count');
  return Object.fromEntries(
    values.map(([key, value]) => [portName(key), parse(value)])
  );
}

export function parseFileParseFlowBinding(
  source: JsonSourceNode
): FileParseFlowBinding {
  const type = field(
    source,
    'type',
    w.oneOf(['REFERENCE', 'CONSTANT', 'EVAL'] as const)
  );
  if (type === 'CONSTANT') {
    const raw = closed(source, ['type', 'value']);
    return { type, value: raw.value };
  }
  if (type === 'REFERENCE') {
    const raw = closed(
      source,
      ['type', 'from', 'pointer'],
      ['node', 'loop', 'optional', 'default']
    );
    const from = field(
      source,
      'from',
      w.oneOf(['STAGE_INPUT', 'ITEM', 'NODE_OUTPUT'] as const)
    );
    const value: FileParseFlowReference = {
      type,
      from,
      pointer: field(source, 'pointer', pointer)
    };
    if (raw.node) value.node = field(source, 'node', nodeId);
    if (raw.loop) value.loop = field(source, 'loop', nodeId);
    if (
      (from === 'NODE_OUTPUT') !== Boolean(raw.node) ||
      (from !== 'ITEM' && raw.loop)
    )
      fail('reference identity');
    if (raw.optional) value.optional = field(source, 'optional', w.boolean);
    if (raw.default) value.default = raw.default;
    if ((value.optional === true) !== Boolean(raw.default))
      fail('explicit optional default');
    return value;
  }
  const raw = closed(source, ['type', 'definition', 'resultType', 'inputs']);
  closed(raw.definition, [
    'providerCode',
    'providerContractVersion',
    'dialectVersion',
    'source'
  ]);
  const code = field(raw.definition, 'providerCode', w.text);
  const expression = field(raw.definition, 'source', w.string);
  if (!expression.trim() || new Blob([expression]).size > 4096)
    fail('expression budget');
  const inputs = map(raw.inputs, (value) => {
    const parsed = parseFileParseFlowBinding(value);
    if (parsed.type === 'EVAL') fail('nested EVAL');
    return parsed;
  });
  return {
    type,
    definition: {
      providerCode: code,
      providerContractVersion: field(
        raw.definition,
        'providerContractVersion',
        version
      ),
      dialectVersion: field(raw.definition, 'dialectVersion', version),
      source: expression
    },
    resultType: field(
      source,
      'resultType',
      w.oneOf(['BOOLEAN', 'NUMBER', 'STRING'] as const)
    ),
    inputs
  };
}
function condition(source: JsonSourceNode): FileParseFlowEval {
  const value = parseFileParseFlowBinding(source);
  if (value.type !== 'EVAL' || value.resultType !== 'BOOLEAN')
    fail('BOOLEAN condition');
  return value;
}
// The service compares a BigDecimal. A JS number can round values just over 1 to 1
// or underflow a negative exponent to -0 before the comparison.
export function validFlowConfidence(token: string) {
  if (!/^-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?$/.test(token)) return false;
  const { digits, power } = decimalParts(token);
  if (digits.startsWith('-') || !Number.isSafeInteger(power)) return false;
  return digits === '0' || digits.length + power <= 0 || (digits === '1' && power === 0);
}

function acceptance(source: JsonSourceNode): FileParseFlowAcceptance {
  const fields = closed(
    source,
    [],
    [
      'requiredPaths',
      'minimumFieldCount',
      'minimumTextLength',
      'minimumConfidence',
      'expression'
    ]
  );
  const result: FileParseFlowAcceptance = {};
  if (fields.requiredPaths)
    result.requiredPaths = list(fields.requiredPaths, 10000).map((value) =>
      pointer(JSON.parse(value.literal))
    );
  if (fields.minimumFieldCount)
    result.minimumFieldCount = field(source, 'minimumFieldCount', integerBetween(0, maxInt32));
  if (fields.minimumTextLength)
    result.minimumTextLength = field(source, 'minimumTextLength', integerBetween(0, maxInt32));
  if (fields.minimumConfidence) {
    if (!validFlowConfidence(fields.minimumConfidence.literal)) fail('confidence');
    result.minimumConfidence = fields.minimumConfidence.literal;
  }
  if (fields.expression) result.expression = condition(fields.expression);
  return result;
}

type ParseState = { ids: Set<string>; count: number };
function parseNode(
  source: JsonSourceNode,
  state: ParseState,
  depth: number,
  foreachDepth: number
): FileParseFlowNode {
  if (++state.count > 256 || depth > 8 || foreachDepth > 2)
    fail('structural budget');
  const type = field(source, 'type', nodeType),
    id = field(source, 'id', nodeId);
  if (state.ids.has(id)) fail('duplicate node identity');
  state.ids.add(id);
  const child = (value: JsonSourceNode) =>
    parseNode(value, state, depth + 1, foreachDepth);
  const branch = (value: JsonSourceNode): FileParseFlowBranch => {
    closed(value, ['code', 'body']);
    return {
      code: field(value, 'code', nodeId),
      body: child(value.children.body)
    };
  };
  const uniqueCodes = <T extends { code: string }>(values: T[]) => {
    if (new Set(values.map((value) => value.code)).size !== values.length)
      fail('duplicate branch identity');
    return values;
  };
  switch (type) {
    case 'TOOL': {
      const raw = closed(source, [
        'type',
        'id',
        'tool',
        'inputs',
        'parameters',
        'retry'
      ]);
      closed(raw.tool, ['code', 'version']);
      closed(raw.retry, ['maxAttempts']);
      object(raw.parameters);
      return {
        type,
        id,
        tool: {
          code: field(raw.tool, 'code', toolCode),
          version: field(raw.tool, 'version', version)
        },
        inputs: map(raw.inputs, parseFileParseFlowBinding),
        parameters: raw.parameters,
        retry: {
          maxAttempts: field(raw.retry, 'maxAttempts', integerBetween(1, flowNodeLimits.maxAttempts))
        }
      };
    }
    case 'SEQUENCE': {
      const raw = closed(source, ['type', 'id', 'steps', 'yield']);
      return {
        type,
        id,
        steps: list(raw.steps).map(child),
        yield: parseFileParseFlowBinding(raw.yield)
      };
    }
    case 'SWITCH': {
      const raw = closed(source, ['type', 'id', 'cases', 'default']);
      const cases = list(raw.cases).map((value) => {
        const fields = closed(value, ['code', 'when', 'body']);
        return {
          code: field(value, 'code', nodeId),
          when: condition(fields.when),
          body: child(fields.body)
        };
      });
      const otherwise = branch(raw.default);
      uniqueCodes([...cases, otherwise]);
      return { type, id, cases, default: otherwise };
    }
    case 'PARALLEL': {
      const raw = closed(source, ['type', 'id', 'branches', 'join']),
        branches = uniqueCodes(list(raw.branches).map(branch));
      if (!branches.length) fail('parallel branches');
      return {
        type,
        id,
        branches,
        join: field(source, 'join', w.oneOf(['ALL'] as const))
      };
    }
    case 'FOREACH': {
      const raw = closed(
        source,
        ['type', 'id', 'items', 'parallelism', 'failurePolicy', 'body'],
        ['maximumItems']
      );
      const items = parseFileParseFlowBinding(raw.items);
      if (
        items.type === 'CONSTANT' &&
        items.value.literal[0] === '[' &&
        items.value.entries.length > flowNodeLimits.maximumItems
      )
        fail('collection budget');
      return {
        type,
        id,
        items,
        parallelism: field(source, 'parallelism', integerBetween(1, flowNodeLimits.parallelism)),
        ...(raw.maximumItems
          ? {
              maximumItems: field(
                source,
                'maximumItems',
                integerBetween(1, flowNodeLimits.maximumItems)
              )
            }
          : {}),
        failurePolicy: field(
          source,
          'failurePolicy',
          w.oneOf(['REQUIRE_ALL', 'COLLECT_OUTCOMES'] as const)
        ),
        body: parseNode(raw.body, state, depth + 1, foreachDepth + 1)
      };
    }
    case 'FALLBACK': {
      const raw = closed(source, ['type', 'id', 'attempts', 'continueOn']);
      const attempts = uniqueCodes(
        list(raw.attempts, 4).map((value) => {
          const fields = closed(value, ['code', 'body'], ['acceptance']);
          return {
            code: field(value, 'code', nodeId),
            body: child(fields.body),
            ...(fields.acceptance
              ? { acceptance: acceptance(fields.acceptance) }
              : {})
          };
        })
      );
      if (!attempts.length) fail('fallback attempts');
      const policy = closed(raw.continueOn, [
        'qualityRejected',
        'contentReasons'
      ]);
      const reasons = list(policy.contentReasons, 2).map((value) =>
        contentReason(JSON.parse(value.literal))
      ) as FileParseFlowContentReason[];
      if (new Set(reasons).size !== reasons.length) fail('content reasons');
      return {
        type,
        id,
        attempts,
        continueOn: {
          qualityRejected: field(raw.continueOn, 'qualityRejected', w.boolean),
          contentReasons: reasons
        }
      };
    }
  }
}

export function parseFileParseFlowDefinition(
  value: JsonSourceNode | string
): FileParseFlowDefinition {
  const text = typeof value === 'string' ? value : value.literal;
  if (new Blob([text]).size > 262144) fail('byte budget');
  const source = parseJsonSource(text),
    fields = closed(source, ['schemaVersion', 'body']);
  return {
    schemaVersion: field(
      source,
      'schemaVersion',
      w.oneOf(['file-parse-tool-flow/v1'] as const)
    ),
    body: parseNode(fields.body, { ids: new Set(), count: 0 }, 1, 0)
  };
}

const encode = JSON.stringify;
function objectSource(values: Record<string, string>): string {
  return `{${Object.entries(values)
    .map(([key, value]) => `${encode(key)}:${value}`)
    .join(',')}}`;
}
export function serializeFileParseFlowBinding(
  value: FileParseFlowBinding
): string {
  switch (value.type) {
    case 'CONSTANT':
      return objectSource({
        type: encode(value.type),
        value: value.value.literal
      });
    case 'REFERENCE':
      return objectSource({
        type: encode(value.type),
        from: encode(value.from),
        pointer: encode(value.pointer),
        ...(value.node !== undefined ? { node: encode(value.node) } : {}),
        ...(value.loop !== undefined ? { loop: encode(value.loop) } : {}),
        ...(value.optional !== undefined
          ? { optional: encode(value.optional) }
          : {}),
        ...(value.default !== undefined
          ? { default: value.default.literal }
          : {})
      });
    case 'EVAL':
      return objectSource({
        type: encode(value.type),
        definition: encode(value.definition),
        resultType: encode(value.resultType),
        inputs: objectSource(
          Object.fromEntries(
            Object.entries(value.inputs).map(([key, item]) => [
              key,
              serializeFileParseFlowBinding(item)
            ])
          )
        )
      });
  }
}
function acceptanceSource(value: FileParseFlowAcceptance): string {
  if (value.minimumConfidence !== undefined && !validFlowConfidence(value.minimumConfidence)) fail('confidence');
  return objectSource({
    ...(value.requiredPaths !== undefined
      ? { requiredPaths: encode(value.requiredPaths) }
      : {}),
    ...(value.minimumFieldCount !== undefined
      ? { minimumFieldCount: encode(value.minimumFieldCount) }
      : {}),
    ...(value.minimumTextLength !== undefined
      ? { minimumTextLength: encode(value.minimumTextLength) }
      : {}),
    ...(value.minimumConfidence !== undefined
      ? { minimumConfidence: value.minimumConfidence }
      : {}),
    ...(value.expression
      ? { expression: serializeFileParseFlowBinding(value.expression) }
      : {})
  });
}
function nodeSource(node: FileParseFlowNode): string {
  const branch = (value: FileParseFlowBranch) =>
    objectSource({ code: encode(value.code), body: nodeSource(value.body) });
  const identity = { type: encode(node.type), id: encode(node.id) };
  switch (node.type) {
    case 'TOOL':
      return objectSource({
        ...identity,
        tool: encode(node.tool),
        inputs: objectSource(
          Object.fromEntries(
            Object.entries(node.inputs).map(([key, value]) => [
              key,
              serializeFileParseFlowBinding(value)
            ])
          )
        ),
        parameters: node.parameters.literal,
        retry: encode(node.retry)
      });
    case 'SEQUENCE':
      return objectSource({
        ...identity,
        steps: `[${node.steps.map(nodeSource).join(',')}]`,
        yield: serializeFileParseFlowBinding(node.yield)
      });
    case 'SWITCH':
      return objectSource({
        ...identity,
        cases: `[${node.cases
          .map((value) =>
            objectSource({
              code: encode(value.code),
              when: serializeFileParseFlowBinding(value.when),
              body: nodeSource(value.body)
            })
          )
          .join(',')}]`,
        default: branch(node.default)
      });
    case 'PARALLEL':
      return objectSource({
        ...identity,
        branches: `[${node.branches.map(branch).join(',')}]`,
        join: encode(node.join)
      });
    case 'FOREACH':
      return objectSource({
        ...identity,
        items: serializeFileParseFlowBinding(node.items),
        parallelism: encode(node.parallelism),
        ...(node.maximumItems !== undefined
          ? { maximumItems: encode(node.maximumItems) }
          : {}),
        failurePolicy: encode(node.failurePolicy),
        body: nodeSource(node.body)
      });
    case 'FALLBACK':
      return objectSource({
        ...identity,
        attempts: `[${node.attempts
          .map((value) =>
            objectSource({
              code: encode(value.code),
              body: nodeSource(value.body),
              ...(value.acceptance
                ? { acceptance: acceptanceSource(value.acceptance) }
                : {})
            })
          )
          .join(',')}]`,
        continueOn: encode(node.continueOn)
      });
  }
}
export function serializeFileParseFlowDefinition(
  value: FileParseFlowDefinition
): string {
  const source = objectSource({
    schemaVersion: encode(value.schemaVersion),
    body: nodeSource(value.body)
  });
  parseFileParseFlowDefinition(source);
  return source;
}
