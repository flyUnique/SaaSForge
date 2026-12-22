import { isInternalId } from '../../shared/utils/internalId';
import { createNativeCondition } from './workflowNativeCondition';
import type { ComponentType } from 'react';

import type { WorkflowNodeType, WorkflowOwnerType } from '../../entities/workflow/types';
import {
  EndWorkflowNodeInspector,
  FormWorkflowNodeInspector,
  StartWorkflowNodeInspector
} from './inspectors/BasicWorkflowNodeInspectors';
import {
  ApprovalWorkflowNodeInspector,
  ConditionWorkflowNodeInspector,
  ForkWorkflowNodeInspector,
  JoinWorkflowNodeInspector,
  LoopWorkflowNodeInspector,
  WaitWorkflowNodeInspector
} from './inspectors/ControlWorkflowNodeInspectors';
import {
  AgentWorkflowNodeInspector,
  SandboxWorkflowNodeInspector,
  SubWorkflowNodeInspector,
  ToolWorkflowNodeInspector
} from './inspectors/ExecutionWorkflowNodeInspectors';
import type {
  WorkflowDesignerDiagnostic,
  WorkflowDesignerDocument,
  WorkflowDesignerNode,
  WorkflowDesignerPoint,
  WorkflowDesignerPort,
  WorkflowDesignerSize
} from './workflowDesignerModel';
import type {
  WorkflowNodeAvailability,
  WorkflowNodeCategory,
  WorkflowNodeInspectorProps,
  WorkflowNodeSummaryItem
} from './workflowNodeInspectorModel';
import { HTTP_METHODS, HttpWorkflowNodeInspector } from './inspectors/HttpWorkflowNodeInspector';
import { createUniqueNodeKey } from './workflowGraphKeys';

export type WorkflowNodeDefinition = {
  type: WorkflowNodeType;
  label: string;
  description: string;
  category: WorkflowNodeCategory;
  color: string;
  tint: string;
  minimumSize: WorkflowDesignerSize;
  availability: WorkflowNodeAvailability;
  createNode: (document: WorkflowDesignerDocument, position: WorkflowDesignerPoint) => WorkflowDesignerNode;
  ports: (node: WorkflowDesignerNode) => WorkflowDesignerPort[];
  summarize: (node: WorkflowDesignerNode) => WorkflowNodeSummaryItem[];
  validate: (
    node: WorkflowDesignerNode,
    document: WorkflowDesignerDocument
  ) => WorkflowDesignerDiagnostic[];
};

export type WorkflowNodeDescriptor = WorkflowNodeDefinition & {
  Inspector: ComponentType<WorkflowNodeInspectorProps>;
};

type WorkflowNodeDefinitionSpec = Omit<
  WorkflowNodeDefinition,
  'availability' | 'minimumSize' | 'createNode' | 'ports' | 'summarize' | 'validate'
> & {
  availability?: WorkflowNodeAvailability;
  ownerType?: WorkflowOwnerType;
  required?: boolean;
  minimumSize?: WorkflowDesignerSize;
  ports: WorkflowDesignerPort[] | ((node: WorkflowDesignerNode) => WorkflowDesignerPort[]);
  config?: Record<string, unknown>;
  summary: (node: WorkflowDesignerNode) => WorkflowNodeSummaryItem;
  validate?: WorkflowNodeDefinition['validate'];
};

const inputPort = port('in', '输入', 'input');
const successPort = port('success', '成功', 'output');

const definitionSpecs: WorkflowNodeDefinitionSpec[] = [
  spec('START', '开始', '流程唯一入口', 'control', '#16a34a', '#dcfce7', {
    minimumSize: { width: 180, height: 88 },
    ports: [successPort],
    config: { startInput: { schemaVersion: 1, mode: 'EMPTY', fields: [] } },
    summary: () => summary('入口', '等待流程启动')
  }),
  spec('END', '结束', '汇总结果并结束当前路径', 'control', '#64748b', '#f1f5f9', {
    required: false,
    minimumSize: { width: 180, height: 88 },
    ports: [inputPort],
    config: { end: { mode: 'PASS_THROUGH' } },
    summary: (node) => summary('结果', nestedTextValue(node.config.end, 'mode') === 'CUSTOM' ? '自定义输出' : '返回节点输入')
  }),
  spec('FORM', '人工表单', '采集、确认或补充业务表单', 'human', '#1677ff', '#dbeafe', {
    ownerType: 'CUSTOMER',
    ports: [inputPort, successPort],
    summary: (node) => summary('视图', node.viewCode || '尚未选择表单')
  }),
  spec('CONDITION', '条件判断', '根据输入字段规则选择输出分支', 'control', '#d97706', '#fef3c7', {
    ports: [
      inputPort,
      port('true', '满足', 'output'),
      port('false', '不满足', 'output')
    ],
    config: { condition: createNativeCondition() },
    summary: (node) => summary('判断规则', `${Array.isArray(recordValue(node.config.condition).rules) ? (recordValue(node.config.condition).rules as unknown[]).length : 0} 条`),
    validate: validateCondition
  }),
  spec('FORK', '并行分叉', '同时启动多个并行执行分支', 'control', '#d97706', '#fef3c7', {
    ports: forkPorts,
    config: {
      branches: [
        { portKey: 'branch-1', label: '分支 1' },
        { portKey: 'branch-2', label: '分支 2' }
      ]
    },
    summary: (node) => summary('并行分支', `${Math.max(0, forkPorts(node).length - 1)} 个`),
    validate: validateFork
  }),
  spec('JOIN', '分支汇聚', '等待并汇聚上游并行分支', 'control', '#d97706', '#fef3c7', {
    ports: [inputPort, successPort],
    config: { joinMode: 'ALL' },
    summary: (node) => summary('汇聚模式', textValue(node.config.joinMode) ?? 'ALL')
  }),
  spec('LOOP', '循环', '按迭代限制重复执行循环体', 'control', '#d97706', '#fef3c7', {
    ports: [
      inputPort,
      port('body', '循环体', 'output'),
      port('done', '完成', 'output')
    ],
    config: { condition: createNativeCondition(true), maxIterations: 10, maxNodeExecutions: 100, maxElapsedTimeSeconds: 3600, outputStrategy: 'LAST' },
    summary: (node) => summary('最大迭代', `${numberValue(node.config.maxIterations) ?? 10} 次`),
    validate: validateLoop
  }),
  spec('WAIT', '等待', '等待外部信号后继续流程', 'automation', '#0891b2', '#cffafe', {
    ports: [inputPort, successPort],
    config: { wait: { mode: 'SIGNAL', signalType: '', inputSchema: { type: 'object', properties: {}, additionalProperties: false } } },
    summary: (node) => summary('等待方式', ({ SIGNAL: '外部信号', DELAY: '延迟时长', UNTIL: '指定时间' })[nestedTextValue(node.config.wait, 'mode') as 'SIGNAL'] ?? '尚未配置'),
    validate: validateWait
  }),
  spec('APPROVAL', '人工审批', '按审批策略收集人工决策', 'human', '#db2777', '#fce7f3', {
    ports: [
      inputPort,
      port('approved', '通过', 'output'),
      port('rejected', '拒绝', 'output')
    ],
    config: { policy: { mode: 'FIRST_DECISION' }, assigneePolicy: { userIds: [] }, deadline: { mode: 'RELATIVE', seconds: 86400 } },
    summary: (node) => summary('审批模式', ({ FIRST_DECISION: '首个决定生效', ALL_APPROVE: '全部同意', APPROVE_QUORUM: '达到同意人数' })[nestedTextValue(node.config.policy, 'mode') as 'FIRST_DECISION'] ?? '尚未配置'),
    validate: validateApproval
  }),
  spec('TOOL', '工具调用', '调用已注册的平台工具能力', 'automation', '#7c3aed', '#ede9fe', {
    ports: successfulOutputPorts,
    config: { successPorts: ['success'] },
    summary: (node) => summary('能力', textValue(node.config.capabilityCode) ?? '尚未配置'),
    validate: validateTool
  }),
  spec('AGENT', 'AI Agent', '启动已发布的 AI Agent 版本', 'ai', '#6d28d9', '#ede9fe', {
    ports: [inputPort, successPort],
    config: {
      dataClassification: 'INTERNAL',
      deadlineSeconds: 3600,
      retentionSeconds: 604800
    },
    summary: (node) => summary('Agent', textValue(node.config.agentDefinitionId) ?? '尚未配置'),
    validate: validateAgent
  }),
  spec('SANDBOX', '沙箱执行', '在受控沙箱中运行进程任务', 'automation', '#7c3aed', '#ede9fe', {
    ports: successfulOutputPorts,
    config: {
      successPorts: ['success'],
      sandbox: {
        template: {},
        profile: {},
        providerRoute: {},
        process: {
          args: [],
          limits: {}
        },
        waitTimeoutMillis: 3_600_000
      }
    },
    summary: (node) => summary(
      '沙箱模板',
      nestedTextValue(node.config, 'sandbox', 'template', 'code') ?? '尚未配置'
    ),
    validate: validateSandbox
  }),
  spec('HTTP', 'HTTP 请求', '通过已授权的 HTTP Profile 发出请求', 'automation', '#0891b2', '#cffafe', {
    ports: [inputPort, successPort, port('error', '失败', 'output')],
    config: { http: { method: 'POST', path: '/', headers: {}, timeoutSeconds: 30 } },
    summary: (node) => summary('请求', nestedTextValue(node.config.http, 'method') ?? '尚未配置'),
    validate: validateHttp
  }),
  spec('SUB_WORKFLOW', '子流程', '调用另一个已发布工作流', 'automation', '#94a3b8', '#f1f5f9', {
    availability: 'runtime-disabled',
    ports: [inputPort, successPort],
    summary: () => summary('状态', '运行时暂未支持')
  })
];

export const WORKFLOW_NODE_DEFINITIONS: WorkflowNodeDefinition[] = definitionSpecs.map(toDefinition);

const inspectorsByType: Record<WorkflowNodeType, ComponentType<WorkflowNodeInspectorProps>> = {
  START: StartWorkflowNodeInspector,
  END: EndWorkflowNodeInspector,
  FORM: FormWorkflowNodeInspector,
  CONDITION: ConditionWorkflowNodeInspector,
  FORK: ForkWorkflowNodeInspector,
  JOIN: JoinWorkflowNodeInspector,
  LOOP: LoopWorkflowNodeInspector,
  WAIT: WaitWorkflowNodeInspector,
  APPROVAL: ApprovalWorkflowNodeInspector,
  TOOL: ToolWorkflowNodeInspector,
  AGENT: AgentWorkflowNodeInspector,
  SANDBOX: SandboxWorkflowNodeInspector,
  HTTP: HttpWorkflowNodeInspector,
  SUB_WORKFLOW: SubWorkflowNodeInspector
};

export const WORKFLOW_NODE_DESCRIPTORS: WorkflowNodeDescriptor[] = WORKFLOW_NODE_DEFINITIONS.map(
  (definition) => ({ ...definition, Inspector: inspectorsByType[definition.type] })
);

const definitionsByType = new Map(WORKFLOW_NODE_DEFINITIONS.map((definition) => [
  definition.type,
  definition
]));

const descriptorsByType = new Map(WORKFLOW_NODE_DESCRIPTORS.map((descriptor) => [
  descriptor.type,
  descriptor
]));

export function getWorkflowNodeDefinition(nodeType: WorkflowNodeType): WorkflowNodeDefinition {
  const definition = definitionsByType.get(nodeType);
  if (!definition) {
    throw new Error(`Workflow node definition not found: ${nodeType}`);
  }
  return definition;
}

export function getWorkflowNodeDescriptor(nodeType: WorkflowNodeType): WorkflowNodeDescriptor {
  const descriptor = descriptorsByType.get(nodeType);
  if (!descriptor) {
    throw new Error(`Workflow node descriptor not found: ${nodeType}`);
  }
  return descriptor;
}

export function createWorkflowDesignerNode(
  document: WorkflowDesignerDocument,
  nodeType: WorkflowNodeType,
  position: WorkflowDesignerPoint
): WorkflowDesignerNode {
  return getWorkflowNodeDefinition(nodeType).createNode(document, position);
}

export function defaultPortsForWorkflowNodeType(nodeType: WorkflowNodeType): WorkflowDesignerPort[] {
  const definition = getWorkflowNodeDefinition(nodeType);
  const node = definition.createNode(emptyDocument(), { x: 0, y: 0 });
  return definition.ports(node).map(copyPort);
}

export function minimumSizeForWorkflowNodeType(nodeType: WorkflowNodeType): WorkflowDesignerSize {
  const { minimumSize } = getWorkflowNodeDefinition(nodeType);
  return { ...minimumSize };
}

function spec(
  type: WorkflowNodeType,
  label: string,
  description: string,
  category: WorkflowNodeCategory,
  color: string,
  tint: string,
  options: Omit<WorkflowNodeDefinitionSpec, 'type' | 'label' | 'description' | 'category' | 'color' | 'tint'>
): WorkflowNodeDefinitionSpec {
  return {
    type,
    label,
    description,
    category,
    color,
    tint,
    availability: 'available',
    ...options
  };
}

function toDefinition(specification: WorkflowNodeDefinitionSpec): WorkflowNodeDefinition {
  const fixedPorts = Array.isArray(specification.ports)
    ? specification.ports.map(copyPort)
    : undefined;
  const resolvePorts = typeof specification.ports === 'function'
    ? specification.ports
    : () => (fixedPorts ?? []).map(copyPort);
  const minimumSize = specification.minimumSize ?? { width: 232, height: 116 };
  return {
    type: specification.type,
    label: specification.label,
    description: specification.description,
    category: specification.category,
    color: specification.color,
    tint: specification.tint,
    minimumSize: { ...minimumSize },
    availability: specification.availability ?? 'available',
    createNode(document, position) {
      const nodeKey = createUniqueNodeKey(document, specification.type);
      const draftNode: WorkflowDesignerNode = {
        nodeKey,
        nodeName: specification.label,
        nodeType: specification.type,
        ownerType: specification.ownerType ?? 'PLATFORM',
        viewCode: defaultViewCode(specification.type),
        sortNo: nextSortNo(document),
        required: specification.required ?? true,
        ports: [],
        nextRules: {},
        actionSchema: specification.type === 'FORM' ? { actions: ['SAVE_DRAFT', 'SUBMIT'] } : {},
        config: structuredClone(specification.config ?? {}),
        extension: {},
        position: { x: position.x, y: position.y },
        size: { ...minimumSize }
      };
      const ports = resolvePorts(draftNode).map(copyPort);
      return {
        ...draftNode,
        ports,
        extension: { ...draftNode.extension, ports: ports.map(copyPort) }
      };
    },
    ports(node) {
      return resolvePorts(node).map(copyPort);
    },
    summarize(node) {
      return [specification.summary(node)];
    },
    validate: specification.validate ?? (() => [])
  };
}

export function synchronizeWorkflowNodePorts(node: WorkflowDesignerNode): WorkflowDesignerNode {
  if (!['FORK', 'WAIT', 'APPROVAL'].includes(node.nodeType)) return node;
  const ports = node.nodeType === 'FORK' ? forkPorts(node)
    : node.nodeType === 'WAIT' ? [inputPort, successPort] : [inputPort, port('approved', '通过', 'output'), port('rejected', '拒绝', 'output')];
  const timeoutPort = node.nodeType === 'WAIT' ? recordValue(node.config.wait).timeoutPort : node.config.timeoutPort;
  if (timeoutPort === 'timeout') ports.push(port('timeout', '超时', 'output'));
  return { ...node, ports, extension: { ...node.extension, ports: ports.map(copyPort) } };
}

function forkPorts(node: WorkflowDesignerNode): WorkflowDesignerPort[] {
  const branches = Array.isArray(node.config.branches) ? node.config.branches : [];
  const outputs = branches.flatMap((branch) => {
    if (!branch || typeof branch !== 'object' || Array.isArray(branch)) {
      return [];
    }
    const record = branch as Record<string, unknown>;
    const portKey = textValue(record.portKey);
    if (!portKey) {
      return [];
    }
    return [port(portKey, textValue(record.label) ?? portKey, 'output')];
  });
  return [inputPort, ...outputs].map(copyPort);
}

function successfulOutputPorts(node: WorkflowDesignerNode): WorkflowDesignerPort[] {
  const configured = Array.isArray(node.config.successPorts)
    ? node.config.successPorts.flatMap((value) => textValue(value) ? [textValue(value) as string] : [])
    : [];
  const keys = configured.length > 0 ? configured : ['success'];
  return [
    inputPort,
    ...Array.from(new Set(keys)).map((key) => port(key, key === 'success' ? '成功' : key, 'output'))
  ].map(copyPort);
}

function validateLoop(node: WorkflowDesignerNode): WorkflowDesignerDiagnostic[] {
  const maxIterations = numberValue(node.config.maxIterations);
  if (maxIterations && Number.isSafeInteger(maxIterations) && maxIterations > 0) {
    return validateCondition(node);
  }
  return [{
    code: 'WORKFLOW_LOOP_MAX_ITERATIONS_INVALID',
    message: '循环节点必须配置正整数最大迭代次数',
    severity: 'error',
    nodeKey: node.nodeKey,
    field: 'maxIterations'
  }];
}

function validateCondition(node: WorkflowDesignerNode): WorkflowDesignerDiagnostic[] {
  const condition = recordValue(node.config.condition);
  return condition.schemaVersion === 1 && ['EXCLUSIVE', 'INCLUSIVE'].includes(String(condition.mode))
    && Array.isArray(condition.rules) && condition.rules.length > 0
    ? [] : [nodeError(node, 'WORKFLOW_CONDITION_RULES_MISSING', '请至少配置一条输入字段判断规则', 'condition')];
}

function validateFork(node: WorkflowDesignerNode): WorkflowDesignerDiagnostic[] {
  const branches = node.config.branches;
  if (!Array.isArray(branches) || branches.length < 2
    || branches.some(branch => !textValue(recordValue(branch).portKey))
    || new Set(branches.map(branch => recordValue(branch).portKey)).size !== branches.length) {
    return [nodeError(node, 'WORKFLOW_FORK_BRANCHES_INVALID', '并行分叉至少需要两个不同的分支', 'branches')];
  }
  return [];
}

function validateApproval(node: WorkflowDesignerNode): WorkflowDesignerDiagnostic[] {
  const policy = recordValue(node.config.policy);
  const ids = recordValue(node.config.assigneePolicy).userIds;
  const diagnostics: WorkflowDesignerDiagnostic[] = [];
  if (!Array.isArray(ids) || ids.length === 0 || ids.some(id => !isInternalId(id)))
    diagnostics.push(nodeError(node, 'WORKFLOW_APPROVAL_CANDIDATES_INVALID', '请配置明确的审批人，每个用户 ID 必须是有效 Long 字符串', 'assigneePolicy.userIds'));
  if (!['FIRST_DECISION', 'ALL_APPROVE', 'APPROVE_QUORUM'].includes(String(policy.mode)))
    diagnostics.push(nodeError(node, 'WORKFLOW_APPROVAL_MODE_INVALID', '请选择有效审批模式', 'policy.mode'));
  if (policy.mode === 'APPROVE_QUORUM' && (!positiveInteger(policy.requiredApprovals) || Number(policy.requiredApprovals) > new Set(Array.isArray(ids) ? ids : []).size))
    diagnostics.push(nodeError(node, 'WORKFLOW_APPROVAL_QUORUM_INVALID', '同意人数必须介于 1 和审批人数之间', 'policy.requiredApprovals'));
  const deadline = recordValue(node.config.deadline);
  if (!(deadline.mode === 'RELATIVE' && positiveInteger(deadline.seconds) && Number(deadline.seconds) <= 31_536_000)
    && !(deadline.mode === 'ABSOLUTE' && isInstant(deadline.at)))
    diagnostics.push(nodeError(node, 'WORKFLOW_APPROVAL_DEADLINE_INVALID', '请配置有效审批期限或包含时区的截止时间', 'deadline'));
  return diagnostics;
}

function validateWait(node: WorkflowDesignerNode): WorkflowDesignerDiagnostic[] {
  const wait = recordValue(node.config.wait);
  const mode = textValue(wait.mode);
  if (!mode || !['SIGNAL', 'DELAY', 'UNTIL'].includes(mode))
    return [nodeError(node, 'WORKFLOW_WAIT_MODE_INVALID', '请选择有效等待方式', 'wait.mode')];
  if (mode === 'SIGNAL' && !textValue(wait.signalType))
    return [nodeError(node, 'WORKFLOW_WAIT_SIGNAL_TYPE_MISSING', '请配置信号类型', 'wait.signalType')];
  if (mode === 'DELAY' && (!positiveInteger(wait.delaySeconds) || Number(wait.delaySeconds) > 31_536_000))
    return [nodeError(node, 'WORKFLOW_WAIT_DELAY_SECONDS_INVALID', '等待时长必须在 1 秒到 365 天之间', 'wait.delaySeconds')];
  if (mode === 'UNTIL' && !isInstant(wait.until))
    return [nodeError(node, 'WORKFLOW_WAIT_UNTIL_INVALID', '请配置包含时区的恢复时间', 'wait.until')];
  return [];
}

function isInstant(value: unknown): boolean {
  return typeof value === 'string' && /T.*(?:Z|[+-]\d{2}:\d{2})$/.test(value) && Number.isFinite(Date.parse(value));
}

function validateTool(node: WorkflowDesignerNode): WorkflowDesignerDiagnostic[] {
  const diagnostics: WorkflowDesignerDiagnostic[] = [];
  if (!textValue(node.config.capabilityCode)) {
    diagnostics.push(nodeError(
      node,
      'WORKFLOW_TOOL_CAPABILITY_CODE_MISSING',
      '工具节点必须选择能力编码',
      'capabilityCode'
    ));
  }
  if (!positiveInteger(node.config.capabilityVersion)) {
    diagnostics.push(nodeError(
      node,
      'WORKFLOW_TOOL_CAPABILITY_VERSION_INVALID',
      '工具节点必须选择正整数能力版本',
      'capabilityVersion'
    ));
  }
  return diagnostics;
}

function validateAgent(node: WorkflowDesignerNode): WorkflowDesignerDiagnostic[] {
  const diagnostics: WorkflowDesignerDiagnostic[] = [];
  if (!isInternalId(node.config.agentDefinitionId)) {
    diagnostics.push(nodeError(
      node,
      'WORKFLOW_AGENT_DEFINITION_ID_INVALID',
      'Agent 节点必须选择有效定义',
      'agentDefinitionId'
    ));
  }
  if (!isInternalId(node.config.agentReleaseId)) {
    diagnostics.push(nodeError(
      node,
      'WORKFLOW_AGENT_RELEASE_ID_INVALID',
      'Agent 节点必须选择已发布版本',
      'agentReleaseId'
    ));
  }
  const threadStrategy = textValue(node.config.threadStrategy) ?? 'NEW';
  if (!['NEW', 'EXISTING'].includes(threadStrategy)) {
    diagnostics.push(nodeError(
      node,
      'WORKFLOW_AGENT_THREAD_STRATEGY_INVALID',
      'Agent 节点会话策略必须是 NEW 或 EXISTING',
      'threadStrategy'
    ));
  } else if (threadStrategy === 'EXISTING' && !isInternalId(node.config.threadId)) {
    diagnostics.push(nodeError(
      node,
      'WORKFLOW_AGENT_THREAD_ID_INVALID',
      '继续已有会话时必须配置有效会话 ID',
      'threadId'
    ));
  }
  for (const [field, code, label] of [
    ['deadlineSeconds', 'WORKFLOW_AGENT_DEADLINE_INVALID', '执行期限'],
    ['retentionSeconds', 'WORKFLOW_AGENT_RETENTION_INVALID', '保留期限']
  ] as const) {
    if (!positiveInteger(node.config[field])) {
      diagnostics.push(nodeError(node, code, `Agent 节点${label}必须是正整数`, field));
    }
  }
  return diagnostics;
}

function validateHttp(node: WorkflowDesignerNode): WorkflowDesignerDiagnostic[] {
  const http = recordValue(node.config.http);
  const diagnostics: WorkflowDesignerDiagnostic[] = [];
  const issue = (field: string, message: string) =>
    diagnostics.push(nodeError(node, 'WORKFLOW_HTTP_CONFIG_INVALID', message, `http.${field}`));
  const inputName = (value: unknown) => typeof value === 'string' && value.length <= 128 && /^[A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*){0,7}$/.test(value);
  if (!isInternalId(http.profileId)) issue('profileId', '请选择已启用的 HTTP Profile');
  if (!HTTP_METHODS.includes(String(http.method))) issue('method', '请选择受控的 HTTP 方法');
  if ('pathInput' in http ? 'path' in http || !inputName(http.pathInput) :
    typeof http.path !== 'string' || !/^\/(?!\/)[^#\s]*$/.test(http.path) || http.path.length > 2048) {
    issue('path', '填写相对路径或有效的节点输入字段');
  }
  if (http.method === 'GET' && ('body' in http || 'bodyInput' in http)) {
    issue('body', 'GET 请求不能配置请求体');
  } else if ('bodyInput' in http && ('body' in http || !inputName(http.bodyInput))) {
    issue('body', '填写有效的请求体输入字段');
  }
  if (!positiveInteger(http.timeoutSeconds) || Number(http.timeoutSeconds) > 300) issue('timeoutSeconds', '执行期限须为 1 至 300 秒');
  const headers = recordValue(http.headers);
  if ('headers' in http && (http.headers === null || typeof http.headers !== 'object' || Array.isArray(http.headers)
    || Object.keys(headers).length > 32 || Object.entries(headers).some(([name, value]) =>
      !/^[!#$%&'*+.^_`|~0-9A-Za-z-]{1,128}$/.test(name)
      || /^(authorization|proxy-authorization|cookie|set-cookie|x-api-key|x-auth-token|x-csrf-token)$/i.test(name)
      || typeof value !== 'string' || /[\r\n]/.test(value) || value.length > 4096))) {
    issue('headers', '填写有效且有界的普通请求头');
  }
  return diagnostics;
}

function validateSandbox(node: WorkflowDesignerNode): WorkflowDesignerDiagnostic[] {
  const sandbox = recordValue(node.config.sandbox);
  const diagnostics: WorkflowDesignerDiagnostic[] = [];
  for (const [field, code, label] of [
    ['template', 'WORKFLOW_SANDBOX_TEMPLATE_INVALID', '沙箱模板'],
    ['profile', 'WORKFLOW_SANDBOX_PROFILE_INVALID', '资源规格'],
    ['providerRoute', 'WORKFLOW_SANDBOX_PROVIDER_ROUTE_INVALID', '提供方路由']
  ] as const) {
    const reference = recordValue(sandbox[field]);
    if (!['APP', 'GLOBAL'].includes(String(reference.metadataScope)) || !textValue(reference.code) || !positiveInteger(reference.version)) {
      diagnostics.push(nodeError(node, code, `${label}必须包含作用域、编码和正整数版本`, `sandbox.${field}`));
    }
  }
  const process = recordValue(sandbox.process);
  const limits = recordValue(process.limits);
  const args = process.args;
  const processValid = Boolean(textValue(process.executable))
    && Array.isArray(args)
    && args.length > 0
    && args.every((item) => Boolean(textValue(item)))
    && ['cpuCount', 'memoryBytes', 'outputBytes', 'wallClockTimeoutMillis']
      .every((field) => positiveInteger(limits[field]));
  if (!processValid) {
    diagnostics.push(nodeError(
      node,
      'WORKFLOW_SANDBOX_PROCESS_INVALID',
      '沙箱进程必须配置可执行文件、非空参数和完整正数资源限制',
      'sandbox.process'
    ));
  }
  if (!positiveInteger(sandbox.waitTimeoutMillis)) {
    diagnostics.push(nodeError(
      node,
      'WORKFLOW_SANDBOX_WAIT_TIMEOUT_INVALID',
      '沙箱等待超时必须是正整数毫秒',
      'sandbox.waitTimeoutMillis'
    ));
  }
  return diagnostics;
}

function nodeError(
  node: WorkflowDesignerNode,
  code: string,
  message: string,
  field: string
): WorkflowDesignerDiagnostic {
  return { code, message, severity: 'error', nodeKey: node.nodeKey, field };
}

function recordValue(value: unknown): Record<string, unknown> {
  return value && typeof value === 'object' && !Array.isArray(value)
    ? value as Record<string, unknown>
    : {};
}

function positiveInteger(value: unknown): boolean {
  if (typeof value === 'number') {
    return Number.isSafeInteger(value) && value > 0;
  }
  if (typeof value === 'string' && value.trim()) {
    const parsed = Number(value);
    return Number.isSafeInteger(parsed) && parsed > 0;
  }
  return false;
}

function port(
  portKey: string,
  label: string,
  direction: WorkflowDesignerPort['direction']
): WorkflowDesignerPort {
  return { portKey, label, direction };
}

function copyPort(value: WorkflowDesignerPort): WorkflowDesignerPort {
  return { ...value };
}

function summary(label: string, value: string): WorkflowNodeSummaryItem {
  return { label, value };
}

function defaultViewCode(nodeType: WorkflowNodeType): string {
  return nodeType.toLowerCase().replace(/_/g, '-');
}

function nextSortNo(document: WorkflowDesignerDocument): number {
  return document.nodes.reduce((maximum, node) => Math.max(maximum, node.sortNo), 0) + 10;
}

function textValue(value: unknown): string | undefined {
  return typeof value === 'string' && value.trim() ? value.trim() : undefined;
}

function numberValue(value: unknown): number | undefined {
  return typeof value === 'number' && Number.isFinite(value) ? value : undefined;
}

function nestedTextValue(value: unknown, ...keys: string[]): string | undefined {
  let current = value;
  for (const key of keys) {
    if (!current || typeof current !== 'object' || Array.isArray(current)) {
      return undefined;
    }
    current = (current as Record<string, unknown>)[key];
  }
  return textValue(current);
}

function emptyDocument(): WorkflowDesignerDocument {
  return {
    metadataScope: 'APP',
    flowCode: 'node-definition',
    flowName: 'Node definition',
    flowMode: 'GRAPH',
    version: 1,
    status: 'DRAFT',
    nodes: [],
    edges: [],
    limits: {}
  };
}
