import { describe, expect, it } from 'vitest';

import type { WorkflowNodeType } from '../../entities/workflow/types';
import type { WorkflowDesignerDocument, WorkflowDesignerNode } from './workflowDesignerModel';
import {
  addNodeAfterSelection,
  createUniqueEdgeKey,
  createUniqueNodeKey,
  insertNodeIntoEdge,
  removeNodePort
} from './workflowGraphDocument';
import { createWorkflowDesignerNode } from './workflowNodeRegistry';

describe('workflowGraphDocument', () => {
  it('allocates deterministic node and edge keys', () => {
    const document = {
      ...graph(node('FORM', 'form-1'), node('FORM', 'form-3')),
      edges: [edge('start-success-end', 'start', 'success', 'end')]
    };

    expect(createUniqueNodeKey(document, 'FORM')).toBe('form-2');
    expect(createUniqueEdgeKey(document, 'start', 'success', 'end')).toBe('start-success-end-2');
  });

  it('adds a node from an output source and connects it in one immutable mutation', () => {
    const start = node('START', 'start');
    const document = graph(start);

    const result = addNodeAfterSelection(document, 'FORM', {
      position: { x: 320, y: 180 },
      source: { nodeKey: 'start', portKey: 'success' }
    });

    expect(result.selection).toEqual({ type: 'node', nodeKey: 'form-1' });
    expect(result.document.nodes).toHaveLength(2);
    expect(result.document.nodes[1]).toMatchObject({
      nodeKey: 'form-1',
      position: { x: 320, y: 180 }
    });
    expect(result.document.edges).toEqual([
      edge('start-success-form-1', 'start', 'success', 'form-1')
    ]);
    expect(document).toEqual(graph(start));
  });

  it('inserts a node into an edge and keeps input mapping on the target-side edge', () => {
    const document = {
      ...graph(node('START', 'start'), node('END', 'end')),
      edges: [{
        ...edge('start-success-end', 'start', 'success', 'end'),
        inputMapping: { customerId: '$.customer.id' }
      }]
    };

    const result = insertNodeIntoEdge(document, 'start-success-end', 'FORM', { x: 300, y: 160 });

    expect(result.document.nodes.map((item) => item.nodeKey)).toEqual(['start', 'end', 'form-1']);
    expect(result.document.edges).toEqual([
      edge('start-success-form-1', 'start', 'success', 'form-1'),
      {
        ...edge('form-1-success-end', 'form-1', 'success', 'end'),
        inputMapping: { customerId: '$.customer.id' }
      }
    ]);
    expect(result.removedEdgeKeys).toEqual(['start-success-end']);
  });

  it('retains unknown edge extensions when inserting before the target', () => {
    const document = { ...graph(node('START', 'start'), node('END', 'end')), edges: [{ ...edge('original', 'start', 'success', 'end'), future: { value: true } }] };
    const result = insertNodeIntoEdge(document, 'original', 'FORM');
    expect(result.document.edges[1]).toMatchObject({ future: { value: true } });
  });

  it.each([1, 2])('does not silently append a parallel path to an output with %i existing successors', (count) => {
    const document = {
      ...graph(node('START', 'start'), node('FORM', 'form'), node('END', 'end')),
      edges: [edge('existing-form', 'start', 'success', 'form'), edge('existing-end', 'start', 'success', 'end')].slice(0, count)
    };

    const result = addNodeAfterSelection(document, 'CONDITION', { source: { nodeKey: 'start', portKey: 'success' } });

    expect(result.document).toBe(document);
    expect(result.selection).toEqual({ type: 'none' });
  });

  it('requires an explicit continuation output when inserting a branching node', () => {
    const document = { ...graph(node('START', 'start'), node('END', 'end')), edges: [edge('original', 'start', 'success', 'end')] };

    expect(() => insertNodeIntoEdge(document, 'original', 'CONDITION')).toThrow(/output/i);
    expect(() => insertNodeIntoEdge(document, 'original', 'CONDITION', undefined, 'missing')).toThrow(/output/i);
  });

  it('inserts on the chosen branch while preserving the original target mapping, extensions, and sibling path', () => {
    const document = {
      ...graph(node('START', 'start'), node('FORM', 'form'), node('END', 'end')),
      edges: [
        { ...edge('original', 'start', 'success', 'form'), inputMapping: { customerId: '$.customer.id' }, future: { version: 2 } },
        edge('sibling', 'start', 'success', 'end')
      ]
    };

    const result = insertNodeIntoEdge(document, 'original', 'CONDITION', undefined, 'false');

    expect(result.document.edges).toEqual([
      edge('sibling', 'start', 'success', 'end'),
      edge('start-success-condition-1', 'start', 'success', 'condition-1'),
      { ...edge('condition-1-false-form', 'condition-1', 'false', 'form'), inputMapping: { customerId: '$.customer.id' }, future: { version: 2 } }
    ]);
    expect(result.removedEdgeKeys).toEqual(['original']);
    expect(document.nodes).toHaveLength(3);
  });

  it('places a second branch successor below the existing rendered card', () => {
    const first = addNodeAfterSelection(graph(node('CONDITION', 'condition')), 'FORM', { source: { nodeKey: 'condition', portKey: 'true' } });
    const second = addNodeAfterSelection(first.document, 'FORM', { source: { nodeKey: 'condition', portKey: 'false' } });

    expect(second.document.nodes[1].position).toEqual({ x: 328, y: 0 });
    expect(second.document.nodes[2].position).toEqual({ x: 328, y: 188 });
  });

  it('makes room for an inserted card by shifting its downstream path without moving sibling nodes', () => {
    const document = {
      ...graph(
        { ...node('START', 'start'), position: { x: 80, y: 120 } },
        { ...node('FORM', 'form'), position: { x: 380, y: 120 } },
        { ...node('END', 'end'), position: { x: 700, y: 120 } },
        { ...node('FORM', 'sibling'), position: { x: 380, y: 400 } }
      ),
      edges: [edge('original', 'start', 'success', 'form'), edge('next', 'form', 'success', 'end'), edge('other', 'start', 'success', 'sibling')]
    };

    const result = insertNodeIntoEdge(document, 'original', 'CONDITION', undefined, 'true');

    expect(result.document.nodes.map((item) => [item.nodeKey, item.position])).toEqual([
      ['start', { x: 80, y: 120 }], ['form', { x: 684, y: 120 }], ['end', { x: 1004, y: 120 }],
      ['sibling', { x: 380, y: 400 }], ['condition-1', { x: 356, y: 120 }]
    ]);
    expect(document.nodes[1].position.x).toBe(380);
  });

  it('keeps shifted downstream cards clear of unrelated cards', () => {
    const document = {
      ...graph(
        { ...node('START', 'start'), position: { x: 80, y: 120 } },
        { ...node('FORM', 'form'), position: { x: 380, y: 120 } },
        { ...node('FORM', 'unrelated'), position: { x: 800, y: 120 } }
      ),
      edges: [edge('original', 'start', 'success', 'form')]
    };

    const result = insertNodeIntoEdge(document, 'original', 'FORM');

    expect(result.document.nodes.find((item) => item.nodeKey === 'form')?.position).toEqual({ x: 1080, y: 120 });
    expect(result.document.nodes.find((item) => item.nodeKey === 'unrelated')).toBe(document.nodes[2]);
  });

  it('rejects a stale or input-only source without creating an orphan node', () => {
    const document = graph(node('FORM', 'form'));
    expect(addNodeAfterSelection(document, 'FORM', { source: { nodeKey: 'form', portKey: 'in' } }).document).toBe(document);
    expect(addNodeAfterSelection(document, 'FORM', { source: { nodeKey: 'missing', portKey: 'success' } }).document).toBe(document);
  });

  it('removes a dynamic port and reports every removed edge', () => {
    const fork = node('FORK', 'fork');
    const document = {
      ...graph(fork, node('FORM', 'left'), node('FORM', 'right')),
      edges: [
        edge('fork-branch-1-left', 'fork', 'branch-1', 'left'),
        edge('fork-branch-2-right', 'fork', 'branch-2', 'right')
      ]
    };

    const result = removeNodePort(document, 'fork', 'branch-1');

    expect(result.removedEdgeKeys).toEqual(['fork-branch-1-left']);
    expect(result.document.edges.map((item) => item.edgeKey)).toEqual(['fork-branch-2-right']);
    expect(result.document.nodes[0].ports.map((port) => port.portKey)).toEqual(['in', 'branch-2']);
    expect(result.document.nodes[0].extension.ports).toEqual(result.document.nodes[0].ports);
  });
});

function graph(...nodes: WorkflowDesignerNode[]): WorkflowDesignerDocument {
  return {
    flowCode: 'document-test',
    flowName: 'Document test',
    metadataScope: 'APP',
    flowMode: 'GRAPH',
    version: 1,
    status: 'DRAFT',
    nodes,
    edges: [],
    limits: {}
  };
}

function node(type: WorkflowNodeType, nodeKey: string): WorkflowDesignerNode {
  return {
    ...createWorkflowDesignerNode(graph(), type, { x: 0, y: 0 }),
    nodeKey
  };
}

function edge(edgeKey: string, sourceNodeKey: string, sourcePort: string, targetNodeKey: string) {
  return { edgeKey, sourceNodeKey, sourcePort, targetNodeKey, inputMapping: {} };
}
