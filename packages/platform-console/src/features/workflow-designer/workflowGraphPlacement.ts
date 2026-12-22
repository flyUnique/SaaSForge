import type { WorkflowDesignerDocument, WorkflowDesignerNode, WorkflowDesignerPoint } from './workflowDesignerModel';
import { workflowNodeRenderSize } from './workflowNodeGeometry';

const NODE_GAP = 48;
const CONNECTION_GAP = 96;

export function workflowPositionAfterNode(node: WorkflowDesignerNode): WorkflowDesignerPoint {
  return { x: node.position.x + workflowNodeRenderSize(node).width + CONNECTION_GAP, y: node.position.y };
}

export function workflowUnoccupiedNodePosition(
  nodes: WorkflowDesignerNode[],
  node: WorkflowDesignerNode
): WorkflowDesignerPoint {
  const size = workflowNodeRenderSize(node);
  const position = { ...node.position };
  let collision: WorkflowDesignerNode | undefined;
  do {
    collision = nodes.find((existing) => {
      const existingSize = workflowNodeRenderSize(existing);
      return position.x < existing.position.x + existingSize.width + NODE_GAP
        && position.x + size.width + NODE_GAP > existing.position.x
        && position.y < existing.position.y + existingSize.height + NODE_GAP
        && position.y + size.height + NODE_GAP > existing.position.y;
    });
    if (collision) position.y = collision.position.y + workflowNodeRenderSize(collision).height + NODE_GAP;
  } while (collision);
  return position;
}

export function workflowInsertionPlacement(
  document: WorkflowDesignerDocument,
  sourceNodeKey: string,
  target: WorkflowDesignerNode,
  inserted: WorkflowDesignerNode
): { nodes: WorkflowDesignerNode[]; position: WorkflowDesignerPoint } {
  const downstream = new Set<string>();
  const pending = [target.nodeKey];
  while (pending.length > 0) {
    const nodeKey = pending.pop() as string;
    if (nodeKey === sourceNodeKey || downstream.has(nodeKey)) continue;
    downstream.add(nodeKey);
    document.edges.filter((edge) => edge.sourceNodeKey === nodeKey).forEach((edge) => pending.push(edge.targetNodeKey));
  }
  const stationaryNodes = document.nodes.filter((node) => !downstream.has(node.nodeKey));
  const position = workflowUnoccupiedNodePosition(stationaryNodes, inserted);
  const fixedNodes = [...stationaryNodes, { ...inserted, position }];
  const movingNodes = document.nodes.filter((node) => downstream.has(node.nodeKey));
  let shiftX = Math.max(0, position.x + workflowNodeRenderSize(inserted).width + CONNECTION_GAP - target.position.x);
  let previousShift: number;
  do {
    previousShift = shiftX;
    for (const node of movingNodes) {
      const size = workflowNodeRenderSize(node);
      for (const fixed of fixedNodes) {
        const fixedSize = workflowNodeRenderSize(fixed);
        if (node.position.y < fixed.position.y + fixedSize.height + NODE_GAP
          && node.position.y + size.height + NODE_GAP > fixed.position.y
          && node.position.x + shiftX < fixed.position.x + fixedSize.width + NODE_GAP
          && node.position.x + shiftX + size.width + NODE_GAP > fixed.position.x) {
          shiftX = fixed.position.x + fixedSize.width + NODE_GAP - node.position.x;
        }
      }
    }
  } while (shiftX > previousShift);
  return {
    position,
    nodes: document.nodes.map((node) => downstream.has(node.nodeKey) && shiftX > 0
      ? { ...node, position: { ...node.position, x: node.position.x + shiftX } }
      : node)
  };
}
