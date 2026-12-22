import type {
  WorkflowNodeType,
  WorkflowTemplateDetail,
  WorkflowTemplateDraftInput,
  WorkflowTemplateNode
} from '../../entities/workflow/types';
import type {
  WorkflowDesignerDocument,
  WorkflowDesignerNode,
  WorkflowDesignerPort,
  WorkflowDesignerPoint,
  WorkflowDesignerSize
} from './workflowDesignerModel';
import {
  synchronizeWorkflowNodePorts,
  defaultPortsForWorkflowNodeType,
  minimumSizeForWorkflowNodeType
} from './workflowNodeRegistry';

const DEFAULT_START_X = 80;
const DEFAULT_START_Y = 120;
const DEFAULT_NODE_GAP_X = 280;

const nodeTypes: WorkflowNodeType[] = [
  'START',
  'END',
  'FORM',
  'CONDITION',
  'FORK',
  'JOIN',
  'LOOP',
  'WAIT',
  'APPROVAL',
  'TOOL',
  'AGENT',
  'SANDBOX',
  'HTTP',
  'SUB_WORKFLOW'
];

export function fromTemplateDetail(detail: WorkflowTemplateDetail): WorkflowDesignerDocument {
  if (detail.flowMode !== 'GRAPH' || !detail.graphDefinition) throw new Error('Workflow graph contract is required');
  const nodes = detail.nodes;
  const edges = detail.graphDefinition.edges.map((edge) => ({
      ...structuredClone(edge),
      edgeKey: edge.edgeKey,
      sourceNodeKey: edge.sourceNodeKey,
      sourcePort: edge.sourcePort,
      targetNodeKey: edge.targetNodeKey,
      inputMapping: { ...edge.inputMapping }
    }));
  return {
    metadataScope: detail.metadataScope,
    flowCode: detail.flowCode,
    flowName: detail.flowName,
    flowMode: detail.flowMode,
    version: detail.version,
    status: detail.status,
    nodes: nodes.map((node, index) => {
      const mapped = toDesignerNode(node, detail.graphDefinition.designerPayload, index);
      return synchronizeWorkflowNodePorts(mapped);
    }),
    edges,
    limits: { ...detail.graphDefinition.limits },
    designerPayload: structuredClone(detail.graphDefinition.designerPayload)
  };
}

export function toTemplateDraft(document: WorkflowDesignerDocument): WorkflowTemplateDraftInput {
  if (document.flowMode !== 'GRAPH') throw new Error('Workflow GRAPH mode is required');
  const designerPayload = structuredClone(document.designerPayload ?? {});
  const persistedNodes = designerPayload.nodes && typeof designerPayload.nodes === 'object'
    && !Array.isArray(designerPayload.nodes)
    ? designerPayload.nodes as Record<string, unknown>
    : {};
  return {
    metadataScope: document.metadataScope,
    flowName: document.flowName,
    flowMode: document.flowMode,
    nodes: document.nodes.map(node => toTemplateNode(synchronizeWorkflowNodePorts(node))),
    graphDefinition: {
      edges: document.edges.map((edge) => ({
        ...structuredClone(edge),
        edgeKey: edge.edgeKey,
        sourceNodeKey: edge.sourceNodeKey,
        sourcePort: edge.sourcePort,
        targetNodeKey: edge.targetNodeKey,
        inputMapping: { ...edge.inputMapping }
      })),
      limits: { ...document.limits },
      designerPayload: {
        ...designerPayload,
        nodes: Object.fromEntries(document.nodes.map((node) => [
          node.nodeKey,
          {
            ...layoutRecord(persistedNodes[node.nodeKey]),
            x: node.position.x,
            y: node.position.y,
            width: node.size.width,
            height: node.size.height
          }
        ]))
      }
    }
  };
}

function layoutRecord(value: unknown): Record<string, unknown> {
  return value && typeof value === 'object' && !Array.isArray(value)
    ? structuredClone(value as Record<string, unknown>)
    : {};
}

export function defaultPortsForNodeType(nodeType: WorkflowNodeType): WorkflowDesignerPort[] {
  return defaultPortsForWorkflowNodeType(nodeType);
}

function toDesignerNode(
  node: WorkflowTemplateNode,
  designerPayload: Record<string, unknown>,
  index: number
): WorkflowDesignerNode {
  const nodeType = resolveNodeType(node);
  const layout = resolveNodeLayout(node.nodeKey, nodeType, designerPayload, index);
  return {
    nodeKey: node.nodeKey,
    nodeName: node.nodeName,
    nodeType,
    ownerType: node.ownerType,
    viewCode: node.viewCode,
    sortNo: node.sortNo,
    required: node.required,
    ports: resolvePorts(node.extension.ports, nodeType),
    nextRules: { ...node.nextRules },
    actionSchema: { ...node.actionSchema },
    config: { ...node.config },
    extension: { ...node.extension },
    position: layout.position,
    size: layout.size
  };
}

function toTemplateNode(node: WorkflowDesignerNode): WorkflowTemplateNode {
  return {
    nodeKey: node.nodeKey,
    nodeType: node.nodeType,
    nodeName: node.nodeName,
    ownerType: node.ownerType,
    viewCode: node.viewCode,
    sortNo: node.sortNo,
    required: node.required,
    nextRules: { ...node.nextRules },
    actionSchema: { ...node.actionSchema },
    config: { ...node.config },
    extension: {
      ...node.extension,
      ports: node.ports.map((port) => ({ ...port }))
    }
  };
}

function resolveNodeType(node: WorkflowTemplateNode): WorkflowNodeType {
  const value = node.nodeType;
  if (typeof value === 'string' && nodeTypes.includes(value as WorkflowNodeType)) {
    return value as WorkflowNodeType;
  }
  throw new Error('Workflow nodeType is required');
}

function resolvePorts(value: unknown, nodeType: WorkflowNodeType): WorkflowDesignerPort[] {
  if (value === undefined) return defaultPortsForNodeType(nodeType);
  if (!Array.isArray(value)) throw new Error('Workflow ports are invalid');
  return value.map((item) => {
    if (!item || typeof item !== 'object' || Array.isArray(item)) throw new Error('Workflow ports are invalid');
    const raw = item as Record<string, unknown>;
    if (typeof raw.portKey !== 'string' || !raw.portKey.trim()
        || (raw.direction !== 'input' && raw.direction !== 'output')
        || (raw.label !== undefined && (typeof raw.label !== 'string' || !raw.label.trim()))) {
      throw new Error('Workflow ports are invalid');
    }
    return { portKey: raw.portKey, label: raw.label === undefined ? raw.portKey : raw.label as string, direction: raw.direction };
  });
}

function resolveNodeLayout(
  nodeKey: string,
  nodeType: WorkflowNodeType,
  designerPayload: Record<string, unknown>,
  index: number
): { position: WorkflowDesignerPoint; size: WorkflowDesignerSize } {
  const nodesPayload = designerPayload.nodes;
  const layout = nodesPayload && typeof nodesPayload === 'object' && !Array.isArray(nodesPayload)
    ? (nodesPayload as Record<string, unknown>)[nodeKey]
    : undefined;
  const raw = layout && typeof layout === 'object' && !Array.isArray(layout)
    ? layout as Record<string, unknown>
    : {};
  const minimumSize = minimumSizeForWorkflowNodeType(nodeType);
  return {
    position: {
      x: finiteNumber(raw.x) ?? DEFAULT_START_X + index * DEFAULT_NODE_GAP_X,
      y: finiteNumber(raw.y) ?? DEFAULT_START_Y
    },
    size: {
      width: finiteNumber(raw.width) ?? minimumSize.width,
      height: finiteNumber(raw.height) ?? minimumSize.height
    }
  };
}

function finiteNumber(value: unknown): number | undefined {
  return typeof value === 'number' && Number.isFinite(value) ? value : undefined;
}
