import type {
  FileParseExpressionProvider,
  FileParseToolOption
} from '../../../packages/platform-console/src/shared/api/fileParsingToolFlowApi';
import {
  parseFileParseFlowDefinition,
  type FileParseFlowNode,
  type FileParseFlowBinding
} from '../../../packages/platform-console/src/shared/api/fileParsingToolFlowContract';
import {
  schemaEntryErrors,
  schemaRequired,
  schemaProperties,
  schemaType,
  type JsonSchema
} from '../../../packages/platform-console/src/shared/ui/JsonEditor/jsonSchemaEditorModel';
import { jsonSourceToEntry } from '../../../packages/platform-console/src/shared/ui/JsonEditor/jsonSourceEditorModel';
import { nodeChildren } from '../../../packages/platform-console/src/features/file-parsing/tool-flow/fileParseToolFlowModel';
import {
  flowBindingContext,
  flowConstant,
  schemaAtPointer
} from '../../../packages/platform-console/src/features/file-parsing/tool-flow/fileParseFlowSchemas';
import { canonicalJsonValue } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import { MockFailure } from './runtime';
import type catalogSnapshot from './parseToolCatalog.json';
import type schemaSnapshot from './parseStageSchemas.json';

// AviatorSafeV1Provider is shared by standalone debugging and the flow designer.
export const flowExpressionProvider: FileParseExpressionProvider = {
  coordinates: { providerCode: 'AVIATOR', providerContractVersion: '1', dialectVersion: 'SAFE_V1' },
  securityProfileVersion: 'AVIATOR_SAFE_V1',
  engineArtifactVersion: '5.4.4',
  authoringProfile: {},
  capabilities: { supportedResultTypes: ['BOOLEAN'], deterministic: true, functions: [], implementation: {} }
};

export function createFlowCatalog(catalog: typeof catalogSnapshot, schemas: typeof schemaSnapshot) {
  // Three distinct port pairs across the thirteen native FileParseFlowStageSchemas.
  const stageSchemas = schemas.stages.map(({ ports, ...stage }) => ({
    ...stage,
    ...schemas.ports[ports as keyof typeof schemas.ports]
  }));
  const flowTools = catalog.map(({ descriptor }) => ({
    descriptor,
    requiresTargetBinding: descriptor.effectClass !== 'PURE'
  })) as FileParseToolOption[];
  return { stageSchemas, flowTools };
}

type Cost = {
  staticNodes: number;
  dynamicNodes: number;
  toolAttempts: number;
  expressionEvaluations: number;
  persistedOutputBytes: number;
};

function invalid(message: string): never {
  throw new MockFailure(message, 400, 'FILE_PARSE_FLOW_INVALID');
}

function checkExpression(binding: Extract<FileParseFlowBinding, { type: 'EVAL' }>) {
  const { coordinates, capabilities } = flowExpressionProvider;
  const { providerCode, providerContractVersion, dialectVersion } = binding.definition;
  if (
    providerCode !== coordinates.providerCode ||
    providerContractVersion !== coordinates.providerContractVersion ||
    dialectVersion !== coordinates.dialectVersion ||
    !capabilities.supportedResultTypes.includes(binding.resultType)
  )
    invalid('表达式提供者、版本或结果类型未注册');
}

function parseDefinition(value: unknown) {
  try {
    return parseFileParseFlowDefinition(canonicalJsonValue(value, 262144));
  } catch (error) {
    invalid('流程定义无效或超出限制 · ' + (error instanceof Error ? error.message : '请检查 JSON'));
  }
}

// Mirrors FileParseFlowCostAnalyzer on the local descriptors. Preview never runs a Tool or EVAL.
export function previewFlow(
  { stageSchemas, flowTools }: ReturnType<typeof createFlowCatalog>,
  stage: string,
  definition: unknown
) {
  const contract = stageSchemas.find((item) => item.stage === stage);
  if (!contract) invalid('未知的流程阶段');
  const flow = parseDefinition(definition);
  const input = contract.input.schema;
  function bindingSchema(binding: FileParseFlowBinding, node: string) {
    if (binding.type === 'EVAL') return { type: binding.resultType.toLowerCase() };
    if (binding.type === 'CONSTANT') return undefined;
    const scope = flowBindingContext(flow, node, flowTools, input);
    const source =
      binding.from === 'STAGE_INPUT'
        ? input
        : binding.from === 'NODE_OUTPUT'
          ? scope.nodes.find((item) => item.id === binding.node)?.schema
          : (binding.loop ? scope.loops.find((item) => item.id === binding.loop) : scope.loops.at(-1))?.schema;
    return source && schemaAtPointer(source, binding.pointer);
  }
  function visit(node: FileParseFlowNode): Cost {
    if (node.type === 'TOOL') {
      const descriptor = flowTools.find(
        ({ descriptor: d }) => d.code === node.tool.code && d.version === node.tool.version
      )?.descriptor;
      if (!descriptor || !descriptor.allowedStages.some((code) => code === stage))
        invalid(node.id + ' 的工具未注册或不适用于当前阶段');
      const attempts = node.retry.maxAttempts;
      if (attempts > descriptor.retryContract.maximumAttempts) invalid(node.id + ' 的最大尝试次数超过工具限制');
      const ports = schemaProperties(descriptor.inputSchema);
      if (schemaRequired(descriptor.inputSchema).some((k) => !Object.prototype.hasOwnProperty.call(node.inputs, k)))
        invalid(node.id + ' 缺少必填工具输入');
      if (
        descriptor.code === 'expression.eval' &&
        (node.inputs.value?.type !== 'EVAL' || node.inputs.value.resultType !== 'BOOLEAN')
      )
        invalid(node.id + ' 的 expression.eval@1 必须绑定 BOOLEAN 表达式，请将 value 的绑定类型改为“表达式”');
      const errors = schemaEntryErrors(descriptor.parameterSchema, jsonSourceToEntry(node.parameters));
      if (errors.length) invalid(node.id + ' 工具参数错误 · ' + errors[0]);
      let evaluations = 0;
      for (const [key, binding] of Object.entries(node.inputs)) {
        if (!Object.prototype.hasOwnProperty.call(ports, key)) invalid(node.id + ' 未声明输入 ' + key);
        const port = ports[key]!;
        if (binding.type === 'CONSTANT') {
          if (schemaEntryErrors(port, jsonSourceToEntry(binding.value)).length)
            invalid(node.id + ' 输入 ' + key + ' 常量不符合字段要求');
        } else {
          if (binding.type === 'EVAL') {
            checkExpression(binding);
            evaluations++;
          }
          const source = bindingSchema(binding, node.id);
          if (!source || !compatible(port, source)) invalid(node.id + ' 输入 ' + key + ' 类型不匹配或引用不可用');
        }
      }
      return {
        staticNodes: 1,
        dynamicNodes: 1,
        toolAttempts: attempts,
        expressionEvaluations: evaluations * attempts,
        persistedOutputBytes: descriptor.resourceLimits.maximumOutputBytes * attempts
      };
    }
    let multiple = 1,
      evaluations = 0;
    if (node.type === 'FOREACH') {
      const collection = bindingSchema(node.items, node.id);
      if (
        !collection ||
        schemaType(collection) !== 'array' ||
        !['PAGE_MANIFEST', 'GROUP_MANIFEST', 'REGION_MANIFEST'].includes(String(collection['x-flow-port'])) ||
        typeof collection.maxItems !== 'number'
      )
        invalid(node.id + ' 需要有长度上限的集合清单');
      multiple = Math.min(collection.maxItems, node.maximumItems ?? collection.maxItems);
      if (multiple > 10000) invalid(node.id + ' 遍历数量超过限制');
    } else if (node.type === 'SWITCH') {
      node.cases.forEach(({ when }) => checkExpression(when));
      evaluations = node.cases.length;
    } else if (node.type === 'FALLBACK') {
      for (const { acceptance } of node.attempts)
        if (acceptance?.expression) {
          checkExpression(acceptance.expression);
          evaluations++;
        }
    } else if (node.type === 'SEQUENCE' && node.yield.type === 'EVAL') {
      checkExpression(node.yield);
      evaluations = 1;
    }
    const children = nodeChildren(node).map(visit);
    const aggregate = (key: keyof Cost) =>
      children.reduce(
        (total, c) => (node.type === 'SWITCH' && key !== 'staticNodes' ? Math.max(total, c[key]) : total + c[key]),
        0
      );
    return {
      staticNodes: 1 + aggregate('staticNodes'),
      dynamicNodes: 1 + multiple * aggregate('dynamicNodes'),
      toolAttempts: multiple * aggregate('toolAttempts'),
      expressionEvaluations: evaluations + multiple * aggregate('expressionEvaluations'),
      persistedOutputBytes: 262144 + multiple * aggregate('persistedOutputBytes')
    };
  }
  const cost = visit(flow.body);
  const { outputs } = flowBindingContext(flow, flow.body.id, flowTools, input);
  const expected = contract.output.schema;
  function checkOutput(node: FileParseFlowNode) {
    if (node.type === 'SWITCH' || node.type === 'FALLBACK') {
      nodeChildren(node).forEach(checkOutput);
      return;
    }
    const actual = outputs[node.id];
    const constant = actual && flowConstant(actual);
    if (constant) {
      const errors = schemaEntryErrors(expected, jsonSourceToEntry(constant));
      if (errors.length) invalid(stage + ' 阶段输出不符合要求 · ' + errors.join('，'));
      return;
    }
    if (!actual || !compatible(expected, actual)) invalid(stage + ' 阶段输出类型与声明不一致');
    const fields = schemaProperties(actual);
    const missing = schemaRequired(expected).filter((key) => !schemaRequired(actual).includes(key) || !fields[key]);
    if (missing.length) invalid(stage + ' 阶段输出缺少必填字段 ' + missing.join('、'));
  }
  checkOutput(flow.body);
  if (['CLEAN', 'MAP', 'AGGREGATE'].includes(stage)) {
    cost.toolAttempts *= 3;
    cost.expressionEvaluations *= 3;
    cost.persistedOutputBytes *= 3;
  }
  if (cost.dynamicNodes > 50000 || cost.expressionEvaluations > 100000 || cost.persistedOutputBytes > 67108864)
    invalid('流程最坏情况下的展开量超过预算');
  return {
    stageContract: contract,
    cost: Object.fromEntries(Object.entries(cost).map(([key, value]) => [key, String(value)]))
  };
}

function compatible(port: JsonSchema, source: JsonSchema) {
  const role = port['x-flow-port'];
  return schemaType(port) === schemaType(source) && (!role || role === 'JSON' || role === source['x-flow-port']);
}
