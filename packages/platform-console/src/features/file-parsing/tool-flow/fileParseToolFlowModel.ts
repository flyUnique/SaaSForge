import type { FileParseToolOption } from '../../../shared/api/fileParsingToolFlowApi';
import type {
  FileParseFlowDefinition,
  FileParseFlowNode,
  FileParseFlowNodeType,
  FileParseFlowEval,
  FileParseFlowBinding,
  FileParseFlowBranch
} from '../../../entities/file-parsing/toolFlowTypes';
import { parseJsonSource } from '../../../shared/utils/jsonSource';
import {
  flowNodeLimits,
  parseFileParseFlowDefinition,
  serializeFileParseFlowDefinition
} from '../../../shared/api/fileParsingToolFlowContract';
export const flowNodeTypes: FileParseFlowNodeType[] = [
  'TOOL',
  'SEQUENCE',
  'SWITCH',
  'PARALLEL',
  'FOREACH',
  'FALLBACK'
];
export function defaultFlowCondition(): FileParseFlowEval {
  return {
    type: 'EVAL',
    definition: {
      providerCode: 'AVIATOR',
      providerContractVersion: '1',
      dialectVersion: 'SAFE_V1',
      source: 'true'
    },
    resultType: 'BOOLEAN',
    inputs: {}
  };
}
export function createFlowNode(
  type: FileParseFlowNodeType,
  id: string
): FileParseFlowNode {
  const tool = (suffix: string): FileParseFlowNode =>
    createFlowNode('TOOL', `${id}.${suffix}`);
  switch (type) {
    case 'TOOL':
      return {
        type,
        id,
        tool: { code: 'select.tool', version: '1' },
        inputs: {},
        parameters: parseJsonSource('{}'),
        retry: { maxAttempts: 1 }
      };
    case 'SEQUENCE':
      return {
        type,
        id,
        steps: [],
        yield: { type: 'CONSTANT', value: parseJsonSource('{}') }
      };
    case 'SWITCH':
      return {
        type,
        id,
        cases: [],
        default: { code: 'otherwise', body: tool('default') }
      };
    case 'PARALLEL':
      return {
        type,
        id,
        branches: [{ code: 'first', body: tool('first') }],
        join: 'ALL'
      };
    case 'FOREACH':
      return {
        type,
        id,
        items: { type: 'CONSTANT', value: parseJsonSource('[]') },
        parallelism: 1,
        maximumItems: 100,
        failurePolicy: 'REQUIRE_ALL',
        body: tool('body')
      };
    case 'FALLBACK':
      return {
        type,
        id,
        attempts: [{ code: 'primary', body: tool('primary') }],
        continueOn: { qualityRejected: true, contentReasons: [] }
      };
  }
}
export function nodeChildren(node: FileParseFlowNode): FileParseFlowNode[] {
  switch (node.type) {
    case 'TOOL':
      return [];
    case 'SEQUENCE':
      return node.steps;
    case 'SWITCH':
      return [...node.cases.map((value) => value.body), node.default.body];
    case 'PARALLEL':
      return node.branches.map((value) => value.body);
    case 'FOREACH':
      return [node.body];
    case 'FALLBACK':
      return node.attempts.map((value) => value.body);
  }
}
export function flattenFlowNodes(flow: FileParseFlowDefinition) {
  const rows: Array<{
    node: FileParseFlowNode;
    parentId?: string;
    depth: number;
  }> = [];
  const visit = (node: FileParseFlowNode, parentId?: string, depth = 0) => {
    rows.push({ node, parentId, depth });
    nodeChildren(node).forEach((child) => visit(child, node.id, depth + 1));
  };
  visit(flow.body);
  return rows;
}
export function mapFlowNode(
  node: FileParseFlowNode,
  change: (node: FileParseFlowNode) => FileParseFlowNode
): FileParseFlowNode {
  const visit = (child: FileParseFlowNode) => mapFlowNode(child, change);
  switch (node.type) {
    case 'TOOL':
      return change(node);
    case 'SEQUENCE':
      return change({ ...node, steps: node.steps.map(visit) });
    case 'FOREACH':
      return change({ ...node, body: visit(node.body) });
    case 'SWITCH':
      return change({
        ...node,
        cases: node.cases.map((branch) => ({
          ...branch,
          body: visit(branch.body)
        })),
        default: { ...node.default, body: visit(node.default.body) }
      });
    case 'PARALLEL':
      return change({
        ...node,
        branches: node.branches.map((branch) => ({
          ...branch,
          body: visit(branch.body)
        }))
      });
    case 'FALLBACK':
      return change({
        ...node,
        attempts: node.attempts.map((branch) => ({
          ...branch,
          body: visit(branch.body)
        }))
      });
  }
}
export function replaceFlowNode(
  flow: FileParseFlowDefinition,
  id: string,
  next: FileParseFlowNode
) {
  return {
    ...flow,
    body: mapFlowNode(flow.body, (node) => (node.id === id ? next : node))
  };
}
export function addFlowChild(
  parent: FileParseFlowNode,
  child: FileParseFlowNode
): FileParseFlowNode {
  const code = child.id;
  switch (parent.type) {
    case 'TOOL':
      throw new Error('TOOL 不能包含子节点');
    case 'SEQUENCE':
      return { ...parent, steps: [...parent.steps, child] };
    case 'SWITCH':
      return {
        ...parent,
        cases: [
          ...parent.cases,
          { code, when: defaultFlowCondition(), body: child }
        ]
      };
    case 'PARALLEL':
      return {
        ...parent,
        branches: [...parent.branches, { code, body: child }]
      };
    case 'FOREACH':
      return { ...parent, body: child };
    case 'FALLBACK':
      return {
        ...parent,
        attempts: [...parent.attempts, { code, body: child }]
      };
  }
}
export function deleteFlowNode(
  flow: FileParseFlowDefinition,
  id: string
): FileParseFlowDefinition {
  if (flow.body.id === id) throw new Error('根节点不能删除');
  return {
    ...flow,
    body: mapFlowNode(flow.body, (node) => {
      switch (node.type) {
        case 'SEQUENCE':
          return {
            ...node,
            steps: node.steps.filter((child) => child.id !== id)
          };
        case 'SWITCH':
          if (node.default.body.id === id)
            throw new Error('默认分支必须保留，可替换其节点');
          return {
            ...node,
            cases: node.cases.filter((branch) => branch.body.id !== id)
          };
        case 'PARALLEL':
          if (node.branches.length === 1 && node.branches[0].body.id === id)
            throw new Error('至少保留一个并行分支');
          return {
            ...node,
            branches: node.branches.filter((branch) => branch.body.id !== id)
          };
        case 'FOREACH':
          if (node.body.id === id)
            throw new Error('循环体必须保留，可替换其节点');
          return node;
        case 'FALLBACK':
          if (node.attempts.length === 1 && node.attempts[0].body.id === id)
            throw new Error('至少保留一个备用分支');
          return {
            ...node,
            attempts: node.attempts.filter((branch) => branch.body.id !== id)
          };
        default:
          return node;
      }
    })
  };
}
export function connectFlowNode(
  flow: FileParseFlowDefinition,
  id: string,
  parentId: string
) {
  const selected = flattenFlowNodes(flow).find(
    (row) => row.node.id === id
  )?.node;
  if (
    !selected ||
    flattenFlowNodes({
      schemaVersion: flow.schemaVersion,
      body: selected
    }).some((row) => row.node.id === parentId)
  )
    throw new Error('连接会形成环');
  const detached = deleteFlowNode(flow, id);
  const parent = flattenFlowNodes(detached).find(
    (row) => row.node.id === parentId
  )?.node;
  if (!parent) throw new Error('目标父节点不存在');
  return replaceFlowNode(detached, parentId, addFlowChild(parent, selected));
}
export function findFlowTool(tools: FileParseToolOption[], reference: { code: string; version: string }) {
  return tools.find(({ descriptor }) => descriptor.code === reference.code && descriptor.version === reference.version);
}

export function flowAttemptLimit(tool?: FileParseToolOption) {
  return Math.min(flowNodeLimits.maxAttempts, tool?.descriptor.retryContract.maximumAttempts ?? flowNodeLimits.maxAttempts);
}

export function validateFlowModel(flow: FileParseFlowDefinition) {
  return parseFileParseFlowDefinition(serializeFileParseFlowDefinition(flow));
}

/** Authoring identity is deliberately independent of editable wire IDs. */
export type FlowEditorKeys = {
  get: (node: object) => string;
  carry: (next: object, previous: object) => void;
};
export function createFlowEditorKeys(): FlowEditorKeys {
  const identities = new WeakMap<object, string>();
  let counter = 0;
  const get = (node: object) => {
    let key = identities.get(node);
    if (!key) {
      key = `flow-node-${++counter}`;
      identities.set(node, key);
    }
    return key;
  };
  return {
    get,
    carry: (next, previous) => identities.set(next, get(previous))
  };
}
export type FlowEditorRow = {
  key: string;
  node: FileParseFlowNode;
  parentKey?: string;
  depth: number;
};
export function flowEditorRows(
  flow: FileParseFlowDefinition,
  keys: FlowEditorKeys
): FlowEditorRow[] {
  const result: FlowEditorRow[] = [];
  const visit = (node: FileParseFlowNode, parentKey?: string, depth = 0) => {
    const key = keys.get(node);
    result.push({ key, node, parentKey, depth });
    nodeChildren(node).forEach((child) => visit(child, key, depth + 1));
  };
  visit(flow.body);
  return result;
}
function editorBranches(node: FileParseFlowNode): FileParseFlowBranch[] {
  return node.type === 'SWITCH'
    ? [...node.cases, node.default]
    : node.type === 'PARALLEL'
      ? node.branches
      : node.type === 'FALLBACK'
        ? node.attempts
        : [];
}
export function flowEditorBranchOwners(
  flow: FileParseFlowDefinition,
  keys: FlowEditorKeys
): Map<string, string> {
  return new Map(
    flowEditorRows(flow, keys).flatMap((row) =>
      editorBranches(row.node).map(
        (branch) => [keys.get(branch), row.key] as const
      )
    )
  );
}
function carryEditorBranches(
  next: FileParseFlowNode,
  previous: FileParseFlowNode,
  keys: FlowEditorKeys
) {
  if (next.type !== previous.type) return;
  const before = editorBranches(previous);
  editorBranches(next).forEach((branch) => {
    const original = before.find(
      (item) => item === branch || keys.get(item.body) === keys.get(branch.body)
    );
    if (original) keys.carry(branch, original);
  });
}
function rewriteEditorNode(
  node: FileParseFlowNode,
  key: string,
  replacement: FileParseFlowNode,
  keys: FlowEditorKeys,
  retainIdentity: boolean
): FileParseFlowNode {
  if (keys.get(node) === key) {
    if (retainIdentity) {
      keys.carry(replacement, node);
      carryEditorBranches(replacement, node, keys);
    }
    return replacement;
  }
  const visit = (child: FileParseFlowNode) =>
    rewriteEditorNode(child, key, replacement, keys, retainIdentity);
  const branch = <T extends FileParseFlowBranch>(item: T): T => {
    const next = { ...item, body: visit(item.body) };
    keys.carry(next, item);
    return next;
  };
  let next: FileParseFlowNode;
  switch (node.type) {
    case 'TOOL':
      return node;
    case 'SEQUENCE':
      next = { ...node, steps: node.steps.map(visit) };
      break;
    case 'FOREACH':
      next = { ...node, body: visit(node.body) };
      break;
    case 'SWITCH':
      next = {
        ...node,
        cases: node.cases.map(branch),
        default: branch(node.default)
      };
      break;
    case 'PARALLEL':
      next = {
        ...node,
        branches: node.branches.map(branch)
      };
      break;
    case 'FALLBACK':
      next = {
        ...node,
        attempts: node.attempts.map(branch)
      };
      break;
  }
  keys.carry(next, node);
  return next;
}
export function replaceEditorFlowNode(
  flow: FileParseFlowDefinition,
  key: string,
  next: FileParseFlowNode,
  keys: FlowEditorKeys
): FileParseFlowDefinition {
  return { ...flow, body: rewriteEditorNode(flow.body, key, next, keys, true) };
}
export function uniqueFlowNode(
  flow: FileParseFlowDefinition,
  type: FileParseFlowNodeType,
  reserved?: FileParseFlowNode
): FileParseFlowNode {
  const used = new Set(
    [
      ...flattenFlowNodes(flow),
      ...(reserved ? flattenFlowNodes({ ...flow, body: reserved }) : [])
    ].map((row) => row.node.id)
  );
  for (let index = 1; ; index++) {
    const node = createFlowNode(type, `${type.toLowerCase()}_${index}`);
    if (
      flattenFlowNodes({ schemaVersion: flow.schemaVersion, body: node }).every(
        (row) => !used.has(row.node.id)
      )
    )
      return node;
  }
}
export function insertEditorFlowNode(
  flow: FileParseFlowDefinition,
  key: string,
  child: FileParseFlowNode,
  keys: FlowEditorKeys,
  placement: 'inside' | 'before' | 'after' = 'after'
): FileParseFlowDefinition {
  const rows = flowEditorRows(flow, keys),
    selected = rows.find((row) => row.key === key);
  if (!selected) throw new Error('所选节点不存在');
  if (placement === 'inside' && selected.node.type !== 'TOOL') {
    if (selected.node.type === 'FOREACH') {
      const body = selected.node.body;
      if (body.type === 'SEQUENCE') {
        const nextBody = { ...body, steps: [...body.steps, child] };
        keys.carry(nextBody, body);
        return replaceEditorFlowNode(
          flow,
          key,
          { ...selected.node, body: nextBody },
          keys
        );
      }
      return wrapEditorFlowNode(flow, keys.get(body), child, keys, 'after');
    }
    return replaceEditorFlowNode(
      flow,
      key,
      addFlowChild(selected.node, child),
      keys
    );
  }
  const parent = rows.find((row) => row.key === selected.parentKey);
  if (parent?.node.type === 'SEQUENCE') {
    const steps = [...parent.node.steps],
      index = steps.findIndex((node) => keys.get(node) === key);
    steps.splice(index + (placement === 'before' ? 0 : 1), 0, child);
    return replaceEditorFlowNode(
      flow,
      parent.key,
      { ...parent.node, steps },
      keys
    );
  }
  return wrapEditorFlowNode(
    flow,
    key,
    child,
    keys,
    placement === 'before' ? 'before' : 'after'
  );
}

/** A new structural scope keeps the original result and redirects its outer consumers. */
function wrapEditorFlowNode(
  flow: FileParseFlowDefinition,
  key: string,
  child: FileParseFlowNode,
  keys: FlowEditorKeys,
  placement: 'before' | 'after'
) {
  const original = flowEditorRows(flow, keys).find(
    (row) => row.key === key
  )!.node;
  if (
    !/^[a-z][a-z0-9._-]{0,63}$/.test(original.id) ||
    flattenFlowNodes(flow).filter((row) => row.node.id === original.id)
      .length !== 1
  )
    throw new Error('请先修正所选节点 ID，再插入顺序容器');
  const wrapper = uniqueFlowNode(flow, 'SEQUENCE', child);
  if (wrapper.type !== 'SEQUENCE') throw new Error('顺序节点创建失败');
  const sequence: FileParseFlowNode = {
    ...wrapper,
    steps: placement === 'before' ? [child, original] : [original, child],
    yield: {
      type: 'REFERENCE',
      from: 'NODE_OUTPUT',
      node: original.id,
      pointer: ''
    }
  };
  const next = {
    ...flow,
    body: rewriteEditorNode(flow.body, key, sequence, keys, false)
  };
  return {
    ...next,
    body: retargetEditorReferences(
      next.body,
      keys.get(sequence),
      original.id,
      sequence.id,
      keys
    )
  };
}
function retargetEditorReferences(
  node: FileParseFlowNode,
  skipKey: string,
  from: string,
  to: string,
  keys: FlowEditorKeys
): FileParseFlowNode {
  if (keys.get(node) === skipKey) return node;
  const binding = (value: FileParseFlowBinding): FileParseFlowBinding =>
    value.type === 'REFERENCE'
      ? value.from === 'NODE_OUTPUT' && value.node === from
        ? { ...value, node: to }
        : value
      : value.type === 'EVAL'
        ? expression(value)
        : value;
  const expression = (value: FileParseFlowEval): FileParseFlowEval => ({
    ...value,
    inputs: Object.fromEntries(
      Object.entries(value.inputs).map(([name, input]) => [
        name,
        input.type === 'REFERENCE' &&
        input.from === 'NODE_OUTPUT' &&
        input.node === from
          ? { ...input, node: to }
          : input
      ])
    )
  });
  const visit = (child: FileParseFlowNode) =>
    retargetEditorReferences(child, skipKey, from, to, keys);
  const branch = <T extends FileParseFlowBranch>(item: T): T => {
    const next = { ...item, body: visit(item.body) };
    keys.carry(next, item);
    return next;
  };
  let next: FileParseFlowNode;
  switch (node.type) {
    case 'TOOL':
      next = {
        ...node,
        inputs: Object.fromEntries(
          Object.entries(node.inputs).map(([name, input]) => [
            name,
            binding(input)
          ])
        )
      };
      break;
    case 'SEQUENCE':
      next = {
        ...node,
        steps: node.steps.map(visit),
        yield: binding(node.yield)
      };
      break;
    case 'FOREACH':
      next = { ...node, body: visit(node.body), items: binding(node.items) };
      break;
    case 'SWITCH':
      next = {
        ...node,
        cases: node.cases.map((item) => {
          const next = { ...branch(item), when: expression(item.when) };
          keys.carry(next, item);
          return next;
        }),
        default: branch(node.default)
      };
      break;
    case 'PARALLEL':
      next = { ...node, branches: node.branches.map(branch) };
      break;
    case 'FALLBACK':
      next = {
        ...node,
        attempts: node.attempts.map((item) => {
          const next = {
            ...branch(item),
            ...(item.acceptance?.expression
              ? {
                  acceptance: {
                    ...item.acceptance,
                    expression: expression(item.acceptance.expression)
                  }
                }
              : {})
          };
          keys.carry(next, item);
          return next;
        })
      };
      break;
  }
  keys.carry(next, node);
  return next;
}

export function editorFlowNodePosition(
  flow: FileParseFlowDefinition,
  key: string,
  keys: FlowEditorKeys
) {
  const rows = flowEditorRows(flow, keys),
    row = rows.find((item) => item.key === key);
  const parent = rows.find((item) => item.key === row?.parentKey);
  const siblings =
    parent?.node.type === 'SEQUENCE'
      ? parent.node.steps
      : parent?.node.type === 'SWITCH'
        ? parent.node.cases.map((branch) => branch.body)
        : parent?.node.type === 'PARALLEL'
          ? parent.node.branches.map((branch) => branch.body)
          : parent?.node.type === 'FALLBACK'
            ? parent.node.attempts.map((branch) => branch.body)
            : [];
  return {
    parent,
    index: siblings.findIndex((node) => keys.get(node) === key),
    count: siblings.length
  };
}
export function moveEditorFlowNode(
  flow: FileParseFlowDefinition,
  key: string,
  direction: -1 | 1,
  keys: FlowEditorKeys
): FileParseFlowDefinition {
  const { parent, index, count } = editorFlowNodePosition(flow, key, keys);
  if (
    !parent ||
    index < 0 ||
    index + direction < 0 ||
    index + direction >= count
  )
    throw new Error('节点不能继续移动');
  const swap = <T>(values: T[]) => {
    const next = [...values];
    [next[index], next[index + direction]] = [
      next[index + direction]!,
      next[index]!
    ];
    return next;
  };
  const node = parent.node;
  const next =
    node.type === 'SEQUENCE'
      ? { ...node, steps: swap(node.steps) }
      : node.type === 'SWITCH'
        ? { ...node, cases: swap(node.cases) }
        : node.type === 'PARALLEL'
          ? { ...node, branches: swap(node.branches) }
          : node.type === 'FALLBACK'
            ? { ...node, attempts: swap(node.attempts) }
            : node;
  return replaceEditorFlowNode(flow, parent.key, next, keys);
}
export function removeEditorFlowNode(
  flow: FileParseFlowDefinition,
  key: string,
  keys: FlowEditorKeys
): FileParseFlowDefinition {
  const { parent, index } = editorFlowNodePosition(flow, key, keys);
  if (!parent || index < 0)
    throw new Error('根节点、默认分支及循环正文不能删除，可编辑其内部步骤');
  const node = parent.node;
  const next =
    node.type === 'SEQUENCE'
      ? { ...node, steps: node.steps.filter((_, i) => i !== index) }
      : node.type === 'SWITCH'
        ? { ...node, cases: node.cases.filter((_, i) => i !== index) }
        : node.type === 'PARALLEL'
          ? { ...node, branches: node.branches.filter((_, i) => i !== index) }
          : node.type === 'FALLBACK'
            ? { ...node, attempts: node.attempts.filter((_, i) => i !== index) }
            : node;
  return replaceEditorFlowNode(flow, parent.key, next, keys);
}
