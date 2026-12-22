import { describe, expect, it } from 'vitest';

import type { WorkflowNodeType } from '../../entities/workflow/types';
import type { WorkflowDesignerDocument, WorkflowDesignerNode } from './workflowDesignerModel';
import { createWorkflowDesignerNode } from './workflowNodeRegistry';
import { primaryOutputPort, validateWorkflowConnection, workflowConnectionNeedsFanOutConfirmation } from './workflowConnectionPolicy';

describe('workflowConnectionPolicy', () => {
  it('accepts an output-to-input connection between different nodes', () => {
    const document = graph(node('START', 'start'), node('FORM', 'form'));

    expect(validateWorkflowConnection(document, {
      sourceNodeKey: 'start',
      sourcePort: 'success',
      targetNodeKey: 'form',
      targetPort: 'in'
    })).toEqual({ valid: true });
  });

  it('keeps same-output fan-out structurally valid but requires an explicit interaction confirmation', () => {
    const document = {
      ...graph(node('START', 'start'), node('FORM', 'form'), node('END', 'end')),
      edges: [edge('existing', 'start', 'success', 'form')]
    };
    const candidate = { sourceNodeKey: 'start', sourcePort: 'success', targetNodeKey: 'end', targetPort: 'in' };

    expect(validateWorkflowConnection(document, candidate)).toEqual({ valid: true });
    expect(workflowConnectionNeedsFanOutConfirmation(document, candidate)).toBe(true);
    expect(workflowConnectionNeedsFanOutConfirmation(document, candidate, { ignoreEdgeKey: 'existing' })).toBe(false);
  });

  it('does not require confirmation for an unused output or for reconnecting an existing fan-out target', () => {
    const document = {
      ...graph(node('CONDITION', 'condition'), node('FORM', 'form'), node('FORM', 'other'), node('END', 'end')),
      edges: [edge('first', 'condition', 'true', 'form'), edge('second', 'condition', 'true', 'other')]
    };
    const candidate = { sourceNodeKey: 'condition', sourcePort: 'false', targetNodeKey: 'end', targetPort: 'in' };

    expect(workflowConnectionNeedsFanOutConfirmation(document, candidate)).toBe(false);
    expect(workflowConnectionNeedsFanOutConfirmation(document, { ...candidate, sourcePort: 'true' }, { ignoreEdgeKey: 'first' })).toBe(false);
  });

  it('does not guess the first branch or a success port when the source has multiple outputs', () => {
    expect(primaryOutputPort(node('CONDITION', 'condition'))).toBeUndefined();
    const form = node('FORM', 'form');
    form.ports.push({ portKey: 'error', label: '失败', direction: 'output' });
    expect(primaryOutputPort(form)).toBeUndefined();
    expect(primaryOutputPort(node('FORM', 'single'))).toBe('success');
  });

  it.each([
    {
      name: 'input port as source',
      candidate: { sourceNodeKey: 'form', sourcePort: 'in', targetNodeKey: 'end', targetPort: 'in' },
      code: 'SOURCE_PORT_NOT_OUTPUT'
    },
    {
      name: 'output port as target',
      candidate: { sourceNodeKey: 'start', sourcePort: 'success', targetNodeKey: 'condition', targetPort: 'true' },
      code: 'TARGET_PORT_NOT_INPUT'
    },
    {
      name: 'self connection',
      candidate: { sourceNodeKey: 'form', sourcePort: 'success', targetNodeKey: 'form', targetPort: 'in' },
      code: 'SELF_CONNECTION'
    },
    {
      name: 'missing source port',
      candidate: { sourceNodeKey: 'start', sourcePort: 'missing', targetNodeKey: 'end', targetPort: 'in' },
      code: 'SOURCE_PORT_MISSING'
    },
    {
      name: 'missing target port',
      candidate: { sourceNodeKey: 'start', sourcePort: 'success', targetNodeKey: 'end', targetPort: 'missing' },
      code: 'TARGET_PORT_MISSING'
    }
  ])('rejects $name', ({ candidate, code }) => {
    const document = graph(
      node('START', 'start'),
      node('FORM', 'form'),
      node('CONDITION', 'condition'),
      node('END', 'end')
    );

    expect(validateWorkflowConnection(document, candidate)).toMatchObject({ valid: false, code });
  });

  it('rejects an exact duplicate edge', () => {
    const document = {
      ...graph(node('START', 'start'), node('END', 'end')),
      edges: [edge('start-success-end', 'start', 'success', 'end')]
    };

    expect(validateWorkflowConnection(document, {
      sourceNodeKey: 'start',
      sourcePort: 'success',
      targetNodeKey: 'end',
      targetPort: 'in'
    })).toMatchObject({ valid: false, code: 'DUPLICATE_EDGE' });
  });

  it('allows multiple incoming edges only for JOIN and LOOP nodes', () => {
    const baseNodes = [
      node('START', 'start'),
      node('FORM', 'left'),
      node('FORM', 'right'),
      node('FORM', 'form'),
      node('JOIN', 'join'),
      node('LOOP', 'loop')
    ];
    const formDocument = {
      ...graph(...baseNodes),
      edges: [edge('left-success-form', 'left', 'success', 'form')]
    };
    expect(validateWorkflowConnection(formDocument, {
      sourceNodeKey: 'right', sourcePort: 'success', targetNodeKey: 'form', targetPort: 'in'
    })).toMatchObject({ valid: false, code: 'MULTIPLE_INCOMING_NOT_ALLOWED' });

    const joinDocument = {
      ...graph(...baseNodes),
      edges: [edge('left-success-join', 'left', 'success', 'join')]
    };
    expect(validateWorkflowConnection(joinDocument, {
      sourceNodeKey: 'right', sourcePort: 'success', targetNodeKey: 'join', targetPort: 'in'
    })).toEqual({ valid: true });

    const loopDocument = {
      ...graph(...baseNodes),
      edges: [edge('left-success-loop', 'left', 'success', 'loop')]
    };
    expect(validateWorkflowConnection(loopDocument, {
      sourceNodeKey: 'right', sourcePort: 'success', targetNodeKey: 'loop', targetPort: 'in'
    })).toEqual({ valid: true });
  });
});

function graph(...nodes: WorkflowDesignerNode[]): WorkflowDesignerDocument {
  return {
    flowCode: 'connection-test',
    flowName: 'Connection test',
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
