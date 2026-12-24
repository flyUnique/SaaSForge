import type {
  WorkflowTemplateDetail,
  WorkflowNodeType,
  WorkflowTemplateDraftInput
} from '../../../packages/platform-console/src/entities/workflow/types';
import {
  defaultPortsForNodeType,
  fromTemplateDetail
} from '../../../packages/platform-console/src/features/workflow-designer/workflowGraphMapper';
import { validateDesignerDocument } from '../../../packages/platform-console/src/features/workflow-designer/workflowDesignerValidation';
import { contentDigest, type Fields, type DemoRequest, record } from './runtime';

export type Template = WorkflowTemplateDetail & { id: string; revision: string; updatedAt: string };

export function demoWorkflow(
  flowCode: string,
  flowName: string,
  id: string,
  metadataScope: 'TENANT' | 'APP',
  review: boolean
): Template {
  const updatedAt = new Date().toISOString();
  const node = (
    nodeKey: string,
    nodeName: string,
    nodeType: WorkflowNodeType,
    sortNo: number,
    config: Fields = {}
  ) => ({
    nodeKey,
    nodeName,
    nodeType,
    sortNo,
    config,
    ownerType: 'PLATFORM',
    viewCode: nodeKey,
    required: true,
    nextRules: {},
    actionSchema: nodeType === 'FORM' ? { actions: ['SAVE_DRAFT', 'SUBMIT'] } : {},
    extension: { ports: defaultPortsForNodeType(nodeType) }
  });
  const edge = (sourceNodeKey: string, targetNodeKey: string, sourcePort = 'success') => ({
    edgeKey: [sourceNodeKey, targetNodeKey, sourcePort].join('-'),
    sourceNodeKey,
    targetNodeKey,
    sourcePort,
    inputMapping: {}
  });
  const fields = review ? [{ path: 'title', type: 'STRING', required: true, nullable: false }] : [];
  const nodes = [
    node('start', '开始', 'START', 10, {
      startInput: { schemaVersion: 1, mode: review ? 'DECLARED' : 'EMPTY', fields }
    })
  ];
  if (review)
    nodes.push(
      node('collect', '填写申请', 'FORM', 20, {
        form: {
          schemaVersion: 1,
          fields: [
            { key: 'reason', label: '申请说明', type: 'TEXT', required: true },
            { key: 'verified', label: '已核对信息', type: 'BOOLEAN', required: false }
          ]
        }
      }),
      node('review', '审核申请', 'APPROVAL', 30, {
        policy: { mode: 'FIRST_DECISION' },
        assigneePolicy: { userIds: ['1001'] },
        deadline: { mode: 'RELATIVE', seconds: 86400 }
      })
    );
  nodes.push(node('end', '结束', 'END', 40));
  const graphDefinition = {
    edges: review
      ? [
          edge('start', 'collect'),
          edge('collect', 'review'),
          edge('review', 'end', 'approved'),
          edge('review', 'end', 'rejected')
        ]
      : [edge('start', 'end')],
    limits: {},
    designerPayload: {
      nodes: Object.fromEntries(
        nodes.map((item, i) => [item.nodeKey, { x: 96 + 310 * i, y: 160, width: 232, height: 116 }])
      )
    }
  };
  return {
    id,
    flowCode,
    flowName,
    metadataScope,
    flowMode: 'GRAPH',
    nodes,
    graphDefinition,
    status: review ? 'PUBLISHED' : 'DRAFT',
    publishedAt: review ? updatedAt : undefined,
    updatedAt,
    revision: '1',
    version: 1
  };
}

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

export function startFields(template: WorkflowTemplateDraftInput): Fields[] {
  const start = template.nodes.find((node) => node.nodeType === 'START');
  const declaration = start?.config.startInput as { fields?: Fields[] } | undefined;
  return (declaration?.fields ?? []).map((field) => ({ ...field, elementType: field.elementType ?? null }));
}

export function designer(request: DemoRequest, templates: Template[]) {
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
  const draft = body.draft as WorkflowTemplateDraftInput;
  const item = record(
    templates,
    (row) => row.flowCode === body.flowCode && row.version === body.version && row.metadataScope === draft.metadataScope
  );
  return analyze(item, draft, request);
}

async function analyze(item: Template, draft: WorkflowTemplateDraftInput, { path, body }: DemoRequest) {
  const { authoringDigest, revisionDigest } = await digests(item, draft);
  const { flowCode, version, id: templateId } = item;
  const diagnostics = validation(draft).errors;
  const fields = startFields(draft).map((field) => ({ ...field, label: field.path, enumValues: [] }));
  const document = fromTemplateDetail({ ...item, ...draft });
  if (path === '/workflows/designer/node-tests') {
    const node = document.nodes.find((node) => node.nodeKey === body.nodeKey);
    const port = node?.ports.find((port) => port.direction === 'output')?.portKey;
    return {
      mode: body.mode,
      status: 'SUCCEEDED',
      templateId,
      authoringDigest,
      nodeKey: body.nodeKey,
      edgeKey: body.edgeKey,
      diagnostics,
      output: body.sampleInput,
      selectedPorts: port ? [port] : []
    };
  }
  return {
    templateId,
    flowCode,
    version,
    authoringDigest,
    revisionDigest,
    diagnostics,
    nativeConditionAvailable: true,
    nativeConditionUnavailableReason: null,
    nodes: document.nodes.map((node) => ({
      nodeKey: node.nodeKey,
      inputFields: node.nodeType === 'START' ? fields : [],
      argumentFields: [],
      argumentsSchema: {},
      availableInputs:
        node.nodeType === 'START'
          ? []
          : fields.map((field) => ({
              ...field,
              referenceKey: field.label,
              sourceNodeKey: 'start',
              sourcePort: 'success',
              available: true,
              argumentReference: true
            })),
      inputAvailable: true,
      runtimeAvailable: true,
      testModes: ['CONDITION', 'LOOP'].includes(node.nodeType)
        ? ['CONDITION']
        : node.nodeType === 'TOOL'
          ? ['ARGUMENTS']
          : ['FORM', 'APPROVAL', 'END'].includes(node.nodeType)
            ? ['SAMPLE_OUTPUT']
            : [],
      outputPorts: node.ports
        .filter((port) => port.direction === 'output')
        .map(({ portKey }) => ({ portKey, available: true, fields }))
    })),
    edges: document.edges.map((edge) => ({
      ...edge,
      sourceFields: fields,
      targetFields: [],
      available: true,
      runtimeAvailable: true,
      testModes: ['MAPPING']
    }))
  };
}
