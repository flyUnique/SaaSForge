import type { WorkflowNodeType } from '../../entities/workflow/types';
import type { WorkflowDesignerDocument, WorkflowDesignerNode } from './workflowDesignerModel';

export type WorkflowConnectionCandidate = {
  sourceNodeKey: string;
  sourcePort: string;
  targetNodeKey: string;
  targetPort: string;
};

export type WorkflowConnectionRejectionCode =
  | 'SOURCE_NODE_MISSING'
  | 'TARGET_NODE_MISSING'
  | 'SOURCE_PORT_MISSING'
  | 'TARGET_PORT_MISSING'
  | 'SOURCE_PORT_NOT_OUTPUT'
  | 'TARGET_PORT_NOT_INPUT'
  | 'SELF_CONNECTION'
  | 'DUPLICATE_EDGE'
  | 'MULTIPLE_INCOMING_NOT_ALLOWED';

export type WorkflowConnectionValidation =
  | { valid: true }
  | { valid: false; code: WorkflowConnectionRejectionCode; message: string };

export type WorkflowConnectionValidationOptions = {
  ignoreEdgeKey?: string;
};

export function validateWorkflowConnection(
  document: WorkflowDesignerDocument,
  candidate: WorkflowConnectionCandidate,
  options: WorkflowConnectionValidationOptions = {}
): WorkflowConnectionValidation {
  const sourceNode = findNode(document, candidate.sourceNodeKey);
  if (!sourceNode) {
    return rejected('SOURCE_NODE_MISSING', '来源节点不存在');
  }
  const targetNode = findNode(document, candidate.targetNodeKey);
  if (!targetNode) {
    return rejected('TARGET_NODE_MISSING', '目标节点不存在');
  }
  if (sourceNode.nodeKey === targetNode.nodeKey) {
    return rejected('SELF_CONNECTION', '节点不能连接到自身');
  }

  const sourcePort = sourceNode.ports.find((port) => port.portKey === candidate.sourcePort);
  if (!sourcePort) {
    return rejected('SOURCE_PORT_MISSING', `来源端口不存在：${candidate.sourcePort}`);
  }
  if (sourcePort.direction !== 'output') {
    return rejected('SOURCE_PORT_NOT_OUTPUT', '只能从输出端口开始连接');
  }

  const targetPort = targetNode.ports.find((port) => port.portKey === candidate.targetPort);
  if (!targetPort) {
    return rejected('TARGET_PORT_MISSING', `目标端口不存在：${candidate.targetPort}`);
  }
  if (targetPort.direction !== 'input') {
    return rejected('TARGET_PORT_NOT_INPUT', '连接只能结束在输入端口');
  }

  const otherEdges = document.edges.filter((edge) => edge.edgeKey !== options.ignoreEdgeKey);
  const duplicated = otherEdges.some((edge) => (
    edge.sourceNodeKey === candidate.sourceNodeKey
      && edge.sourcePort === candidate.sourcePort
      && edge.targetNodeKey === candidate.targetNodeKey
  ));
  if (duplicated) {
    return rejected('DUPLICATE_EDGE', '相同来源、端口和目标的连接已经存在');
  }

  const incomingCount = otherEdges.filter((edge) => edge.targetNodeKey === candidate.targetNodeKey).length;
  if (incomingCount > 0 && !allowsMultipleIncoming(targetNode.nodeType)) {
    return rejected('MULTIPLE_INCOMING_NOT_ALLOWED', '只有汇聚或循环节点允许多条入边');
  }
  return { valid: true };
}

export function primaryInputPort(node: WorkflowDesignerNode): string | undefined {
  return node.ports.find((port) => port.direction === 'input')?.portKey;
}

export function primaryOutputPort(node: WorkflowDesignerNode): string | undefined {
  const outputs = node.ports.filter((port) => port.direction === 'output');
  return outputs.length === 1 ? outputs[0].portKey : undefined;
}

/** Same-output fan-out is valid at runtime, but adding it must be an explicit author choice. */
export function workflowConnectionNeedsFanOutConfirmation(
  document: WorkflowDesignerDocument,
  candidate: WorkflowConnectionCandidate,
  options: WorkflowConnectionValidationOptions = {}
): boolean {
  const previous = document.edges.find((edge) => edge.edgeKey === options.ignoreEdgeKey);
  if (previous?.sourceNodeKey === candidate.sourceNodeKey && previous.sourcePort === candidate.sourcePort) {
    return false;
  }
  return document.edges.some((edge) => edge.edgeKey !== options.ignoreEdgeKey
    && edge.sourceNodeKey === candidate.sourceNodeKey && edge.sourcePort === candidate.sourcePort);
}

function findNode(document: WorkflowDesignerDocument, nodeKey: string) {
  return document.nodes.find((node) => node.nodeKey === nodeKey);
}

function allowsMultipleIncoming(nodeType: WorkflowNodeType) {
  return nodeType === 'JOIN' || nodeType === 'LOOP';
}

function rejected(code: WorkflowConnectionRejectionCode, message: string): WorkflowConnectionValidation {
  return { valid: false, code, message };
}
