import { beforeEach, describe, expect, it, vi } from 'vitest';

import type { WorkflowDesignerDocument } from './workflowDesignerModel';
import { toTemplateDraft } from './workflowGraphMapper';
import { createX6WorkflowCanvas } from './x6WorkflowCanvasAdapter';

const x6Mock = vi.hoisted(() => {
  type MockMetadata = Record<string, unknown>;

  const asMetadata = (value: unknown): MockMetadata => (
    value && typeof value === 'object' && !Array.isArray(value)
      ? value as MockMetadata
      : {}
  );

  class MockNode {
    kind = 'node';
    id: string;
    metadata: MockMetadata;
    positionValue: { x: number; y: number };
    sizeValue: { width: number; height: number };
    data: MockMetadata;

    attr = vi.fn();
    getData = vi.fn(() => this.data);
    getPosition = vi.fn(() => this.positionValue);
    getSize = vi.fn(() => this.sizeValue);
    position = vi.fn((x: number, y: number) => {
      this.positionValue = { x, y };
      return this;
    });
    resize = vi.fn((width: number, height: number) => {
      this.sizeValue = { width, height };
      return this;
    });
    setData = vi.fn((data: MockMetadata) => {
      this.data = data;
      return this;
    });
    removePorts = vi.fn(() => {
      this.metadata.ports = { ...asMetadata(this.metadata.ports), items: [] };
      return this;
    });
    addPorts = vi.fn((ports: MockMetadata[]) => {
      this.metadata.ports = { ...asMetadata(this.metadata.ports), items: ports };
      return this;
    });

    constructor(metadata: MockMetadata) {
      this.metadata = metadata;
      this.id = String(metadata.id);
      this.positionValue = { x: Number(metadata.x), y: Number(metadata.y) };
      this.sizeValue = { width: Number(metadata.width), height: Number(metadata.height) };
      this.data = asMetadata(metadata.data);
    }
  }

  class MockEdge {
    kind = 'edge';
    id: string;
    metadata: MockMetadata;
    data: MockMetadata;
    source: MockMetadata;
    target: MockMetadata;

    attr = vi.fn();
    getData = vi.fn(() => this.data);
    getSourceCellId = vi.fn(() => this.source.cell);
    getSourcePortId = vi.fn(() => this.source.port);
    getTargetCellId = vi.fn(() => this.target.cell);
    getTargetPortId = vi.fn(() => this.target.port);
    setLabels = vi.fn((labels: unknown[]) => { this.metadata.labels = labels; });
    getTargetPoint = vi.fn(() => ({ x: Number(this.target.x), y: Number(this.target.y) }));
    setData = vi.fn((data: MockMetadata) => {
      this.data = data;
      return this;
    });

    constructor(metadata: MockMetadata) {
      this.metadata = metadata;
      this.id = String(metadata.id);
      this.data = asMetadata(metadata.data);
      this.source = asMetadata(metadata.source);
      this.target = asMetadata(metadata.target);
    }
  }

  class MockGraph {
    static instances: MockGraph[] = [];

    cells = new Map<string, MockNode | MockEdge>();
    handlers = new Map<string, Array<(event: unknown) => void>>();
    selectedCells: Array<MockNode | MockEdge> = [];
    views = new Map<string, HTMLElement>();
    bindKey = vi.fn();
    centerCell = vi.fn();
    centerContent = vi.fn();
    translateBy = vi.fn();
    clientToLocal = vi.fn((point: { x: number; y: number }) => ({ x: point.x - 20, y: point.y - 40 }));
    cleanSelection = vi.fn(() => { this.selectedCells = []; });
    createEdge = vi.fn((metadata: MockMetadata) => new MockEdge(metadata));
    createNode = vi.fn((metadata: MockMetadata) => new MockNode(metadata));
    dispose = vi.fn();
    getCells = vi.fn(() => [...this.cells.values()]);
    localToClient = vi.fn((point: { x: number; y: number }) => point);
    getCellById = vi.fn((id: string) => this.cells.get(id));
    getSelectedCells = vi.fn((): Array<MockNode | MockEdge> => this.selectedCells);
    findViewByCell = vi.fn((cell: MockNode | MockEdge) => {
      if (!this.views.has(cell.id)) this.views.set(cell.id, document.createElement('div'));
      return { container: this.views.get(cell.id)! };
    });
    on = vi.fn((eventName: string, handler: (event: unknown) => void) => {
      this.handlers.set(eventName, [...(this.handlers.get(eventName) ?? []), handler]);
      return this;
    });
    redo = vi.fn();
    removeCell = vi.fn((cell: MockNode | MockEdge) => {
      const removed = this.cells.delete(cell.id);
      if (removed && cell.kind === 'node') {
        this.trigger('node:removed', { node: cell });
      }
      return removed;
    });
    removeCells = vi.fn((cells: Array<MockNode | MockEdge>) => {
      cells.forEach((cell) => this.cells.delete(cell.id));
    });
    removeEdge = vi.fn((edge: MockEdge) => this.cells.delete(edge.id));
    resetCells = vi.fn((cells: Array<MockNode | MockEdge>) => {
      this.cells = new Map(cells.map((cell) => [cell.id, cell]));
    });
    select = vi.fn((cells: MockNode | MockEdge | Array<MockNode | MockEdge>) => {
      this.selectedCells = Array.isArray(cells) ? cells : [cells];
    });
    undo = vi.fn();
    use = vi.fn((plugin: { options: Record<string, unknown> }) => { void plugin; return this; });
    zoom = vi.fn();
    zoomToFit = vi.fn();
    addCell = vi.fn((cells: Array<MockNode | MockEdge>) => {
      cells.forEach((cell) => this.cells.set(cell.id, cell));
      return cells;
    });

    constructor(public options: Record<string, unknown>) {
      MockGraph.instances.push(this);
    }

    trigger(eventName: string, event: unknown) {
      this.handlers.get(eventName)?.forEach((handler) => handler(event));
    }
  }

  class MockPlugin {
    constructor(public options: Record<string, unknown> = {}) {}
  }

  let htmlRenderer: (cell: MockNode | MockEdge) => HTMLElement;
  return { MockGraph, MockNode, MockPlugin, renderHtml: (cell: MockNode | MockEdge) => htmlRenderer(cell),
    registerHtml: vi.fn((definition: { html: typeof htmlRenderer }) => { htmlRenderer = definition.html; }) };
});

vi.mock('@antv/x6', () => ({
  Graph: x6Mock.MockGraph,
  Shape: {
    Edge: vi.fn((metadata: Record<string, unknown>) => metadata),
    HTML: { register: x6Mock.registerHtml }
  }
}));

vi.mock('@antv/x6-plugin-clipboard', () => ({ Clipboard: x6Mock.MockPlugin }));
vi.mock('@antv/x6-plugin-history', () => ({ History: x6Mock.MockPlugin }));
vi.mock('@antv/x6-plugin-keyboard', () => ({ Keyboard: x6Mock.MockPlugin }));
vi.mock('@antv/x6-plugin-minimap', () => ({ MiniMap: x6Mock.MockPlugin }));
vi.mock('@antv/x6-plugin-selection', () => ({ Selection: x6Mock.MockPlugin }));
vi.mock('@antv/x6-plugin-snapline', () => ({ Snapline: x6Mock.MockPlugin }));
describe('x6WorkflowCanvasAdapter', () => {
  beforeEach(() => {
    x6Mock.MockGraph.instances = [];
    vi.clearAllMocks();
  });

  it('dispatches contextual quick-add requests from semantic output controls', () => {
    createCanvas();
    const graph = x6Mock.MockGraph.instances[0];
    const registration = x6Mock.registerHtml.mock.calls[0][0];
    const card = registration.html(graph.cells.get('collect')!) as HTMLElement;
    expect(card.querySelector('.workflow-x6-node-card__owner')?.textContent).toBe('客户');
    expect(card.querySelector('.workflow-x6-node-card__key')).toBeNull();
    expect(card.querySelector('.workflow-x6-node-card__view')).toBeNull();
    const onQuickAdd = vi.fn();
    card.addEventListener('workflow-node-quick-add', onQuickAdd);

    (card.querySelector('button') as HTMLButtonElement).click();

    expect(onQuickAdd).toHaveBeenCalledTimes(1);
    expect((onQuickAdd.mock.calls[0][0] as CustomEvent).detail).toMatchObject({
      nodeKey: 'collect',
      portKey: 'success'
    });
  });

  it('gives every branch an output row without labelling graph nodes as mandatory paths', () => {
    const source = designerDocument();
    source.nodes[1] = { ...source.nodes[1], nodeType: 'CONDITION', nodeName: '条件判断', ports: [
      { portKey: 'in', label: '输入', direction: 'input' },
      { portKey: 'true', label: '满足', direction: 'output' },
      { portKey: 'false', label: '不满足', direction: 'output' }
    ] };
    createCanvas({ document: source });
    const cell = x6Mock.MockGraph.instances[0].cells.get('collect')!;
    const card = x6Mock.renderHtml(cell);
    expect([...card.querySelectorAll('.workflow-x6-node-card__output-label')].map((item) => item.textContent)).toEqual(['满足', '不满足']);
    expect(card.textContent).not.toContain('必经步骤');
    expect(card.querySelector('.workflow-x6-node-card__owner')).toBeNull();
    expect(card.querySelector('.workflow-x6-node-card__name')?.textContent).toBe('条件判断');
  });

  it('does not repeat the generic success label along ordinary sequential connections', () => {
    createCanvas();
    expect(x6Mock.MockGraph.instances[0].cells.get('start_to_collect')?.metadata.labels).toEqual([]);
  });

  it('keeps the node content mounted when selection changes so the same click can open its inspector', () => {
    const handle = createCanvas();
    const graph = x6Mock.MockGraph.instances[0];
    const start = graph.cells.get('start')!;
    const collect = graph.cells.get('collect')!;
    handle.focusElement({ type: 'node', nodeKey: 'start' });
    start.setData.mockClear(); collect.setData.mockClear();
    graph.getSelectedCells.mockReturnValue([collect]);
    graph.trigger('selection:changed', {});
    expect(start.setData).not.toHaveBeenCalled();
    expect(collect.setData).not.toHaveBeenCalled();
    expect(graph.findViewByCell(start).container.classList.contains('workflow-x6-cell--selected')).toBe(false);
    expect(graph.findViewByCell(collect).container.classList.contains('workflow-x6-cell--selected')).toBe(true);
  });

  it('moves SVG output connection targets with a resized card even when the port definitions do not change', () => {
    const handle = createCanvas();
    const next = designerDocument(); next.nodes[1].size = { width: 320, height: 240 };
    handle.reconcileDocument(next);
    const cell = x6Mock.MockGraph.instances[0].cells.get('collect')!;
    expect(cell.metadata.ports).toMatchObject({ items: expect.arrayContaining([
      expect.objectContaining({ id: 'success', args: { x: 320, y: 214 } })
    ]) });
  });

  it('keeps the inspector selection when a canvas is disposed during save', () => {
    const onSelectionChange = vi.fn();
    const onMultiSelectionChange = vi.fn();
    const handle = createCanvas({ onSelectionChange, onMultiSelectionChange });
    const graph = x6Mock.MockGraph.instances[0];
    handle.focusElement({ type: 'node', nodeKey: 'collect' });
    onSelectionChange.mockClear();
    onMultiSelectionChange.mockClear();
    graph.dispose.mockImplementation(() => {
      graph.cleanSelection();
      graph.trigger('selection:changed', {});
    });

    handle.dispose();

    expect(onSelectionChange).not.toHaveBeenCalled();
    expect(onMultiSelectionChange).not.toHaveBeenCalled();
  });

  it('waits for explicit fan-out confirmation before adding another path from an occupied output', () => {
    const source = designerDocument(); source.nodes.push(legacyAgentNode());
    const onChange = vi.fn(); const onConnectionConfirmationRequest = vi.fn();
    const handle = createCanvas({ document: source, onChange, onConnectionConfirmationRequest });
    const graph = x6Mock.MockGraph.instances[0];
    const edge = graph.createEdge({ id: 'pending', source: { cell: 'start', port: 'success' }, target: { cell: 'agent', port: 'in' } });
    graph.cells.set(edge.id, edge);
    graph.trigger('edge:connected', { edge, isNew: true });
    expect(onChange).not.toHaveBeenCalled();
    expect(graph.cells.has('pending')).toBe(false);
    expect(onConnectionConfirmationRequest).toHaveBeenCalledOnce();
    const request = onConnectionConfirmationRequest.mock.calls[0][0];
    request.confirm(); request.confirm();
    expect(onChange).toHaveBeenCalledOnce();
    expect(onChange.mock.calls[0][0].edges).toHaveLength(2);
    handle.undo();
    expect(onChange.mock.calls.at(-1)?.[0]).toEqual(source);
  });

  it.each(['cancel', 'dispose', 'target-removed'])('does not add a deferred fan-out after %s', (action) => {
    const source = designerDocument(); source.nodes.push(legacyAgentNode());
    const onChange = vi.fn(); const onConnectionConfirmationRequest = vi.fn();
    const handle = createCanvas({ document: source, onChange, onConnectionConfirmationRequest });
    const graph = x6Mock.MockGraph.instances[0];
    const edge = graph.createEdge({ id: 'pending', source: { cell: 'start', port: 'success' }, target: { cell: 'agent', port: 'in' } });
    graph.cells.set(edge.id, edge); graph.trigger('edge:connected', { edge, isNew: true });
    expect(onConnectionConfirmationRequest).toHaveBeenCalledOnce();
    const request = onConnectionConfirmationRequest.mock.calls[0][0];
    if (action === 'cancel') request.cancel();
    if (action === 'dispose') handle.dispose();
    if (action === 'target-removed') handle.reconcileDocument(designerDocument());
    request.confirm();
    expect(onChange).not.toHaveBeenCalled();
  });

  it('creates cells once on initial load and preserves the initial viewport behavior', () => {
    createCanvas();

    const graph = x6Mock.MockGraph.instances[0];
    const [cells] = graph.addCell.mock.calls[0] ?? [];

    expect(cells).toEqual(expect.arrayContaining([
      expect.objectContaining({ id: 'start' }),
      expect.objectContaining({ id: 'collect' }),
      expect.objectContaining({ id: 'start_to_collect' })
    ]));
    expect(graph.resetCells).not.toHaveBeenCalled();
    expect(graph.zoomToFit).toHaveBeenCalledTimes(1);
    expect(graph.centerContent).toHaveBeenCalledTimes(1);
  });

  it('preserves the viewed graph center and zoom when auxiliary panels resize the viewport', () => {
    createCanvas();
    const graph = x6Mock.MockGraph.instances[0];
    graph.trigger('resize', { width: 1000, height: 800 });
    graph.translateBy.mockClear();
    graph.zoomToFit.mockClear();
    graph.trigger('resize', { width: 1000, height: 480 });
    expect(graph.translateBy).toHaveBeenLastCalledWith(0, -160);
    graph.trigger('resize', { width: 800, height: 480 });
    expect(graph.translateBy).toHaveBeenLastCalledWith(-100, 0);
    expect(graph.zoomToFit).not.toHaveBeenCalled();
    expect(graph.resetCells).not.toHaveBeenCalled();
  });

  it('keeps selection outlines transparent to pointer input so selected output ports remain connectable', () => {
    const handle = createCanvas();
    handle.addNode('FORM', { source: { nodeKey: 'collect', portKey: 'success' } });
    const graph = x6Mock.MockGraph.instances[0];
    const selection = graph.use.mock.calls.map(([plugin]) => (plugin as InstanceType<typeof x6Mock.MockPlugin>).options).find((options) => options.rubberband === true);
    expect(graph.select).toHaveBeenCalledWith(expect.objectContaining({ id: 'form-1' }));
    expect(selection).toMatchObject({ multiple: true, rubberband: true, modifiers: 'shift', showNodeSelectionBox: false, pointerEvents: 'none' });
  });

  it('keeps port body selectors distinct from the X6 port label selector', () => {
    createCanvas();

    const graph = x6Mock.MockGraph.instances[0];
    const startNode = graph.cells.get('start') as InstanceType<typeof x6Mock.MockNode>;

    expect(startNode.metadata).toMatchObject({
      portMarkup: [
        { tagName: 'circle', selector: 'portHit' },
        { tagName: 'circle', selector: 'portBody' }
      ],
      ports: {
        items: [{ attrs: { text: { text: '' } } }]
      }
    });
  });

  it('reconciles a changed node in place without rebuilding cells or resetting the viewport', () => {
    const handle = createCanvas();
    const graph = x6Mock.MockGraph.instances[0];
    const originalNode = graph.cells.get('collect') as InstanceType<typeof x6Mock.MockNode>;
    graph.addCell.mockClear();
    graph.zoomToFit.mockClear();
    graph.centerContent.mockClear();

    const next = designerDocument();
    next.nodes[1] = {
      ...next.nodes[1],
      nodeName: '重新命名的资料节点',
      position: { x: 640, y: 228 }
    };
    handle.reconcileDocument(next);

    expect(graph.cells.get('collect')).toBe(originalNode);
    expect(originalNode.position).toHaveBeenCalledWith(640, 228, expect.anything());
    expect(originalNode.setData).toHaveBeenCalledWith(
      expect.objectContaining({ nodeName: '重新命名的资料节点' }),
      expect.anything()
    );
    expect(graph.addCell).not.toHaveBeenCalled();
    expect(graph.resetCells).not.toHaveBeenCalled();
    expect(graph.zoomToFit).not.toHaveBeenCalled();
    expect(graph.centerContent).not.toHaveBeenCalled();
  });

  it('emits a dragged node position exactly once without a render loop', () => {
    const onChange = vi.fn();
    createCanvas({ onChange });
    const graph = x6Mock.MockGraph.instances[0];
    const node = graph.cells.get('collect') as InstanceType<typeof x6Mock.MockNode>;
    node.positionValue = { x: 512, y: 304 };

    graph.trigger('node:moved', { node });

    expect(onChange).toHaveBeenCalledTimes(1);
    expect((onChange.mock.calls[0][0] as WorkflowDesignerDocument).nodes[1].position).toEqual({ x: 512, y: 304 });
    expect(graph.resetCells).not.toHaveBeenCalled();
  });

  it('emits document state for undo and redo so the next save uses the visible position', () => {
    const onChange = vi.fn();
    const handle = createCanvas({ onChange });
    const graph = x6Mock.MockGraph.instances[0];
    const node = graph.cells.get('collect') as InstanceType<typeof x6Mock.MockNode>;
    node.positionValue = { x: 512, y: 304 };
    graph.trigger('node:moved', { node });
    onChange.mockClear();

    handle.undo();
    expect((onChange.mock.calls.at(-1)?.[0] as WorkflowDesignerDocument).nodes[1].position)
      .toEqual({ x: 360, y: 120 });

    handle.redo();
    expect((onChange.mock.calls.at(-1)?.[0] as WorkflowDesignerDocument).nodes[1].position)
      .toEqual({ x: 512, y: 304 });
    expect(graph.undo).not.toHaveBeenCalled();
    expect(graph.redo).not.toHaveBeenCalled();
  });

  it('disables existing-edge endpoint reconnection while keeping new port connections enabled', () => {
    createCanvas();
    const graph = x6Mock.MockGraph.instances[0];

    expect(graph.options.interacting).toEqual(expect.objectContaining({
      nodeMovable: true,
      magnetConnectable: true,
      edgeMovable: false,
      arrowheadMovable: false
    }));
  });

  it('copies, pastes and deletes selected nodes through collision-safe document mutations', () => {
    const onChange = vi.fn();
    createCanvas({ onChange });
    const graph = x6Mock.MockGraph.instances[0];
    const collect = graph.cells.get('collect') as InstanceType<typeof x6Mock.MockNode>;
    graph.getSelectedCells.mockReturnValue([collect]);

    boundShortcut(graph, 'meta+c')();
    boundShortcut(graph, 'meta+v')();

    const pasted = onChange.mock.calls.at(-1)?.[0] as WorkflowDesignerDocument;
    expect(pasted.nodes).toHaveLength(3);
    expect(pasted.nodes.at(-1)).toEqual(expect.objectContaining({
      nodeKey: 'form-1',
      nodeType: 'FORM',
      nodeName: '收集资料 副本',
      position: { x: 392, y: 152 }
    }));

    const pastedCell = graph.cells.get('form-1') as InstanceType<typeof x6Mock.MockNode>;
    graph.getSelectedCells.mockReturnValue([pastedCell]);
    boundShortcut(graph, 'delete')();
    const deleted = onChange.mock.calls.at(-1)?.[0] as WorkflowDesignerDocument;
    expect(deleted.nodes.map((node) => node.nodeKey)).toEqual(['start', 'collect']);
  });

  it('pastes only allowed nodes and omits edges whose endpoints were not both pasted', () => {
    const document = designerDocument();
    document.nodes.push(legacyAgentNode());
    document.edges.push({
      edgeKey: 'collect_to_agent',
      sourceNodeKey: 'collect',
      sourcePort: 'success',
      targetNodeKey: 'agent',
      inputMapping: {}
    });
    const onChange = vi.fn();
    createCanvas({
      document,
      onChange,
      canCreateNode: (nodeType) => nodeType !== 'AGENT'
    });
    const graph = x6Mock.MockGraph.instances[0];
    const collect = graph.cells.get('collect') as InstanceType<typeof x6Mock.MockNode>;
    const agent = graph.cells.get('agent') as InstanceType<typeof x6Mock.MockNode>;
    graph.getSelectedCells.mockReturnValue([collect, agent]);

    boundShortcut(graph, 'meta+c')();
    boundShortcut(graph, 'meta+v')();

    const pasted = onChange.mock.calls.at(-1)?.[0] as WorkflowDesignerDocument;
    expect(pasted.nodes.map((node) => [node.nodeKey, node.nodeType])).toEqual([
      ['start', 'START'],
      ['collect', 'FORM'],
      ['agent', 'AGENT'],
      ['form-1', 'FORM']
    ]);
    expect(pasted.edges.map((edge) => edge.edgeKey)).toEqual([
      'start_to_collect',
      'collect_to_agent'
    ]);
  });

  it('uses the shared connection policy for drag connections', () => {
    const handle = createCanvas();
    const graph = x6Mock.MockGraph.instances[0];
    const connecting = graph.options.connecting as {
      allowMulti: boolean;
      snap: unknown;
      validateConnection: (input: Record<string, unknown>) => boolean;
      validateMagnet: (input: Record<string, unknown>) => boolean;
    };
    const start = graph.cells.get('start');
    const collect = graph.cells.get('collect');

    expect(connecting.snap).toEqual({ radius: 40 });
    expect(connecting.allowMulti).toBe(false);
    expect(connecting.validateConnection({
      sourceCell: start,
      sourcePort: 'success',
      targetCell: collect,
      targetPort: 'in'
    })).toBe(false);
    expect(connecting.validateConnection({
      sourceCell: collect,
      sourcePort: 'success',
      targetCell: start,
      targetPort: 'success'
    })).toBe(false);

    const withoutEdges = designerDocument();
    withoutEdges.edges = [];
    handle.reconcileDocument(withoutEdges);
    expect(connecting.validateConnection({
      sourceCell: start,
      sourcePort: 'success',
      targetCell: collect,
      targetPort: 'in'
    })).toBe(true);
    expect(connecting.validateMagnet({
      cell: collect,
      magnet: { getAttribute: () => null },
      view: { findAttr: () => 'in' }
    })).toBe(false);
    expect(connecting.validateMagnet({
      cell: collect,
      magnet: { getAttribute: () => null },
      view: { findAttr: () => 'success' }
    })).toBe(true);
  });

  it('renders undersized persisted nodes at readable minimums without mutating the designer document', () => {
    const sourceDocument = designerDocument();
    createCanvas({ document: sourceDocument });

    const graph = x6Mock.MockGraph.instances[0];
    const start = graph.cells.get('start') as InstanceType<typeof x6Mock.MockNode>;
    const collect = graph.cells.get('collect') as InstanceType<typeof x6Mock.MockNode>;

    expect(start.metadata).toEqual(expect.objectContaining({ width: 180, height: 88 }));
    expect(collect.metadata).toEqual(expect.objectContaining({
      id: 'collect',
      shape: 'workflow-node-card',
      width: 232,
      height: 140,
      data: expect.objectContaining({ nodeKey: 'collect', nodeType: 'FORM' })
    }));
    expect(start.getSize()).toEqual({ width: 180, height: 88 });
    expect(collect.getSize()).toEqual({ width: 232, height: 140 });
    expect(sourceDocument.nodes.map((node) => node.size)).toEqual([
      { width: 180, height: 72 },
      { width: 180, height: 72 }
    ]);
    expect(toTemplateDraft(sourceDocument).graphDefinition.designerPayload.nodes).toEqual({
      start: { x: 80, y: 120, width: 180, height: 72 },
      collect: { x: 360, y: 120, width: 180, height: 72 }
    });
  });

  it('adds a workflow node incrementally through the quick-add handle', () => {
    const onChange = vi.fn();
    const handle = createCanvas({ onChange });
    const graph = x6Mock.MockGraph.instances[0];
    graph.addCell.mockClear();
    graph.zoomToFit.mockClear();

    handle.addNode('FORM');

    const nextDocument = onChange.mock.calls[0][0] as WorkflowDesignerDocument;
    const addedNode = nextDocument.nodes.at(-1);
    expect(addedNode).toEqual(expect.objectContaining({
      nodeKey: 'form-1',
      nodeName: '人工表单',
      nodeType: 'FORM',
      ownerType: 'CUSTOMER',
      viewCode: 'form',
      sortNo: 30,
      required: true
    }));
    expect(addedNode?.ports).toEqual([
      { portKey: 'in', label: '输入', direction: 'input' },
      { portKey: 'success', label: '成功', direction: 'output' }
    ]);
    expect(graph.addCell).toHaveBeenCalledTimes(1);
    expect(graph.resetCells).not.toHaveBeenCalled();
    expect(graph.zoomToFit).not.toHaveBeenCalled();
  });

  it('blocks unavailable node creation through add and insert while preserving legacy nodes', () => {
    const document = designerDocument();
    document.nodes.push(legacyAgentNode());
    const onChange = vi.fn();
    const handle = createCanvas({
      document,
      onChange,
      canCreateNode: (nodeType) => nodeType !== 'AGENT'
    });
    const graph = x6Mock.MockGraph.instances[0];

    expect(graph.cells.has('agent')).toBe(true);

    handle.addNode('AGENT');
    handle.insertNode('start_to_collect', 'AGENT');

    expect(onChange).not.toHaveBeenCalled();
    expect(graph.cells.has('agent')).toBe(true);

    const legacyAgent = graph.cells.get('agent') as InstanceType<typeof x6Mock.MockNode>;
    legacyAgent.positionValue = { x: 720, y: 180 };
    graph.trigger('node:moved', { node: legacyAgent });

    expect((onChange.mock.calls.at(-1)?.[0] as WorkflowDesignerDocument).nodes
      .find((node) => node.nodeKey === 'agent')?.position).toEqual({ x: 720, y: 180 });
  });

  it('rejects unavailable nodes added directly to the graph before they enter the document', () => {
    const onChange = vi.fn();
    createCanvas({
      onChange,
      canCreateNode: (nodeType) => nodeType !== 'AGENT'
    });
    const graph = x6Mock.MockGraph.instances[0];
    const forgedAgent = new x6Mock.MockNode({
      id: 'forged-agent',
      x: 640,
      y: 120,
      width: 220,
      height: 128,
      data: { nodeType: 'AGENT' }
    });
    graph.cells.set(forgedAgent.id, forgedAgent);

    graph.trigger('node:added', { node: forgedAgent });

    expect(graph.cells.has('forged-agent')).toBe(false);
    expect(onChange).not.toHaveBeenCalled();
  });

  it('replaces an allowed external cell with the canonical generated node cell', () => {
    const onChange = vi.fn();
    createCanvas({ onChange });
    const graph = x6Mock.MockGraph.instances[0];
    const externalForm = new x6Mock.MockNode({
      id: 'stencil-form',
      x: 640,
      y: 120,
      width: 220,
      height: 128,
      data: { nodeType: 'FORM' }
    });
    graph.cells.set(externalForm.id, externalForm);

    graph.trigger('node:added', { node: externalForm });

    expect(graph.cells.has('stencil-form')).toBe(false);
    expect(graph.cells.has('form-1')).toBe(true);
    expect(onChange).toHaveBeenCalledTimes(1);
    expect((onChange.mock.calls[0][0] as WorkflowDesignerDocument).nodes.at(-1))
      .toEqual(expect.objectContaining({ nodeKey: 'form-1', nodeType: 'FORM' }));
  });

  it('does not let a forged node reuse an existing document key to bypass creation guards', () => {
    const onChange = vi.fn();
    createCanvas({
      onChange,
      canCreateNode: (nodeType) => nodeType !== 'AGENT'
    });
    const graph = x6Mock.MockGraph.instances[0];
    const forgedAgent = new x6Mock.MockNode({
      id: 'forged-agent',
      x: 880,
      y: 360,
      width: 220,
      height: 128,
      data: { nodeKey: 'start', nodeType: 'AGENT' }
    });
    graph.cells.set(forgedAgent.id, forgedAgent);

    graph.trigger('node:added', { node: forgedAgent });
    graph.trigger('node:moved', { node: forgedAgent });

    expect(graph.cells.has('forged-agent')).toBe(false);
    expect(onChange).not.toHaveBeenCalled();
  });

  it('supports contextual add, edge insertion, and focused navigation', () => {
    const onChange = vi.fn();
    const onSelectionChange = vi.fn();
    const handle = createCanvas({ onChange, onSelectionChange });

    handle.addNode('END', {
      position: { x: 720, y: 120 },
      source: { nodeKey: 'collect', portKey: 'success' }
    });
    const added = onChange.mock.calls.at(-1)?.[0] as WorkflowDesignerDocument;
    expect(added.edges).toEqual(expect.arrayContaining([
      expect.objectContaining({ sourceNodeKey: 'collect', targetNodeKey: 'end-1' })
    ]));

    handle.reconcileDocument(designerDocument());
    handle.insertNode('start_to_collect', 'AGENT');
    const inserted = onChange.mock.calls.at(-1)?.[0] as WorkflowDesignerDocument;
    expect(inserted.nodes).toEqual(expect.arrayContaining([
      expect.objectContaining({ nodeKey: 'agent-1', nodeType: 'AGENT' })
    ]));
    expect(inserted.edges).toHaveLength(2);

    const graph = x6Mock.MockGraph.instances[0];
    expect(graph.cells.has('start_to_collect')).toBe(false);
    handle.focusElement({ type: 'node', nodeKey: 'agent-1' });
    expect(graph.cleanSelection).toHaveBeenCalled();
    expect(graph.select).toHaveBeenCalledWith(expect.objectContaining({ id: 'agent-1' }));
    expect(graph.centerCell).toHaveBeenCalledWith(expect.objectContaining({ id: 'agent-1' }));
    expect(onSelectionChange).toHaveBeenLastCalledWith({ type: 'node', nodeKey: 'agent-1' });
    expect(handle.clientToLocal({ x: 420, y: 320 })).toEqual({ x: 400, y: 280 });
  });
  it('restores the entire document including unknown mappings with one insertion undo', () => {
    const original = designerDocument();
    original.designerPayload = { future: { value: 1 } };
    original.edges[0].inputMapping = { unknown: { source: 'payload.old', future: true } };
    original.nodes[1].extension = { unknown: ['preserve'] };
    const onChange = vi.fn();
    const handle = createCanvas({ document: original, onChange });
    handle.insertNode('start_to_collect', 'AGENT');
    handle.undo();
    expect(onChange.mock.calls.at(-1)?.[0]).toEqual(original);
    expect(onChange).toHaveBeenCalledTimes(2);
  });

  it('does not mutate a readonly document through toolbar handles or synthetic graph events', () => {
    const onChange = vi.fn();
    const handle = createCanvas({ editable: false, onChange });
    const graph = x6Mock.MockGraph.instances[0];
    const node = graph.cells.get('collect');
    handle.autoLayout();
    handle.addNode('FORM');
    handle.insertNode('start_to_collect', 'AGENT');
    graph.trigger('node:moved', { node });
    graph.trigger('node:removed', { node });
    handle.undo();
    handle.redo();
    expect(onChange).not.toHaveBeenCalled();
  });

  it('drops a provisional edge without changing document history and requests an anchored picker', () => {
    const onChange = vi.fn();
    const onPickerRequest = vi.fn();
    createCanvas({ onChange, onPickerRequest });
    const graph = x6Mock.MockGraph.instances[0];
    const edge = graph.createEdge({ id: 'provisional', source: { cell: 'collect', port: 'success' }, target: { x: 640, y: 240 } });
    const connecting = graph.options.connecting as { validateEdge: (args: unknown) => boolean };
    expect(connecting.validateEdge({ edge })).toBe(false);
    graph.trigger('edge:removed', { edge });
    expect(onPickerRequest).toHaveBeenCalledWith(expect.objectContaining({ kind: 'source', source: { nodeKey: 'collect', portKey: 'success' }, position: { x: 640, y: 240 } }));
    expect(onChange).not.toHaveBeenCalled();
  });

  it('persists all moved selection positions together and undoes the drag once', () => {
    const onChange = vi.fn();
    const handle = createCanvas({ onChange });
    const graph = x6Mock.MockGraph.instances[0];
    const start = graph.cells.get('start') as InstanceType<typeof x6Mock.MockNode>;
    const collect = graph.cells.get('collect') as InstanceType<typeof x6Mock.MockNode>;
    start.positionValue = { x: 180, y: 220 };
    collect.positionValue = { x: 460, y: 220 };
    graph.trigger('node:moved', { node: start });
    expect(onChange.mock.calls.at(-1)?.[0].nodes.map((node: { position: { x: number; y: number } }) => node.position)).toEqual([{ x: 180, y: 220 }, { x: 460, y: 220 }]);
    graph.trigger('box:mouseup', {});
    expect(onChange).toHaveBeenCalledOnce();
    handle.undo();
    expect(onChange.mock.calls.at(-1)?.[0]).toEqual(designerDocument());
  });

  it('refreshes a renamed semantic port label on the existing edge', () => {
    const handle = createCanvas();
    const graph = x6Mock.MockGraph.instances[0];
    const next = designerDocument();
    next.nodes[0].ports[0].label = '资料已就绪';
    handle.reconcileDocument(next);
    expect(graph.cells.get('start_to_collect')?.metadata.labels).toEqual([{ attrs: { label: { text: '资料已就绪', fill: '#475569', fontSize: 12, fontWeight: 600 } } }]);
  });

  it('deletes an explicitly selected edge and restores its mapping on undo', () => {
    const onChange = vi.fn();
    const handle = createCanvas({ onChange });
    const graph = x6Mock.MockGraph.instances[0];
    graph.getSelectedCells.mockReturnValue([graph.cells.get('start_to_collect')!]);
    handle.deleteSelection();
    expect(onChange.mock.calls.at(-1)?.[0].edges).toEqual([]);
    expect(onChange.mock.calls.at(-1)?.[0].nodes).toHaveLength(2);
    handle.undo();
    expect(onChange.mock.calls.at(-1)?.[0]).toEqual(designerDocument());
  });

  it('keeps configuration errors distinct from runtime color and highlights only direct neighbors', () => {
    const handle = createCanvas({ diagnostics: [{ code: 'MISSING', message: '字段缺失', severity: 'error', nodeKey: 'collect' }], runtimeOverlay: { completedNodeKeys: ['collect'], activeNodeKeys: [], waitingNodeKeys: [], warningNodeKeys: [], failedNodeKeys: [], nodeRunCounts: {}, nodeRunsByNodeKey: {}, attemptsByNodeRunId: {} } });
    const graph = x6Mock.MockGraph.instances[0];
    const node = graph.cells.get('collect')!;
    expect(node.getData()).toMatchObject({ configurationErrorCount: 1, accentColor: '#16a34a' });
    handle.focusElement({ type: 'node', nodeKey: 'start' });
    expect(node.getData()).toMatchObject({ configurationErrorCount: 1 });
    expect(graph.findViewByCell(node).container.classList.contains('workflow-x6-cell--neighbor')).toBe(true);
  });

  it('makes selection arrangement and display grouping single undoable document changes', () => {
    const onChange = vi.fn();
    const handle = createCanvas({ onChange });
    const graph = x6Mock.MockGraph.instances[0];
    graph.getSelectedCells.mockReturnValue([graph.cells.get('start')!, graph.cells.get('collect')!]);
    handle.arrangeSelection('align-left');
    expect(onChange.mock.calls.at(-1)?.[0].nodes.map((node: { position: { x: number } }) => node.position.x)).toEqual([80, 80]);
    handle.undo();
    expect(onChange.mock.calls.at(-1)?.[0]).toEqual(designerDocument());
    handle.groupSelection('准备资料', '展示说明');
    expect(onChange.mock.calls.at(-1)?.[0].designerPayload.displayGroups[0]).toMatchObject({ title: '准备资料', nodeKeys: ['start', 'collect'] });
    handle.undo();
    expect(onChange.mock.calls.at(-1)?.[0]).toEqual(designerDocument());
  });

});

function createCanvas(overrides: Partial<Parameters<typeof createX6WorkflowCanvas>[0]> = {}) {
  return createX6WorkflowCanvas({
    container: document.createElement('div'),
    minimapContainer: document.createElement('div'),
    document: designerDocument(),
    editable: true,
    ...overrides
  });
}

function boundShortcut(graph: InstanceType<typeof x6Mock.MockGraph>, shortcut: string) {
  const registration = graph.bindKey.mock.calls.find(([keys]) => (
    Array.isArray(keys) ? keys.includes(shortcut) : keys === shortcut
  ));
  if (!registration) {
    throw new Error(`shortcut not registered: ${shortcut}`);
  }
  return registration[1] as () => boolean;
}

function designerDocument(): WorkflowDesignerDocument {
  return {
    flowCode: 'test',
    flowName: '测试工作流',
    metadataScope: 'APP',
    flowMode: 'GRAPH',
    version: 1,
    status: 'DRAFT',
    nodes: [
      {
        nodeKey: 'start',
        nodeName: '开始',
        nodeType: 'START',
        ownerType: 'PLATFORM',
        viewCode: 'start',
        sortNo: 10,
        required: true,
        ports: [{ portKey: 'success', label: '成功', direction: 'output' }],
        nextRules: {},
        actionSchema: {},
        config: {},
        extension: {},
        position: { x: 80, y: 120 },
        size: { width: 180, height: 72 }
      },
      {
        nodeKey: 'collect',
        nodeName: '收集资料',
        nodeType: 'FORM',
        ownerType: 'CUSTOMER',
        viewCode: 'collect',
        sortNo: 20,
        required: true,
        ports: [
          { portKey: 'in', label: '输入', direction: 'input' },
          { portKey: 'success', label: '成功', direction: 'output' }
        ],
        nextRules: {},
        actionSchema: {},
        config: {},
        extension: {},
        position: { x: 360, y: 120 },
        size: { width: 180, height: 72 }
      }
    ],
    edges: [
      {
        edgeKey: 'start_to_collect',
        sourceNodeKey: 'start',
        sourcePort: 'success',
        targetNodeKey: 'collect',
        inputMapping: {}
      }
    ],
    limits: {}
  };
}

function legacyAgentNode(): WorkflowDesignerDocument['nodes'][number] {
  return {
    nodeKey: 'agent',
    nodeName: '历史 Agent',
    nodeType: 'AGENT',
    ownerType: 'PLATFORM',
    viewCode: 'agent',
    sortNo: 30,
    required: true,
    ports: [
      { portKey: 'in', label: '输入', direction: 'input' },
      { portKey: 'success', label: '成功', direction: 'output' }
    ],
    nextRules: {},
    actionSchema: {},
    config: {},
    extension: {},
    position: { x: 640, y: 120 },
    size: { width: 220, height: 128 }
  };
}
