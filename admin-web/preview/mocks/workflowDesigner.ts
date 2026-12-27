import type { WorkflowTemplateDraftInput } from '../../../packages/platform-console/src/entities/workflow/types';
import { fromTemplateDetail } from '../../../packages/platform-console/src/features/workflow-designer/workflowGraphMapper';
import type { Template } from './workflowFixtures';
import { validateDesignerDocument } from '../../../packages/platform-console/src/features/workflow-designer/workflowDesignerValidation';
import { contentDigest, type DemoRequest, MockFailure, record } from './runtime';
import { workflowFields, endOutput, mapInput } from './workflowData';
import type { WorkflowToolSamples } from './workflowToolSamples';
import { conditionPorts } from './workflowCondition';
import type {
  WorkflowDesignerNodeTestRequest,
  WorkflowDesignerNodeTestResult
} from '../../../packages/platform-console/src/entities/workflow/designerAnalysisTypes';

export function validation(draft: WorkflowTemplateDraftInput) {
  const doc = fromTemplateDetail({ ...draft, flowCode: 'preview', version: 1, status: 'DRAFT' });
  const errors = validateDesignerDocument(doc).filter((issue) => issue.severity !== 'warning');
  return { valid: !errors.length, errors };
}

export async function digests(detail: Template, draft: WorkflowTemplateDraftInput = detail) {
  const { id, flowCode, version, revision } = detail;
  const { metadataScope, flowName, flowMode, nodes, graphDefinition } = draft;
  const authoringDigest = await contentDigest({
    flowCode,
    version,
    draft: { metadataScope, flowName, flowMode, nodes, graphDefinition: { ...graphDefinition, designerPayload: {} } }
  });
  const revisionDigest = await contentDigest({ id, revision });
  return { authoringDigest, revisionDigest };
}

export function designer(request: DemoRequest, templates: Template[], tools: WorkflowToolSamples) {
  const { path, body } = request;
  if (path === '/workflows/designer/catalog')
    return {
      sandboxTemplates: [{ metadataScope: 'APP', code: 'node-runtime', version: 1, displayName: 'Node.js 运行环境' }],
      sandboxProfiles: [{ metadataScope: 'GLOBAL', code: 'standard', version: 1, displayName: '标准规格' }],
      sandboxProviderRoutes: [
        { metadataScope: 'GLOBAL', code: 'local-process', version: 1, displayName: '本地进程路由' }
      ],
      loopReducerKeys: ['collect-all'],
      nodeCapabilities: [],
      toolCapabilities: []
    };
  if (path.startsWith('/workflows/designer/node-tests/')) return tools.get(path.split('/').at(-1)!);
  const draft = body.draft as WorkflowTemplateDraftInput;
  const item = record(
    templates,
    (row) => row.flowCode === body.flowCode && row.version === body.version && row.metadataScope === draft.metadataScope
  );
  return analyze(item, draft, request, tools);
}

async function analyze(
  item: Template,
  draft: WorkflowTemplateDraftInput,
  { path, body }: DemoRequest,
  tools: WorkflowToolSamples
) {
  const { authoringDigest, revisionDigest } = await digests(item, draft);
  const { flowCode, version, id: templateId } = item;
  if (path === '/workflows/designer/node-tests') {
    return sample(body as WorkflowDesignerNodeTestRequest, templateId, authoringDigest, tools);
  }
  const fields = workflowFields(draft);
  const edges = draft.graphDefinition.edges;
  return {
    templateId,
    flowCode,
    version,
    authoringDigest,
    revisionDigest,
    diagnostics: validation(draft).errors,
    nativeConditionAvailable: true,
    nativeConditionUnavailableReason: null,
    nodes: draft.nodes.map((node) => {
      const input = fields.input(node.nodeKey);
      const incoming = edges.filter((edge) => edge.targetNodeKey === node.nodeKey);
      const source = incoming.length === 1 ? incoming[0] : undefined;
      const ports = edges.filter((edge) => edge.sourceNodeKey === node.nodeKey);
      return {
        nodeKey: node.nodeKey,
        inputFields: input ?? [],
        argumentFields: [],
        argumentsSchema: {},
        availableInputs: (input ?? []).map((field) => ({
          ...field,
          referenceKey: field.path.includes('.') ? null : field.path,
          sourceNodeKey: source?.sourceNodeKey ?? node.nodeKey,
          sourcePort: source?.sourcePort,
          available: true,
          argumentReference: !field.path.includes('.')
        })),
        inputAvailable: input !== undefined,
        unavailableReason: input ? undefined : 'WORKFLOW_DATA_SCHEMA_UNAVAILABLE',
        runtimeAvailable: true,
        testModes: ['CONDITION', 'LOOP'].includes(node.nodeType)
          ? ['CONDITION']
          : node.nodeType === 'TOOL'
            ? tools.supported(draft.metadataScope, node.config)
              ? ['ARGUMENTS', 'TOOL']
              : ['ARGUMENTS']
            : ['FORM', 'APPROVAL', 'END'].includes(node.nodeType)
              ? ['SAMPLE_OUTPUT']
              : [],
        outputPorts: ports
          .filter((edge, i) => ports.findIndex((row) => row.sourcePort === edge.sourcePort) === i)
          .map((edge) => {
            const output = fields.source(edge);
            return {
              portKey: edge.sourcePort,
              available: !!output,
              fields: output ?? []
            };
          })
      };
    }),
    edges: edges.map((edge) => {
      const sourceFields = fields.source(edge);
      const targetFields = fields.target(edge);
      const available = !!sourceFields && !!targetFields;
      return {
        ...edge,
        sourceFields: sourceFields ?? [],
        targetFields: targetFields ?? [],
        available,
        unavailableReason: available ? undefined : 'WORKFLOW_DATA_SCHEMA_UNAVAILABLE',
        runtimeAvailable: available || !Object.keys(edge.inputMapping).length,
        testModes: available ? ['MAPPING'] : []
      };
    })
  };
}

async function sample(
  request: WorkflowDesignerNodeTestRequest,
  templateId: string,
  authoringDigest: string,
  tools: WorkflowToolSamples
): Promise<WorkflowDesignerNodeTestResult> {
  const { draft, mode, nodeKey, edgeKey, sampleInput } = request;
  const fields = workflowFields(draft);
  const result: WorkflowDesignerNodeTestResult = {
    mode,
    nodeKey,
    edgeKey,
    templateId,
    authoringDigest,
    status: 'SUCCEEDED',
    output: {},
    selectedPorts: [],
    diagnostics: []
  };
  try {
    if (mode === 'MAPPING') {
      const edge = record(draft.graphDefinition.edges, (item) => item.edgeKey === edgeKey);
      result.output = mapInput(edge, sampleInput, fields.source(edge) ?? []);
      return result;
    }
    const node = record(draft.nodes, (item) => item.nodeKey === nodeKey);
    const input = fields.input(node.nodeKey);
    if (mode === 'SAMPLE_OUTPUT' && node.nodeType === 'END')
      result.output = endOutput(node.config, sampleInput, input ?? []);
    else if (mode === 'SAMPLE_OUTPUT' && ['FORM', 'APPROVAL'].includes(node.nodeType)) result.output = sampleInput;
    else if ((mode === 'ARGUMENTS' || mode === 'TOOL') && node.nodeType === 'TOOL')
      return tools.check(request, node.config, result);
    else if (mode === 'CONDITION' && ['CONDITION', 'LOOP'].includes(node.nodeType)) {
      if (!input)
        return {
          ...result,
          status: 'UNSUPPORTED',
          unavailableReason: 'WORKFLOW_DATA_SCHEMA_UNAVAILABLE'
        };
      result.selectedPorts = conditionPorts(node, sampleInput, input, {
        flowCode: request.flowCode,
        version: request.version,
        authoringDigest
      });
    } else
      return {
        ...result,
        status: 'UNSUPPORTED',
        unavailableReason: 'WORKFLOW_TOOL_TEST_EXECUTION_UNAVAILABLE'
      };
  } catch (error) {
    if (!(error instanceof MockFailure)) throw error;
    if (error.code)
      return {
        ...result,
        status: 'UNSUPPORTED',
        unavailableReason: error.code
      };
    const field =
      mode === 'MAPPING'
        ? 'inputMapping'
        : mode === 'CONDITION'
          ? 'condition'
          : mode === 'SAMPLE_OUTPUT'
            ? 'end'
            : 'arguments';
    result.status = 'FAILED';
    result.diagnostics = [
      {
        code: 'WORKFLOW_SAMPLE_INPUT_INVALID',
        message: error.message,
        field,
        nodeKey,
        edgeKey
      }
    ];
  }
  return result;
}
