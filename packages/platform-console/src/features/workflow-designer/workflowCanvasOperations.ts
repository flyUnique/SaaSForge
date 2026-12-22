import { workflowNodeRenderSize } from './workflowNodeGeometry';
import type { WorkflowDesignerDocument, WorkflowDesignerNode } from './workflowDesignerModel';

export type WorkflowSelectionArrangement = 'align-left' | 'align-top' | 'distribute-horizontal' | 'distribute-vertical' | 'layout';
export type WorkflowDisplayGroup = { id: string; title: string; description: string; nodeKeys: string[] };

export function arrangeWorkflowSelection(document: WorkflowDesignerDocument, nodeKeys: string[], arrangement: WorkflowSelectionArrangement): WorkflowDesignerDocument {
  const selected = new Set(nodeKeys);
  const nodes = document.nodes.filter((node) => selected.has(node.nodeKey));
  if (nodes.length < 2) return document;
  const positions = new Map(nodes.map((node) => [node.nodeKey, { ...node.position }]));
  if (arrangement === 'align-left' || arrangement === 'align-top') {
    const axis = arrangement === 'align-left' ? 'x' : 'y';
    const minimum = Math.min(...nodes.map((node) => node.position[axis]));
    for (const position of positions.values()) position[axis] = minimum;
  } else if (arrangement === 'layout') {
    const ordered = topologicalOrder(document, nodes);
    const origin = { x: Math.min(...nodes.map((node) => node.position.x)), y: Math.min(...nodes.map((node) => node.position.y)) };
    const levels = new Map<string, number>();
    const columns = new Map<number, WorkflowDesignerNode[]>();
    for (const node of ordered) {
      const parents = document.edges.filter((edge) => edge.targetNodeKey === node.nodeKey && levels.has(edge.sourceNodeKey));
      const level = parents.length ? Math.max(...parents.map((edge) => levels.get(edge.sourceNodeKey)! + 1)) : 0;
      levels.set(node.nodeKey, level);
      columns.set(level, [...(columns.get(level) ?? []), node]);
    }
    let x = origin.x;
    for (const [, column] of [...columns].sort(([a], [b]) => a - b)) {
      let y = origin.y;
      for (const node of column) {
        positions.set(node.nodeKey, { x, y });
        y += workflowNodeRenderSize(node).height + 64;
      }
      x += Math.max(...column.map((node) => workflowNodeRenderSize(node).width)) + 96;
    }
  } else {
    if (nodes.length < 3) return document;
    const axis = arrangement === 'distribute-horizontal' ? 'x' : 'y';
    const dimension = axis === 'x' ? 'width' : 'height';
    const ordered = [...nodes].sort((a, b) => a.position[axis] - b.position[axis]);
    const last = ordered[ordered.length - 1];
    const space = last.position[axis] + workflowNodeRenderSize(last)[dimension] - ordered[0].position[axis];
    const gap = (space - ordered.reduce((sum, node) => sum + workflowNodeRenderSize(node)[dimension], 0)) / (ordered.length - 1);
    let cursor = ordered[0].position[axis];
    ordered.forEach((node) => {
      positions.get(node.nodeKey)![axis] = cursor;
      cursor += workflowNodeRenderSize(node)[dimension] + gap;
    });
  }
  return { ...document, nodes: document.nodes.map((node) => positions.has(node.nodeKey) ? { ...node, position: positions.get(node.nodeKey)! } : node) };
}

// Process each selected node once; unfinished and cyclic graphs remain editable.
function topologicalOrder(document: WorkflowDesignerDocument, nodes: WorkflowDesignerNode[]) {
  const remaining = new Map(nodes.map((node) => [node.nodeKey, node]));
  const ordered: WorkflowDesignerNode[] = [];
  while (remaining.size > 0) {
    const next = [...remaining.values()].find((node) => !document.edges.some((edge) => edge.targetNodeKey === node.nodeKey && remaining.has(edge.sourceNodeKey))) ?? remaining.values().next().value!;
    ordered.push(next);
    remaining.delete(next.nodeKey);
  }
  return ordered;
}

export function readWorkflowDisplayGroups(document: WorkflowDesignerDocument): WorkflowDisplayGroup[] {
  const groups = document.designerPayload?.displayGroups;
  if (!Array.isArray(groups)) return [];
  return groups.flatMap((entry) => {
    if (!entry || typeof entry !== 'object' || Array.isArray(entry)) return [];
    const group = entry as Record<string, unknown>;
    if (typeof group.id !== 'string' || typeof group.title !== 'string' || !Array.isArray(group.nodeKeys)) return [];
    return [{ id: group.id, title: group.title, description: typeof group.description === 'string' ? group.description : '', nodeKeys: group.nodeKeys.filter((key): key is string => typeof key === 'string') }];
  });
}

export function addWorkflowDisplayGroup(document: WorkflowDesignerDocument, nodeKeys: string[], title: string, description: string): WorkflowDesignerDocument {
  const keys = nodeKeys.filter((key) => document.nodes.some((node) => node.nodeKey === key));
  if (keys.length === 0 || !title.trim()) return document;
  const rawGroups = Array.isArray(document.designerPayload?.displayGroups) ? document.designerPayload.displayGroups : [];
  const ids = new Set(readWorkflowDisplayGroups(document).map((group) => group.id));
  let counter = 1;
  while (ids.has(`group-${counter}`)) counter += 1;
  return { ...document, designerPayload: { ...document.designerPayload, displayGroups: [...rawGroups, { id: `group-${counter}`, title: title.trim(), description, nodeKeys: keys }] } };
}

export function removeWorkflowDisplayGroup(document: WorkflowDesignerDocument, groupId: string): WorkflowDesignerDocument {
  const groups = document.designerPayload?.displayGroups;
  if (!Array.isArray(groups)) return document;
  return { ...document, designerPayload: { ...document.designerPayload, displayGroups: groups.filter((entry) => !entry || typeof entry !== 'object' || (entry as Record<string, unknown>).id !== groupId) } };
}

export function workflowPickerAnchor(x: number, y: number, bounds: { width: number; height: number }) {
  return { x: Math.max(12, Math.min(x, bounds.width - 372)), y: Math.max(12, Math.min(y, bounds.height - 360)) };
}
