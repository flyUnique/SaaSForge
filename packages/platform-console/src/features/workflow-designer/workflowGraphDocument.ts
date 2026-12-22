import type { WorkflowGraphEdge, WorkflowNodeType } from '../../entities/workflow/types';
import type {
  WorkflowDesignerDocument,
  WorkflowDesignerPoint,
  WorkflowDesignerSelection
} from './workflowDesignerModel';
import {
  primaryInputPort,
  primaryOutputPort,
  validateWorkflowConnection
} from './workflowConnectionPolicy';
import { createWorkflowDesignerNode } from './workflowNodeRegistry';
import { createUniqueEdgeKey, createUniqueNodeKey } from './workflowGraphKeys';
import { workflowInsertionPlacement, workflowPositionAfterNode, workflowUnoccupiedNodePosition } from './workflowGraphPlacement';
import { workflowNodeRenderSize } from './workflowNodeGeometry';

export { createUniqueEdgeKey, createUniqueNodeKey } from './workflowGraphKeys';

export type WorkflowNodeSource = {
  nodeKey: string;
  portKey: string;
};

export type WorkflowNodePlacement = {
  position?: WorkflowDesignerPoint;
  source?: WorkflowNodeSource;
};

export type WorkflowGraphMutationResult = {
  document: WorkflowDesignerDocument;
  selection: WorkflowDesignerSelection;
  removedEdgeKeys: string[];
};

export function addNodeAfterSelection(
  document: WorkflowDesignerDocument,
  nodeType: WorkflowNodeType,
  placement: WorkflowNodePlacement = {}
): WorkflowGraphMutationResult {
  if (placement.source) {
    const source = document.nodes.find((node) => node.nodeKey === placement.source?.nodeKey);
    if (!source?.ports.some((port) => port.portKey === placement.source?.portKey && port.direction === 'output')) {
      return { document, selection: { type: 'none' }, removedEdgeKeys: [] };
    }
    // The UI must preview insertion into a chosen edge before changing an occupied output.
    if (document.edges.some((item) => item.sourceNodeKey === placement.source?.nodeKey
      && item.sourcePort === placement.source?.portKey)) {
      return { document, selection: { type: 'none' }, removedEdgeKeys: [] };
    }
  }
  const position = placement.position ?? positionAfterSource(document, placement.source);
  const created = createWorkflowDesignerNode(document, nodeType, position);
  const node = {
    ...created,
    position: placement.position ?? workflowUnoccupiedNodePosition(document.nodes, created),
    nodeKey: createUniqueNodeKey(document, nodeType)
  };
  let nextDocument: WorkflowDesignerDocument = {
    ...document,
    nodes: [...document.nodes, node]
  };
  if (placement.source) {
    const targetPort = primaryInputPort(node);
    if (targetPort) {
      const validation = validateWorkflowConnection(nextDocument, {
        sourceNodeKey: placement.source.nodeKey,
        sourcePort: placement.source.portKey,
        targetNodeKey: node.nodeKey,
        targetPort
      });
      if (validation.valid) {
        nextDocument = {
          ...nextDocument,
          edges: [
            ...nextDocument.edges,
            edge(
              createUniqueEdgeKey(
                nextDocument,
                placement.source.nodeKey,
                placement.source.portKey,
                node.nodeKey
              ),
              placement.source.nodeKey,
              placement.source.portKey,
              node.nodeKey,
              {}
            )
          ]
        };
      }
    }
  }
  return {
    document: nextDocument,
    selection: { type: 'node', nodeKey: node.nodeKey },
    removedEdgeKeys: []
  };
}

export function insertNodeIntoEdge(
  document: WorkflowDesignerDocument,
  edgeKey: string,
  nodeType: WorkflowNodeType,
  position?: WorkflowDesignerPoint,
  continuationOutputPort?: string
): WorkflowGraphMutationResult {
  const replacedEdge = document.edges.find((item) => item.edgeKey === edgeKey);
  if (!replacedEdge) {
    throw new Error(`Workflow edge not found: ${edgeKey}`);
  }
  const target = document.nodes.find((node) => node.nodeKey === replacedEdge.targetNodeKey);
  const source = document.nodes.find((node) => node.nodeKey === replacedEdge.sourceNodeKey);
  if (!source || !target) {
    throw new Error(`Workflow edge endpoints not found: ${edgeKey}`);
  }

  const created = createWorkflowDesignerNode(document, nodeType, position ?? workflowPositionAfterNode(source));
  const placed = position ? { nodes: document.nodes, position } : workflowInsertionPlacement(document, source.nodeKey, target, created);
  const node = { ...created, nodeKey: createUniqueNodeKey(document, nodeType), position: placed.position };
  const inputPort = primaryInputPort(node);
  const outputPort = continuationOutputPort ?? primaryOutputPort(node);
  if (!inputPort || !outputPort || !node.ports.some((port) => port.direction === 'output' && port.portKey === outputPort)) {
    throw new Error(`Workflow node ${nodeType} requires a valid continuation output to be inserted into an edge`);
  }
  const remainingEdges = document.edges.filter((item) => item.edgeKey !== edgeKey);
  const baseDocument = { ...document, nodes: [...placed.nodes, node], edges: remainingEdges };
  const sourceEdge = edge(
    createUniqueEdgeKey(baseDocument, source.nodeKey, replacedEdge.sourcePort, node.nodeKey),
    source.nodeKey,
    replacedEdge.sourcePort,
    node.nodeKey,
    {}
  );
  const targetEdgeDocument = { ...baseDocument, edges: [...remainingEdges, sourceEdge] };
  const targetEdge = edge(
    createUniqueEdgeKey(targetEdgeDocument, node.nodeKey, outputPort, target.nodeKey),
    node.nodeKey,
    outputPort,
    target.nodeKey,
    replacedEdge.inputMapping
  );
  return {
    document: { ...baseDocument, edges: [...remainingEdges, sourceEdge, { ...replacedEdge, ...targetEdge }] },
    selection: { type: 'node', nodeKey: node.nodeKey },
    removedEdgeKeys: [edgeKey]
  };
}

export function removeNodePort(
  document: WorkflowDesignerDocument,
  nodeKey: string,
  portKey: string
): WorkflowGraphMutationResult {
  const removedEdgeKeys = document.edges
    .filter((item) => item.sourceNodeKey === nodeKey && item.sourcePort === portKey)
    .map((item) => item.edgeKey);
  const removedSet = new Set(removedEdgeKeys);
  const nodes = document.nodes.map((node) => {
    if (node.nodeKey !== nodeKey) {
      return node;
    }
    const ports = node.ports.filter((port) => port.portKey !== portKey);
    return {
      ...node,
      ports,
      config: removePortConfig(node.config, portKey),
      extension: { ...node.extension, ports: ports.map((port) => ({ ...port })) }
    };
  });
  return {
    document: {
      ...document,
      nodes,
      edges: document.edges.filter((item) => !removedSet.has(item.edgeKey))
    },
    selection: { type: 'node', nodeKey },
    removedEdgeKeys
  };
}

function removePortConfig(config: Record<string, unknown>, portKey: string): Record<string, unknown> {
  const next = { ...config };
  if (config.timeoutPort === portKey) delete next.timeoutPort;
  if (config.wait && typeof config.wait === 'object' && !Array.isArray(config.wait)) {
    const wait = { ...config.wait } as Record<string, unknown>;
    if (wait.timeoutPort === portKey) { delete wait.timeoutPort; next.wait = wait; }
  }
  if (Array.isArray(config.branches)) {
    next.branches = config.branches.filter((branch) => (
      !branch || typeof branch !== 'object' || Array.isArray(branch)
        || (branch as Record<string, unknown>).portKey !== portKey
    ));
  }
  if (Array.isArray(config.successPorts)) {
    next.successPorts = config.successPorts.filter((value) => value !== portKey);
  }
  return next;
}

function positionAfterSource(
  document: WorkflowDesignerDocument,
  source?: WorkflowNodeSource
): WorkflowDesignerPoint {
  const sourceNode = source
    ? document.nodes.find((node) => node.nodeKey === source.nodeKey)
    : undefined;
  if (sourceNode) {
    return workflowPositionAfterNode(sourceNode);
  }
  const rightmost = document.nodes.reduce(
    (maximum, node) => Math.max(maximum, node.position.x + workflowNodeRenderSize(node).width),
    0
  );
  return { x: rightmost + 96, y: 160 };
}

function edge(
  edgeKey: string,
  sourceNodeKey: string,
  sourcePort: string,
  targetNodeKey: string,
  inputMapping: Record<string, unknown>
): WorkflowGraphEdge {
  return {
    edgeKey,
    sourceNodeKey,
    sourcePort,
    targetNodeKey,
    inputMapping: { ...inputMapping }
  };
}
