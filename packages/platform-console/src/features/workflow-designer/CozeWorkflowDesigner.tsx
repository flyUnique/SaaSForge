import { Alert, App, Button, Radio, Spin } from 'antd';
import { type ReactNode, forwardRef, useCallback, useEffect, useImperativeHandle, useLayoutEffect, useRef, useState } from 'react';
import { confirmCancelProps } from '../../shared/design/confirmCancelProps';
import { flushSync } from 'react-dom';

import {
  applyCozeWorkflowCanvas, cozeWorkflowEdgeIdentity, cozeWorkflowNodeTemplates, toCozeWorkflowCanvas,
  workflowTypeForCozeNode, type CozeWorkflowCanvas, type CozeWorkflowEdge, type CozeWorkflowHistory
} from './cozeWorkflowCanvas';
import { cozeWorkflowNodeId, cozeWorkflowNodeKey } from './cozeWorkflowIds';
import { CozeWorkflowProperties, type WorkflowPropertyFocus } from './CozeWorkflowProperties';
import { WorkflowConnectionDialog } from './WorkflowConnectionDialog';
import { validateWorkflowConnection, type WorkflowConnectionCandidate } from './workflowConnectionPolicy';
import { defaultPortsForWorkflowNodeType, getWorkflowNodeDefinition } from './workflowNodeRegistry';
import type {
  WorkflowDesignerDocument, WorkflowDesignerFocusRequest, WorkflowDesignerSelection, WorkflowUnavailableNodeTypes
} from './workflowDesignerModel';
import type { WorkflowRuntimeOverlayModel } from './workflowRuntimeOverlay';
import './CozeWorkflowDesigner.css';

const channel = 'saasforge-coze-workflow';

type Props = {
  document: WorkflowDesignerDocument;
  editable: boolean;
  locked?: boolean;
  focusRequest?: WorkflowDesignerFocusRequest;
  unavailableNodeTypes?: WorkflowUnavailableNodeTypes;
  runtimeOverlay?: WorkflowRuntimeOverlayModel;
  inspectProperties?: boolean;
  properties?: {
    selection: Exclude<WorkflowDesignerSelection, { type: 'none' }>;
    focus?: WorkflowPropertyFocus;
    content: ReactNode;
  };
  onChange?: (document: WorkflowDesignerDocument) => void;
  onSelectionChange?: (selection: WorkflowDesignerSelection) => void;
  onTrial?: (opener: HTMLButtonElement | null) => void;
};

export type CozeWorkflowDesignerHandle = {
  flush: () => Promise<void>;
  removeEdge: (edgeKey: string) => void;
  openConnectionEditor: () => void;
};

const categoryLabels = { control: '流程控制', human: '人工处理', automation: '自动化', ai: '智能能力' };

export const CozeWorkflowDesigner = forwardRef<CozeWorkflowDesignerHandle, Props>(
  function CozeWorkflowDesigner(props, ref) {
    const { modal } = App.useApp();
    const modalRef = useRef(modal);
    const [attempt, setAttempt] = useState(0);
    const [nonce] = useState(createChannelToken);
    const token = `${nonce}.${attempt}.${Number(props.editable)}.${Number(Boolean(props.inspectProperties))}`;
    const [ready, setReady] = useState(false);
    const [startupError, setStartupError] = useState(false);
    const [messageError, setMessageError] = useState<string>();
    const [connectionOpen, setConnectionOpen] = useState(false);
    const frame = useRef<HTMLIFrameElement>(null);
    const lastCanvasButton = useRef<HTMLButtonElement | null>(null);
    const [frameOwner, setFrameOwner] = useState<Document>();
    const [slot, setSlot] = useState<HTMLElement>();
    const appliedPropertyFocus = useRef<WorkflowPropertyFocus>();
    const recordPropertyFocus = useCallback((focus: WorkflowPropertyFocus) => {
      appliedPropertyFocus.current = focus;
    }, []);
    const latest = useRef(props);
    const currentDocument = useRef(props.document);
    const frameDocument = useRef<WorkflowDesignerDocument>();
    const frameRevision = useRef(0);
    const history = useRef<CozeWorkflowHistory>({ nodes: new Map(), edges: new Map() });
    const pending = useRef<{
      id: string;
      method: 'flush' | 'add-edge';
      resolve: () => void;
      reject: (error: Error) => void;
      timeout: number;
    }>();

    useLayoutEffect(() => {
      latest.current = props;
      modalRef.current = modal;
      currentDocument.current = props.document;
    });

    function send(method: string, value?: unknown) {
      frame.current?.contentWindow?.postMessage({ channel, token, method, value }, window.location.origin);
    }

    const synchronize = useCallback((canvas: CozeWorkflowCanvas) => {
      frame.current?.contentWindow?.postMessage({
        channel, token, method: 'sync', value: { revision: ++frameRevision.current, canvas }
      }, window.location.origin);
    }, [token]);

    function requestCanvas(method: 'flush' | 'add-edge', edge?: CozeWorkflowEdge) {
      if (pending.current) return Promise.reject(new Error('画布正在处理另一项操作，请稍后重试。'));
      return new Promise<void>((resolve, reject) => {
        const id = createChannelToken();
        const timeout = window.setTimeout(() => {
          pending.current = undefined;
          reject(new Error('编辑器未返回当前画布，请重试。'));
        }, 8000);
        pending.current = { id, method, resolve, reject, timeout };
        send(method, method === 'flush' ? id : { id, edge });
      });
    }

    async function addEdge(candidate: WorkflowConnectionCandidate) {
      if (!ready) throw new Error('请等待工作流画布加载完成。');
      await requestCanvas('flush');
      if (!latest.current.editable || latest.current.locked) throw new Error('当前画布不可编辑。');
      const validation = validateWorkflowConnection(currentDocument.current, candidate);
      if (!validation.valid) throw new Error(validation.message);
      await requestCanvas('add-edge', {
        sourceNodeID: cozeWorkflowNodeId(candidate.sourceNodeKey), sourcePortID: candidate.sourcePort,
        targetNodeID: cozeWorkflowNodeId(candidate.targetNodeKey), targetPortID: candidate.targetPort
      });
      const identity = cozeWorkflowEdgeIdentity(candidate);
      return currentDocument.current.edges.some(edge => cozeWorkflowEdgeIdentity(edge) === identity);
    }

    useImperativeHandle(ref, () => ({
      openConnectionEditor() {
        if (props.editable && !props.locked) setConnectionOpen(true);
      },
      removeEdge(edgeKey) {
        if (!ready || !props.editable || props.locked) return;
        const identity = nativePropertyIdentity(currentDocument.current, { type: 'edge', edgeKey });
        if (identity) send('remove-edge', identity);
      },
      flush: () => {
        if (!props.editable || !ready) return Promise.resolve();
        return requestCanvas('flush');
      }
    }));

    useLayoutEffect(() => {
      setReady(false);
      setStartupError(false);
      setMessageError(undefined);
      frameDocument.current = undefined;
      frameRevision.current = 0;
      history.current = { nodes: new Map(), edges: new Map() };
      const timeout = window.setTimeout(() => setStartupError(true), 20_000);
      let active = true;
      let pendingDecision: Promise<void> | undefined;
      let dismissDecision: (() => void) | undefined;

      async function receive(event: MessageEvent) {
        const target = frame.current?.contentWindow;
        if (!target || event.source !== target || event.origin !== window.location.origin) return;
        const data = event.data;
        if (!isRecord(data) || data.channel !== channel || data.token !== token
          || typeof data.requestId !== 'string' || typeof data.method !== 'string') return;

        try {
          const value = await handle(data.method, data.value);
          if (active && frame.current?.contentWindow === target) {
            target.postMessage({ channel, token, requestId: data.requestId, ok: true, value }, event.origin);
          }
        } catch (error) {
          if (!active || frame.current?.contentWindow !== target) return;
          const detail = error instanceof Error ? error.message : '无法更新工作流画布。';
          setMessageError(detail);
          target.postMessage({ channel, token, requestId: data.requestId, ok: false, error: detail }, event.origin);
          if (data.method === 'canvas') {
            synchronize(projectCanvas(currentDocument.current, latest.current.runtimeOverlay));
          }
        }
      }

      function handle(method: string, value: unknown): unknown {
        const document = currentDocument.current;
        const { editable, locked, onChange, onSelectionChange, onTrial, runtimeOverlay, unavailableNodeTypes } = latest.current;
        switch (method) {
          case 'initialize': {
            // The editor tries to focus its playground on mount, even when the
            // user is already interacting with a host dialog or history picker.
            const body = frame.current?.contentDocument?.body;
            if (body) body.inert = true;
            return { templates: projectCatalog(latest.current) };
          }
          case 'load':
            frameDocument.current = document;
            return {
              code: 0,
              data: {
                workflow: {
                  workflow_id: token, name: document.flowName,
                  schema_json: JSON.stringify(projectCanvas(document, runtimeOverlay)), flow_mode: 0
                },
                vcs_data: { type: editable ? 1 : 3 }, db_data: {}, operation_info: {}
              }
            };
          case 'ready': {
            const owner = frame.current?.contentDocument;
            if (owner?.body) owner.body.inert = false;
            setFrameOwner(owner ?? undefined);
            window.clearTimeout(timeout);
            setStartupError(false);
            setReady(true);
            return;
          }
          case 'canvas': {
            if (!editable || locked || !onChange) return;
            if (pendingDecision) return pendingDecision;
            if (!isRecord(value) || !isCozeCanvas(value.canvas) || typeof value.revision !== 'number') {
              throw new Error('编辑器返回的画布格式无效。');
            }
            if (value.revision !== frameRevision.current) return;
            const canvas = value.canvas;
            const knownNodes = new Set(document.nodes.map(node => node.nodeKey));
            const next = applyCozeWorkflowCanvas(document, canvas, history.current);
            for (const node of next.nodes) {
              if (!knownNodes.has(node.nodeKey) && !history.current.nodes.has(node.nodeKey)
                && (getWorkflowNodeDefinition(node.nodeType).availability !== 'available' || unavailableNodeTypes?.[node.nodeType])) {
                throw new Error(unavailableNodeTypes?.[node.nodeType] ?? '当前环境暂未开放此节点。');
              }
            }
            if (JSON.stringify(next) === JSON.stringify(document)) return;
            const commit = () => {
              for (const node of document.nodes) history.current.nodes.set(node.nodeKey, node);
              for (const edge of document.edges) history.current.edges.set(cozeWorkflowEdgeIdentity(edge), edge);
              currentDocument.current = next;
              frameDocument.current = next;
              flushSync(() => onChange(next));
              const projection = projectCanvas(next, latest.current.runtimeOverlay);
              if (projection.edges.length !== canvas.edges.length) synchronize(projection);
              setMessageError(undefined);
            };
            if (!hasNewParallelConnection(document, next, history.current)) {
              commit();
              return;
            }
            pendingDecision = new Promise<boolean>(resolve => {
              const dialog = modalRef.current.confirm({
                title: '确认并行连接',
                content: '此端口已有一条连线。确认后，流程将同时执行该端口的多个分支。',
                okText: '确认并行连接',
                ...confirmCancelProps('取消连接'),
                onOk: () => { resolve(true); },
                onCancel: () => { resolve(false); }
              });
              dismissDecision = () => { dialog.destroy(); resolve(false); };
            }).then(confirmed => {
              if (!active) return;
              if (confirmed && latest.current.editable && !latest.current.locked && currentDocument.current === document) {
                commit();
              } else {
                synchronize(projectCanvas(currentDocument.current, latest.current.runtimeOverlay));
              }
            }).finally(() => {
              pendingDecision = undefined;
              dismissDecision = undefined;
            });
            return pendingDecision;
          }
          case 'selection': {
            const selection = readSelection(document, value);
            if (!selection) return false;
            onSelectionChange?.(selection);
            return true;
          }
          case 'continuation': {
            const type = typeof value === 'string' && workflowTypeForCozeNode(value);
            if (!editable || locked || !type || unavailableNodeTypes?.[type] || dismissDecision) return;
            const ports = defaultPortsForWorkflowNodeType(type).filter(port => port.direction === 'output');
            if (ports.length < 2) return ports[0]?.portKey;
            return new Promise<string | undefined>(resolve => {
              let selected: string | undefined;
              const finish = (port?: string) => {
                dismissDecision = undefined;
                resolve(port);
              };
              const dialog = modalRef.current.confirm({
                title: '选择后续分支',
                content: (
                  <Radio.Group
                    aria-label="连接原后续节点的输出分支"
                    options={ports.map(port => ({ value: port.portKey, label: port.label }))}
                    onChange={event => {
                      selected = event.target.value as string;
                      dialog.update({ okButtonProps: { disabled: false } });
                    }}
                  />
                ),
                okText: '确认插入',
                ...confirmCancelProps('取消插入'),
                okButtonProps: { disabled: true },
                onOk: () => { finish(selected); },
                onCancel: () => { finish(); }
              });
              dismissDecision = () => { dialog.destroy(); finish(); };
            });
          }
          case 'trial':
            if (editable && !locked) {
              if (isRecord(value) && typeof value.nodeKey === 'string') {
                const nodeKey = cozeWorkflowNodeKey(value.nodeKey);
                if (!document.nodes.some(node => node.nodeKey === nodeKey)) return;
                onSelectionChange?.({ type: 'node', nodeKey });
              }
              onTrial?.(lastCanvasButton.current);
              lastCanvasButton.current = null;
            }
            return;
          case 'adding-edge': {
            const request = pending.current;
            if (!isRecord(value) || request?.method !== 'add-edge' || value.id !== request.id) {
              throw new Error('添加连线的请求已失效。');
            }
            // The canvas may need to wait for an explicit parallel-connection decision.
            window.clearTimeout(request.timeout);
            return;
          }
          case 'flushed': {
            const request = pending.current;
            if (!isRecord(value) || !request || value.id !== request.id) return;
            window.clearTimeout(request.timeout);
            pending.current = undefined;
            if (typeof value.error === 'string') request.reject(new Error(value.error));
            else request.resolve();
            return;
          }
          case 'error':
            setMessageError(typeof value === 'string' ? value : '编辑器操作失败。');
            return;
          default:
            throw new Error('编辑器请求了未知操作。');
        }
      }

      window.addEventListener('message', receive);
      return () => {
        active = false;
        dismissDecision?.();
        window.clearTimeout(timeout);
        window.removeEventListener('message', receive);
        if (pending.current) {
          window.clearTimeout(pending.current.timeout);
          pending.current.reject(new Error('工作流画布已关闭。'));
          pending.current = undefined;
        }
      };
    }, [synchronize, token]);

    useLayoutEffect(() => {
      if (!frameOwner) return;
      function opened(event: Event) {
        const element = (event as CustomEvent<HTMLElement>).detail;
        if (element?.ownerDocument === frameOwner) setSlot(element);
      }
      function closed(event: Event) {
        setSlot(previous => previous === (event as CustomEvent<HTMLElement>).detail ? undefined : previous);
      }
      // Both trial buttons blur before the asynchronous canvas message reaches the host.
      // Capture clicks (including keyboard activation) before the node toolbar stops propagation.
      const view = frameOwner.defaultView;
      function rememberButton(event: MouseEvent) {
        lastCanvasButton.current = view && event.target instanceof view.Element ? event.target.closest('button') : null;
      }
      frameOwner.addEventListener('click', rememberButton, true);
      setSlot(frameOwner.getElementById('saasforge-workflow-properties') ?? undefined);
      frameOwner.addEventListener('saasforge:properties-slot', opened);
      frameOwner.addEventListener('saasforge:properties-slot-closed', closed);
      return () => {
        lastCanvasButton.current = null;
        frameOwner.removeEventListener('click', rememberButton, true);
        frameOwner.removeEventListener('saasforge:properties-slot', opened);
        frameOwner.removeEventListener('saasforge:properties-slot-closed', closed);
      };
    }, [frameOwner]);

    const lastOverlay = useRef<WorkflowRuntimeOverlayModel>();
    useEffect(() => {
      if (!ready) return;
      const next = projectCanvas(props.document, props.runtimeOverlay);
      const previous = frameDocument.current && projectCanvas(frameDocument.current, lastOverlay.current);
      if (JSON.stringify(next) !== JSON.stringify(previous)) {
        synchronize(next);
      }
      frameDocument.current = props.document;
      lastOverlay.current = props.runtimeOverlay;
    }, [props.document, props.runtimeOverlay, ready, synchronize]);

    const palette = JSON.stringify(projectCatalog(props));
    useEffect(() => {
      if (ready) frame.current?.contentWindow?.postMessage({
        channel, token, method: 'catalog', value: JSON.parse(palette)
      }, window.location.origin);
    }, [palette, ready, token]);

    useEffect(() => {
      if (!ready || !props.focusRequest) return;
      const selection = props.focusRequest.selection;
      const edge = selection.type === 'edge' && currentDocument.current.edges.find(item => item.edgeKey === selection.edgeKey);
      const value = selection.type === 'node' ? { ...selection, nodeKey: cozeWorkflowNodeId(selection.nodeKey), field: Boolean(props.focusRequest.field) }
        : edge ? { ...edge, sourceNodeKey: cozeWorkflowNodeId(edge.sourceNodeKey), targetNodeKey: cozeWorkflowNodeId(edge.targetNodeKey) }
          : undefined;
      if (value) frame.current?.contentWindow?.postMessage({ channel, token, method: 'focus', value }, window.location.origin);
    }, [props.focusRequest, ready, token]);

    const parameters = new URLSearchParams({
      token,
      workflowId: token,
      readonly: props.editable ? '0' : '1',
      properties: props.inspectProperties ? '1' : '0'
    });
    const properties = props.properties;
    const propertyIdentity = properties && nativePropertyIdentity(props.document, properties.selection);
    const propertyFocus = properties?.focus === appliedPropertyFocus.current ? undefined : properties?.focus;
    return (
      <div className="coze-workflow-designer" data-testid="coze-workflow-designer" aria-busy={!ready}>
        <iframe key={token} ref={frame} title="Coze Studio 工作流画布" tabIndex={props.locked ? -1 : undefined}
          style={props.locked ? { pointerEvents: 'none' } : undefined} src={`/coze-workflow/index.html#${parameters}`} />
        {slot && slot.ownerDocument === frameOwner && properties && slot.dataset.saasforgeSelection === propertyIdentity ? (
          <CozeWorkflowProperties key={propertyIdentity} slot={slot} focus={propertyFocus} onFocusApplied={recordPropertyFocus}>
            {properties.content}
          </CozeWorkflowProperties>
        ) : null}
        {!ready && !startupError ? <div className="coze-workflow-designer__loading"><Spin tip="正在加载工作流画布"><div /></Spin></div> : null}
        {startupError ? <Alert className="coze-workflow-designer__message" type="error" showIcon message="工作流画布加载失败"
          action={<Button size="small" onClick={() => setAttempt(value => value + 1)}>重试</Button>} /> : null}
        {messageError && !startupError ? <Alert className="coze-workflow-designer__message" type="warning" showIcon message={messageError}
          closable onClose={() => setMessageError(undefined)} /> : null}
        {connectionOpen && props.editable && !props.locked ? <WorkflowConnectionDialog
          document={props.document}
          onConnect={addEdge}
          onClose={() => setConnectionOpen(false)}
        /> : null}
      </div>
    );
  }
);

function nativePropertyIdentity(document: WorkflowDesignerDocument, selection: Exclude<WorkflowDesignerSelection, { type: 'none' }>) {
  if (selection.type === 'node') return JSON.stringify(['node', cozeWorkflowNodeId(selection.nodeKey)]);
  const edge = document.edges.find(item => item.edgeKey === selection.edgeKey);
  return edge && JSON.stringify(['edge', cozeWorkflowNodeId(edge.sourceNodeKey), edge.sourcePort, cozeWorkflowNodeId(edge.targetNodeKey)]);
}

function hasNewParallelConnection(
  before: WorkflowDesignerDocument,
  after: WorkflowDesignerDocument,
  history: CozeWorkflowHistory
) {
  const previous = new Set(before.edges.map(cozeWorkflowEdgeIdentity));
  const retained = new Set(after.edges.map(cozeWorkflowEdgeIdentity));
  return after.edges.some(edge => {
    const key = cozeWorkflowEdgeIdentity(edge);
    return !previous.has(key) && !history.edges.has(key) && before.edges.some(other =>
      other.sourceNodeKey === edge.sourceNodeKey && other.sourcePort === edge.sourcePort
      && retained.has(cozeWorkflowEdgeIdentity(other)));
  });
}

function projectCatalog({ document, editable, unavailableNodeTypes }: Props) {
  return cozeWorkflowNodeTemplates(document).map(item => {
    const type = item.nodeType;
    const definition = getWorkflowNodeDefinition(type);
    return {
      ...item.data,
      type: item.type,
      title: definition.label,
      description: definition.description,
      color: definition.color,
      category: categoryLabels[definition.category],
      enabled: editable && type !== 'START'
        && definition.availability === 'available' && !unavailableNodeTypes?.[type]
    };
  });
}

function projectCanvas(document: WorkflowDesignerDocument, overlay?: WorkflowRuntimeOverlayModel): CozeWorkflowCanvas {
  const canvas = toCozeWorkflowCanvas(document);
  if (!overlay) return canvas;
  const states = [
    { keys: overlay.completedNodeKeys, label: '已完成', tone: 'success' },
    { keys: overlay.warningNodeKeys, label: '待重试或已处理异常', tone: 'warning' },
    { keys: overlay.activeNodeKeys, label: '正在执行', tone: 'active' },
    { keys: overlay.waitingNodeKeys, label: '等待处理', tone: 'waiting' },
    { keys: overlay.failedNodeKeys, label: '执行异常', tone: 'error' }
  ];
  const statuses = new Map(states.flatMap(({ keys, label, tone }) => keys.map(key => [key, { label, tone }] as const)));
  return {
    ...canvas,
    nodes: canvas.nodes.map(node => ({ ...node, data: { ...node.data, saasforgeStatus: statuses.get(cozeWorkflowNodeKey(node.id)) } }))
  };
}

function readSelection(document: WorkflowDesignerDocument, value: unknown): WorkflowDesignerSelection | undefined {
  if (isRecord(value)) {
    if (value.type === 'none') return { type: 'none' };
    if (value.type === 'node' && typeof value.nodeKey === 'string') {
      const nodeKey = cozeWorkflowNodeKey(value.nodeKey);
      if (document.nodes.some(node => node.nodeKey === nodeKey)) return { type: 'node', nodeKey };
    }
    if (value.type === 'edge' && typeof value.sourceNodeKey === 'string' && typeof value.targetNodeKey === 'string') {
      const source = cozeWorkflowNodeKey(value.sourceNodeKey);
      const target = cozeWorkflowNodeKey(value.targetNodeKey);
      const edge = document.edges.find(item => item.sourceNodeKey === source
        && item.sourcePort === value.sourcePort && item.targetNodeKey === target);
      if (edge) return { type: 'edge', edgeKey: edge.edgeKey };
    }
  }
  return undefined;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === 'object' && !Array.isArray(value);
}

function isCozeCanvas(value: unknown): value is CozeWorkflowCanvas {
  return isRecord(value) && Array.isArray(value.nodes) && Array.isArray(value.edges)
    && value.nodes.every(isRecord) && value.edges.every(isRecord);
}

function createChannelToken() {
  const bytes = window.crypto.getRandomValues(new Uint8Array(16));
  return Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('');
}
