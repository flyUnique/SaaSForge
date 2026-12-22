import { cozeWorkflowNodeId, cozeWorkflowNodeKey } from './cozeWorkflowIds';
import type { WorkflowGraphEdge, WorkflowNodeType } from '../../entities/workflow/types';
import { primaryInputPort, validateWorkflowConnection } from './workflowConnectionPolicy';
import type { WorkflowDesignerDocument, WorkflowDesignerNode, WorkflowDesignerPoint, WorkflowDesignerPort } from './workflowDesignerModel';
import { createUniqueEdgeKey } from './workflowGraphKeys';
import { createWorkflowDesignerNode, getWorkflowNodeDefinition } from './workflowNodeRegistry';

// Coze's 360px cards occupy roughly twice the space of the original editor.
const coordinateScale = 1.8;

const nodeTypes = {
  START: '1',
  END: '2',
  FORM: '20001',
  CONDITION: '20002',
  FORK: '20003',
  JOIN: '20004',
  LOOP: '20005',
  WAIT: '20006',
  APPROVAL: '20007',
  HTTP: '20008',
  TOOL: '20009',
  AGENT: '20010',
  SANDBOX: '20011',
  SUB_WORKFLOW: '20012'
} satisfies Record<WorkflowNodeType, string>;
const localTypes = new Map(Object.entries(nodeTypes).map(([type, id]) => [id, type as WorkflowNodeType]));

export type CozeWorkflowNode = {
  id: string;
  type: string;
  meta: { position: WorkflowDesignerPoint };
  data: {
    nodeMeta: { title: string; description: string };
    saasforgePorts: WorkflowDesignerPort[];
    saasforgeSummary: { label: string; value: string }[];
    saasforgeOrigin?: string;
    saasforgeStatus?: { label: string; tone: string };
  };
};

export type CozeWorkflowEdge = {
  sourceNodeID: string;
  sourcePortID?: string;
  targetNodeID: string;
  targetPortID?: string;
};

export type CozeWorkflowCanvas = { nodes: CozeWorkflowNode[]; edges: CozeWorkflowEdge[] };
export type CozeWorkflowHistory = {
  nodes: Map<string, WorkflowDesignerNode>;
  edges: Map<string, WorkflowGraphEdge>;
};

export function toCozeWorkflowCanvas(document: WorkflowDesignerDocument): CozeWorkflowCanvas {
  return {
    nodes: document.nodes.map(projectNode),
    edges: projectEdges(document).map(({ canvasEdge }) => canvasEdge)
  };
}

function projectEdges(document: WorkflowDesignerDocument) {
  const nodes = new Map(document.nodes.map(node => [node.nodeKey, node]));
  const nativeIds = new Set<string>();
  return document.edges.flatMap(edge => {
    const source = nodes.get(edge.sourceNodeKey);
    const target = nodes.get(edge.targetNodeKey);
    const targetPort = target && primaryInputPort(target);
    if (!source?.ports.some(port => port.direction === 'output' && port.portKey === edge.sourcePort) || !targetPort) return [];
    const canvasEdge = {
      sourceNodeID: cozeWorkflowNodeId(edge.sourceNodeKey),
      sourcePortID: edge.sourcePort,
      targetNodeID: cozeWorkflowNodeId(edge.targetNodeKey),
      targetPortID: targetPort
    };
    // FlowGram's line entity identity includes the node IDs and both port IDs.
    const nativeId = `${canvasEdge.sourceNodeID}_${canvasEdge.sourcePortID}-${canvasEdge.targetNodeID}_${canvasEdge.targetPortID}`;
    if (nativeIds.has(nativeId)) return [];
    nativeIds.add(nativeId);
    return [{ edge, canvasEdge }];
  });
}

function projectNode(node: WorkflowDesignerNode): CozeWorkflowNode {
  const definition = getWorkflowNodeDefinition(node.nodeType);
  return {
    id: cozeWorkflowNodeId(node.nodeKey),
    type: nodeTypes[node.nodeType],
    meta: { position: { x: node.position.x * coordinateScale, y: node.position.y * coordinateScale } },
    data: {
      nodeMeta: {
        title: node.nodeName,
        description: typeof node.extension.description === 'string' ? node.extension.description : definition.description
      },
      saasforgePorts: node.ports.map(port => ({ ...port })),
      saasforgeSummary: definition.summarize(node).map(({ label, value }) => ({ label, value })),
      saasforgeOrigin: cozeWorkflowNodeId(node.nodeKey)
    }
  };
}

export function workflowTypeForCozeNode(type: string) {
  return localTypes.get(type);
}

export function cozeWorkflowNodeTemplates(document: WorkflowDesignerDocument) {
  return Object.keys(nodeTypes).map(type => {
    const node = createWorkflowDesignerNode(document, type as WorkflowNodeType, { x: 0, y: 0 });
    return { ...projectNode(node), nodeType: node.nodeType };
  });
}

export function cozeWorkflowEdgeIdentity(edge: Pick<WorkflowGraphEdge, 'sourceNodeKey' | 'sourcePort' | 'targetNodeKey'>): string {
  return JSON.stringify([edge.sourceNodeKey, edge.sourcePort, edge.targetNodeKey]);
}

export function applyCozeWorkflowCanvas(
  document: WorkflowDesignerDocument,
  canvas: CozeWorkflowCanvas,
  history?: CozeWorkflowHistory
): WorkflowDesignerDocument {
  const currentNodes = new Map(document.nodes.map(node => [node.nodeKey, node]));
  const nodes: WorkflowDesignerNode[] = [];
  const seen = new Set<string>();
  const copiedFrom = new Map<string, string>();
  for (const item of canvas.nodes) {
    const type = workflowTypeForCozeNode(String(item.type));
    const position = item.meta?.position;
    const title = item.data?.nodeMeta?.title;
    const description = item.data?.nodeMeta?.description;
    if (!type || typeof item.id !== 'string' || !item.id
      || !Number.isFinite(position?.x) || !Number.isFinite(position?.y) || typeof title !== 'string') {
      throw new Error('画布包含无法识别的节点。');
    }
    const nodeKey = cozeWorkflowNodeKey(item.id);
    if (seen.has(nodeKey)) throw new Error('画布包含重复节点。');
    seen.add(nodeKey);
    const existing = currentNodes.get(nodeKey) ?? history?.nodes.get(nodeKey);
    if (existing && existing.nodeType !== type) throw new Error('画布节点类型已变化。');
    const origin = typeof item.data.saasforgeOrigin === 'string' ? cozeWorkflowNodeKey(item.data.saasforgeOrigin) : undefined;
    const copy = origin ? currentNodes.get(origin) ?? history?.nodes.get(origin) : undefined;
    if (!existing && copy?.nodeType === type) copiedFrom.set(nodeKey, copy.nodeKey);
    const created = existing ?? (copy?.nodeType === type
      ? { ...structuredClone(copy), sortNo: nextSortNo([...document.nodes, ...nodes]) }
      : createWorkflowDesignerNode({ ...document, nodes: [...document.nodes, ...nodes] }, type, { x: 0, y: 0 }));
    const descriptionChanged = typeof description === 'string'
      && description !== (typeof created.extension.description === 'string'
        ? created.extension.description
        : getWorkflowNodeDefinition(type).description);
    nodes.push({
      ...created,
      nodeKey,
      nodeName: title,
      ...(descriptionChanged ? { extension: { ...created.extension, description } } : {}),
      position: {
        x: projectCoordinate(position.x, existing?.position.x),
        y: projectCoordinate(position.y, existing?.position.y)
      }
    });
  }

  const projectedEdges = projectEdges(document).map(({ edge }) => edge);
  const projectedEdgeKeys = new Set(projectedEdges.map(edge => edge.edgeKey));
  const existingEdges = new Map(projectedEdges.map(edge => [cozeWorkflowEdgeIdentity(edge), edge]));
  const next = { ...document, nodes, edges: [] as WorkflowGraphEdge[] };
  const usedEdgeKeys = new Set<string>();
  const seenEdges = new Set<string>();
  const nodeIndex = new Map(nodes.map(node => [node.nodeKey, node]));
  const candidates = canvas.edges.map(edge => ({
    sourceNodeKey: cozeWorkflowNodeKey(edge.sourceNodeID),
    sourcePort: edge.sourcePortID ?? singleOutput(nodeIndex.get(cozeWorkflowNodeKey(edge.sourceNodeID))),
    targetNodeKey: cozeWorkflowNodeKey(edge.targetNodeID),
    targetPort: edge.targetPortID ?? primaryInputPortRequired(nodeIndex.get(cozeWorkflowNodeKey(edge.targetNodeID)))
  }));
  const finalIdentities = new Set(candidates.map(cozeWorkflowEdgeIdentity));
  const added = new Map(candidates.filter(candidate => !existingEdges.has(cozeWorkflowEdgeIdentity(candidate)))
    .map(candidate => [cozeWorkflowEdgeIdentity(candidate), candidate]));

  for (const candidate of candidates) {
    const identity = cozeWorkflowEdgeIdentity(candidate);
    if (seenEdges.has(identity)) throw new Error('画布包含重复连线。');
    seenEdges.add(identity);
    const existing = existingEdges.get(identity) ?? history?.edges.get(identity);
    const rejected = validateWorkflowConnection(next, candidate);
    if (!existing && !rejected.valid) throw new Error(rejected.message);
    const inherited = existing ?? insertedEdge(projectedEdges, candidate, finalIdentities, added, currentNodes);
    const originalSource = copiedFrom.get(candidate.sourceNodeKey);
    const originalTarget = copiedFrom.get(candidate.targetNodeKey);
    const originalIdentity = originalSource && originalTarget ? cozeWorkflowEdgeIdentity({
      sourceNodeKey: originalSource, sourcePort: candidate.sourcePort, targetNodeKey: originalTarget
    }) : undefined;
    const copiedEdge = originalIdentity ? existingEdges.get(originalIdentity) ?? history?.edges.get(originalIdentity) : undefined;
    const edge = inherited && !usedEdgeKeys.has(inherited.edgeKey)
      ? { ...inherited, ...edgeEndpoints(candidate) }
      : {
        ...structuredClone(copiedEdge ?? { inputMapping: {} }),
        ...edgeEndpoints(candidate),
        edgeKey: createUniqueEdgeKey({ ...next, edges: [...document.edges, ...next.edges] },
          candidate.sourceNodeKey, candidate.sourcePort, candidate.targetNodeKey)
      };
    usedEdgeKeys.add(edge.edgeKey);
    next.edges.push(edge);
  }
  // An incomplete stored draft can contain edges Coze cannot render. Keep them
  // until the author removes them explicitly or removes one of their nodes.
  const hiddenEdges = document.edges.filter(edge => !projectedEdgeKeys.has(edge.edgeKey)
    && (!currentNodes.has(edge.sourceNodeKey) || nodeIndex.has(edge.sourceNodeKey))
    && (!currentNodes.has(edge.targetNodeKey) || nodeIndex.has(edge.targetNodeKey)));
  return {
    ...next,
    nodes: preserveOrder(document.nodes, next.nodes, node => node.nodeKey),
    edges: preserveOrder(document.edges, [...next.edges, ...hiddenEdges], edge => edge.edgeKey)
  };
}

function preserveOrder<T>(previous: T[], next: T[], keyOf: (item: T) => string): T[] {
  const pending = new Map(next.map(item => [keyOf(item), item]));
  const retained: T[] = [];
  for (const item of previous) {
    const key = keyOf(item);
    const nextItem = pending.get(key);
    if (nextItem === undefined) continue;
    retained.push(nextItem);
    pending.delete(key);
  }
  return [...retained, ...pending.values()];
}

function edgeEndpoints(candidate: { sourceNodeKey: string; sourcePort: string; targetNodeKey: string }) {
  return { sourceNodeKey: candidate.sourceNodeKey, sourcePort: candidate.sourcePort, targetNodeKey: candidate.targetNodeKey };
}

function insertedEdge(
  previous: WorkflowGraphEdge[],
  candidate: Pick<WorkflowGraphEdge, 'sourceNodeKey' | 'sourcePort' | 'targetNodeKey'>,
  finalIdentities: ReadonlySet<string>,
  added: ReadonlyMap<string, Pick<WorkflowGraphEdge, 'sourceNodeKey' | 'sourcePort' | 'targetNodeKey'>>,
  previousNodes: ReadonlyMap<string, WorkflowDesignerNode>
) {
  if (previousNodes.has(candidate.sourceNodeKey)) return undefined;
  const matches = previous.filter(edge => edge.targetNodeKey === candidate.targetNodeKey
    && !finalIdentities.has(cozeWorkflowEdgeIdentity(edge))
    && added.has(cozeWorkflowEdgeIdentity({ ...edge, targetNodeKey: candidate.sourceNodeKey })));
  return matches.length === 1 ? matches[0] : undefined;
}

function projectCoordinate(value: number, previous?: number) {
  return previous !== undefined && previous * coordinateScale === value ? previous : value / coordinateScale;
}

function singleOutput(node: WorkflowDesignerNode | undefined) {
  const outputs = node?.ports.filter(port => port.direction === 'output');
  return outputs?.length === 1 ? outputs[0].portKey : '';
}

function primaryInputPortRequired(node: WorkflowDesignerNode | undefined) {
  return node ? primaryInputPort(node) ?? '' : '';
}

function nextSortNo(nodes: WorkflowDesignerNode[]) {
  return Math.max(0, ...nodes.map(node => node.sortNo)) + 10;
}
