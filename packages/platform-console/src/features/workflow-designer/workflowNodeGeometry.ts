import type { WorkflowDesignerNode } from './workflowDesignerModel';
import { minimumSizeForWorkflowNodeType } from './workflowNodeRegistry';

export const WORKFLOW_OUTPUT_ROW_HEIGHT = 28;
export const WORKFLOW_OUTPUT_BOTTOM_INSET = 12;

export function workflowNodeRenderSize(node: Pick<WorkflowDesignerNode, 'nodeType' | 'size' | 'ports'>) {
  const minimum = minimumSizeForWorkflowNodeType(node.nodeType);
  const outputCount = node.ports.filter((port) => port.direction === 'output').length;
  const height = node.nodeType === 'START' || node.nodeType === 'END'
    ? minimum.height : Math.max(minimum.height, 112 + outputCount * WORKFLOW_OUTPUT_ROW_HEIGHT);
  return {
    width: Math.max(Number.isFinite(node.size.width) ? node.size.width : minimum.width, minimum.width),
    height: Math.max(Number.isFinite(node.size.height) ? node.size.height : height, height)
  };
}
