import { workflowNodeRenderSize, WORKFLOW_OUTPUT_ROW_HEIGHT, WORKFLOW_OUTPUT_BOTTOM_INSET } from './workflowNodeGeometry';
import { Graph, Shape } from '@antv/x6';
import type { Cell, Edge, Node } from '@antv/x6';
import { Keyboard } from '@antv/x6-plugin-keyboard';
import { MiniMap } from '@antv/x6-plugin-minimap';
import { Selection } from '@antv/x6-plugin-selection';
import { Snapline } from '@antv/x6-plugin-snapline';

import type { WorkflowNodeType } from '../../entities/workflow/types';
import type {
  WorkflowDesignerDiagnostic,
  WorkflowDesignerDocument,
  WorkflowDesignerEdge,
  WorkflowDesignerNode,
  WorkflowDesignerSelection
} from './workflowDesignerModel';
import {
  primaryInputPort,
  validateWorkflowConnection,
  workflowConnectionNeedsFanOutConfirmation,
  type WorkflowConnectionCandidate
} from './workflowConnectionPolicy';
import {
  addNodeAfterSelection,
  createUniqueEdgeKey,
  createUniqueNodeKey,
  insertNodeIntoEdge,
  type WorkflowNodePlacement
} from './workflowGraphDocument';
import { addWorkflowDisplayGroup, arrangeWorkflowSelection, readWorkflowDisplayGroups, removeWorkflowDisplayGroup, workflowPickerAnchor, type WorkflowSelectionArrangement } from './workflowCanvasOperations';
import type { WorkflowNodePickerRequest } from './WorkflowNodePicker';
import { resolveWorkflowFormSchemaSummary } from './workflowFormSchemaSummary';
import {
  createWorkflowDesignerNode,
  getWorkflowNodeDefinition,
  minimumSizeForWorkflowNodeType,
  WORKFLOW_NODE_DEFINITIONS
} from './workflowNodeRegistry';
import type { WorkflowRuntimeOverlayModel } from './workflowRuntimeOverlay';

export type X6WorkflowCanvasOptions = {
  container: HTMLElement;
  minimapContainer: HTMLElement;
  document: WorkflowDesignerDocument;
  editable: boolean;
  runtimeOverlay?: WorkflowRuntimeOverlayModel;
  diagnostics?: WorkflowDesignerDiagnostic[];
  onPickerRequest?: (request: WorkflowNodePickerRequest) => void;
  onConnectionConfirmationRequest?: (request: {
    candidate: WorkflowConnectionCandidate;
    confirm: () => void;
    cancel: () => void;
  }) => void;
  onContextMenu?: (selection: WorkflowDesignerSelection, point: { x: number; y: number }) => void;
  onMultiSelectionChange?: (nodeKeys: string[]) => void;
  getDocument?: () => WorkflowDesignerDocument;
  canCreateNode?: (nodeType: WorkflowNodeType) => boolean;
  onChange?: (next: WorkflowDesignerDocument) => void;
  onSelectionChange?: (selection: WorkflowDesignerSelection) => void;
};

export type X6WorkflowCanvasHandle = {
  addNode: (nodeType: WorkflowNodeType, placement?: WorkflowNodePlacement) => void;
  insertNode: (edgeKey: string, nodeType: WorkflowNodeType, outputPort?: string) => void;
  focusElement: (selection: WorkflowDesignerSelection) => void;
  clientToLocal: (point: { x: number; y: number }) => { x: number; y: number };
  reconcileDocument: (document: WorkflowDesignerDocument, runtimeOverlay?: WorkflowRuntimeOverlayModel, diagnostics?: WorkflowDesignerDiagnostic[]) => void;
  arrangeSelection: (arrangement: WorkflowSelectionArrangement) => void;
  groupSelection: (title: string, description: string) => void;
  ungroup: (groupId: string) => void;
  copySelection: () => void;
  deleteSelection: () => void;
  focusNeighbors: (direction: 'upstream' | 'downstream') => void;
  undo: () => void;
  redo: () => void;
  zoomIn: () => void;
  zoomOut: () => void;
  fit: () => void;
  autoLayout: () => void;
  dispose: () => void;
};

type X6CellData = {
  nodeKey?: string;
  nodeType?: string;
  edgeKey?: string;
  nodeName?: string;
  ownerType?: string;
  viewCode?: string;
  required?: boolean;
  summary?: string;
  accentColor?: string;
  accentTint?: string;
  compact?: boolean;
  editable?: boolean;
  configurationErrorCount?: number;
  outputPorts?: Array<{ portKey: string; label: string }>;
};

type NodeClickEvent = {
  node: Node;
};

type EdgeClickEvent = {
  edge: Edge;
};

type NodeAddedEvent = {
  node: Node;
};

type NodeRemovedEvent = {
  node: Node;
};

type EdgeConnectedEvent = {
  edge: Edge;
  isNew: boolean;
};

type EdgeRemovedEvent = {
  edge: Edge;
};

type CanvasEventContext = X6WorkflowCanvasOptions & {
  isRendering: () => boolean;
  isDisposed: () => boolean;
  readDocument: () => WorkflowDesignerDocument;
  emitDocumentChange: (next: WorkflowDesignerDocument, reconcileGraph?: boolean) => void;
};

type WorkflowClipboard = {
  nodes: WorkflowDesignerNode[];
  edges: WorkflowDesignerEdge[];
};

type KeyboardActions = {
  undo: () => void;
  redo: () => void;
  copy: () => void;
  cut: () => void;
  paste: () => void;
  removeSelection: () => void;
};

const NODE_TYPE_LABELS: Record<string, string> = {
  ...Object.fromEntries(WORKFLOW_NODE_DEFINITIONS.map((definition) => [definition.type, definition.label]))
};

const WORKFLOW_NODE_CARD_SHAPE = 'workflow-node-card';

let workflowNodeCardRegistered = false;

function ensureWorkflowNodeCardRegistered() {
  if (workflowNodeCardRegistered) {
    return;
  }
  Shape.HTML.register({
    shape: WORKFLOW_NODE_CARD_SHAPE,
    html: renderWorkflowNodeCard
  });
  workflowNodeCardRegistered = true;
}

export function createX6WorkflowCanvas(options: X6WorkflowCanvasOptions): X6WorkflowCanvasHandle {
  ensureWorkflowNodeCardRegistered();
  let currentDocument = options.document;
  let currentRuntimeOverlay = options.runtimeOverlay;
  let reconciling = false;
  let disposed = false;
  const undoStack: WorkflowDesignerDocument[] = [];
  const redoStack: WorkflowDesignerDocument[] = [];
  let clipboard: WorkflowClipboard | undefined;
  let pasteCount = 0;
  let currentDiagnostics = options.diagnostics;
  let currentSelection: WorkflowDesignerSelection = { type: 'none' };
  const readDocument = () => currentDocument;
  const graph = createGraph(options, readDocument);

  const refreshPresentation = () => {
    const neighbors = new Set<string>();
    const selectedNodes = selectedWorkflowKeys(graph).nodeKeys;
    for (const edge of currentDocument.edges) {
      if (selectedNodes.has(edge.sourceNodeKey)) neighbors.add(edge.targetNodeKey);
      if (selectedNodes.has(edge.targetNodeKey)) neighbors.add(edge.sourceNodeKey);
    }
    for (const node of currentDocument.nodes) {
      const cell = graph.getCellById(node.nodeKey);
      const data = { ...nodeCardData(node, runtimeNodeColor(node.nodeKey, node.nodeType, currentRuntimeOverlay)), editable: options.editable, configurationErrorCount: currentDiagnostics?.filter((diagnostic) => diagnostic.nodeKey === node.nodeKey && diagnostic.severity === 'error').length ?? 0 };
      if (cell && JSON.stringify(cell.getData()) !== JSON.stringify(data)) cell.setData(data, { overwrite: true });
      if (cell) {
        // Selection must not replace the HTML between pointer-up and click.
        const container = graph.findViewByCell(cell)?.container;
        container?.classList.toggle('workflow-x6-cell--selected', selectedNodes.has(node.nodeKey));
        container?.classList.toggle('workflow-x6-cell--neighbor', !selectedNodes.has(node.nodeKey) && neighbors.has(node.nodeKey));
      }
    }
    for (const edge of currentDocument.edges) {
      const cell = graph.getCellById(edge.edgeKey) as Edge | undefined;
      const highlighted = selectedNodes.has(edge.sourceNodeKey) || selectedNodes.has(edge.targetNodeKey);
      cell?.attr(edgeAttrs(highlighted ? '#2563eb' : '#94a3b8'));
      const label = currentDocument.nodes.find((node) => node.nodeKey === edge.sourceNodeKey)?.ports.find((port) => port.portKey === edge.sourcePort)?.label ?? edge.sourcePort;
      cell?.setLabels(edgeLabels(label));
    }
  };
  const select = (selection: WorkflowDesignerSelection) => {
    currentSelection = selection;
    refreshPresentation();
    options.onSelectionChange?.(selection);
  };
  const reconcile = (
    document: WorkflowDesignerDocument,
    runtimeOverlay?: WorkflowRuntimeOverlayModel,
    initial = false
  ) => {
    reconciling = true;
    try {
      reconcileGraphDocument(
        graph,
        currentDocument,
        document,
        currentRuntimeOverlay,
        runtimeOverlay,
        initial
      );
      currentDocument = document;
      currentRuntimeOverlay = runtimeOverlay;
      reconcileDisplayGroups(graph, document);
      refreshPresentation();
    } finally {
      reconciling = false;
    }
  };
  const emitDocumentChange = (next: WorkflowDesignerDocument, reconcileGraph = false) => {
    if (!options.editable || next === currentDocument) {
      return;
    }
    undoStack.push(currentDocument);
    redoStack.length = 0;
    if (reconcileGraph) {
      reconcile(next, currentRuntimeOverlay);
    } else {
      currentDocument = next;
    }
    options.onChange?.(next);
  };
  const restoreDocument = (next: WorkflowDesignerDocument) => {
    reconcile(next, currentRuntimeOverlay);
    options.onChange?.(next);
  };
  const undo = () => {
    if (!options.editable) return;
    const previous = undoStack.pop();
    if (!previous) {
      return;
    }
    redoStack.push(currentDocument);
    restoreDocument(previous);
  };
  const redo = () => {
    if (!options.editable) return;
    const next = redoStack.pop();
    if (!next) {
      return;
    }
    undoStack.push(currentDocument);
    restoreDocument(next);
  };
  const selectedKeys = () => selectedWorkflowKeys(graph);
  const copy = () => {
    const selection = selectedKeys();
    if (selection.nodeKeys.size === 0) {
      return;
    }
    const document = readDocument();
    clipboard = {
      nodes: structuredClone(document.nodes.filter((node) => selection.nodeKeys.has(node.nodeKey))),
      edges: structuredClone(document.edges.filter((edge) => (
        selection.nodeKeys.has(edge.sourceNodeKey) && selection.nodeKeys.has(edge.targetNodeKey)
      )))
    };
    pasteCount = 0;
  };
  const removeSelection = () => {
    if (!options.editable) return;
    const selection = selectedKeys();
    if (selection.nodeKeys.size === 0 && selection.edgeKeys.size === 0) {
      return;
    }
    const document = readDocument();
    emitDocumentChange({
      ...document,
      nodes: document.nodes.filter((node) => !selection.nodeKeys.has(node.nodeKey)),
      edges: document.edges.filter((edge) => (
        !selection.edgeKeys.has(edge.edgeKey)
          && !selection.nodeKeys.has(edge.sourceNodeKey)
          && !selection.nodeKeys.has(edge.targetNodeKey)
      ))
    }, true);
    options.onSelectionChange?.({ type: 'none' });
  };
  const cut = () => {
    copy();
    removeSelection();
  };
  const paste = () => {
    if (!options.editable) return;
    if (!clipboard || clipboard.nodes.length === 0) {
      return;
    }
    const allowedNodes = clipboard.nodes.filter((node) => canCreateNode(options, node.nodeType));
    if (allowedNodes.length === 0) {
      return;
    }
    pasteCount += 1;
    const offset = pasteCount * 32;
    let next = readDocument();
    const keyMapping = new Map<string, string>();
    let sortNo = next.nodes.reduce((maximum, node) => Math.max(maximum, node.sortNo), 0);
    for (const source of allowedNodes) {
      const nodeKey = createUniqueNodeKey(next, source.nodeType);
      keyMapping.set(source.nodeKey, nodeKey);
      sortNo += 10;
      const copied: WorkflowDesignerNode = {
        ...structuredClone(source),
        nodeKey,
        nodeName: `${source.nodeName} 副本`,
        sortNo,
        position: {
          x: source.position.x + offset,
          y: source.position.y + offset
        }
      };
      next = { ...next, nodes: [...next.nodes, copied] };
    }
    for (const source of clipboard.edges) {
      const sourceNodeKey = keyMapping.get(source.sourceNodeKey);
      const targetNodeKey = keyMapping.get(source.targetNodeKey);
      if (!sourceNodeKey || !targetNodeKey) {
        continue;
      }
      const copied: WorkflowDesignerEdge = {
        ...structuredClone(source),
        edgeKey: createUniqueEdgeKey(next, sourceNodeKey, source.sourcePort, targetNodeKey),
        sourceNodeKey,
        targetNodeKey
      };
      next = { ...next, edges: [...next.edges, copied] };
    }
    emitDocumentChange(next, true);
    const firstNodeKey = keyMapping.values().next().value as string | undefined;
    if (firstNodeKey) {
      focusGraphElement(graph, { type: 'node', nodeKey: firstNodeKey });
      options.onSelectionChange?.({ type: 'node', nodeKey: firstNodeKey });
    }
  };

  reconcile(options.document, options.runtimeOverlay, true);
  fitGraph(graph, options.container);
  const initialViewport = options.container.getBoundingClientRect();
  let viewportSize = { width: initialViewport.width, height: initialViewport.height };
  graph.on('resize', ({ width, height }) => {
    if (disposed || width <= 0 || height <= 0) return;
    if (viewportSize.width > 0 && viewportSize.height > 0) {
      graph.translateBy((width - viewportSize.width) / 2, (height - viewportSize.height) / 2);
    }
    viewportSize = { width, height };
  });
  registerCanvasEvents(graph, {
    ...options,
    isRendering: () => reconciling,
    isDisposed: () => disposed,
    readDocument,
    emitDocumentChange,
    onSelectionChange: select
  });
  graph.on('selection:changed', () => {
    if (!disposed && !reconciling) {
      const keys = selectedKeys();
      options.onMultiSelectionChange?.([...keys.nodeKeys]);
      if ((currentSelection.type === 'node' && !keys.nodeKeys.has(currentSelection.nodeKey))
        || (currentSelection.type === 'edge' && !keys.edgeKeys.has(currentSelection.edgeKey))) {
        select({ type: 'none' });
      } else refreshPresentation();
    }
  });

  if (options.editable) {
    registerKeyboardShortcuts(graph, { undo, redo, copy, cut, paste, removeSelection });
  }

  return {
    addNode(nodeType, placement) {
      if (!nodeType || !options.editable || !canCreateNode(options, nodeType)) {
        return;
      }
      const document = readDocument();
      const mutation = addNodeAfterSelection(document, nodeType, placement ?? {
        position: nextQuickAddPosition(document)
      });
      emitDocumentChange(mutation.document, true);
      focusGraphElement(graph, mutation.selection);
      select(mutation.selection);
    },
    insertNode(edgeKey, nodeType, outputPort) {
      if (!nodeType || !options.editable || !canCreateNode(options, nodeType)) {
        return;
      }
      const mutation = insertNodeIntoEdge(readDocument(), edgeKey, nodeType, undefined, outputPort);
      emitDocumentChange(mutation.document, true);
      focusGraphElement(graph, mutation.selection);
      select(mutation.selection);
    },
    focusElement(selection) {
      focusGraphElement(graph, selection);
      select(selection);
    },
    clientToLocal(point) {
      const local = graph.clientToLocal(point);
      return { x: local.x, y: local.y };
    },
    reconcileDocument(document, runtimeOverlay, diagnostics) {
      currentDiagnostics = diagnostics;
      reconcile(document, runtimeOverlay);
    },
    arrangeSelection(arrangement) {
      if (options.editable) emitDocumentChange(arrangeWorkflowSelection(readDocument(), [...selectedKeys().nodeKeys], arrangement), true);
    },
    groupSelection(title, description) {
      if (options.editable) emitDocumentChange(addWorkflowDisplayGroup(readDocument(), [...selectedKeys().nodeKeys], title, description), true);
    },
    ungroup(groupId) {
      if (options.editable) emitDocumentChange(removeWorkflowDisplayGroup(readDocument(), groupId), true);
    },
    copySelection: copy,
    deleteSelection: removeSelection,
    focusNeighbors(direction) {
      const keys = selectedKeys().nodeKeys;
      const neighborKeys = readDocument().edges.filter((edge) => keys.has(direction === 'upstream' ? edge.targetNodeKey : edge.sourceNodeKey)).map((edge) => direction === 'upstream' ? edge.sourceNodeKey : edge.targetNodeKey);
      const cells = neighborKeys.map((key) => graph.getCellById(key)).filter((cell): cell is Cell => Boolean(cell));
      if (cells.length > 0) { graph.cleanSelection(); graph.select(cells); graph.centerCell(cells[0]); select({ type: 'node', nodeKey: neighborKeys[0] }); }
    },
    undo() {
      undo();
    },
    redo() {
      redo();
    },
    zoomIn() {
      graph.zoom(0.1);
    },
    zoomOut() {
      graph.zoom(-0.1);
    },
    fit() {
      fitGraph(graph, options.container);
    },
    autoLayout() {
      if (!options.editable) return;
      const next = arrangeWorkflowSelection(readDocument(), readDocument().nodes.map((node) => node.nodeKey), 'layout');
      emitDocumentChange(next, true);
    },
    dispose() {
      disposed = true;
      graph.dispose();
    }
  };
}

function focusGraphElement(graph: Graph, selection: WorkflowDesignerSelection) {
  graph.cleanSelection();
  if (selection.type === 'none') {
    return;
  }
  const cellKey = selection.type === 'node' ? selection.nodeKey : selection.edgeKey;
  const cell = graph.getCellById(cellKey);
  if (!cell) {
    return;
  }
  graph.select(cell);
  graph.centerCell(cell);
}

function createGraph(
  options: X6WorkflowCanvasOptions,
  readDocument: () => WorkflowDesignerDocument
): Graph {
  const graph = new Graph({
    container: options.container,
    autoResize: true,
    background: {
      color: '#f7f9fc'
    },
    grid: {
      size: 1,
      visible: false,
      type: 'dot',
      args: {
        color: '#d1d5db',
        thickness: 1
      }
    },
    panning: true,
    mousewheel: {
      enabled: true,
      modifiers: ['ctrl', 'meta']
    },
    connecting: {
      allowBlank: options.editable,
      allowLoop: false,
      allowNode: false,
      allowEdge: false,
      allowMulti: false,
      snap: { radius: 40 },
      highlight: true,
      connector: 'rounded',
      router: {
        name: 'manhattan'
      },
      createEdge() {
        return new Shape.Edge({
          attrs: edgeAttrs('#1677ff'),
          zIndex: 1
        });
      },
      validateMagnet({ cell, magnet, view }) {
        if (!options.editable || !cell || !magnet || !view) {
          return false;
        }
        const portKey = view.findAttr('port', magnet);
        const nodeKey = cell.id;
        const node = readDocument().nodes.find((candidate) => candidate.nodeKey === nodeKey);
        return Boolean(node?.ports.some((port) => (
          port.portKey === portKey && port.direction === 'output'
        )));
      },
      validateEdge({ edge }) {
        if (!options.editable) return false;
        if (!edge.getTargetCellId()) {
          const sourceNodeKey = edge.getSourceCellId();
          const portKey = edge.getSourcePortId();
          const source = readDocument().nodes.find((node) => node.nodeKey === sourceNodeKey);
          if (source && portKey && source.ports.some((port) => port.portKey === portKey && port.direction === 'output')) {
            const target = edge.getTargetPoint();
            const point = graph.localToClient(target);
            const bounds = options.container.getBoundingClientRect();
            options.onPickerRequest?.({ kind: 'source', source: { nodeKey: source.nodeKey, portKey }, sourceLabel: source.ports.find((port) => port.portKey === portKey)?.label, position: { x: target.x, y: target.y }, anchor: workflowPickerAnchor(point.x - bounds.left, point.y - bounds.top, bounds) });
          }
          return false;
        }
        return Boolean(toWorkflowEdge(edge, readDocument()));
      },
      validateConnection({ sourceCell, sourcePort, targetCell, targetPort }) {
        if (!options.editable || !sourceCell || !sourcePort || !targetCell || !targetPort) {
          return false;
        }
        return validateWorkflowConnection(readDocument(), {
          sourceNodeKey: sourceCell.id,
          sourcePort,
          targetNodeKey: targetCell.id,
          targetPort
        }).valid;
      }
    },
    interacting: options.editable
      ? {
        nodeMovable: true,
        edgeMovable: false,
        arrowheadMovable: false,
        vertexMovable: false,
        vertexAddable: false,
        vertexDeletable: false,
        edgeLabelMovable: false,
        magnetConnectable: true
      }
      : {
        nodeMovable: false,
        edgeMovable: false,
        arrowheadMovable: false,
        vertexMovable: false,
        vertexAddable: false,
        vertexDeletable: false,
        edgeLabelMovable: false,
        magnetConnectable: false
      }
  });

  graph
    .use(new Selection({
      enabled: true,
      multiple: options.editable,
      rubberband: options.editable,
      showNodeSelectionBox: false,
      modifiers: 'shift',
      // Card borders own selection feedback; ports remain directly draggable.
      pointerEvents: 'none'
    }))
    .use(new Keyboard({ enabled: options.editable }))
    .use(new Snapline({ enabled: options.editable }))
    .use(new MiniMap({
      container: options.minimapContainer,
      width: 190,
      height: 112,
      padding: 8
    }));

  return graph;
}

function registerKeyboardShortcuts(graph: Graph, actions: KeyboardActions) {
  graph.bindKey(['meta+z', 'ctrl+z'], () => {
    actions.undo();
    return false;
  });
  graph.bindKey(['meta+shift+z', 'ctrl+shift+z'], () => {
    actions.redo();
    return false;
  });
  graph.bindKey(['meta+c', 'ctrl+c'], () => {
    actions.copy();
    return false;
  });
  graph.bindKey(['meta+x', 'ctrl+x'], () => {
    actions.cut();
    return false;
  });
  graph.bindKey(['meta+v', 'ctrl+v'], () => {
    actions.paste();
    return false;
  });
  graph.bindKey(['backspace', 'delete'], () => {
    actions.removeSelection();
    return false;
  });
}

function selectedWorkflowKeys(graph: Graph) {
  const nodeKeys = new Set<string>();
  const edgeKeys = new Set<string>();
  for (const cell of graph.getSelectedCells()) {
    const data = resolveCellData(cell);
    const nodeKey = data.nodeKey;
    const edgeKey = data.edgeKey;
    if (nodeKey) {
      nodeKeys.add(nodeKey);
    } else if (edgeKey) {
      edgeKeys.add(edgeKey);
    }
  }
  return { nodeKeys, edgeKeys };
}

function registerCanvasEvents(graph: Graph, options: CanvasEventContext) {
  const detachedNodes = new WeakSet<Node>();
  graph.on('node:added', (event: NodeAddedEvent) => {
    if (options.isRendering()) {
      return;
    }
    const currentDocument = options.readDocument();
    const nodeType = resolveNodeTypeFromCell(event.node);
    if (!nodeType || !options.editable || !canCreateNode(options, nodeType)) {
      detachedNodes.add(event.node);
      graph.removeCell(event.node, { ignoreHistory: true });
      return;
    }
    const position = event.node.getPosition();
    const nextNode = createWorkflowDesignerNode(currentDocument, nodeType, position);
    detachedNodes.add(event.node);
    graph.removeCell(event.node, { ignoreHistory: true });
    options.emitDocumentChange({
      ...currentDocument,
      nodes: [...currentDocument.nodes, nextNode]
    }, true);
  });

  graph.on('node:removed', (event: NodeRemovedEvent) => {
    if (!options.editable || options.isRendering() || detachedNodes.has(event.node)) {
      return;
    }
    const nodeKey = resolveNodeKey(event.node);
    if (!nodeKey) {
      return;
    }
    const currentDocument = options.readDocument();
    if (!currentDocument.nodes.some((node) => node.nodeKey === nodeKey)) {
      return;
    }
    options.emitDocumentChange({
      ...currentDocument,
      nodes: currentDocument.nodes.filter((node) => node.nodeKey !== nodeKey),
      edges: currentDocument.edges.filter((edge) => (
        edge.sourceNodeKey !== nodeKey && edge.targetNodeKey !== nodeKey
      ))
    });
  });

  graph.on('edge:connected', (event: EdgeConnectedEvent) => {
    if (!options.editable || options.isRendering() || !event.isNew) {
      return;
    }
    const currentDocument = options.readDocument();
    const edge = toWorkflowEdge(event.edge, currentDocument);
    if (!edge) {
      graph.removeEdge(event.edge);
      return;
    }
    const target = currentDocument.nodes.find((node) => node.nodeKey === edge.targetNodeKey)!;
    const candidate: WorkflowConnectionCandidate = {
      sourceNodeKey: edge.sourceNodeKey, sourcePort: edge.sourcePort,
      targetNodeKey: edge.targetNodeKey,
      targetPort: event.edge.getTargetPortId() ?? primaryInputPort(target)!
    };
    if (workflowConnectionNeedsFanOutConfirmation(currentDocument, candidate)) {
      graph.removeEdge(event.edge);
      let pending = true;
      options.onConnectionConfirmationRequest?.({
        candidate,
        cancel: () => { pending = false; },
        confirm: () => {
          if (!pending || options.isDisposed()) return;
          pending = false;
          const latest = options.readDocument();
          if (!validateWorkflowConnection(latest, candidate).valid) return;
          options.emitDocumentChange({ ...latest, edges: [...latest.edges, {
            ...edge, edgeKey: createUniqueEdgeKey(latest, edge.sourceNodeKey, edge.sourcePort, edge.targetNodeKey)
          }] }, true);
        }
      });
      return;
    }
    event.edge.setData<X6CellData>({ ...resolveCellData(event.edge), edgeKey: edge.edgeKey });
    options.emitDocumentChange({
      ...currentDocument,
      edges: [...currentDocument.edges, edge]
    });
  });

  graph.on('edge:removed', (event: EdgeRemovedEvent) => {
    if (!options.editable || options.isRendering()) {
      return;
    }
    const edgeKey = resolveEdgeKey(event.edge);
    if (!edgeKey) {
      return;
    }
    const currentDocument = options.readDocument();
    if (!currentDocument.edges.some((edge) => edge.edgeKey === edgeKey)) return;
    options.emitDocumentChange({
      ...currentDocument,
      edges: currentDocument.edges.filter((edge) => edge.edgeKey !== edgeKey)
    });
  });

  const persistPositions = () => {
    if (!options.editable || options.isRendering()) return;
    const currentDocument = options.readDocument();
    let changed = false;
    const nodes = currentDocument.nodes.map((node) => {
      const cell = graph.getCellById(node.nodeKey) as Node | undefined;
      if (!cell || detachedNodes.has(cell)) return node;
      const position = cell.getPosition();
      if (node.position.x === position.x && node.position.y === position.y) return node;
      changed = true;
      return { ...node, position: { x: position.x, y: position.y } };
    });
    if (changed) options.emitDocumentChange({ ...currentDocument, nodes }, true);
  };
  graph.on('node:moved', persistPositions);
  graph.on('box:mouseup', persistPositions);

  graph.on('node:click', (event: NodeClickEvent) => {
    const nodeKey = resolveNodeKey(event.node);
    if (nodeKey && options.readDocument().nodes.some((node) => node.nodeKey === nodeKey)) {
      options.onSelectionChange?.(selectedWorkflowKeys(graph).nodeKeys.has(nodeKey) ? { type: 'node', nodeKey } : { type: 'none' });
    }
  });

  graph.on('edge:click', (event: EdgeClickEvent) => {
    const edgeKey = resolveEdgeKey(event.edge);
    if (edgeKey) {
      options.onSelectionChange?.(selectedWorkflowKeys(graph).edgeKeys.has(edgeKey) ? { type: 'edge', edgeKey } : { type: 'none' });
    }
  });

  graph.on('node:contextmenu', ({ node, e }: { node: Node; e: MouseEvent }) => {
    const nodeKey = resolveCellData(node).nodeKey;
    if (!nodeKey) return;
    e.preventDefault();
    graph.cleanSelection(); graph.select(node);
    options.onSelectionChange?.({ type: 'node', nodeKey });
    options.onContextMenu?.({ type: 'node', nodeKey }, { x: e.clientX, y: e.clientY });
  });
  graph.on('edge:contextmenu', ({ edge, e }: { edge: Edge; e: MouseEvent }) => {
    const edgeKey = resolveCellData(edge).edgeKey;
    if (!edgeKey) return;
    e.preventDefault();
    graph.cleanSelection(); graph.select(edge);
    options.onSelectionChange?.({ type: 'edge', edgeKey });
    options.onContextMenu?.({ type: 'edge', edgeKey }, { x: e.clientX, y: e.clientY });
  });
  graph.on('blank:click', () => {
    options.onSelectionChange?.({ type: 'none' });
  });
}

function canCreateNode(options: X6WorkflowCanvasOptions, nodeType: WorkflowNodeType) {
  return options.canCreateNode?.(nodeType) ?? true;
}

function toWorkflowEdge(edge: Edge, document: WorkflowDesignerDocument) {
  const sourceNodeKey = edge.getSourceCellId();
  const targetNodeKey = edge.getTargetCellId();
  const sourcePort = edge.getSourcePortId() ?? 'success';
  if (!sourceNodeKey || !targetNodeKey) {
    return undefined;
  }
  const targetNode = document.nodes.find((node) => node.nodeKey === targetNodeKey);
  if (!document.nodes.some((node) => node.nodeKey === sourceNodeKey) || !targetNode) {
    return undefined;
  }
  const targetPort = edge.getTargetPortId() ?? primaryInputPort(targetNode);
  if (!targetPort || !validateWorkflowConnection(document, {
    sourceNodeKey,
    sourcePort,
    targetNodeKey,
    targetPort
  }).valid) {
    return undefined;
  }
  return {
    edgeKey: createUniqueEdgeKey(document, sourceNodeKey, sourcePort, targetNodeKey),
    sourceNodeKey,
    sourcePort,
    targetNodeKey,
    inputMapping: {}
  };
}

function reconcileGraphDocument(
  graph: Graph,
  previousDocument: WorkflowDesignerDocument,
  nextDocument: WorkflowDesignerDocument,
  previousOverlay?: WorkflowRuntimeOverlayModel,
  nextOverlay?: WorkflowRuntimeOverlayModel,
  initial = false
) {
  const previousNodes = new Map(previousDocument.nodes.map((node) => [node.nodeKey, node]));
  const nextNodes = new Map(nextDocument.nodes.map((node) => [node.nodeKey, node]));
  const previousEdges = new Map(previousDocument.edges.map((edge) => [edge.edgeKey, edge]));
  const nextEdges = new Map(nextDocument.edges.map((edge) => [edge.edgeKey, edge]));
  const cellsToAdd: Cell[] = [];

  for (const previousEdge of previousDocument.edges) {
    const nextEdge = nextEdges.get(previousEdge.edgeKey);
    if (!nextEdge || !sameEdge(previousEdge, nextEdge)) {
      removeGraphCell(graph, previousEdge.edgeKey);
    }
  }
  for (const previousNode of previousDocument.nodes) {
    const nextNode = nextNodes.get(previousNode.nodeKey);
    if (!nextNode || nextNode.nodeType !== previousNode.nodeType) {
      removeGraphCell(graph, previousNode.nodeKey);
    }
  }

  for (const node of nextDocument.nodes) {
    const existing = graph.getCellById(node.nodeKey) as Node | undefined;
    const previous = previousNodes.get(node.nodeKey);
    if (!existing) {
      cellsToAdd.push(graph.createNode(toX6Node(node, nextOverlay)));
      continue;
    }
    reconcileNode(existing, previous, node, previousOverlay, nextOverlay);
  }

  for (const edge of nextDocument.edges) {
    const existing = graph.getCellById(edge.edgeKey) as Edge | undefined;
    const previous = previousEdges.get(edge.edgeKey);
    if (!existing || !previous || !sameEdge(previous, edge)) {
      cellsToAdd.push(graph.createEdge(toX6Edge(edge, nextDocument)));
    }
  }

  if (cellsToAdd.length > 0) {
    graph.addCell(cellsToAdd, { sort: true, ignoreHistory: initial });
  }
}

function reconcileNode(
  cell: Node,
  previous: WorkflowDesignerNode | undefined,
  next: WorkflowDesignerNode,
  previousOverlay?: WorkflowRuntimeOverlayModel,
  nextOverlay?: WorkflowRuntimeOverlayModel
) {
  const positionChanged = !previous
    || previous.position.x !== next.position.x
    || previous.position.y !== next.position.y;
  if (positionChanged) {
    cell.position(next.position.x, next.position.y, { ignoreHistory: true });
  }

  const previousRenderSize = previous ? workflowNodeRenderSize(previous) : undefined;
  const nextRenderSize = workflowNodeRenderSize(next);
  const sizeChanged = !previousRenderSize
    || previousRenderSize.width !== nextRenderSize.width
    || previousRenderSize.height !== nextRenderSize.height;
  if (sizeChanged) {
    cell.resize(nextRenderSize.width, nextRenderSize.height, { ignoreHistory: true });
  }

  const previousColor = previous
    ? runtimeNodeColor(previous.nodeKey, previous.nodeType, previousOverlay)
    : undefined;
  const nextColor = runtimeNodeColor(next.nodeKey, next.nodeType, nextOverlay);
  if (sizeChanged || !previous || nodeContentFingerprint(previous) !== nodeContentFingerprint(next) || previousColor !== nextColor) {
    cell.setData(nodeCardData(next, nextColor), { overwrite: true, ignoreHistory: true });
    cell.removePorts({ ignoreHistory: true });
    cell.addPorts(toX6Ports(next), { ignoreHistory: true });
  }
}

function removeGraphCell(graph: Graph, cellKey: string) {
  const cell = graph.getCellById(cellKey);
  if (cell) {
    graph.removeCell(cell, { ignoreHistory: true });
  }
}

function sameEdge(
  left: WorkflowDesignerDocument['edges'][number],
  right: WorkflowDesignerDocument['edges'][number]
) {
  return left.sourceNodeKey === right.sourceNodeKey
    && left.sourcePort === right.sourcePort
    && left.targetNodeKey === right.targetNodeKey
    && JSON.stringify(left.inputMapping) === JSON.stringify(right.inputMapping);
}

function nodeContentFingerprint(node: WorkflowDesignerNode) {
  return JSON.stringify({
    nodeName: node.nodeName,
    ownerType: node.ownerType,
    viewCode: node.viewCode,
    required: node.required,
    ports: node.ports,
    config: node.config
  });
}

function toX6Edge(
  edge: WorkflowDesignerDocument['edges'][number],
  document: WorkflowDesignerDocument
): Edge.Metadata {
  const targetNode = document.nodes.find((node) => node.nodeKey === edge.targetNodeKey);
  return {
    id: edge.edgeKey,
    source: {
      cell: edge.sourceNodeKey,
      port: edge.sourcePort
    },
    target: {
      cell: edge.targetNodeKey,
      port: targetNode ? primaryInputPort(targetNode) : undefined
    },
    data: { edgeKey: edge.edgeKey },
    labels: edgeLabels(document.nodes.find((node) => node.nodeKey === edge.sourceNodeKey)?.ports.find((port) => port.portKey === edge.sourcePort)?.label ?? edge.sourcePort),
    attrs: edgeAttrs('#94a3b8'),
    router: {
      name: 'manhattan'
    },
    connector: {
      name: 'rounded'
    },
    zIndex: 1
  };
}

function fitGraph(graph: Graph, container: HTMLElement) {
  // ResizeObserver delivery may lag a library/inspector resize when Fit is clicked.
  const { width, height } = container.getBoundingClientRect();
  if (width > 0 && height > 0) graph.resize(width, height);
  graph.zoomToFit({ padding: 32, maxScale: 1 });
  graph.centerContent();
}

function toX6Node(
  node: WorkflowDesignerNode,
  runtimeOverlay?: WorkflowRuntimeOverlayModel
): Node.Metadata {
  const color = runtimeNodeColor(node.nodeKey, node.nodeType, runtimeOverlay);
  const size = workflowNodeRenderSize(node);
  return {
    id: node.nodeKey,
    shape: WORKFLOW_NODE_CARD_SHAPE,
    x: node.position.x,
    y: node.position.y,
    width: size.width,
    height: size.height,
    label: '',
    data: nodeCardData(node, color),
    attrs: hiddenHtmlNodeAttrs(),
    portMarkup: [
      { tagName: 'circle', selector: 'portHit' },
      { tagName: 'circle', selector: 'portBody' }
    ],
    ports: {
      groups: {
        input: {
          position: 'left',
          attrs: portAttrs('#6b7280')
        },
        output: {
          position: 'absolute',
          attrs: portAttrs(color)
        }
      },
      items: toX6Ports(node)
    },
    zIndex: 2
  };
}

function toX6Ports(node: WorkflowDesignerNode) {
  const size = workflowNodeRenderSize(node);
  const outputs = node.ports.filter((port) => port.direction === 'output');
  const compact = node.nodeType === 'START' || node.nodeType === 'END';
  return node.ports.map((port) => ({
    id: port.portKey,
    group: port.direction,
    ...(port.direction === 'output' ? { args: {
      x: size.width,
      y: compact ? size.height / 2 : size.height - WORKFLOW_OUTPUT_BOTTOM_INSET
        - (outputs.length - outputs.indexOf(port) - 0.5) * WORKFLOW_OUTPUT_ROW_HEIGHT
    } } : {}),
    // Labels are laid out in card rows, separately from SVG connection targets.
    attrs: { text: { text: '' } }
  }));
}

function renderWorkflowNodeCard(cell: Cell): HTMLElement {
  const data = resolveCellData(cell);
  const nodeType = resolveNodeTypeFromCell(cell as Node);
  if (!nodeType) throw new Error('Workflow nodeType is required');
  const card = document.createElement('div');
  card.className = [
    'workflow-x6-node-card',
    `workflow-x6-node-card--${nodeType}`,
    data.compact ? 'workflow-x6-node-card--compact' : ''
  ].filter(Boolean).join(' ');
  const size = cellRenderSize(cell, nodeType);
  card.style.width = `${size.width}px`;
  card.style.height = `${size.height}px`;
  card.style.setProperty('--workflow-node-accent', data.accentColor ?? nodeColor(nodeType));
  card.style.setProperty('--workflow-node-tint', data.accentTint ?? nodeTint(nodeType));

  const header = document.createElement('div');
  header.className = 'workflow-x6-node-card__header';
  const icons: Record<string, string> = { START: '▶', END: '■', FORM: '表', CONDITION: '条', FORK: '并', JOIN: '汇', LOOP: '循', WAIT: '等', APPROVAL: '审', TOOL: '工', AGENT: 'AI', SANDBOX: '箱', HTTP: 'H' };
  const icon = textElement('span', 'workflow-x6-node-card__type', icons[nodeType] ?? '流');
  icon.title = NODE_TYPE_LABELS[nodeType] ?? nodeType;
  header.append(icon, textElement('strong', 'workflow-x6-node-card__name', data.nodeName ?? NODE_TYPE_LABELS[nodeType] ?? nodeType));
  if (nodeType === 'FORM' || nodeType === 'APPROVAL') {
    const ownerLabels: Record<string, string> = { CUSTOMER: '客户', PLATFORM: '平台', EXTERNAL: '外部责任方', SYSTEM: '系统' };
    header.appendChild(textElement('span', 'workflow-x6-node-card__owner', ownerLabels[data.ownerType ?? ''] ?? data.ownerType ?? '系统'));
  }

  const body = document.createElement('div');
  body.className = 'workflow-x6-node-card__body';
  if (data.summary) body.appendChild(textElement('span', 'workflow-x6-node-card__summary', data.summary));
  card.append(header, body);
  if (data.configurationErrorCount) {
    const footer = document.createElement('div');
    footer.className = 'workflow-x6-node-card__footer';
    footer.appendChild(textElement('span', 'workflow-x6-node-card__configuration-error', `${data.configurationErrorCount} 项待完善`));
    card.appendChild(footer);
  }

  const compact = nodeType === 'START' || nodeType === 'END';
  if (!compact) card.style.paddingBottom = `${(data.outputPorts?.length ?? 0) * WORKFLOW_OUTPUT_ROW_HEIGHT + 20}px`;
  if (data.outputPorts?.length) {
    const outputs = document.createElement('div');
    outputs.className = compact ? 'workflow-x6-node-card__quick-add' : 'workflow-x6-node-card__outputs';
    for (const port of data.outputPorts) {
      const row = document.createElement('div');
      row.className = 'workflow-x6-node-card__output';
      row.dataset.portKey = port.portKey;
      if (!compact) row.appendChild(textElement('span', 'workflow-x6-node-card__output-label', port.portKey === 'success' && port.label === '成功' ? '下一步' : port.label));
      if (data.editable && data.nodeKey) {
        const button = document.createElement('button');
        button.type = 'button';
        button.className = 'workflow-x6-node-card__quick-add-button';
        button.textContent = '+';
        button.title = `从 ${port.label} 添加下一节点`;
        button.setAttribute('aria-label', button.title);
        button.addEventListener('mousedown', (event) => event.stopPropagation());
        button.addEventListener('click', (event) => {
          event.stopPropagation();
          button.dispatchEvent(new CustomEvent('workflow-node-quick-add', {
            bubbles: true, composed: true,
            detail: { nodeKey: data.nodeKey, portKey: port.portKey, clientX: button.getBoundingClientRect().right, clientY: button.getBoundingClientRect().bottom }
          }));
        });
        row.appendChild(button);
      }
      outputs.appendChild(row);
    }
    card.appendChild(outputs);
  }
  return card;
}

function textElement(tagName: keyof HTMLElementTagNameMap, className: string, text: string): HTMLElement {
  const element = document.createElement(tagName);
  element.className = className;
  element.textContent = text;
  element.title = text;
  return element;
}

function cellRenderSize(cell: Cell, nodeType: string) {
  const node = cell as Node;
  const minimumSize = defaultNodeSize(nodeType);
  const cellSize = typeof node.getSize === 'function' ? node.getSize() : minimumSize;
  return {
    width: Math.max(finiteSizeValue(cellSize.width) ?? minimumSize.width, minimumSize.width),
    height: Math.max(finiteSizeValue(cellSize.height) ?? minimumSize.height, minimumSize.height)
  };
}

function nodeCardData(node: WorkflowDesignerNode, accentColor: string): X6CellData {
  return {
    nodeKey: node.nodeKey,
    nodeType: node.nodeType,
    nodeName: node.nodeName,
    ownerType: node.ownerType,
    viewCode: node.viewCode,
    required: node.required,
    summary: nodeSummary(node),
    accentColor,
    accentTint: nodeTint(node.nodeType),
    outputPorts: node.ports
      .filter((port) => port.direction === 'output')
      .map((port) => ({ portKey: port.portKey, label: port.label }))
  };
}

function nodeSummary(node: WorkflowDesignerNode): string {
  const formSchema = resolveWorkflowFormSchemaSummary(node.config);
  if (formSchema) {
    return `${formSchema.fields.length} 个字段 · 表单版本 ${formSchema.schemaVersion}`;
  }
  if (node.nodeType === 'START' || node.nodeType === 'END') return getWorkflowNodeDefinition(node.nodeType).description;
  if (node.nodeType === 'FORM') return '选择表单后收集业务资料';
  const summary = getWorkflowNodeDefinition(node.nodeType).summarize(node)[0];
  return summary ? `${summary.label}：${summary.value}` : getWorkflowNodeDefinition(node.nodeType).description;
}

function edgeLabels(sourcePort: string) {
  if (!sourcePort || sourcePort === '成功' || sourcePort === 'success') {
    return [];
  }
  return [
    {
      attrs: {
        label: {
          text: sourcePort,
          fill: '#475569',
          fontSize: 12,
          fontWeight: 600
        }
      }
    }
  ];
}

function hiddenHtmlNodeAttrs() {
  return {
    body: {
      fill: 'transparent',
      stroke: 'none'
    },
    label: {
      display: 'none'
    }
  };
}

function defaultNodeSize(nodeType: string) {
  return isWorkflowNodeType(nodeType)
    ? minimumSizeForWorkflowNodeType(nodeType)
    : minimumSizeForWorkflowNodeType('FORM');
}

function finiteSizeValue(value: number): number | undefined {
  return Number.isFinite(value) ? value : undefined;
}

function edgeAttrs(stroke: string) {
  return {
    wrap: {
      stroke: 'transparent',
      strokeWidth: 12,
      cursor: 'pointer'
    },
    line: {
      stroke,
      strokeWidth: 1.6,
      targetMarker: {
        name: 'block',
        width: 8,
        height: 6
      }
    }
  };
}

function portAttrs(stroke: string) {
  return {
    portHit: {
      r: 12,
      magnet: true,
      stroke: 'transparent',
      fill: 'transparent',
      pointerEvents: 'all',
      cursor: 'crosshair'
    },
    portBody: {
      r: 5,
      stroke,
      strokeWidth: 2,
      fill: '#ffffff',
      pointerEvents: 'none'
    }
  };
}

function nodeColor(nodeType: string): string {
  return isWorkflowNodeType(nodeType)
    ? getWorkflowNodeDefinition(nodeType).color
    : '#1677ff';
}

function nodeTint(nodeType: string): string {
  return isWorkflowNodeType(nodeType)
    ? getWorkflowNodeDefinition(nodeType).tint
    : '#dbeafe';
}

function runtimeNodeColor(
  nodeKey: string,
  nodeType: string,
  runtimeOverlay?: WorkflowRuntimeOverlayModel
): string {
  if (runtimeOverlay?.failedNodeKeys?.includes(nodeKey)) {
    return '#dc2626';
  }
  if (runtimeOverlay?.waitingNodeKeys?.includes(nodeKey)) {
    return '#f59e0b';
  }
  if (runtimeOverlay?.warningNodeKeys?.includes(nodeKey)) {
    return '#eab308';
  }
  if (runtimeOverlay?.activeNodeKeys?.includes(nodeKey)) {
    return '#1677ff';
  }
  if (runtimeOverlay?.completedNodeKeys?.includes(nodeKey)) {
    return '#16a34a';
  }
  return nodeColor(nodeType);
}

function resolveNodeTypeFromCell(node: Node): WorkflowNodeType | undefined {
  const data = resolveCellData(node);
  return isWorkflowNodeType(data.nodeType) ? data.nodeType : undefined;
}

function isWorkflowNodeType(value: unknown): value is WorkflowNodeType {
  return typeof value === 'string' && Object.keys(NODE_TYPE_LABELS).includes(value);
}

function nextQuickAddPosition(document: WorkflowDesignerDocument) {
  const rightmost = document.nodes.reduce(
    (max, node) => Math.max(max, node.position.x + node.size.width),
    96
  );
  return {
    x: rightmost + 80,
    y: 96 + (document.nodes.length % 4) * 48
  };
}

function resolveNodeKey(node: Node): string | undefined {
  return resolveCellData(node).nodeKey ?? node.id;
}

function resolveEdgeKey(edge: Edge): string | undefined {
  return resolveCellData(edge).edgeKey ?? edge.id;
}

function resolveCellData(cell: Cell): X6CellData {
  const data = cell.getData<unknown>();
  if (!data || typeof data !== 'object' || Array.isArray(data)) {
    return {};
  }
  const raw = data as Record<string, unknown>;
  return {
    nodeKey: typeof raw.nodeKey === 'string' ? raw.nodeKey : undefined,
    nodeType: typeof raw.nodeType === 'string' ? raw.nodeType : undefined,
    edgeKey: typeof raw.edgeKey === 'string' ? raw.edgeKey : undefined,
    nodeName: typeof raw.nodeName === 'string' ? raw.nodeName : undefined,
    ownerType: typeof raw.ownerType === 'string' ? raw.ownerType : undefined,
    viewCode: typeof raw.viewCode === 'string' ? raw.viewCode : undefined,
    required: typeof raw.required === 'boolean' ? raw.required : undefined,
    summary: typeof raw.summary === 'string' ? raw.summary : undefined,
    accentColor: typeof raw.accentColor === 'string' ? raw.accentColor : undefined,
    accentTint: typeof raw.accentTint === 'string' ? raw.accentTint : undefined,
    compact: typeof raw.compact === 'boolean' ? raw.compact : undefined,
    editable: raw.editable === true,
    configurationErrorCount: typeof raw.configurationErrorCount === 'number' ? raw.configurationErrorCount : undefined,
    outputPorts: Array.isArray(raw.outputPorts)
      ? raw.outputPorts.flatMap((value) => {
        if (!value || typeof value !== 'object' || Array.isArray(value)) {
          return [];
        }
        const port = value as Record<string, unknown>;
        return typeof port.portKey === 'string' && typeof port.label === 'string'
          ? [{ portKey: port.portKey, label: port.label }]
          : [];
      })
      : undefined
  };
}


function reconcileDisplayGroups(graph: Graph, document: WorkflowDesignerDocument) {
  const prefix = '__workflow_display_group__';
  for (const cell of graph.getCells()) {
    if (cell.getData<{ workflowDisplayGroup?: boolean }>()?.workflowDisplayGroup === true) graph.removeCell(cell, { ignoreHistory: true });
  }
  for (const group of readWorkflowDisplayGroups(document)) {
    const nodes = document.nodes.filter((node) => group.nodeKeys.includes(node.nodeKey));
    if (nodes.length === 0) continue;
    const x = Math.min(...nodes.map((node) => node.position.x)) - 24;
    const y = Math.min(...nodes.map((node) => node.position.y)) - 56;
    const right = Math.max(...nodes.map((node) => node.position.x + workflowNodeRenderSize(node).width)) + 24;
    const bottom = Math.max(...nodes.map((node) => node.position.y + workflowNodeRenderSize(node).height)) + 24;
    let cellId = `${prefix}${group.id}`;
    while (graph.getCellById(cellId)) cellId = `_${cellId}`;
    graph.addCell([graph.createNode({ id: cellId, shape: 'rect', data: { workflowDisplayGroup: true }, x, y, width: right - x, height: bottom - y, zIndex: 0, attrs: { body: { fill: '#eff6ff', fillOpacity: 0.4, stroke: '#93b4df', strokeDasharray: '6 4', rx: 14, ry: 14, pointerEvents: 'none' }, label: { text: `${group.title}${group.description ? ` · ${group.description}` : ''}`, refX: 14, refY: 18, textAnchor: 'start', textVerticalAnchor: 'middle', fill: '#52657e', fontSize: 12, pointerEvents: 'none' } } })]);
  }
}
