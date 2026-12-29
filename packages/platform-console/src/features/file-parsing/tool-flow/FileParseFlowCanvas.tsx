import { Graph, Shape, type Cell, type Edge } from '@antv/x6';
import { Button, Tooltip } from 'antd';
import {
  forwardRef,
  useEffect,
  useImperativeHandle,
  useRef,
  useState
} from 'react';
import {
  flowNodePresentation,
  type FlowCanvasNode,
  type FlowCanvasProjection
} from './fileParseFlowCanvasModel';
import '@antv/x6/dist/index.css';

const zoomRange = { minScale: 0.25, maxScale: 2 };

export type FlowAddAnchor = { x: number; y: number; trigger?: HTMLElement };

type CardData = FlowCanvasNode & {
  selected: boolean;
  editable: boolean;
  onAdd: (anchor: FlowAddAnchor) => void;
  shortcut?: {
    placement: 'before' | 'after';
    open: (anchor: FlowAddAnchor) => void;
  };
  onSelect: () => void;
};
let registered = false;
function renderCard(cell: Cell) {
  const data = cell.getData<CardData>(),
    presentation = flowNodePresentation[data.type];
  const card = document.createElement('div');
  card.className = `file-parse-flow-card${data.synthetic ? ' file-parse-flow-card--join' : ''}${data.sequenceScope ? ' file-parse-flow-card--scope' : ''}${data.selected ? ' is-selected' : ''}`;
  card.style.setProperty('--flow-node-color', presentation.color);
  card.style.width = `${data.width}px`;
  card.style.height = `${data.height}px`;
  card.style.paddingRight = '24px';
  const configure = document.createElement('button');
  configure.type = 'button';
  configure.setAttribute('aria-label', `配置 ${data.label} ${data.detail}`);
  configure.title = `${data.detail} · ${data.label}`;
  configure.addEventListener('click', (event) => {
    // X6 handles pointer clicks on draggable cards, including its drag threshold.
    if (!data.sequenceScope && event.detail !== 0) return;
    event.stopPropagation();
    data.onSelect();
  });
  if (data.sequenceScope) {
    configure.className = 'file-parse-flow-card__configure';
    configure.textContent = data.label;
    configure.title = `${data.detail} · 配置步骤与输出`;
    for (const type of ['pointerdown', 'mousedown', 'touchstart']) {
      configure.addEventListener(type, (event) => event.stopPropagation());
    }
    const order = document.createElement('small');
    order.className = 'file-parse-flow-card__order';
    order.textContent = '默认顺序';
    card.append(configure, order);
  } else {
    const icon = document.createElement('span');
    icon.className = 'file-parse-flow-card__icon';
    icon.textContent = presentation.icon;
    configure.className = 'file-parse-flow-card__copy';
    const title = document.createElement('strong');
    title.textContent = data.label;
    const detail = document.createElement('small');
    detail.textContent = data.detail;
    configure.append(title, detail);
    card.append(icon, configure);
  }
  if (data.editable) {
    const add = document.createElement('button');
    add.type = 'button';
    add.textContent = '+';
    add.className = 'file-parse-flow-card__add';
    const location = data.synthetic ? `${data.detail} 的${data.label}` : data.detail;
    add.setAttribute('aria-label', `在 ${location} 添加节点`);
    add.title = data.type === 'TOOL' ? '添加后续步骤' : '添加内部步骤';
    for (const type of ['pointerdown', 'mousedown', 'touchstart']) {
      add.addEventListener(type, (event) => event.stopPropagation());
    }
    const anchor = () => {
      const bounds = add.getBoundingClientRect();
      return { x: bounds.right + 8, y: bounds.top, trigger: add };
    };
    add.addEventListener('click', (event) => {
      event.stopPropagation();
      data.onAdd(anchor());
    });
    const { shortcut } = data;
    if (shortcut) {
      add.title += shortcut.placement === 'before'
        ? ' · Shift + 回车在第一步之前插入'
        : ' · Shift + 回车在此步骤之后插入';
      add.setAttribute('aria-keyshortcuts', 'Shift+Enter');
      add.addEventListener('keydown', (event) => {
        if (event.key !== 'Enter' || !event.shiftKey) return;
        event.preventDefault();
        event.stopPropagation();
        if (!event.repeat) shortcut.open(anchor());
      });
    }
    card.append(add);
  }
  return card;
}
export type FileParseFlowCanvasHandle = {
  fit: () => void;
  layout: () => void;
  focus: (key: string) => void;
};
export const FileParseFlowCanvas = forwardRef<
  FileParseFlowCanvasHandle,
  {
    projection: FlowCanvasProjection;
    selected: string;
    disabled?: boolean;
    onSelect: (key: string) => void;
    onAdd: (
      key: string,
      placement: 'inside' | 'before' | 'after',
      anchor?: FlowAddAnchor
    ) => void;
  }
>(function FileParseFlowCanvas(
  { projection, selected, disabled, onSelect, onAdd },
  ref
) {
  const shell = useRef<HTMLDivElement>(null);
  const container = useRef<HTMLDivElement>(null),
    graph = useRef<Graph>();
  const [scale, setScale] = useState(100);
  const latest = useRef({ projection, selected, disabled, onSelect, onAdd });
  latest.current = { projection, selected, disabled, onSelect, onAdd };
  const layoutSignature = useRef('');
  const viewport = useRef<{ width: number; height: number }>();
  const followLayout = useRef(true);
  const fit = () => {
    const canvas = graph.current,
      host = shell.current;
    if (!canvas || !host || host.clientWidth === 0 || host.clientHeight === 0)
      return;
    viewport.current = { width: host.clientWidth, height: host.clientHeight };
    canvas.resize(host.clientWidth, host.clientHeight);
    canvas.zoomToFit({ padding: 20, minScale: zoomRange.minScale, maxScale: 1 });
    setScale(Math.round(canvas.zoom() * 100));
    followLayout.current = true;
  };
  function applyLayout() {
    latest.current.projection.nodes.forEach((node) => {
      const cell = graph.current?.getCellById(node.key);
      if (cell?.isNode()) cell.position(node.x + 48, node.y + 32);
    });
  }
  useImperativeHandle(ref, () => ({
    fit,
    layout: () => {
      applyLayout();
      fit();
    },
    focus: (key) => {
      const cell = graph.current?.getCellById(key);
      if (cell && shell.current?.clientWidth) graph.current?.centerCell(cell);
    }
  }));
  useEffect(() => {
    if (!container.current) return;
    if (!registered) {
      Shape.HTML.register({
        shape: 'file-parse-flow-card',
        html: renderCard,
        effect: ['data']
      });
      registered = true;
    }
    const canvas = new Graph({
      container: container.current,
      autoResize: false,
      grid: { visible: true, size: 20 },
      background: { color: '#f8fafc' },
      panning: true,
      mousewheel: {
        enabled: true,
        modifiers: ['ctrl', 'meta'],
        ...zoomRange
      },
      interacting: () => ({
        nodeMovable: !latest.current.disabled,
        edgeMovable: false,
        magnetConnectable: false,
        edgeLabelMovable: false
      }),
      connecting: {
        allowBlank: false,
        allowLoop: false,
        allowNode: false,
        allowEdge: false
      }
    });
    graph.current = canvas;
    viewport.current = undefined;
    layoutSignature.current = '';
    canvas.on('node:click', ({ node }) =>
      latest.current.onSelect(node.getData<CardData>().ownerKey)
    );
    function openEdge(edge: Edge, point: { clientX: number; clientY: number }, action: 'click' | 'dblclick') {
      const { disabled, projection, onAdd } = latest.current;
      if (disabled) return;
      const insertion = projection.edges.find((item) => item.key === edge.id)?.insertion;
      if (!insertion) return;
      // Empty groups have a visible “添加步骤” action. Bare sequence lines require a double click.
      if (action !== (insertion.placement === 'inside' ? 'click' : 'dblclick')) return;
      const source = canvas.findViewByCell(edge.getSourceCellId());
      const trigger = source?.container.querySelector<HTMLButtonElement>('.file-parse-flow-card__add');
      onAdd(insertion.key, insertion.placement, {
        x: point.clientX + 8,
        y: point.clientY,
        trigger: trigger ?? undefined
      });
    }
    canvas.on('edge:click', ({ edge, e }) => openEdge(edge, e, 'click'));
    canvas.on('edge:dblclick', ({ edge, e }) => openEdge(edge, e, 'dblclick'));
    canvas.on('scale', () => {
      followLayout.current = false;
      setScale(Math.round(canvas.zoom() * 100));
    });
    canvas.on('translate', () => {
      followLayout.current = false;
    });
    const resize = () => {
      const host = shell.current;
      if (!host || !host.clientWidth || !host.clientHeight) return;
      const { clientWidth: width, clientHeight: height } = host;
      const previous = viewport.current;
      if (previous?.width === width && previous.height === height) return;
      if (!previous || followLayout.current) {
        if (canvas.getCells().length) fit();
        return;
      }
      // Keep the user's pan and zoom centered when the workspace changes size.
      viewport.current = { width, height };
      canvas.resize(width, height);
      canvas.translateBy((width - previous.width) / 2, (height - previous.height) / 2);
    };
    const observer =
      typeof ResizeObserver !== 'undefined'
        ? new ResizeObserver(resize)
        : undefined;
    if (shell.current) observer?.observe(shell.current);
    window.addEventListener('resize', resize);
    resize();
    return () => {
      observer?.disconnect();
      window.removeEventListener('resize', resize);
      canvas.dispose();
      graph.current = undefined;
    };
  }, []);
  useEffect(() => {
    const canvas = graph.current;
    if (!canvas) return;
    const nodeIds = new Set(projection.nodes.map((node) => node.key)),
      edgeIds = new Set(projection.edges.map((edge) => edge.key));
    canvas
      .getCells()
      .filter((cell) => !nodeIds.has(cell.id) && !edgeIds.has(cell.id))
      .forEach((cell) => cell.remove());
    const insertions = new Map(projection.edges.map(edge => [edge.source, edge.insertion]));
    for (const node of projection.nodes) {
      const insertion = insertions.get(node.key);
      const data: CardData = {
        ...node,
        selected: node.ownerKey === selected,
        editable: !disabled,
        onSelect: () => latest.current.onSelect(node.ownerKey),
        onAdd: (anchor) => latest.current.onAdd(
          node.ownerKey,
          node.synthetic || node.type !== 'TOOL' ? 'inside' : 'after',
          anchor
        ),
        shortcut: insertion && insertion.placement !== 'inside'
          ? {
              placement: insertion.placement,
              open: (anchor) => latest.current.onAdd(insertion.key, insertion.placement, anchor)
            }
          : undefined
      };
      const cell = canvas.getCellById(node.key);
      if (cell?.isNode()) {
        cell.size(node.width, node.height);
        cell.setData(data, { overwrite: true });
      } else if (!cell) {
        canvas.addNode({
          id: node.key,
          shape: 'file-parse-flow-card',
          width: node.width,
          height: node.height,
          x: node.x + 48,
          y: node.y + 32,
          data
        });
      }
    }
    for (const edge of projection.edges) {
      const cursor = edge.insertion && !disabled ? 'pointer' : 'default';
      const action = cursor === 'pointer' && edge.insertion?.placement === 'inside';
      const labels = edge.label
        ? [
            {
              attrs: {
                label: {
                  text: edge.label,
                  fontSize: 11,
                  fill: action ? '#2563eb' : '#64748b',
                  cursor,
                  pointerEvents: action ? 'all' : 'none'
                },
                body: { fill: '#f8fafc', cursor, pointerEvents: action ? 'all' : 'none' }
              }
            }
          ]
        : [];
      const existing = canvas.getCellById(edge.key);
      if (existing?.isEdge()) {
        existing.attr('wrap/cursor', cursor);
        existing.setLabels(labels);
      }
      if (!existing)
        canvas.addEdge({
          id: edge.key,
          source: edge.source,
          target: edge.target,
          router: {
            name: 'manhattan',
            args: {
              padding: projection.nodes.find((node) => node.key === edge.source)
                ?.sequenceScope
                ? 8
                : 24
            }
          },
          connector: { name: 'rounded', args: { radius: 8 } },
          attrs: {
            wrap: { cursor },
            line: {
              stroke: '#94a3b8',
              strokeWidth: 1.5,
              targetMarker: { name: 'block', width: 7, height: 6 }
            }
          },
          labels
        });
    }
    const signature = JSON.stringify([
      projection.nodes.map((node) => [node.key, node.type]),
      projection.edges.map((edge) => [edge.source, edge.target])
    ]);
    if (signature !== layoutSignature.current) {
      applyLayout();
      layoutSignature.current = signature;
      // The canvas can be hidden behind the mobile inspector until the next resize.
      viewport.current = undefined;
    }
    if (!viewport.current) fit();
  }, [projection, selected, disabled]);
  function revealControl(target: HTMLElement) {
    const host = shell.current;
    if (!host || !target.matches(':focus-visible')) return;
    const bounds = host.getBoundingClientRect();
    const rect = target.getBoundingClientRect();
    const dx = rect.left < bounds.left || rect.right > bounds.right
      ? (bounds.left + bounds.right - rect.left - rect.right) / 2
      : 0;
    const dy = rect.top < bounds.top || rect.bottom > bounds.bottom
      ? (bounds.top + bounds.bottom - rect.top - rect.bottom) / 2
      : 0;
    if (dx || dy) graph.current?.translateBy(dx, dy);
  }
  const zoomButton = (direction: '缩小' | '放大') => {
    const shrink = direction === '缩小';
    const atLimit = shrink
      ? scale <= zoomRange.minScale * 100
      : scale >= zoomRange.maxScale * 100;
    return (
      <Tooltip title={direction}>
        <Button
          aria-label={direction}
          aria-disabled={atLimit}
          className={atLimit ? 'ant-btn-disabled' : undefined}
          onClick={() => {
            if (!atLimit) graph.current?.zoom(shrink ? -0.1 : 0.1, zoomRange);
          }}
        >
          {shrink ? '−' : '＋'}
        </Button>
      </Tooltip>
    );
  };
  return (
    <div
      className="file-parse-flow-canvas-shell"
      role="region"
      aria-label="Flow 画布（可局部滚动）"
      tabIndex={0}
    >
      <div
        ref={shell}
        className="file-parse-flow-canvas-viewport"
        onFocusCapture={(event) => revealControl(event.target)}
      >
        <div ref={container} className="file-parse-flow-canvas" />
      </div>
      <div className="file-parse-flow-canvas-tools" aria-label="画布工具栏">
        {zoomButton('缩小')}
        <span aria-label="画布缩放比例">{scale}%</span>
        {zoomButton('放大')}
        <Button aria-label="适应画布" onClick={fit}>
          适应
        </Button>
        <Button
          aria-label="自动布局"
          onClick={() => {
            applyLayout();
            fit();
          }}
        >
          自动布局
        </Button>
      </div>
      <span className="file-parse-flow-canvas-help">
        拖动画布 · Ctrl/⌘ + 滚轮缩放{!disabled && ' · 双击顺序连线插入'}
      </span>
    </div>
  );
});
