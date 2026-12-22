import { Button, Input, Select } from 'antd';
import {
  forwardRef,
  useEffect,
  useImperativeHandle,
  useRef,
  useState,
  type DragEvent,
  type ForwardedRef
} from 'react';

import '@antv/x6/dist/index.css';
import '@antv/x6-plugin-minimap/dist/index.css';

import './X6WorkflowDesigner.css';
import {
  createX6WorkflowCanvas,
  type X6WorkflowCanvasHandle
} from './x6WorkflowCanvasAdapter';
import type { WorkflowNodeType } from '../../entities/workflow/types';
import { useMediaQuery } from '../../shared/hooks/useMediaQuery';
import type {
  WorkflowDesignerDiagnostic,
  WorkflowDesignerDocument,
  WorkflowDesignerFocusRequest,
  WorkflowDesignerPoint,
  WorkflowDesignerSelection,
  WorkflowUnavailableNodeTypes
} from './workflowDesignerModel';
import { primaryOutputPort, type WorkflowConnectionCandidate } from './workflowConnectionPolicy';
import type { WorkflowNodeSource } from './workflowGraphDocument';
import {
  WORKFLOW_NODE_DRAG_MIME,
  WorkflowNodeLibrary
} from './WorkflowNodeLibrary';
import {
  WorkflowNodePicker,
  type WorkflowNodePickerRequest,
  type WorkflowNodePickerSelection
} from './WorkflowNodePicker';
import { readWorkflowDisplayGroups, workflowPickerAnchor, type WorkflowSelectionArrangement } from './workflowCanvasOperations';
import { defaultPortsForWorkflowNodeType, getWorkflowNodeDefinition, WORKFLOW_NODE_DEFINITIONS } from './workflowNodeRegistry';
import type { WorkflowRuntimeOverlayModel } from './workflowRuntimeOverlay';

export type X6WorkflowDesignerProps = {
  document: WorkflowDesignerDocument;
  editable: boolean;
  unavailableNodeTypes?: WorkflowUnavailableNodeTypes;
  runtimeOverlay?: WorkflowRuntimeOverlayModel;
  diagnostics?: WorkflowDesignerDiagnostic[];
  focusRequest?: WorkflowDesignerFocusRequest;
  onChange?: (next: WorkflowDesignerDocument) => void;
  onSelectionChange?: (selection: WorkflowDesignerSelection) => void;
};

export type X6WorkflowDesignerHandle = Pick<X6WorkflowCanvasHandle, 'addNode'>;

type WorkflowNodeQuickAddDetail = {
  nodeKey: string;
  portKey: string;
  clientX?: number;
  clientY?: number;
};

type PendingNodeAddition = { nodeType?: WorkflowNodeType; anchor?: WorkflowDesignerPoint };
type ConnectionConfirmation = { candidate: WorkflowConnectionCandidate; confirm: () => void; cancel: () => void };

export const X6WorkflowDesigner = forwardRef<X6WorkflowDesignerHandle, X6WorkflowDesignerProps>(
  X6WorkflowDesignerComponent
);

function X6WorkflowDesignerComponent({
  document,
  editable,
  unavailableNodeTypes,
  runtimeOverlay,
  diagnostics,
  focusRequest,
  onChange,
  onSelectionChange
}: X6WorkflowDesignerProps, ref: ForwardedRef<X6WorkflowDesignerHandle>) {
  const canvasRef = useRef<HTMLDivElement | null>(null);
  const minimapRef = useRef<HTMLDivElement | null>(null);
  const canvasHandleRef = useRef<X6WorkflowCanvasHandle | null>(null);
  const [libraryCollapsed, setLibraryCollapsed] = useState(true);
  const smallScreen = useMediaQuery('(max-width: 767px)');
  const [minimapPreference, setMinimapPreference] = useState<boolean>();
  const minimapVisible = minimapPreference ?? !smallScreen;
  const [selection, setSelection] = useState<WorkflowDesignerSelection>({ type: 'none' });
  const [pickerRequest, setPickerRequest] = useState<WorkflowNodePickerRequest>();
  const [insertion, setInsertion] = useState<{ edgeKey: string; type: WorkflowNodeType; outputPort?: string }>();
  const [sourceChoice, setSourceChoice] = useState<PendingNodeAddition & { nodeKey: string }>();
  const [edgeChoice, setEdgeChoice] = useState<PendingNodeAddition & { source: WorkflowNodeSource }>();
  const [additionNotice, setAdditionNotice] = useState<string>();
  const [connectionConfirmation, setConnectionConfirmation] = useState<ConnectionConfirmation>();
  const connectionConfirmationRef = useRef<ConnectionConfirmation>();
  const [recentTypes, setRecentTypes] = useState<WorkflowNodeType[]>([]);
  const [nodeQuery, setNodeQuery] = useState('');
  const [selectedNodeKeys, setSelectedNodeKeys] = useState<string[]>([]);
  const [contextMenu, setContextMenu] = useState<{ selection: WorkflowDesignerSelection; anchor: { x: number; y: number } }>();
  const [groupEditor, setGroupEditor] = useState(false);
  const [groupTitle, setGroupTitle] = useState('');
  const [groupDescription, setGroupDescription] = useState('');
  const latestOptionsRef = useRef({
    document,
    unavailableNodeTypes,
    runtimeOverlay,
    diagnostics,
    onChange,
    onSelectionChange
  });
  latestOptionsRef.current = {
    document,
    unavailableNodeTypes,
    runtimeOverlay,
    diagnostics,
    onChange,
    onSelectionChange
  };
  const canvasIdentity = `${document.flowCode}:${document.version}:${editable ? 'editable' : 'readonly'}`;
  const interactionRef = useRef({ addFromSource, receivePickerRequest });
  interactionRef.current = { addFromSource, receivePickerRequest };

  useImperativeHandle(ref, () => ({
    addNode(nodeType, placement) {
      if (!editable || !isNodeAddable(nodeType, unavailableNodeTypes)) {
        return;
      }
      if (placement?.source) {
        interactionRef.current.addFromSource(placement.source, { nodeType }, placement.position);
      } else {
        canvasHandleRef.current?.addNode(nodeType, placement);
      }
    }
  }), [editable, unavailableNodeTypes]);

  useEffect(() => {
    if (!canvasRef.current || !minimapRef.current) {
      return undefined;
    }
    setSelection({ type: 'none' });
    setSelectedNodeKeys([]);
    setPickerRequest(undefined);
    setInsertion(undefined);
    setSourceChoice(undefined);
    setEdgeChoice(undefined);
    setAdditionNotice(undefined);
    finishConnectionConfirmation();
    setContextMenu(undefined);
    setGroupEditor(false);
    const currentOptions = latestOptionsRef.current;
    const handle = createX6WorkflowCanvas({
      container: canvasRef.current,
      minimapContainer: minimapRef.current,
      document: currentOptions.document,
      editable,
      runtimeOverlay: currentOptions.runtimeOverlay,
      diagnostics: currentOptions.diagnostics,
      onPickerRequest: (request) => interactionRef.current.receivePickerRequest(request),
      onConnectionConfirmationRequest: (request) => {
        finishConnectionConfirmation();
        setPickerRequest(undefined);
        setInsertion(undefined);
        setSourceChoice(undefined);
        setEdgeChoice(undefined);
        connectionConfirmationRef.current = request;
        setConnectionConfirmation(request);
      },
      onMultiSelectionChange: setSelectedNodeKeys,
      onContextMenu: (nextSelection, point) => {
        setContextMenu({ selection: nextSelection, anchor: localAnchor(point.x, point.y) });
      },
      getDocument: () => latestOptionsRef.current.document,
      canCreateNode: (nodeType) => isNodeAddable(
        nodeType,
        latestOptionsRef.current.unavailableNodeTypes
      ),
      onChange: (next) => latestOptionsRef.current.onChange?.(next),
      onSelectionChange: (nextSelection) => {
        setSelection(nextSelection);
        setPickerRequest(undefined);
        setInsertion(undefined);
        setSourceChoice(undefined);
        setEdgeChoice(undefined);
        setAdditionNotice(undefined);
        setContextMenu(undefined);
        latestOptionsRef.current.onSelectionChange?.(nextSelection);
      }
    });
    canvasHandleRef.current = handle;

    return () => {
      connectionConfirmationRef.current?.cancel();
      connectionConfirmationRef.current = undefined;
      handle.dispose();
      if (canvasHandleRef.current === handle) {
        canvasHandleRef.current = null;
      }
    };
  }, [canvasIdentity, editable]);

  useEffect(() => {
    canvasHandleRef.current?.reconcileDocument(document, runtimeOverlay, diagnostics);
  }, [document, runtimeOverlay, diagnostics]);

  useEffect(() => {
    if (focusRequest) {
      canvasHandleRef.current?.focusElement(focusRequest.selection);
    }
  }, [focusRequest]);

  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas || !editable) {
      return undefined;
    }
    const handleQuickAdd = (event: Event) => {
      const detail = (event as CustomEvent<WorkflowNodeQuickAddDetail>).detail;
      if (!detail || typeof detail.nodeKey !== 'string' || typeof detail.portKey !== 'string') {
        return;
      }
      interactionRef.current.receivePickerRequest({
        kind: 'source',
        source: { nodeKey: detail.nodeKey, portKey: detail.portKey },
        sourceLabel: latestOptionsRef.current.document.nodes.find((node) => node.nodeKey === detail.nodeKey)?.ports.find((port) => port.portKey === detail.portKey)?.label,
        ...(detail.clientX !== undefined && detail.clientY !== undefined ? { anchor: localAnchor(detail.clientX, detail.clientY) } : {})
      });
    };
    canvas.addEventListener('workflow-node-quick-add', handleQuickAdd);
    return () => canvas.removeEventListener('workflow-node-quick-add', handleQuickAdd);
  }, [editable, canvasIdentity]);

  useEffect(() => {
    const cancel = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setPickerRequest(undefined); setInsertion(undefined); setContextMenu(undefined); setGroupEditor(false); setNodeQuery('');
        setSourceChoice(undefined); setEdgeChoice(undefined); setAdditionNotice(undefined); finishConnectionConfirmation();
      }
    };
    window.addEventListener('keydown', cancel);
    return () => window.removeEventListener('keydown', cancel);
  }, []);

  function localAnchor(clientX: number, clientY: number) {
    const bounds = canvasRef.current?.getBoundingClientRect();
    return workflowPickerAnchor(clientX - (bounds?.left ?? 0), clientY - (bounds?.top ?? 0), bounds ?? { width: 400, height: 400 });
  }

  function rememberType(type: WorkflowNodeType) {
    setRecentTypes((previous) => [type, ...previous.filter((value) => value !== type)].slice(0, 5));
  }

  function finishConnectionConfirmation(confirmed = false) {
    const request = connectionConfirmationRef.current;
    connectionConfirmationRef.current = undefined;
    setConnectionConfirmation(undefined);
    if (confirmed) request?.confirm();
    else request?.cancel();
  }

  function previewInsertion(edgeKey: string, nodeType: WorkflowNodeType) {
    if (!defaultPortsForWorkflowNodeType(nodeType).some((port) => port.direction === 'output')) {
      setAdditionNotice('结束节点没有输出端口，不能插入已有连线。请先选择没有后续的出口。');
      return;
    }
    setInsertion({ edgeKey, type: nodeType });
  }

  function chooseEdge(edgeKey: string, pending: PendingNodeAddition = {}) {
    setEdgeChoice(undefined);
    if (pending.nodeType) previewInsertion(edgeKey, pending.nodeType);
    else setPickerRequest({ kind: 'edge', edgeKey, anchor: pending.anchor });
  }

  function addFromSource(source: WorkflowNodeSource, pending: PendingNodeAddition = {}, position?: WorkflowDesignerPoint) {
    const current = latestOptionsRef.current.document;
    const sourceNode = current.nodes.find((node) => node.nodeKey === source.nodeKey);
    const output = sourceNode?.ports.find((port) => port.direction === 'output' && port.portKey === source.portKey);
    setSourceChoice(undefined);
    setPickerRequest(undefined);
    setAdditionNotice(undefined);
    if (!output) return;
    const outgoing = current.edges.filter((edge) => edge.sourceNodeKey === source.nodeKey && edge.sourcePort === source.portKey);
    if (outgoing.length > 1) {
      setEdgeChoice({ ...pending, source });
    } else if (outgoing.length === 1) {
      chooseEdge(outgoing[0].edgeKey, pending);
    } else if (pending.nodeType) {
      canvasHandleRef.current?.addNode(pending.nodeType, { source, ...(position ? { position } : {}) });
      rememberType(pending.nodeType);
    } else {
      setPickerRequest({ kind: 'source', source, sourceLabel: output.label, anchor: pending.anchor, position });
    }
  }

  function receivePickerRequest(request: WorkflowNodePickerRequest) {
    setInsertion(undefined);
    setSourceChoice(undefined);
    setEdgeChoice(undefined);
    finishConnectionConfirmation();
    if (request.kind === 'source') addFromSource(request.source, { anchor: request.anchor }, request.position);
    else setPickerRequest(request);
  }

  function addFromCurrentSelection(nodeType?: WorkflowNodeType) {
    setPickerRequest(undefined);
    setInsertion(undefined);
    setSourceChoice(undefined);
    setEdgeChoice(undefined);
    setAdditionNotice(undefined);
    setContextMenu(undefined);
    finishConnectionConfirmation();
    if (selection.type === 'edge') {
      chooseEdge(selection.edgeKey, { nodeType });
      return;
    }
    const source = selection.type === 'node' ? document.nodes.find((node) => node.nodeKey === selection.nodeKey) : undefined;
    if (source?.ports.some((port) => port.direction === 'output')) {
      const portKey = primaryOutputPort(source);
      if (portKey) addFromSource({ nodeKey: source.nodeKey, portKey }, { nodeType });
      else setSourceChoice({ nodeKey: source.nodeKey, nodeType });
    } else if (nodeType) {
      canvasHandleRef.current?.addNode(nodeType);
      rememberType(nodeType);
    } else {
      setPickerRequest({ kind: 'blank' });
    }
  }

  function addFromLibrary(nodeType: WorkflowNodeType) {
    if (!editable || !isNodeAddable(nodeType, unavailableNodeTypes)) {
      return;
    }
    addFromCurrentSelection(nodeType);
  }

  function handleCanvasDrop(event: DragEvent<HTMLDivElement>) {
    event.preventDefault();
    if (!editable) {
      return;
    }
    const rawType = event.dataTransfer.getData(WORKFLOW_NODE_DRAG_MIME);
    if (!isWorkflowNodeType(rawType) || !isNodeAddable(rawType, unavailableNodeTypes)) {
      return;
    }
    const position = canvasHandleRef.current?.clientToLocal({ x: event.clientX, y: event.clientY });
    if (position) {
      canvasHandleRef.current?.addNode(rawType, { position });
    }
  }

  function handlePickerSelection(nextSelection: WorkflowNodePickerSelection) {
    if (!editable || !isNodeAddable(nextSelection.type, unavailableNodeTypes)) {
      return;
    }
    if ('edgeKey' in nextSelection) {
      previewInsertion(nextSelection.edgeKey, nextSelection.type);
    } else if (nextSelection.source) {
      addFromSource(nextSelection.source, { nodeType: nextSelection.type }, nextSelection.position);
    } else {
      canvasHandleRef.current?.addNode(nextSelection.type, { ...(nextSelection.source ? { source: nextSelection.source } : {}), ...(nextSelection.position ? { position: nextSelection.position } : {}) });
      rememberType(nextSelection.type);
    }
    setPickerRequest(undefined);
  }

  const foundNodes = nodeQuery.trim() ? document.nodes.filter((node) => `${node.nodeName} ${node.nodeKey}`.toLocaleLowerCase().includes(nodeQuery.trim().toLocaleLowerCase())).slice(0, 20) : [];
  const insertionEdge = insertion ? document.edges.find((edge) => edge.edgeKey === insertion.edgeKey) : undefined;
  const insertionOutputs = insertion ? defaultPortsForWorkflowNodeType(insertion.type).filter((port) => port.direction === 'output') : [];
  const sourceChoiceNode = sourceChoice ? document.nodes.find((node) => node.nodeKey === sourceChoice.nodeKey) : undefined;
  const edgeChoices = edgeChoice ? document.edges.filter((edge) => edge.sourceNodeKey === edgeChoice.source.nodeKey && edge.sourcePort === edgeChoice.source.portKey) : [];
  const displayGroups = readWorkflowDisplayGroups(document);
  const openPicker = () => addFromCurrentSelection();
  const arrange = (action: WorkflowSelectionArrangement) => canvasHandleRef.current?.arrangeSelection(action);

  return (
    <section
      className={[
        'workflow-x6-designer',
        libraryCollapsed ? 'workflow-x6-designer--library-collapsed' : '',
        editable ? '' : 'workflow-x6-designer--readonly'
      ].filter(Boolean).join(' ')}
      aria-label={`${document.flowName} ${editable ? '工作流设计器' : '流程查看器'}`}
    >
      {editable ? <aside className="workflow-x6-designer__palette">
        <div className="workflow-x6-designer__panel-heading">
          {!libraryCollapsed ? (
            <div>
              <h2 className="workflow-x6-designer__title">节点库</h2>
            </div>
          ) : null}
          <Button
            htmlType="button"
            className="workflow-x6-designer__panel-toggle"
            aria-label={libraryCollapsed ? '展开节点库' : '收起节点库'}
            title={libraryCollapsed ? '展开节点库' : '收起节点库'}
            onClick={() => setLibraryCollapsed((value) => !value)}
          >
            {libraryCollapsed ? '›' : '‹'}
          </Button>
        </div>
        {!libraryCollapsed ? (
          <WorkflowNodeLibrary
            editable={editable}
            unavailableNodeTypes={unavailableNodeTypes}
            onAdd={addFromLibrary}
          />
        ) : null}
      </aside> : null}

      <main className="workflow-x6-designer__main">
        <div className="workflow-x6-designer__canvas-shell" data-testid="workflow-x6-canvas-shell" onDragOver={(event) => event.preventDefault()} onDrop={handleCanvasDrop}>
          <div ref={canvasRef} className="workflow-x6-designer__canvas" data-testid="workflow-x6-canvas" />

          <div className="workflow-x6-designer__context">
            <strong>{document.flowName}</strong>
            <span>节点 {document.nodes.length} · 连线 {document.edges.length}</span>
          </div>

          <div className="workflow-x6-designer__search">
            <Input type="search" aria-label="查找画布节点" placeholder="查找节点…" value={nodeQuery} onChange={(event) => setNodeQuery(event.target.value)} />
            {nodeQuery.trim() ? <div className="workflow-x6-designer__search-results" aria-label="节点搜索结果">
              {foundNodes.map((node) => <Button key={node.nodeKey} htmlType="button" aria-label={`定位 ${node.nodeName}`} onClick={() => { canvasHandleRef.current?.focusElement({ type: 'node', nodeKey: node.nodeKey }); setNodeQuery(''); }}>{node.nodeName}<small>{getWorkflowNodeDefinition(node.nodeType).label}</small></Button>)}
              {foundNodes.length === 0 ? <p role="status">没有匹配的节点</p> : null}
            </div> : null}
          </div>

          <div className="workflow-x6-designer__toolbar" aria-label={editable ? '设计器工具栏' : '流程查看工具栏'}>
            {editable ? <>
              <Button htmlType="button" className="workflow-x6-designer__add-node" aria-label="添加节点" onClick={openPicker}>＋ 添加节点</Button>
              <Button htmlType="button" aria-label="撤销" title="撤销" onClick={() => canvasHandleRef.current?.undo()}>↶</Button>
              <Button htmlType="button" aria-label="重做" title="重做" onClick={() => canvasHandleRef.current?.redo()}>↷</Button>
              <span aria-hidden="true" />
            </> : null}
            <Button htmlType="button" aria-label="缩小" title="缩小" onClick={() => canvasHandleRef.current?.zoomOut()}>−</Button>
            <Button htmlType="button" aria-label="放大" title="放大" onClick={() => canvasHandleRef.current?.zoomIn()}>＋</Button>
            <Button htmlType="button" aria-label="适应画布" title="适应画布" onClick={() => canvasHandleRef.current?.fit()}>⛶</Button>
            {editable ? <>
              <span aria-hidden="true" />
              <Button htmlType="button" aria-label="自动布局" title="自动布局" onClick={() => canvasHandleRef.current?.autoLayout()}>⇥</Button>
            </> : null}
            <Button
              htmlType="button"
              aria-label={minimapVisible ? '隐藏缩略图' : '显示缩略图'}
              title={minimapVisible ? '隐藏缩略图' : '显示缩略图'}
              onClick={() => setMinimapPreference(!minimapVisible)}
            >
              ▣
            </Button>
          </div>

          {editable && selection.type === 'edge' ? (
            <Button
              htmlType="button"
              className="workflow-x6-designer__insert-action"
              aria-label="插入节点"
              onClick={() => receivePickerRequest({ kind: 'edge', edgeKey: selection.edgeKey })}
            >
              + 插入节点
            </Button>
          ) : null}

          <div className="workflow-x6-designer__minimap-panel" aria-label="画布导航" hidden={!minimapVisible}>
            <div className="workflow-x6-designer__minimap-header">
              <span>导航</span>
              <Button htmlType="button" aria-label="关闭缩略图" onClick={() => setMinimapPreference(false)}>×</Button>
            </div>
            <div
              ref={minimapRef}
              className="workflow-x6-designer__minimap"
              data-testid="workflow-x6-minimap"
              aria-hidden="true"
            />
          </div>

          {editable && pickerRequest ? (
            <WorkflowNodePicker
              request={pickerRequest}
              unavailableNodeTypes={unavailableNodeTypes}
              recentTypes={recentTypes}
              onClose={() => setPickerRequest(undefined)}
              onSelect={handlePickerSelection}
            />
          ) : null}

          {editable && sourceChoice && sourceChoiceNode ? <div className="workflow-x6-designer__floating-panel" role="dialog" aria-label="选择输出分支">
            <strong>从 {sourceChoiceNode.nodeName} 的哪个分支继续？</strong>
            <p>请选择输出分支，再添加下一节点。</p>
            <div>{sourceChoiceNode.ports.filter((port) => port.direction === 'output').map((port) => <Button key={port.portKey} htmlType="button" onClick={() => addFromSource({ nodeKey: sourceChoiceNode.nodeKey, portKey: port.portKey }, sourceChoice)}>{port.label}</Button>)}</div>
            <Button htmlType="button" onClick={() => setSourceChoice(undefined)}>取消添加</Button>
          </div> : null}

          {editable && edgeChoice ? <div className="workflow-x6-designer__floating-panel" role="dialog" aria-label="选择要插入的连线">
            <strong>选择要插入的连线</strong>
            <p>此出口已有 {edgeChoices.length} 个后续，出口触发时会同时推进。请选择其中一条连线插入新节点，其他路径保持原样。</p>
            <div>{edgeChoices.map((edge) => <Button key={edge.edgeKey} htmlType="button" onClick={() => chooseEdge(edge.edgeKey, edgeChoice)}>插入到 {document.nodes.find((node) => node.nodeKey === edge.targetNodeKey)?.nodeName ?? edge.targetNodeKey} 之前</Button>)}</div>
            <Button htmlType="button" onClick={() => setEdgeChoice(undefined)}>取消添加</Button>
          </div> : null}

          {editable && additionNotice ? <div className="workflow-x6-designer__floating-panel" role="status"><p>{additionNotice}</p><Button htmlType="button" onClick={() => setAdditionNotice(undefined)}>关闭提示</Button></div> : null}

          {editable && insertion && insertionEdge ? <div className="workflow-x6-designer__floating-panel workflow-x6-designer__insertion-preview" role="dialog" aria-label="预览插入节点">
            <strong>预览插入节点</strong>
            <div className="workflow-x6-designer__preview-path">
              <span>{document.nodes.find((node) => node.nodeKey === insertionEdge.sourceNodeKey)?.nodeName}</span>
              <span aria-label="第一段连线">→</span>
              <strong>{getWorkflowNodeDefinition(insertion.type).label}</strong>
              <span aria-label="第二段连线">→</span>
              <span>{document.nodes.find((node) => node.nodeKey === insertionEdge.targetNodeKey)?.nodeName}</span>
            </div>
            {insertionOutputs.length > 1 ? <div className="workflow-x6-designer__field">连接原后续的输出分支
              <Select aria-label="连接原后续的输出分支" value={insertion.outputPort} style={{ width: '100%' }}
                placeholder="请选择输出分支" notFoundContent="暂无输出分支" options={insertionOutputs.map(port => ({ value: port.portKey, label: port.label }))}
                onChange={outputPort => setInsertion({ ...insertion, outputPort })} />
            </div> : null}
            <p>原目标节点的输入映射将保留，插入后请检查数据来源。撤销一次可恢复原连线。</p>
            <div><Button htmlType="button" onClick={() => setInsertion(undefined)}>取消插入</Button><Button htmlType="button" disabled={insertionOutputs.length !== 1 && !insertionOutputs.some((port) => port.portKey === insertion.outputPort)} onClick={() => {
              if (!isNodeAddable(insertion.type, unavailableNodeTypes)) return;
              if (insertion.outputPort) canvasHandleRef.current?.insertNode(insertion.edgeKey, insertion.type, insertion.outputPort);
              else canvasHandleRef.current?.insertNode(insertion.edgeKey, insertion.type);
              rememberType(insertion.type);
              setInsertion(undefined);
            }}>确认插入</Button></div>
          </div> : null}

          {editable && connectionConfirmation ? <div className="workflow-x6-designer__floating-panel" role="dialog" aria-label="确认并行连接">
            <strong>确认并行连接</strong>
            <p>{document.nodes.find((node) => node.nodeKey === connectionConfirmation.candidate.sourceNodeKey)?.nodeName} 的此出口已有后续。添加这条连接后，出口触发时会同时推进原有后续和 {document.nodes.find((node) => node.nodeKey === connectionConfirmation.candidate.targetNodeKey)?.nodeName}。</p>
            <p>如需先执行新步骤再进入原后续，请取消并使用出口旁的添加按钮插入节点。</p>
            <div><Button htmlType="button" onClick={() => finishConnectionConfirmation()}>取消连接</Button><Button htmlType="button" onClick={() => finishConnectionConfirmation(true)}>确认并行连接</Button></div>
          </div> : null}

          {editable && selectedNodeKeys.length > 1 ? <div className="workflow-x6-designer__selection-tools" aria-label="选区工具">
            <strong>已选 {selectedNodeKeys.length} 个节点</strong>
            <Button htmlType="button" onClick={() => arrange('align-left')}>左对齐</Button>
            <Button htmlType="button" onClick={() => arrange('align-top')}>顶对齐</Button>
            <Button htmlType="button" disabled={selectedNodeKeys.length < 3} onClick={() => arrange('distribute-horizontal')}>水平均分</Button>
            <Button htmlType="button" disabled={selectedNodeKeys.length < 3} onClick={() => arrange('distribute-vertical')}>垂直均分</Button>
            <Button htmlType="button" onClick={() => arrange('layout')}>整理选区</Button>
            <Button htmlType="button" onClick={() => { setGroupEditor(true); setGroupTitle(''); setGroupDescription(''); }}>创建展示分组</Button>
          </div> : null}

          {selection.type !== 'none' ? <Button className="workflow-x6-designer__more-action" htmlType="button" aria-label="更多节点或连线操作" onClick={(event) => setContextMenu({ selection, anchor: localAnchor(event.clientX, event.clientY) })}>···</Button> : null}
          {contextMenu ? <div className="workflow-x6-designer__context-menu" role="menu" aria-label="节点或连线操作" style={{ left: contextMenu.anchor.x, top: contextMenu.anchor.y }}>
            {contextMenu.selection.type === 'node' ? <>
              <Button role="menuitem" htmlType="button" onClick={() => { canvasHandleRef.current?.focusNeighbors('upstream'); setContextMenu(undefined); }}>定位上游</Button>
              <Button role="menuitem" htmlType="button" onClick={() => { canvasHandleRef.current?.focusNeighbors('downstream'); setContextMenu(undefined); }}>定位下游</Button>
              {editable ? <Button role="menuitem" htmlType="button" onClick={() => { canvasHandleRef.current?.copySelection(); setContextMenu(undefined); }}>复制节点 ⌘/Ctrl+C</Button> : null}
            </> : null}
            {editable && contextMenu.selection.type === 'edge' ? <Button role="menuitem" htmlType="button" onClick={() => { if (contextMenu.selection.type === 'edge') receivePickerRequest({ kind: 'edge', edgeKey: contextMenu.selection.edgeKey, anchor: contextMenu.anchor }); setContextMenu(undefined); }}>插入节点</Button> : null}
            {editable ? <Button role="menuitem" htmlType="button" onClick={() => { canvasHandleRef.current?.deleteSelection(); setContextMenu(undefined); }}>删除 Delete</Button> : null}
            <Button role="menuitem" htmlType="button" onClick={() => setContextMenu(undefined)}>关闭 Esc</Button>
          </div> : null}

          {editable && groupEditor ? <form className="workflow-x6-designer__floating-panel" aria-label="展示分组" onSubmit={(event) => { event.preventDefault(); canvasHandleRef.current?.groupSelection(groupTitle, groupDescription); setGroupEditor(false); }}>
            <strong>创建展示分组</strong><p>分组和说明仅用于画布展示。</p>
            <div className="workflow-x6-designer__field">分组标题<Input autoFocus aria-label="分组标题" value={groupTitle} onChange={(event) => setGroupTitle(event.target.value)} required /></div>
            <div className="workflow-x6-designer__field">分组说明<Input.TextArea aria-label="分组说明" value={groupDescription} onChange={(event) => setGroupDescription(event.target.value)} /></div>
            <div><Button htmlType="button" onClick={() => setGroupEditor(false)}>取消分组</Button><Button htmlType="submit" disabled={!groupTitle.trim()}>保存分组</Button></div>
          </form> : null}
          {displayGroups.length > 0 ? <details className="workflow-x6-designer__groups"><summary>展示分组 {displayGroups.length}</summary>{displayGroups.map((group) => <div key={group.id}><strong>{group.title}</strong><p>{group.description}</p>{editable ? <Button htmlType="button" onClick={() => canvasHandleRef.current?.ungroup(group.id)}>取消分组</Button> : null}</div>)}</details> : null}

          <div className="workflow-x6-designer__canvas-help">
            {editable ? '拖动画布移动 · Shift + 拖动框选 · Ctrl/⌘ + 滚轮缩放' : '点击节点查看详情 · 拖动画布移动 · Ctrl/⌘ + 滚轮缩放'}
          </div>
        </div>
      </main>
    </section>
  );
}

function isWorkflowNodeType(value: string): value is WorkflowNodeType {
  return WORKFLOW_NODE_DEFINITIONS.some((definition) => definition.type === value);
}

function isNodeAddable(
  nodeType: WorkflowNodeType,
  unavailableNodeTypes?: WorkflowUnavailableNodeTypes
) {
  const definition = WORKFLOW_NODE_DEFINITIONS.find((candidate) => candidate.type === nodeType);
  return definition?.availability === 'available'
    && nodeType !== 'START'
    && !unavailableNodeTypes?.[nodeType];
}
