import { selectWorkflowOption } from './workflowSelectTestUtils';
import { createRef } from 'react';
import { act, cleanup, createEvent, fireEvent, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import {
  X6WorkflowDesigner,
  type X6WorkflowDesignerHandle
} from './X6WorkflowDesigner';
import type { WorkflowDesignerDocument } from './workflowDesignerModel';
import { WORKFLOW_NODE_DRAG_MIME } from './WorkflowNodeLibrary';
import type { X6WorkflowCanvasOptions } from './x6WorkflowCanvasAdapter';
import { createWorkflowDesignerNode } from './workflowNodeRegistry';

const canvasAdapterMock = vi.hoisted(() => ({
  createX6WorkflowCanvas: vi.fn((options: X6WorkflowCanvasOptions) => {
    void options;
    return {
      addNode: vi.fn(),
      arrangeSelection: vi.fn(),
      groupSelection: vi.fn(),
      ungroup: vi.fn(),
      copySelection: vi.fn(),
      deleteSelection: vi.fn(),
      focusNeighbors: vi.fn(),
      autoLayout: vi.fn(),
      clientToLocal: vi.fn(() => ({ x: 240, y: 180 })),
      dispose: vi.fn(),
      fit: vi.fn(),
      focusElement: vi.fn(),
      insertNode: vi.fn(),
      reconcileDocument: vi.fn(),
      redo: vi.fn(),
      undo: vi.fn(),
      zoomIn: vi.fn(),
      zoomOut: vi.fn()
    };
  })
}));

vi.mock('./x6WorkflowCanvasAdapter', () => canvasAdapterMock);

describe('X6WorkflowDesigner', () => {
  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  it('opens the initially collapsed registry library on demand', async () => {
    render(<X6WorkflowDesigner document={designerDocument()} editable />);

    expect(screen.queryByText('节点库')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '添加节点' })).toBeEnabled();
    await userEvent.click(screen.getByRole('button', { name: '展开节点库' }));
    expect(screen.getByText('节点库')).toBeInTheDocument();
    expect(screen.getByRole('searchbox', { name: '搜索节点' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /人工表单/ })).toBeEnabled();
    expect(screen.getByRole('button', { name: '收起节点库' })).toBeEnabled();
    expect(screen.getByRole('button', { name: '隐藏缩略图' })).toBeEnabled();
    expect(screen.getByText('节点 2 · 连线 1')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '撤销' })).toBeEnabled();
    expect(screen.getByTestId('workflow-x6-canvas')).toBeInTheDocument();
    expect(screen.getByTestId('workflow-x6-minimap')).toBeVisible();
    expect(canvasAdapterMock.createX6WorkflowCanvas).toHaveBeenCalledWith(expect.objectContaining({
      editable: true,
      document: expect.objectContaining({ flowCode: 'agent-onboarding' })
    }));
    expect(canvasAdapterMock.createX6WorkflowCanvas.mock.calls[0][0]).not.toHaveProperty('stencilContainer');
  });

  it('collapses the library and toggles the minimap without rebuilding the graph', async () => {
    const user = userEvent.setup();
    render(<X6WorkflowDesigner document={designerDocument()} editable />);

    await user.click(screen.getByRole('button', { name: '展开节点库' }));
    await user.click(screen.getByRole('button', { name: '收起节点库' }));
    await user.click(screen.getByRole('button', { name: '隐藏缩略图' }));

    expect(screen.getByRole('button', { name: '展开节点库' })).toBeInTheDocument();
    expect(screen.getByTestId('workflow-x6-minimap')).not.toBeVisible();
    expect(canvasAdapterMock.createX6WorkflowCanvas).toHaveBeenCalledTimes(1);
  });

  it('shows a focused viewer with navigation and selection but no editing controls in readonly mode', async () => {
    const user = userEvent.setup();
    const onSelectionChange = vi.fn();
    render(<X6WorkflowDesigner document={designerDocument()} editable={false} onSelectionChange={onSelectionChange} />);

    expect(screen.queryByText('节点库')).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '撤销' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '重做' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '自动布局' })).not.toBeInTheDocument();
    expect(screen.queryByText(/从端口连线/)).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: '插入节点' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: '适应画布' }));
    const handle = canvasAdapterMock.createX6WorkflowCanvas.mock.results[0].value;
    expect(handle.fit).toHaveBeenCalledTimes(1);
    act(() => canvasAdapterMock.createX6WorkflowCanvas.mock.calls[0][0].onSelectionChange?.({ type: 'node', nodeKey: 'start' }));
    expect(onSelectionChange).toHaveBeenCalledWith({ type: 'node', nodeKey: 'start' });
    expect(canvasAdapterMock.createX6WorkflowCanvas).toHaveBeenCalledWith(expect.objectContaining({
      editable: false
    }));
  });

  it('proxies toolbar actions to the canvas adapter', async () => {
    const user = userEvent.setup();
    render(<X6WorkflowDesigner document={designerDocument()} editable />);

    const handle = canvasAdapterMock.createX6WorkflowCanvas.mock.results[0].value;
    await user.click(screen.getByRole('button', { name: '放大' }));
    await user.click(screen.getByRole('button', { name: '缩小' }));
    await user.click(screen.getByRole('button', { name: '适应画布' }));
    await user.click(screen.getByRole('button', { name: '自动布局' }));

    expect(handle.zoomIn).toHaveBeenCalledTimes(1);
    expect(handle.zoomOut).toHaveBeenCalledTimes(1);
    expect(handle.fit).toHaveBeenCalledTimes(1);
    expect(handle.autoLayout).toHaveBeenCalledTimes(1);
  });

  it('exposes only addNode through its imperative handle while keeping history controls internal', async () => {
    const user = userEvent.setup();
    const ref = createRef<X6WorkflowDesignerHandle>();
    render(<X6WorkflowDesigner ref={ref} document={designerDocument()} editable />);
    const handle = canvasAdapterMock.createX6WorkflowCanvas.mock.results[0].value;
    const placement = { source: { nodeKey: 'agent', portKey: 'success' } };

    expect(Object.keys(ref.current ?? {})).toEqual(['addNode']);
    act(() => ref.current?.addNode('END', placement));
    await user.click(screen.getByRole('button', { name: '撤销' }));
    await user.click(screen.getByRole('button', { name: '重做' }));

    expect(handle.addNode).toHaveBeenCalledWith('END', placement);
    expect(handle.undo).toHaveBeenCalledTimes(1);
    expect(handle.redo).toHaveBeenCalledTimes(1);
  });

  it('adds a library node and places a dragged node at the converted graph point', async () => {
    const user = userEvent.setup();
    render(<X6WorkflowDesigner document={designerDocument()} editable />);
    const handle = canvasAdapterMock.createX6WorkflowCanvas.mock.results[0].value;

    await user.click(screen.getByRole('button', { name: '展开节点库' }));
    await user.click(screen.getByRole('button', { name: /人工表单/ }));
    const dropEvent = createEvent.drop(screen.getByTestId('workflow-x6-canvas-shell'), {
      dataTransfer: { getData: (mime: string) => mime === WORKFLOW_NODE_DRAG_MIME ? 'AGENT' : '' }
    });
    Object.defineProperties(dropEvent, {
      clientX: { value: 420 },
      clientY: { value: 320 }
    });
    fireEvent(screen.getByTestId('workflow-x6-canvas-shell'), dropEvent);

    expect(handle.addNode).toHaveBeenNthCalledWith(1, 'FORM');
    expect(handle.clientToLocal).toHaveBeenCalledWith({ x: 420, y: 320 });
    expect(handle.addNode).toHaveBeenNthCalledWith(2, 'AGENT', { position: { x: 240, y: 180 } });
  });

  it('blocks library, picker, and drop entry points for an unavailable node type', async () => {
    const user = userEvent.setup();
    const ref = createRef<X6WorkflowDesignerHandle>();
    render(
      <X6WorkflowDesigner
        ref={ref}
        document={designerDocument()}
        editable
        unavailableNodeTypes={{ AGENT: 'Agent 能力未启用' }}
      />
    );
    const handle = canvasAdapterMock.createX6WorkflowCanvas.mock.results[0].value;

    await user.click(screen.getByRole('button', { name: '展开节点库' }));
    const agent = screen.getByRole('button', { name: /AI Agent/ });
    expect(agent).toBeDisabled();
    await user.click(agent);
    act(() => ref.current?.addNode('AGENT'));
    const dropEvent = createEvent.drop(screen.getByTestId('workflow-x6-canvas-shell'), {
      dataTransfer: { getData: (mime: string) => mime === WORKFLOW_NODE_DRAG_MIME ? 'AGENT' : '' }
    });
    fireEvent(screen.getByTestId('workflow-x6-canvas-shell'), dropEvent);
    act(() => {
      screen.getByTestId('workflow-x6-canvas').dispatchEvent(new CustomEvent('workflow-node-quick-add', {
        bubbles: true,
        detail: { nodeKey: 'start', portKey: 'success' }
      }));
    });

    expect(handle.addNode).not.toHaveBeenCalled();
    expect(within(await screen.findByRole('dialog', { name: '选择下一节点' }))
      .getByRole('button', { name: /AI Agent/ })).toBeDisabled();
  });

  it('updates the canvas creation predicate without rebuilding the graph', async () => {
    const document = designerDocument();
    const view = render(
      <X6WorkflowDesigner
        document={document}
        editable
        unavailableNodeTypes={{ AGENT: 'Agent 能力未启用' }}
      />
    );
    const options = canvasAdapterMock.createX6WorkflowCanvas.mock.calls[0][0];

    expect(options.canCreateNode?.('AGENT')).toBe(false);
    expect(options.canCreateNode?.('FORM')).toBe(true);

    view.rerender(
      <X6WorkflowDesigner
        document={document}
        editable
        unavailableNodeTypes={{}}
      />
    );

    expect(canvasAdapterMock.createX6WorkflowCanvas).toHaveBeenCalledTimes(1);
    expect(options.canCreateNode?.('AGENT')).toBe(true);
  });

  it('previews inserting after an occupied output instead of silently creating a parallel path', async () => {
    const user = userEvent.setup();
    render(<X6WorkflowDesigner document={designerDocument()} editable />);
    const handle = canvasAdapterMock.createX6WorkflowCanvas.mock.results[0].value;

    act(() => {
      screen.getByTestId('workflow-x6-canvas').dispatchEvent(new CustomEvent('workflow-node-quick-add', {
        bubbles: true,
        detail: { nodeKey: 'start', portKey: 'success' }
      }));
    });
    const picker = await screen.findByRole('dialog', { name: '选择下一节点' });
    await user.click(within(picker).getByRole('button', { name: /人工表单/ }));

    expect(handle.addNode).not.toHaveBeenCalled();
    expect(handle.insertNode).not.toHaveBeenCalled();
    expect(screen.getByRole('dialog', { name: '预览插入节点' })).toHaveTextContent('AI Agent');
    await user.click(screen.getByRole('button', { name: '确认插入' }));
    expect(handle.insertNode).toHaveBeenCalledWith('start_to_agent', 'FORM');
  });

  it('inserts a selected node into the current edge', async () => {
    const user = userEvent.setup();
    render(<X6WorkflowDesigner document={designerDocument()} editable />);
    const options = canvasAdapterMock.createX6WorkflowCanvas.mock.calls[0][0];
    const handle = canvasAdapterMock.createX6WorkflowCanvas.mock.results[0].value;
    const onSelectionChange = options.onSelectionChange;
    if (!onSelectionChange) {
      throw new Error('canvas selection callback was not configured');
    }

    act(() => onSelectionChange({ type: 'edge', edgeKey: 'start_to_agent' }));
    await user.click(screen.getByRole('button', { name: '插入节点' }));
    await user.click(within(screen.getByRole('dialog', { name: '选择下一节点' })).getByRole('button', { name: /条件判断/ }));

    expect(handle.insertNode).not.toHaveBeenCalled();
    expect(screen.getByRole('dialog', { name: '预览插入节点' })).toHaveTextContent('Start');
    expect(screen.getByRole('button', { name: '确认插入' })).toBeDisabled();
    await selectWorkflowOption(screen.getByRole('combobox', { name: '连接原后续的输出分支' }), '不满足');
    await user.click(screen.getByRole('button', { name: '确认插入' }));
    expect(handle.insertNode).toHaveBeenCalledWith('start_to_agent', 'CONDITION', 'false');
  });

  it('routes a library addition on the selected occupied output to insertion preview', async () => {
    const user = userEvent.setup();
    render(<X6WorkflowDesigner document={designerDocument()} editable />);
    const options = canvasAdapterMock.createX6WorkflowCanvas.mock.calls[0][0];
    const handle = canvasAdapterMock.createX6WorkflowCanvas.mock.results[0].value;
    act(() => options.onSelectionChange?.({ type: 'node', nodeKey: 'start' }));

    await user.click(screen.getByRole('button', { name: '展开节点库' }));
    await user.click(screen.getByRole('button', { name: /人工表单/ }));

    expect(handle.addNode).not.toHaveBeenCalled();
    expect(screen.getByRole('dialog', { name: '预览插入节点' })).toHaveTextContent('AI Agent');
  });

  it.each(['toolbar', 'library'] as const)('requires an explicit source branch from the %s entry point', async (entryPoint) => {
    const user = userEvent.setup();
    const document = designerDocument();
    document.nodes.push({ ...createWorkflowDesignerNode(document, 'CONDITION', { x: 600, y: 120 }), nodeKey: 'condition' });
    render(<X6WorkflowDesigner document={document} editable />);
    const options = canvasAdapterMock.createX6WorkflowCanvas.mock.calls[0][0];
    const handle = canvasAdapterMock.createX6WorkflowCanvas.mock.results[0].value;
    act(() => options.onSelectionChange?.({ type: 'node', nodeKey: 'condition' }));
    if (entryPoint === 'library') {
      await user.click(screen.getByRole('button', { name: '展开节点库' }));
      await user.click(screen.getByRole('button', { name: /人工表单/ }));
    } else {
      await user.click(screen.getByRole('button', { name: '添加节点' }));
    }

    expect(handle.addNode).not.toHaveBeenCalled();
    await user.click(within(screen.getByRole('dialog', { name: '选择输出分支' })).getByRole('button', { name: '不满足' }));
    if (entryPoint === 'toolbar') {
      await user.click(within(screen.getByRole('dialog', { name: '选择下一节点' })).getByRole('button', { name: /人工表单/ }));
    }

    expect(handle.addNode).toHaveBeenCalledWith('FORM', { source: { nodeKey: 'condition', portKey: 'false' } });
  });

  it('requires choosing one existing edge on a historical fan-out output before insertion', async () => {
    const user = userEvent.setup();
    const document = designerDocument();
    document.nodes.push({ ...createWorkflowDesignerNode(document, 'FORM', { x: 400, y: 350 }), nodeKey: 'form' });
    document.edges.push({ edgeKey: 'start_to_form', sourceNodeKey: 'start', sourcePort: 'success', targetNodeKey: 'form', inputMapping: {} });
    render(<X6WorkflowDesigner document={document} editable />);
    const options = canvasAdapterMock.createX6WorkflowCanvas.mock.calls[0][0];
    const handle = canvasAdapterMock.createX6WorkflowCanvas.mock.results[0].value;
    act(() => options.onPickerRequest?.({ kind: 'source', source: { nodeKey: 'start', portKey: 'success' } }));

    const choice = screen.getByRole('dialog', { name: '选择要插入的连线' });
    expect(choice).toHaveTextContent('同时');
    expect(handle.addNode).not.toHaveBeenCalled();
    await user.click(within(choice).getByRole('button', { name: /人工表单/ }));
    await user.click(within(screen.getByRole('dialog', { name: '选择下一节点' })).getByRole('button', { name: /^等待/ }));
    await user.click(screen.getByRole('button', { name: '确认插入' }));

    expect(handle.insertNode).toHaveBeenCalledWith('start_to_form', 'WAIT');
    expect(document.edges).toHaveLength(2);
  });

  it('requires explicit confirmation for a manually connected additional successor', async () => {
    const user = userEvent.setup();
    render(<X6WorkflowDesigner document={designerDocument()} editable />);
    const options = canvasAdapterMock.createX6WorkflowCanvas.mock.calls[0][0];
    const confirm = vi.fn();
    const cancel = vi.fn();
    act(() => options.onConnectionConfirmationRequest?.({
      candidate: { sourceNodeKey: 'start', sourcePort: 'success', targetNodeKey: 'agent', targetPort: 'in' }, confirm, cancel
    }));
    expect(screen.getByRole('dialog', { name: '确认并行连接' })).toHaveTextContent('同时');
    expect(confirm).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: '确认并行连接' }));
    expect(confirm).toHaveBeenCalledTimes(1);
    expect(cancel).not.toHaveBeenCalled();
  });

  it('cancels a pending parallel connection when Escape is pressed', async () => {
    const user = userEvent.setup();
    render(<X6WorkflowDesigner document={designerDocument()} editable />);
    const options = canvasAdapterMock.createX6WorkflowCanvas.mock.calls[0][0];
    const confirm = vi.fn();
    const cancel = vi.fn();
    act(() => options.onConnectionConfirmationRequest?.({
      candidate: { sourceNodeKey: 'start', sourcePort: 'success', targetNodeKey: 'agent', targetPort: 'in' }, confirm, cancel
    }));
    await user.keyboard('{Escape}');
    expect(cancel).toHaveBeenCalledTimes(1);
    expect(confirm).not.toHaveBeenCalled();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('rechecks an output against the latest document after its picker was opened', async () => {
    const user = userEvent.setup();
    const document = designerDocument();
    const view = render(<X6WorkflowDesigner document={document} editable />);
    const options = canvasAdapterMock.createX6WorkflowCanvas.mock.calls[0][0];
    const handle = canvasAdapterMock.createX6WorkflowCanvas.mock.results[0].value;
    act(() => options.onPickerRequest?.({ kind: 'source', source: { nodeKey: 'agent', portKey: 'success' } }));
    const next = { ...document, nodes: [...document.nodes, { ...createWorkflowDesignerNode(document, 'END', { x: 700, y: 120 }), nodeKey: 'end' }], edges: [...document.edges, { edgeKey: 'agent_to_end', sourceNodeKey: 'agent', sourcePort: 'success', targetNodeKey: 'end', inputMapping: {} }] };
    view.rerender(<X6WorkflowDesigner document={next} editable />);

    await user.click(within(screen.getByRole('dialog', { name: '选择下一节点' })).getByRole('button', { name: /人工表单/ }));

    expect(handle.addNode).not.toHaveBeenCalled();
    expect(screen.getByRole('dialog', { name: '预览插入节点' })).toHaveTextContent('结束');
    await user.click(screen.getByRole('button', { name: '取消插入' }));
    expect(handle.insertNode).not.toHaveBeenCalled();
  });

  it('reconciles document changes without recreating the canvas', async () => {
    const view = render(<X6WorkflowDesigner document={designerDocument()} editable />);
    const handle = canvasAdapterMock.createX6WorkflowCanvas.mock.results[0].value;
    handle.reconcileDocument.mockClear();
    const next = designerDocument();
    next.nodes[0] = { ...next.nodes[0], nodeName: '重新命名的开始节点' };

    view.rerender(<X6WorkflowDesigner document={next} editable />);

    expect(canvasAdapterMock.createX6WorkflowCanvas).toHaveBeenCalledTimes(1);
    expect(handle.reconcileDocument).toHaveBeenCalledWith(next, undefined, undefined);
  });

  it('focuses a diagnostic target only when a new focus request is issued', async () => {
    const document = designerDocument();
    const firstRequest = {
      requestId: 1,
      selection: { type: 'node' as const, nodeKey: 'agent' }
    };
    const view = render(
      <X6WorkflowDesigner document={document} editable focusRequest={firstRequest} />
    );
    const handle = canvasAdapterMock.createX6WorkflowCanvas.mock.results[0].value;

    expect(handle.focusElement).toHaveBeenCalledWith(firstRequest.selection);
    handle.focusElement.mockClear();

    view.rerender(
      <X6WorkflowDesigner document={document} editable focusRequest={firstRequest} />
    );
    expect(handle.focusElement).not.toHaveBeenCalled();

    const secondRequest = {
      requestId: 2,
      selection: { type: 'edge' as const, edgeKey: 'start_to_agent' }
    };
    view.rerender(
      <X6WorkflowDesigner document={document} editable focusRequest={secondRequest} />
    );
    expect(handle.focusElement).toHaveBeenCalledWith(secondRequest.selection);
    expect(canvasAdapterMock.createX6WorkflowCanvas).toHaveBeenCalledTimes(1);
  });
  it('cancels insertion with Escape without editing the graph', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<X6WorkflowDesigner document={designerDocument()} editable onChange={onChange} />);
    const options = canvasAdapterMock.createX6WorkflowCanvas.mock.calls[0][0];
    const handle = canvasAdapterMock.createX6WorkflowCanvas.mock.results[0].value;
    act(() => options.onSelectionChange?.({ type: 'edge', edgeKey: 'start_to_agent' }));
    await user.click(screen.getByRole('button', { name: '插入节点' }));
    await user.click(screen.getByRole('button', { name: /人工表单/ }));
    await user.keyboard('{Escape}');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    expect(handle.insertNode).not.toHaveBeenCalled();
    expect(onChange).not.toHaveBeenCalled();
  });

  it('removes a pending picker immediately when switching to readonly', async () => {
    const view = render(<X6WorkflowDesigner document={designerDocument()} editable />);
    await userEvent.click(screen.getByRole('button', { name: '添加节点' }));
    expect(screen.getByRole('dialog')).toBeInTheDocument();
    view.rerender(<X6WorkflowDesigner document={designerDocument()} editable={false} />);
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('finds a node by its name and focuses it without editing in the viewer', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<X6WorkflowDesigner document={designerDocument()} editable={false} onChange={onChange} />);
    await user.type(screen.getByRole('searchbox', { name: '查找画布节点' }), 'Agent');
    await user.click(screen.getByRole('button', { name: '定位 AI Agent' }));
    expect(canvasAdapterMock.createX6WorkflowCanvas.mock.results[0].value.focusElement)
      .toHaveBeenCalledWith({ type: 'node', nodeKey: 'agent' });
    expect(onChange).not.toHaveBeenCalled();
  });

});

function designerDocument(): WorkflowDesignerDocument {
  return {
    flowCode: 'agent-onboarding',
    flowName: 'Agent onboarding',
    metadataScope: 'APP',
    flowMode: 'GRAPH',
    version: 1,
    status: 'DRAFT',
    nodes: [
      {
        nodeKey: 'start',
        nodeName: 'Start',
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
        size: { width: 180, height: 80 }
      },
      {
        nodeKey: 'agent',
        nodeName: 'AI Agent',
        nodeType: 'AGENT',
        ownerType: 'PLATFORM',
        viewCode: 'agent',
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
        position: { x: 380, y: 120 },
        size: { width: 232, height: 116 }
      }
    ],
    edges: [{
      edgeKey: 'start_to_agent',
      sourceNodeKey: 'start',
      sourcePort: 'success',
      targetNodeKey: 'agent',
      inputMapping: {}
    }],
    limits: {}
  };
}
