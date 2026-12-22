import { describe, expect, it } from 'vitest';
import { arrangeWorkflowSelection, addWorkflowDisplayGroup, readWorkflowDisplayGroups } from './workflowCanvasOperations';
import { createWorkflowDesignerNode } from './workflowNodeRegistry';
import type { WorkflowDesignerDocument } from './workflowDesignerModel';

function fixture(): WorkflowDesignerDocument {
  const document: WorkflowDesignerDocument = { flowCode: 'test', flowName: 'Test', metadataScope: 'APP', flowMode: 'GRAPH', version: 1, status: 'DRAFT', nodes: [], edges: [], limits: {}, designerPayload: { future: { keep: true }, canvas: { zoom: 1 } } };
  document.nodes = ['a', 'b', 'c', 'outside'].map((nodeKey, index) => ({ ...createWorkflowDesignerNode(document, 'FORM', { x: index * 400, y: index * 160 }), nodeKey }));
  return document;
}

describe('workflow canvas operations', () => {
  it('aligns selected nodes without moving unselected nodes or discarding unknown payload', () => {
    const document = fixture();
    const next = arrangeWorkflowSelection(document, ['a', 'b', 'c'], 'align-top');
    expect(next.nodes.map((node) => node.position.y)).toEqual([0, 0, 0, 480]);
    expect(next.nodes[3]).toBe(document.nodes[3]);
    expect(next.designerPayload).toEqual({ future: { keep: true }, canvas: { zoom: 1 } });
  });

  it('distributes horizontal gaps by node width and keeps selection endpoints fixed', () => {
    const document = fixture();
    document.nodes[1].position.x = 300;
    document.nodes[1].size.width = 300;
    const next = arrangeWorkflowSelection(document, ['a', 'b', 'c'], 'distribute-horizontal');
    expect(next.nodes[0].position.x).toBe(0);
    expect(next.nodes[1].position.x).toBe(366);
    expect(next.nodes[2].position.x).toBe(800);
    expect(next.nodes[3]).toBe(document.nodes[3]);
  });

  it('lays out a selected cycle with bounded traversal and preserves every unselected node', () => {
    const document = fixture();
    document.edges = [{ edgeKey: 'ab', sourceNodeKey: 'a', sourcePort: 'success', targetNodeKey: 'b', inputMapping: {} }, { edgeKey: 'ba', sourceNodeKey: 'b', sourcePort: 'success', targetNodeKey: 'a', inputMapping: {} }];
    const next = arrangeWorkflowSelection(document, ['a', 'b'], 'layout');
    expect(next.nodes[0].position).not.toEqual(next.nodes[1].position);
    expect(next.nodes[2]).toBe(document.nodes[2]);
    expect(next.nodes[3]).toBe(document.nodes[3]);
    expect(next.edges).toBe(document.edges);
  });

  it('reserves the rendered height of a large branch card when arranging a column', () => {
    const document = fixture();
    document.nodes[0].ports = Array.from({ length: 8 }, (_, index) => ({ portKey: `branch-${index}`, label: `分支 ${index}`, direction: 'output' as const }));
    const next = arrangeWorkflowSelection(document, ['a', 'b'], 'layout');
    expect(next.nodes[1].position.y - next.nodes[0].position.y).toBeGreaterThanOrEqual(112 + 8 * 28 + 64);
    expect(next.nodes[0].size).toEqual(document.nodes[0].size);
  });

  it('stores title and notes exclusively as designer metadata and retains unknown fields', () => {
    const document = fixture();
    const next = addWorkflowDisplayGroup(document, ['a', 'b'], '资料收集', '仅用于展示');
    expect(next.nodes).toBe(document.nodes);
    expect(next.edges).toBe(document.edges);
    expect(next.limits).toBe(document.limits);
    expect(next.designerPayload).toMatchObject({ future: { keep: true }, canvas: { zoom: 1 } });
    expect(readWorkflowDisplayGroups(next)).toEqual([{ id: 'group-1', title: '资料收集', description: '仅用于展示', nodeKeys: ['a', 'b'] }]);
  });
});
