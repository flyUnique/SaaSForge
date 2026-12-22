import type {
  WorkflowDesignerDiagnostic,
  WorkflowDesignerDocument,
  WorkflowDesignerNode
} from './workflowDesignerModel';
import { validateWorkflowConnection } from './workflowConnectionPolicy';
import { getWorkflowNodeDefinition } from './workflowNodeRegistry';

export function validateDesignerDocument(document: WorkflowDesignerDocument): WorkflowDesignerDiagnostic[] {
  return uniqueDiagnostics([
    ...validateNodeKeys(document),
    ...validateStartAndEnd(document),
    ...validateEdges(document),
    ...validateRegisteredNodes(document),
    ...validateApprovalNodes(document),
    ...validateJoinNodes(document.nodes),
    ...validateLoopNodes(document.nodes),
    ...validateUnsupportedNodes(document.nodes)
  ]);
}

function validateRegisteredNodes(document: WorkflowDesignerDocument): WorkflowDesignerDiagnostic[] {
  return document.nodes.flatMap((node) => (
    getWorkflowNodeDefinition(node.nodeType).validate(node, document)
  ));
}

function uniqueDiagnostics(
  diagnostics: WorkflowDesignerDiagnostic[]
): WorkflowDesignerDiagnostic[] {
  const unique = new Map<string, WorkflowDesignerDiagnostic>();
  diagnostics.forEach((diagnostic) => unique.set([
    diagnostic.code,
    diagnostic.nodeKey ?? '',
    diagnostic.edgeKey ?? '',
    diagnostic.field ?? ''
  ].join(':'), diagnostic));
  return [...unique.values()];
}

function validateNodeKeys(document: WorkflowDesignerDocument): WorkflowDesignerDiagnostic[] {
  const diagnostics: WorkflowDesignerDiagnostic[] = [];
  const seen = new Set<string>();
  const duplicated = new Set<string>();
  for (const node of document.nodes) {
    if (seen.has(node.nodeKey)) {
      duplicated.add(node.nodeKey);
    }
    seen.add(node.nodeKey);
  }
  for (const nodeKey of duplicated) {
    diagnostics.push(error(
      'WORKFLOW_NODE_KEY_DUPLICATED',
      `节点 key 重复：${nodeKey}`,
      { nodeKey, field: 'nodeKey' }
    ));
  }
  return diagnostics;
}

function validateStartAndEnd(document: WorkflowDesignerDocument): WorkflowDesignerDiagnostic[] {
  const startCount = document.nodes.filter((node) => node.nodeType === 'START').length;
  const endCount = document.nodes.filter((node) => node.nodeType === 'END').length;
  const diagnostics: WorkflowDesignerDiagnostic[] = [];
  if (startCount !== 1) {
    diagnostics.push(error('WORKFLOW_START_NODE_COUNT_INVALID', '工作流必须且只能有一个 START 节点'));
  }
  if (endCount < 1) {
    diagnostics.push(error('WORKFLOW_END_NODE_MISSING', '工作流至少需要一个 END 节点'));
  }
  return diagnostics;
}

function validateEdges(document: WorkflowDesignerDocument): WorkflowDesignerDiagnostic[] {
  const diagnostics: WorkflowDesignerDiagnostic[] = [];
  const nodesByKey = new Map(document.nodes.map((node) => [node.nodeKey, node]));
  for (const edge of document.edges) {
    const sourceNode = nodesByKey.get(edge.sourceNodeKey);
    const targetNode = nodesByKey.get(edge.targetNodeKey);
    if (!sourceNode) {
      diagnostics.push(error(
        'WORKFLOW_EDGE_SOURCE_MISSING',
        `边 ${edge.edgeKey} 的来源节点不存在`,
        { edgeKey: edge.edgeKey, field: 'sourceNodeKey' }
      ));
    }
    if (!targetNode) {
      diagnostics.push(error(
        'WORKFLOW_EDGE_TARGET_MISSING',
        `边 ${edge.edgeKey} 的目标节点不存在`,
        { edgeKey: edge.edgeKey, field: 'targetNodeKey' }
      ));
    }
    if (!sourceNode || !targetNode) {
      continue;
    }
    const targetPort = targetNode.ports.find((port) => port.direction === 'input')?.portKey ?? 'in';
    const result = validateWorkflowConnection(document, {
      sourceNodeKey: edge.sourceNodeKey,
      sourcePort: edge.sourcePort,
      targetNodeKey: edge.targetNodeKey,
      targetPort
    }, { ignoreEdgeKey: edge.edgeKey });
    if (!result.valid) {
      diagnostics.push(error(
        `WORKFLOW_CONNECTION_${result.code}`,
        `边 ${edge.edgeKey} 无效：${result.message}`,
        { edgeKey: edge.edgeKey, field: 'connection' }
      ));
    }
  }
  return diagnostics;
}

function validateJoinNodes(nodes: WorkflowDesignerNode[]): WorkflowDesignerDiagnostic[] {
  return nodes.flatMap((node) => {
    if (node.nodeType !== 'JOIN' || node.config.joinMode !== 'N_OF') {
      return [];
    }
    if (typeof node.config.requiredArrivals === 'number' && Number.isSafeInteger(node.config.requiredArrivals)
      && node.config.requiredArrivals > 0) {
      return [];
    }
    return [error(
      'WORKFLOW_JOIN_REQUIRED_ARRIVALS_INVALID',
      'JOIN 节点 N_OF 模式必须配置正整数 requiredArrivals',
      { nodeKey: node.nodeKey, field: 'requiredArrivals' }
    )];
  });
}

function validateApprovalNodes(document: WorkflowDesignerDocument): WorkflowDesignerDiagnostic[] {
  return document.nodes.flatMap((node) => {
    if (node.nodeType !== 'APPROVAL') {
      return [];
    }
    const diagnostics: WorkflowDesignerDiagnostic[] = [];
    for (const port of ['approved', 'rejected']) {
      if (!document.edges.some(edge => edge.sourceNodeKey === node.nodeKey && edge.sourcePort === port)) {
        diagnostics.push(error('WORKFLOW_APPROVAL_DECISION_PORT_MISSING', `请连接审批的${port === 'approved' ? '通过' : '拒绝'}分支`, { nodeKey: node.nodeKey, field: `ports.${port}` }));
      }
    }
    validateApprovalTimeoutPort(document, node, diagnostics);
    return diagnostics;
  });
}

function validateApprovalTimeoutPort(
  document: WorkflowDesignerDocument,
  node: WorkflowDesignerNode,
  diagnostics: WorkflowDesignerDiagnostic[]
) {
  const timeoutPort = configuredValue(node.config, 'timeoutPort');
  if (timeoutPort === undefined) {
    return;
  }
  if (typeof timeoutPort !== 'string' || !timeoutPort.trim()) {
    diagnostics.push(error(
      'WORKFLOW_APPROVAL_TIMEOUT_PORT_INVALID',
      'APPROVAL 节点 timeoutPort 必须是非空字符串',
      { nodeKey: node.nodeKey, field: 'timeoutPort' }
    ));
    return;
  }
  const portKey = timeoutPort.trim();
  const hasPort = node.ports.some((port) => port.direction === 'output' && port.portKey === portKey);
  const hasEdge = document.edges.some((edge) => edge.sourceNodeKey === node.nodeKey && edge.sourcePort === portKey);
  if (!hasPort || !hasEdge) {
    diagnostics.push(error(
      'WORKFLOW_APPROVAL_TIMEOUT_PORT_MISSING',
      'APPROVAL 节点 timeoutPort 必须对应已发布输出端口和连线',
      { nodeKey: node.nodeKey, field: 'timeoutPort' }
    ));
  }
}

function validateLoopNodes(nodes: WorkflowDesignerNode[]): WorkflowDesignerDiagnostic[] {
  return nodes.flatMap((node) => {
    if (node.nodeType !== 'LOOP') {
      return [];
    }
    const diagnostics: WorkflowDesignerDiagnostic[] = [];
    if (!isPositiveInteger(configuredValue(node.config, 'maxIterations'))) {
      diagnostics.push(error(
        'WORKFLOW_LOOP_MAX_ITERATIONS_INVALID',
        'LOOP 节点必须配置正整数 maxIterations',
        { nodeKey: node.nodeKey, field: 'maxIterations' }
      ));
    }
    const maxNodeExecutions = configuredValue(node.config, 'maxNodeExecutions');
    if (maxNodeExecutions !== undefined && !isPositiveInteger(maxNodeExecutions)) {
      diagnostics.push(error(
        'WORKFLOW_LOOP_MAX_NODE_EXECUTIONS_INVALID',
        'LOOP 节点 maxNodeExecutions 必须是正整数',
        { nodeKey: node.nodeKey, field: 'maxNodeExecutions' }
      ));
    }
    const outputStrategy = configuredValue(node.config, 'outputStrategy');
    if (outputStrategy !== undefined) {
      const normalized = typeof outputStrategy === 'string' ? outputStrategy.trim().toUpperCase() : '';
      if (!['LAST', 'COLLECT', 'REDUCE'].includes(normalized)) {
        diagnostics.push(error(
          'WORKFLOW_LOOP_OUTPUT_STRATEGY_INVALID',
          'LOOP 节点 outputStrategy 必须是 LAST、COLLECT 或 REDUCE',
          { nodeKey: node.nodeKey, field: 'outputStrategy' }
        ));
      }
      if (normalized === 'REDUCE' && !isNonBlankText(configuredValue(node.config, 'reducerKey'))) {
        diagnostics.push(error(
          'WORKFLOW_LOOP_REDUCER_KEY_MISSING',
          'LOOP 节点 REDUCE 输出策略必须配置 reducerKey',
          { nodeKey: node.nodeKey, field: 'reducerKey' }
        ));
      }
    }
    const outputPorts = new Set(node.ports
      .filter((port) => port.direction === 'output')
      .map((port) => port.portKey));
    if (!outputPorts.has('body') || !outputPorts.has('done')) {
      diagnostics.push(error(
        'WORKFLOW_LOOP_PORTS_INVALID',
        'LOOP 节点必须包含 body 和 done 输出端口',
        { nodeKey: node.nodeKey, field: 'ports' }
      ));
    }
    return diagnostics;
  });
}

function validateUnsupportedNodes(nodes: WorkflowDesignerNode[]): WorkflowDesignerDiagnostic[] {
  return nodes.flatMap((node) => {
    if (node.nodeType === 'SUB_WORKFLOW') {
      return [error(
        'WORKFLOW_SUB_WORKFLOW_UNSUPPORTED',
        'SUB_WORKFLOW 当前尚未启用，保存或发布前请移除该节点',
        { nodeKey: node.nodeKey, field: 'nodeType' }
      )];
    }
    return [];
  });
}

function error(
  code: string,
  message: string,
  target: Pick<WorkflowDesignerDiagnostic, 'nodeKey' | 'edgeKey' | 'field'> = {}
): WorkflowDesignerDiagnostic {
  return {
    code,
    message,
    severity: 'error',
    ...target
  };
}

function configuredValue(config: Record<string, unknown>, key: string): unknown {
  return config[key];
}

function isPositiveInteger(value: unknown) {
  if (typeof value === 'number') {
    return Number.isSafeInteger(value) && value > 0;
  }
  if (typeof value === 'string' && value.trim()) {
    const parsed = Number(value);
    return Number.isSafeInteger(parsed) && parsed > 0;
  }
  return false;
}

function isNonBlankText(value: unknown) {
  return typeof value === 'string' && value.trim().length > 0;
}
