import { describe, expect, it } from 'vitest';

import type {
  WorkflowDesignerDocument,
  WorkflowDesignerEdge,
  WorkflowDesignerNode
} from './workflowDesignerModel';
import { validateDesignerDocument } from './workflowDesignerValidation';
import { defaultPortsForWorkflowNodeType } from './workflowNodeRegistry';

describe('workflowDesignerValidation', () => {
  it('reports duplicate node key and dangling edge', () => {
    const document = designerDocument({
      nodes: [
        designerNode('start', 'START'),
        designerNode('start', 'FORM'),
        designerNode('end', 'END')
      ],
      edges: [
        designerEdge('missing_target', 'start', 'success', 'missing')
      ]
    });

    expect(validateDesignerDocument(document).map((item) => item.code)).toEqual([
      'WORKFLOW_NODE_KEY_DUPLICATED',
      'WORKFLOW_EDGE_TARGET_MISSING'
    ]);
  });

  it('reports invalid join n-of and loop ports', () => {
    const document = designerDocument({
      nodes: [
        designerNode('start', 'START'),
        designerNode('join', 'JOIN', { joinMode: 'N_OF', requiredArrivals: 0 }),
        { ...designerNode('loop', 'LOOP'), ports: [] }
      ],
      edges: []
    });

    expect(validateDesignerDocument(document).map((item) => item.code))
      .toContain('WORKFLOW_JOIN_REQUIRED_ARRIVALS_INVALID');
    expect(validateDesignerDocument(document).map((item) => item.code))
      .toContain('WORKFLOW_LOOP_PORTS_INVALID');
  });

  it('reports node-specific builder guardrails for workflow runtime components', () => {
    const document = designerDocument({
      nodes: [
        designerNode('start', 'START'),
        {
          ...designerNode('approval', 'APPROVAL', {
            policy: { mode: 'APPROVE_QUORUM' },
            assigneePolicy: { userIds: ['1001', '1002'] },
            deadline: { mode: 'RELATIVE', seconds: 0 },
            timeoutPort: 'timeout'
          }),
          ports: [
            { portKey: 'in', label: 'in', direction: 'input' },
            { portKey: 'approve', label: 'approve', direction: 'output' }
          ]
        },
        {
          ...designerNode('loop', 'LOOP', {
            maxIterations: 0,
            outputStrategy: 'REDUCE'
          }),
          ports: [
            { portKey: 'in', label: 'in', direction: 'input' },
            { portKey: 'continue', label: 'continue', direction: 'output' },
            { portKey: 'exit', label: 'exit', direction: 'output' }
          ]
        },
        designerNode('tool', 'TOOL'),
        designerNode('agent', 'AGENT'),
        designerNode('sandbox', 'SANDBOX'),
        designerNode('sub', 'SUB_WORKFLOW'),
        designerNode('end', 'END')
      ],
      edges: [
        designerEdge('start_approval', 'start', 'success', 'approval'),
        designerEdge('approval_end', 'approval', 'approve', 'end')
      ]
    });

    const diagnostics = validateDesignerDocument(document);

    expect(diagnostics.map((item) => item.code)).toEqual(expect.arrayContaining([
      'WORKFLOW_APPROVAL_QUORUM_INVALID',
      'WORKFLOW_APPROVAL_DEADLINE_INVALID',
      'WORKFLOW_APPROVAL_TIMEOUT_PORT_MISSING',
      'WORKFLOW_LOOP_MAX_ITERATIONS_INVALID',
      'WORKFLOW_LOOP_REDUCER_KEY_MISSING',
      'WORKFLOW_LOOP_PORTS_INVALID',
      'WORKFLOW_SUB_WORKFLOW_UNSUPPORTED'
    ]));
    expect(diagnostics.map((item) => item.code)).not.toContain('WORKFLOW_EXECUTOR_NOT_CONNECTED');
    expect(diagnostics.filter((item) => item.code === 'WORKFLOW_LOOP_MAX_ITERATIONS_INVALID')).toHaveLength(1);
  });

  it('runs registry validators for execution and mode-specific node contracts', () => {
    const document = designerDocument({
      nodes: [
        designerNode('start', 'START'),
        designerNode('condition', 'CONDITION'),
        designerNode('wait', 'WAIT', { wait: { mode: 'DELAY', delaySeconds: 0 } }),
        designerNode('tool', 'TOOL', { successPorts: ['success'] }),
        designerNode('agent', 'AGENT', {
          threadStrategy: 'EXISTING',
          deadlineSeconds: 3600,
          retentionSeconds: 604800
        }),
        designerNode('sandbox', 'SANDBOX', {
          sandbox: {
            template: {},
            profile: {},
            providerRoute: {},
            process: { args: [], limits: {} },
            waitTimeoutMillis: 0
          }
        }),
        designerNode('end', 'END')
      ],
      edges: []
    });

    expect(validateDesignerDocument(document).map((item) => item.code)).toEqual(expect.arrayContaining([
      'WORKFLOW_CONDITION_RULES_MISSING',
      'WORKFLOW_WAIT_DELAY_SECONDS_INVALID',
      'WORKFLOW_TOOL_CAPABILITY_CODE_MISSING',
      'WORKFLOW_TOOL_CAPABILITY_VERSION_INVALID',
      'WORKFLOW_AGENT_DEFINITION_ID_INVALID',
      'WORKFLOW_AGENT_RELEASE_ID_INVALID',
      'WORKFLOW_AGENT_THREAD_ID_INVALID',
      'WORKFLOW_SANDBOX_TEMPLATE_INVALID',
      'WORKFLOW_SANDBOX_PROFILE_INVALID',
      'WORKFLOW_SANDBOX_PROVIDER_ROUTE_INVALID',
      'WORKFLOW_SANDBOX_PROCESS_INVALID',
      'WORKFLOW_SANDBOX_WAIT_TIMEOUT_INVALID'
    ]));
  });

  it('requires exactly one start node and at least one end node', () => {
    const document = designerDocument({
      nodes: [
        designerNode('start_a', 'START'),
        designerNode('start_b', 'START')
      ],
      edges: []
    });

    expect(validateDesignerDocument(document).map((item) => item.code)).toEqual([
      'WORKFLOW_START_NODE_COUNT_INVALID',
      'WORKFLOW_END_NODE_MISSING'
    ]);
  });


  it('reports invalid port directions, duplicate edges, self edges and prohibited multiple incoming edges', () => {
    const document = designerDocument({
      nodes: [
        designerNode('start', 'START'),
        designerNode('condition', 'CONDITION'),
        designerNode('form', 'FORM'),
        designerNode('end', 'END')
      ],
      edges: [
        designerEdge('start_form', 'start', 'success', 'form'),
        designerEdge('duplicate_start_form', 'start', 'success', 'form'),
        designerEdge('condition_form', 'condition', 'true', 'form'),
        designerEdge('form_self', 'form', 'success', 'form'),
        designerEdge('form_input_end', 'form', 'in', 'end'),
        designerEdge('start_condition_output', 'start', 'success', 'condition')
      ]
    });
    const condition = document.nodes.find((node) => node.nodeKey === 'condition');
    if (!condition) {
      throw new Error('condition test fixture missing');
    }
    condition.ports = condition.ports.map((port) => (
      port.portKey === 'in' ? { ...port, direction: 'output' } : port
    ));

    expect(validateDesignerDocument(document).map((item) => item.code)).toEqual(expect.arrayContaining([
      'WORKFLOW_CONNECTION_DUPLICATE_EDGE',
      'WORKFLOW_CONNECTION_MULTIPLE_INCOMING_NOT_ALLOWED',
      'WORKFLOW_CONNECTION_SELF_CONNECTION',
      'WORKFLOW_CONNECTION_SOURCE_PORT_NOT_OUTPUT',
      'WORKFLOW_CONNECTION_TARGET_PORT_NOT_INPUT'
    ]));
  });
});

function designerDocument(overrides: Partial<WorkflowDesignerDocument> = {}): WorkflowDesignerDocument {
  return {
    flowCode: 'agent-onboarding',
    flowName: 'Agent onboarding',
    metadataScope: 'APP',
    flowMode: 'GRAPH',
    version: 1,
    status: 'DRAFT',
    nodes: [
      designerNode('start', 'START'),
      designerNode('end', 'END')
    ],
    edges: [
      designerEdge('start_to_end', 'start', 'success', 'end')
    ],
    limits: {},
    ...overrides
  };
}

function designerNode(
  nodeKey: string,
  nodeType: WorkflowDesignerNode['nodeType'],
  config: Record<string, unknown> = {}
): WorkflowDesignerNode {
  return {
    nodeKey,
    nodeName: nodeKey,
    nodeType,
    ownerType: 'PLATFORM',
    viewCode: nodeKey,
    sortNo: 10,
    required: true,
    ports: defaultPortsForWorkflowNodeType(nodeType),
    nextRules: {},
    actionSchema: {},
    config,
    extension: {},
    position: { x: 80, y: 120 },
    size: { width: 180, height: 72 }
  };
}

function designerEdge(
  edgeKey: string,
  sourceNodeKey: string,
  sourcePort: string,
  targetNodeKey: string
): WorkflowDesignerEdge {
  return {
    edgeKey,
    sourceNodeKey,
    sourcePort,
    targetNodeKey,
    inputMapping: {}
  };
}
