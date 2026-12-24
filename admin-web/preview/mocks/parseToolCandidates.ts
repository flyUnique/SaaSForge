import { parseJsonForSubmission } from '../../../packages/platform-console/src/shared/utils/jsonSource';
import {
  canSerializeJsonNumber,
  JsonNumberPrecisionError
} from '../../../packages/platform-console/src/shared/utils/jsonNumber';
import { at } from './goldenComparison';
import { MockFailure, type Fields } from './runtime';

// Preserve numeric tokens across the standalone candidate editor, transformations
// and artifact download. Older browsers must reject lossy conversions explicitly.
const json = JSON as JSON & { rawJSON?: (source: string) => unknown; isRawJSON?: (value: unknown) => boolean };
export function candidateCommand(source: string): Fields {
  const raw = json.rawJSON;
  if (raw)
    return JSON.parse(source, (_key, value, context?: { source: string }) =>
      typeof value === 'number' && context && !canSerializeJsonNumber(context.source, value)
        ? raw(context.source)
        : value
    );
  try {
    return parseJsonForSubmission(source) as Fields;
  } catch (error) {
    if (error instanceof JsonNumberPrecisionError) throw new MockFailure(error.message);
    throw error;
  }
}

export function objectValue(value: unknown, label: string) {
  if (!value || typeof value !== 'object' || Array.isArray(value) || json.isRawJSON?.(value))
    throw new MockFailure('请提供 ' + label + ' 对象');
  return value as Fields;
}

// Only the comparison examples are simulated. Never evaluate user text as JS.
export function expressionResult(input: Fields, execution: Fields) {
  const source = String(objectValue(execution.definition, '表达式').source).trim();
  if (source === 'true' || source === 'false') return { value: source === 'true' };
  const match = /^([A-Za-z_]\w*)\s*(>=|<=|>|<|==|!=)\s*(-?\d+(?:\.\d+)?)$/.exec(source);
  if (!match || typeof input[match[1]] !== 'number')
    throw new MockFailure('演示支持 true、false 和数值比较，例如 amount >= 100');
  const left = Number(input[match[1]]),
    right = Number(match[3]);
  const outcomes: Record<string, boolean> = {
    '>': left > right,
    '<': left < right,
    '>=': left >= right,
    '<=': left <= right,
    '==': left === right,
    '!=': left !== right
  };
  return { value: outcomes[match[2]] };
}

function trim(value: unknown): unknown {
  if (json.isRawJSON?.(value)) return value;
  if (typeof value === 'string') return value.trim();
  if (Array.isArray(value)) return value.map(trim);
  if (value && typeof value === 'object')
    return Object.fromEntries(Object.entries(value).map(([k, v]) => [k, trim(v)]));
  return value;
}

function mapCandidate(candidate: Fields, rules: Fields) {
  if (!Array.isArray(rules.fields) || !rules.fields.length) throw new MockFailure('请配置 rules.fields 字段映射');
  return Object.fromEntries(
    rules.fields.map((item) => {
      const { source, target } = objectValue(item, '映射规则');
      if (
        typeof source !== 'string' ||
        !source.startsWith('/') ||
        typeof target !== 'string' ||
        !/^\/[^/]+$/.test(target)
      )
        throw new MockFailure('请提供来源路径和单层目标路径，例如 /title');
      const value = at(candidate, source);
      if (value === undefined) throw new MockFailure('来源字段不存在 ' + source);
      return [target.slice(1), value];
    })
  );
}

export function candidateOutput(toolCode: string, input: Fields, parameters: Fields, sessionId: string, runId: string) {
  const multiple = toolCode === 'candidate.collect-pages' || toolCode === 'builtin.aggregate';
  const values = multiple ? input.candidates : [input.candidate];
  if (!Array.isArray(values) || !values.length) throw new MockFailure('请提供非空 candidates 数组');
  const items = values.map((value) => objectValue(value, 'candidate'));
  if (toolCode === 'candidate.collect-pages') return { extractedCandidate: { pages: items }, sourceArtifactIds: [] };
  const rules = objectValue(parameters.rules ?? {}, 'rules');
  let value: unknown = items[0];
  if (toolCode === 'builtin.map') value = mapCandidate(items[0], rules);
  if (toolCode === 'builtin.aggregate') value = Object.fromEntries(items.flatMap((item) => Object.entries(item)));
  if (toolCode === 'candidate.normalize' || (toolCode === 'builtin.clean' && rules.trim === true)) value = trim(value);
  return {
    projection: {
      source: { toolDebugSessionId: sessionId, toolDebugRunId: runId, rootCodes: ['TEST_INPUT'] },
      candidates: [
        {
          rootCode: 'TEST_INPUT',
          sourceRefs: items.map((_, i) => (multiple ? '/candidates/' + i : '/candidate')),
          value
        }
      ],
      retainedProblems: [],
      problemSources: [],
      transformations: [],
      executions: []
    }
  };
}
