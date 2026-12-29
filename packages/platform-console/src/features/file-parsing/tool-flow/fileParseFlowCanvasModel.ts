import type {
  FileParseFlowDefinition,
  FileParseFlowNode,
  FileParseFlowNodeType
} from '../../../entities/file-parsing/toolFlowTypes';
import { nodeChildren, type FlowEditorKeys } from './fileParseToolFlowModel';

export const flowNodePresentation: Record<
  FileParseFlowNodeType,
  { label: string; icon: string; description: string; color: string }
> = {
  TOOL: {
    label: '工具调用',
    icon: '⚙',
    description: '调用一个已注册工具',
    color: '#2563eb'
  },
  SEQUENCE: {
    label: '步骤组',
    icon: '↓',
    description: '组织多个步骤，默认按顺序执行',
    color: '#64748b'
  },
  SWITCH: {
    label: '条件分支',
    icon: '◇',
    description: '按条件选择一个分支',
    color: '#d97706'
  },
  PARALLEL: {
    label: '并行处理',
    icon: '⑂',
    description: '并行执行，等待全部完成',
    color: '#7c3aed'
  },
  FOREACH: {
    label: '集合遍历',
    icon: '↻',
    description: '逐项执行循环正文',
    color: '#0891b2'
  },
  FALLBACK: {
    label: '失败备用',
    icon: '↳',
    description: '按序尝试，验收通过即结束',
    color: '#059669'
  }
};
export type FlowCanvasNode = {
  key: string;
  ownerKey: string;
  label: string;
  detail: string;
  type: FileParseFlowNodeType;
  synthetic?: boolean;
  sequenceScope?: 'root' | 'iteration';
  x: number;
  y: number;
  width: number;
  height: number;
};
export type FlowCanvasEdge = {
  key: string;
  source: string;
  target: string;
  label?: string;
  insertion?: { key: string; placement: 'before' | 'after' | 'inside' };
};
export type FlowCanvasProjection = {
  nodes: FlowCanvasNode[];
  edges: FlowCanvasEdge[];
  width: number;
  height: number;
};
type Block = FlowCanvasProjection & { entry: string; exit: string };
const CARD_WIDTH = 206,
  CARD_HEIGHT = 76,
  VERTICAL_GAP = 64,
  HORIZONTAL_GAP = 72;

/** Virtual joins and positions are a projection, never part of the wire definition. */
export function projectFileParseFlow(
  flow: FileParseFlowDefinition,
  keys: FlowEditorKeys,
  toolNames: ReadonlyMap<string, string> = new Map()
): FlowCanvasProjection {
  const build = (
    node: FileParseFlowNode,
    scope?: FlowCanvasNode['sequenceScope']
  ): Block => {
    const key = keys.get(node),
      presentation = flowNodePresentation[node.type];
    const sequenceScope = node.type === 'SEQUENCE' ? scope : undefined;
    const ownHeight = sequenceScope ? 36 : CARD_HEIGHT;
    const children = nodeChildren(node).map((child) =>
      build(child, node.type === 'FOREACH' ? 'iteration' : undefined)
    );
    const branched = node.type === 'SWITCH' || node.type === 'PARALLEL';
    const width = Math.max(
      CARD_WIDTH,
      branched
        ? children.reduce((sum, block) => sum + block.width, 0) +
            Math.max(0, children.length - 1) * HORIZONTAL_GAP
        : Math.max(CARD_WIDTH, ...children.map((child) => child.width))
    );
    const own: FlowCanvasNode = {
      key,
      ownerKey: key,
      type: node.type,
      sequenceScope,
      label:
        node.type === 'TOOL'
          ? (toolNames.get(`${node.tool.code}@${node.tool.version}`) ??
            node.tool.code)
          : sequenceScope === 'root'
            ? '流程步骤'
            : sequenceScope === 'iteration'
              ? '每项步骤'
              : presentation.label,
      detail:
        node.type === 'TOOL'
          ? `${node.id || '未填写 ID'} · v${node.tool.version}`
          : node.id || '未填写 ID',
      x: (width - CARD_WIDTH) / 2,
      y: 0,
      width: CARD_WIDTH,
      height: ownHeight
    };
    const result: Block = {
      entry: key,
      exit: key,
      nodes: [own],
      edges: [],
      width,
      height: ownHeight
    };
    if (node.type === 'TOOL') return result;
    const joinKey = `${key}::join`;
    let y = ownHeight + (sequenceScope ? 28 : VERTICAL_GAP),
      x = 0,
      previous = key;
    const pushEdge = (
      source: string,
      target: string,
      label?: string,
      insertion?: FlowCanvasEdge['insertion']
    ) => {
      result.edges.push({
        key: `${source}->${target}`,
        source,
        target,
        label,
        insertion
      });
    };
    children.forEach((child, index) => {
      const dx = branched ? x : (width - child.width) / 2;
      result.nodes.push(
        ...child.nodes.map((item) => ({
          ...item,
          x: item.x + dx,
          y: item.y + y
        }))
      );
      result.edges.push(...child.edges);
      let label: string | undefined;
      if (node.type === 'SWITCH')
        label =
          index < node.cases.length
            ? `条件 · ${node.cases[index]!.code}`
            : `默认 · ${node.default.code}`;
      if (node.type === 'PARALLEL')
        label = `分支 · ${node.branches[index]!.code}`;
      if (node.type === 'FOREACH') label = '逐项执行';
      if (node.type === 'FALLBACK')
        label = index === 0 ? '优先方案' : '满足备用条件后';
      pushEdge(
        branched || node.type === 'FOREACH' ? key : previous,
        child.entry,
        label,
        node.type !== 'SEQUENCE'
          ? undefined
          : index === 0
            ? { key: child.entry, placement: 'before' }
            : { key: keys.get(node.steps[index - 1]!), placement: 'after' }
      );
      if (branched) x += child.width + HORIZONTAL_GAP;
      else y += child.height + VERTICAL_GAP;
      previous = child.exit;
    });
    // Default-order scope entries retain their logical identity and yield editor,
    // but their last real step connects directly to the enclosing continuation.
    if (sequenceScope) {
      result.exit = previous;
      result.height = children.length ? y - VERTICAL_GAP : ownHeight;
      return result;
    }
    const joinY = branched
      ? CARD_HEIGHT +
        VERTICAL_GAP +
        Math.max(0, ...children.map((child) => child.height)) +
        VERTICAL_GAP
      : y;
    const joinLabel =
      node.type === 'PARALLEL'
        ? '全部完成'
        : node.type === 'SWITCH'
          ? '分支汇合'
          : node.type === 'FOREACH'
            ? '集合处理完成'
            : node.type === 'FALLBACK'
              ? '备用输出'
              : '顺序输出';
    result.nodes.push({
      key: joinKey,
      ownerKey: key,
      label: joinLabel,
      detail: own.detail,
      type: node.type,
      synthetic: true,
      x: (width - 128) / 2,
      y: joinY,
      width: 128,
      height: 36
    });
    if (!children.length) {
      const emptyGroup = node.type === 'SEQUENCE';
      pushEdge(
        key,
        joinKey,
        emptyGroup ? '添加步骤' : undefined,
        emptyGroup ? { key, placement: 'inside' } : undefined
      );
    } else if (branched || node.type === 'FALLBACK')
      children.forEach((child) =>
        pushEdge(
          child.exit,
          joinKey,
          node.type === 'FALLBACK' ? '通过验收' : undefined
        )
      );
    else
      pushEdge(
        previous,
        joinKey,
        node.type === 'FOREACH' ? '全部处理完成' : undefined,
        node.type === 'SEQUENCE'
          ? { key: keys.get(node.steps.at(-1)!), placement: 'after' }
          : undefined
      );
    result.exit = joinKey;
    result.height = joinY + 36;
    return result;
  };
  const block = build(flow.body, 'root');
  return {
    nodes: block.nodes,
    edges: block.edges,
    width: block.width,
    height: block.height
  };
}
