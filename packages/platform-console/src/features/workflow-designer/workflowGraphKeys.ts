import type { WorkflowNodeType } from '../../entities/workflow/types';
import type { WorkflowDesignerDocument } from './workflowDesignerModel';

export function createUniqueNodeKey(
  document: WorkflowDesignerDocument,
  nodeType: WorkflowNodeType
): string {
  const baseKey = nodeType.toLowerCase().replace(/_/g, '-');
  const usedKeys = new Set(document.nodes.map((node) => node.nodeKey));
  for (let index = 1; index <= usedKeys.size + 1; index += 1) {
    const candidate = `${baseKey}-${index}`;
    if (!usedKeys.has(candidate)) {
      return candidate;
    }
  }
  throw new Error(`Unable to allocate workflow node key for ${nodeType}`);
}

export function createUniqueEdgeKey(
  document: WorkflowDesignerDocument,
  sourceNodeKey: string,
  sourcePort: string,
  targetNodeKey: string
): string {
  const baseKey = `${sourceNodeKey}-${sourcePort}-${targetNodeKey}`;
  const usedKeys = new Set(document.edges.map((edge) => edge.edgeKey));
  if (!usedKeys.has(baseKey)) {
    return baseKey;
  }
  for (let suffix = 2; suffix <= usedKeys.size + 2; suffix += 1) {
    const candidate = `${baseKey}-${suffix}`;
    if (!usedKeys.has(candidate)) {
      return candidate;
    }
  }
  throw new Error(`Unable to allocate workflow edge key for ${baseKey}`);
}
