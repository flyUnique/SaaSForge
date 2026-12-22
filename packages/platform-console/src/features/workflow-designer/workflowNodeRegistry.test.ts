import { describe, expect, it } from 'vitest';

import type { WorkflowNodeType } from '../../entities/workflow/types';
import type { WorkflowDesignerDocument } from './workflowDesignerModel';
import {
  createWorkflowDesignerNode,
  getWorkflowNodeDefinition,
  WORKFLOW_NODE_DEFINITIONS
} from './workflowNodeRegistry';

const nodeTypes: WorkflowNodeType[] = [
  'START',
  'END',
  'FORM',
  'CONDITION',
  'FORK',
  'JOIN',
  'LOOP',
  'WAIT',
  'APPROVAL',
  'TOOL',
  'AGENT',
  'SANDBOX',
  'HTTP',
  'SUB_WORKFLOW'
];

describe('workflowNodeRegistry', () => {
  it('declares complete designer semantics for every persisted node type', () => {
    expect(WORKFLOW_NODE_DEFINITIONS.map((definition) => definition.type)).toEqual(nodeTypes);

    for (const nodeType of nodeTypes) {
      const definition = getWorkflowNodeDefinition(nodeType);
      const node = definition.createNode(emptyDocument(), { x: 40, y: 60 });

      expect(definition.label).not.toBe(nodeType);
      expect(definition.description.length).toBeGreaterThan(3);
      expect(definition.category).toMatch(/^(control|human|automation|ai)$/);
      expect(definition.color).toMatch(/^#[0-9a-f]{6}$/i);
      expect(definition.tint).toMatch(/^#[0-9a-f]{6}$/i);
      expect(definition.summarize(node).length).toBeGreaterThan(0);
      expect(definition.validate(node, emptyDocument())).toEqual(expect.any(Array));
      expect(node.nodeType).toBe(nodeType);
      expect(node.position).toEqual({ x: 40, y: 60 });
      expect(node.ports).toEqual(definition.ports(node));
    }
  });

  it('uses runtime-compatible default ports and configuration', () => {
    expect(portKeys('START')).toEqual(['success']);
    expect(portKeys('END')).toEqual(['in']);
    expect(portKeys('CONDITION')).toEqual(['in', 'true', 'false']);
    expect(portKeys('FORK')).toEqual(['in', 'branch-1', 'branch-2']);
    expect(portKeys('LOOP')).toEqual(['in', 'body', 'done']);
    expect(portKeys('APPROVAL')).toEqual(['in', 'approved', 'rejected']);
    expect(portKeys('TOOL')).toEqual(['in', 'success']);
    expect(portKeys('AGENT')).toEqual(['in', 'success']);
    expect(portKeys('SANDBOX')).toEqual(['in', 'success']);

    expect(getWorkflowNodeDefinition('JOIN').createNode(emptyDocument(), { x: 0, y: 0 }).config)
      .toEqual({ joinMode: 'ALL' });
    expect(getWorkflowNodeDefinition('LOOP').createNode(emptyDocument(), { x: 0, y: 0 }).config)
      .toEqual({ condition: { schemaVersion: 1, mode: 'EXCLUSIVE', defaultPort: 'done', rules: [] }, maxIterations: 10, maxNodeExecutions: 100, maxElapsedTimeSeconds: 3600, outputStrategy: 'LAST' });
    expect(getWorkflowNodeDefinition('APPROVAL').createNode(emptyDocument(), { x: 0, y: 0 }).config)
      .toEqual({ policy: { mode: 'FIRST_DECISION' }, assigneePolicy: { userIds: [] }, deadline: { mode: 'RELATIVE', seconds: 86400 } });
    expect(getWorkflowNodeDefinition('SANDBOX').createNode(emptyDocument(), { x: 0, y: 0 }).config)
      .toEqual(expect.objectContaining({
        successPorts: ['success'],
        sandbox: expect.objectContaining({
          template: {},
          profile: {},
          providerRoute: {},
          waitTimeoutMillis: 3_600_000
        })
      }));
    expect(getWorkflowNodeDefinition('SUB_WORKFLOW').availability).toBe('runtime-disabled');
  });

  it('keeps internal Long IDs as exact strings and rejects malformed IDs', () => {
    const definition = getWorkflowNodeDefinition('AGENT');
    const base = definition.createNode(emptyDocument(), { x: 0, y: 0 });
    const node = { ...base, config: { ...base.config, agentDefinitionId: '9223372036854775807', agentReleaseId: '9007199254740993' } };
    expect(definition.validate(node, emptyDocument())).toEqual([]);
    for (const invalid of ['0', '01', '-1', '9223372036854775808', 9007199254740992]) {
      expect(definition.validate({ ...node, config: { ...node.config, agentDefinitionId: invalid } }, emptyDocument()))
        .toEqual(expect.arrayContaining([expect.objectContaining({ field: 'agentDefinitionId' })]));
    }
  });

  it('requires a real string Profile ID and exposes success and failure output ports', () => {
    const definition = getWorkflowNodeDefinition('HTTP');
    const base = definition.createNode(emptyDocument(), { x: 0, y: 0 });
    expect(definition.ports(base).map((item) => item.portKey)).toEqual(['in', 'success', 'error']);
    expect(definition.validate(base, emptyDocument())).toEqual(expect.arrayContaining([
      expect.objectContaining({ field: 'http.profileId' })
    ]));
    const config = { profileId: '9007199254740993', method: 'POST', pathInput: 'requestPath', bodyInput: 'body', timeoutSeconds: 15 };
    expect(definition.validate({ ...base, config: { http: config } }, emptyDocument())).toEqual([]);
    expect(definition.validate({ ...base, config: { http: { ...config, profileId: 9007199254740992 } } }, emptyDocument()))
      .toEqual(expect.arrayContaining([expect.objectContaining({ field: 'http.profileId' })]));
  });

  it('rejects literal or mapped request bodies for GET', () => {
    const definition = getWorkflowNodeDefinition('HTTP');
    const node = definition.createNode(emptyDocument(), { x: 0, y: 0 });
    const get = { profileId: '9007199254740993', method: 'GET', path: '/invoke', timeoutSeconds: 10 };
    expect(definition.validate({ ...node, config: { http: get } }, emptyDocument())).toEqual([]);
    for (const body of [{ body: { value: 'ignored' } }, { bodyInput: 'payload' }]) {
      expect(definition.validate({ ...node, config: { http: { ...get, ...body } } }, emptyDocument()))
        .toEqual(expect.arrayContaining([expect.objectContaining({ field: 'http.body' })]));
    }
  });

  it('requires explicit approval candidates and counts unique IDs for quorum', () => {
    const definition = getWorkflowNodeDefinition('APPROVAL');
    const base = definition.createNode(emptyDocument(), { x: 0, y: 0 });
    expect(definition.validate(base, emptyDocument())).toEqual(expect.arrayContaining([expect.objectContaining({ field: 'assigneePolicy.userIds' })]));
    expect(definition.validate({ ...base, config: { ...base.config, policy: { mode: 'APPROVE_QUORUM', requiredApprovals: 2 }, assigneePolicy: { userIds: ['1', '1'] } } }, emptyDocument()))
      .toEqual(expect.arrayContaining([expect.objectContaining({ field: 'policy.requiredApprovals' })]));
  });

  it('creates deterministic unique keys without changing existing nodes', () => {
    const document = emptyDocument();
    const first = createWorkflowDesignerNode(document, 'FORM', { x: 100, y: 120 });
    const nextDocument = { ...document, nodes: [first] };
    const second = createWorkflowDesignerNode(nextDocument, 'FORM', { x: 360, y: 120 });

    expect(first.nodeKey).toBe('form-1');
    expect(second.nodeKey).toBe('form-2');
    expect(nextDocument.nodes).toEqual([first]);
    expect(first.size).toEqual({ width: 232, height: 116 });
  });

  it('creates compact boundary nodes at their readable minimum size', () => {
    const document = emptyDocument();

    expect(createWorkflowDesignerNode(document, 'START', { x: 0, y: 0 }).size)
      .toEqual({ width: 180, height: 88 });
    expect(createWorkflowDesignerNode(document, 'END', { x: 0, y: 0 }).size)
      .toEqual({ width: 180, height: 88 });
  });
});

function portKeys(nodeType: WorkflowNodeType) {
  const definition = getWorkflowNodeDefinition(nodeType);
  const node = definition.createNode(emptyDocument(), { x: 0, y: 0 });
  return definition.ports(node).map((port) => port.portKey);
}

function emptyDocument(): WorkflowDesignerDocument {
  return {
    flowCode: 'registry-test',
    flowName: 'Registry test',
    metadataScope: 'APP',
    flowMode: 'GRAPH',
    version: 1,
    status: 'DRAFT',
    nodes: [],
    edges: [],
    limits: {}
  };
}
