import { cleanup, render, fireEvent } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { createRef } from 'react';
import {
  FileParseFlowCanvas,
  type FileParseFlowCanvasHandle
} from './FileParseFlowCanvas';
import {
  createFlowEditorKeys,
  createFlowNode,
  replaceEditorFlowNode
} from './fileParseToolFlowModel';
import { projectFileParseFlow } from './fileParseFlowCanvasModel';
const state = vi.hoisted(() => ({
  renderCard: undefined as
    | undefined
    | ((cell: { getData: () => unknown }) => HTMLElement),
  graphs: [] as Array<{
    cells: Map<string, MockCell>;
    options: unknown;
    zoomToFit: ReturnType<typeof vi.fn>;
    dispose: ReturnType<typeof vi.fn>;
  }>
}));
type MockCell = {
  id: string;
  node: boolean;
  data: unknown;
  labels: unknown;
  attr: ReturnType<typeof vi.fn>;
  position: ReturnType<typeof vi.fn>;
  size: ReturnType<typeof vi.fn>;
  isNode: () => boolean;
  isEdge: () => boolean;
  setData: (data: unknown) => void;
  remove: () => void;
  setLabels: (value: unknown) => void;
};
vi.mock('@antv/x6', () => ({
  Shape: {
    HTML: {
      register(config: {
        html: (cell: { getData: () => unknown }) => HTMLElement;
      }) {
        state.renderCard = config.html;
      }
    }
  },
  Graph: class {
    static registerNode() {}
    cells = new Map<string, MockCell>();
    zoomToFit = vi.fn();
    dispose = vi.fn();
    constructor(public options: unknown) {
      state.graphs.push(this);
    }
    on() {}
    resize(width: number) {
      (this.options as { container: HTMLElement }).container.style.width =
        `${width}px`;
    }
    zoom() {
      return 1;
    }
    centerCell() {}
    getCells() {
      return [...this.cells.values()];
    }
    getCellById(id: string) {
      return this.cells.get(id);
    }
    addNode(value: { id: string; data: unknown }) {
      return this.add(value, true);
    }
    addEdge(value: { id: string; data: unknown; labels: unknown }) {
      return this.add(value, false);
    }
    add(value: { id: string; data: unknown; labels?: unknown }, node: boolean) {
      const cell: MockCell = {
        id: value.id,
        node,
        data: value.data,
        labels: value.labels,
        attr: vi.fn(),
        position: vi.fn(),
        size: vi.fn(),
        isNode: () => node,
        isEdge: () => !node,
        setData(data) {
          cell.data = data;
        },
        remove: () => this.cells.delete(value.id),
        setLabels(labels) {
          cell.labels = labels;
        }
      };
      this.cells.set(value.id, cell);
      return cell;
    }
  }
}));
const width = Object.getOwnPropertyDescriptor(
    HTMLElement.prototype,
    'clientWidth'
  ),
  height = Object.getOwnPropertyDescriptor(
    HTMLElement.prototype,
    'clientHeight'
  );
afterEach(() => {
  cleanup();
  state.graphs.length = 0;
  if (width) Object.defineProperty(HTMLElement.prototype, 'clientWidth', width);
  else
    delete (HTMLElement.prototype as unknown as Record<string, unknown>)
      .clientWidth;
  if (height)
    Object.defineProperty(HTMLElement.prototype, 'clientHeight', height);
  else
    delete (HTMLElement.prototype as unknown as Record<string, unknown>)
      .clientHeight;
});
function viewport() {
  Object.defineProperty(HTMLElement.prototype, 'clientWidth', {
    configurable: true,
    get: () => 640
  });
  Object.defineProperty(HTMLElement.prototype, 'clientHeight', {
    configurable: true,
    get: () => 480
  });
}
it('keeps the same graph, viewport and manual positions through selection, ID edits and readonly transitions', () => {
  viewport();
  const body = createFlowNode('SEQUENCE', 'root'),
    value = { schemaVersion: 'file-parse-tool-flow/v1' as const, body },
    keys = createFlowEditorKeys(),
    key = keys.get(body);
  const ref = createRef<FileParseFlowCanvasHandle>(),
    props = {
      projection: projectFileParseFlow(value, keys),
      selected: key,
      onSelect: vi.fn(),
      onAdd: vi.fn()
    };
  const view = render(<FileParseFlowCanvas ref={ref} {...props} />),
    graph = state.graphs[0]!;
  graph.cells.forEach((cell) => cell.position.mockClear());
  graph.zoomToFit.mockClear();
  const renamed = replaceEditorFlowNode(
    value,
    key,
    { ...body, id: 'renamed' },
    keys
  );
  view.rerender(
    <FileParseFlowCanvas
      {...props}
      projection={projectFileParseFlow(renamed, keys)}
      selected="none"
      disabled
    />
  );
  expect(state.graphs).toHaveLength(1);
  expect(graph.zoomToFit).not.toHaveBeenCalled();
  expect(graph.dispose).not.toHaveBeenCalled();
  expect(
    [...graph.cells.values()]
      .filter((cell) => cell.node)
      .every((cell) => !cell.position.mock.calls.length)
  ).toBe(true);
  expect(graph.cells.get(key)?.data).toMatchObject({
    detail: 'renamed',
    editable: false
  });
});
it('refreshes existing branch labels without rebuilding the graph', () => {
  viewport();
  const body = createFlowNode('PARALLEL', 'root');
  if (body.type !== 'PARALLEL') throw Error('fixture');
  const value = { schemaVersion: 'file-parse-tool-flow/v1' as const, body },
    keys = createFlowEditorKeys(),
    key = keys.get(body),
    props = { selected: key, onSelect: vi.fn(), onAdd: vi.fn() };
  const view = render(
    <FileParseFlowCanvas
      {...props}
      projection={projectFileParseFlow(value, keys)}
    />
  );
  const next = replaceEditorFlowNode(
    value,
    key,
    {
      ...body,
      branches: body.branches.map((branch) => ({ ...branch, code: 'renamed' }))
    },
    keys
  );
  view.rerender(
    <FileParseFlowCanvas
      {...props}
      projection={projectFileParseFlow(next, keys)}
    />
  );
  expect(
    JSON.stringify(
      [...state.graphs[0]!.cells.values()]
        .filter((cell) => !cell.node)
        .map((cell) => cell.labels)
    )
  ).toContain('分支 · renamed');
  expect(state.graphs).toHaveLength(1);
});

it('automatically fits the responsive viewport on a size change but leaves the same size alone', () => {
  let availableWidth = 640;
  Object.defineProperty(HTMLElement.prototype, 'clientWidth', {
    configurable: true,
    get() {
      return this.classList.contains('file-parse-flow-canvas') &&
        this.style.width
        ? Number.parseInt(this.style.width, 10)
        : availableWidth;
    }
  });
  Object.defineProperty(HTMLElement.prototype, 'clientHeight', {
    configurable: true,
    get: () => 480
  });
  const body = createFlowNode('SEQUENCE', 'root'),
    keys = createFlowEditorKeys(),
    ref = createRef<FileParseFlowCanvasHandle>();
  const view = render(
    <FileParseFlowCanvas
      ref={ref}
      projection={projectFileParseFlow(
        { schemaVersion: 'file-parse-tool-flow/v1', body },
        keys
      )}
      selected={keys.get(body)}
      onSelect={vi.fn()}
      onAdd={vi.fn()}
    />
  );
  const graph = state.graphs[0]!;
  graph.zoomToFit.mockClear();
  window.dispatchEvent(new Event('resize'));
  expect(graph.zoomToFit).not.toHaveBeenCalled();
  availableWidth = 320;
  window.dispatchEvent(new Event('resize'));
  expect(graph.zoomToFit).toHaveBeenCalledTimes(1);
  expect(
    (view.container.querySelector('.file-parse-flow-canvas') as HTMLElement)
      .style.width
  ).toBe('320px');
});

it('isolates a card plus from graph selection and still supports its native click', () => {
  viewport();
  const body = createFlowNode('SEQUENCE', 'root'),
    keys = createFlowEditorKeys(),
    onAdd = vi.fn();
  const view = render(
    <FileParseFlowCanvas
      projection={projectFileParseFlow(
        { schemaVersion: 'file-parse-tool-flow/v1', body },
        keys
      )}
      selected={keys.get(body)}
      onSelect={vi.fn()}
      onAdd={onAdd}
    />
  );
  const cell = state.graphs[0]!.cells.get(keys.get(body))!;
  const card = state.renderCard!({ getData: () => cell.data });
  view.container.appendChild(card);
  const button = card.querySelector('.file-parse-flow-card__add')!,
    graphStart = vi.fn();
  card.addEventListener('mousedown', graphStart);
  card.addEventListener('touchstart', graphStart);
  fireEvent.mouseDown(button);
  fireEvent.touchStart(button);
  expect(graphStart).not.toHaveBeenCalled();
  fireEvent.click(button);
  expect(onAdd).toHaveBeenCalledWith(
    keys.get(body),
    'inside',
    expect.objectContaining({ trigger: button })
  );
});

it('exposes compact scope configuration and inside insertion while readonly scopes remain inspectable', () => {
  viewport();
  const body = createFlowNode('SEQUENCE', 'extract'),
    keys = createFlowEditorKeys(),
    onSelect = vi.fn(),
    onAdd = vi.fn();
  if (body.type !== 'SEQUENCE') throw Error('fixture');
  const first = createFlowNode('TOOL', 'read');
  body.steps = [first];
  const props = {
    projection: projectFileParseFlow(
      { schemaVersion: 'file-parse-tool-flow/v1' as const, body },
      keys
    ),
    selected: keys.get(body),
    onSelect,
    onAdd
  };
  const view = render(<FileParseFlowCanvas {...props} />);
  const card = state.renderCard!({
    getData: () => state.graphs[0]!.cells.get(keys.get(body))!.data
  });
  expect(card).toHaveClass('file-parse-flow-card--scope');
  expect(card).toHaveTextContent('流程步骤');
  expect(card).toHaveTextContent('默认顺序');
  const configure = card.querySelector(
    'button[aria-label="配置 流程步骤 extract"]'
  )!;
  expect(configure).not.toBeNull();
  fireEvent.click(configure);
  expect(onSelect).toHaveBeenCalledWith(keys.get(body));
  fireEvent.click(card.querySelector('.file-parse-flow-card__add')!);
  expect(onAdd).toHaveBeenCalledWith(
    keys.get(body),
    'inside',
    expect.anything()
  );
  const add = card.querySelector('.file-parse-flow-card__add')!;
  fireEvent.keyDown(add, { key: 'Enter', shiftKey: true });
  expect(onAdd).toHaveBeenLastCalledWith(
    keys.get(first),
    'before',
    expect.objectContaining({ trigger: add })
  );
  const edge = state.graphs[0]!.cells.get(props.projection.edges[0]!.key)!;
  view.rerender(<FileParseFlowCanvas {...props} disabled />);
  expect(edge.attr).toHaveBeenLastCalledWith('wrap/cursor', 'default');
  expect(view.queryByText(/双击顺序连线/)).toBeNull();
  const readonly = state.renderCard!({
    getData: () => state.graphs[0]!.cells.get(keys.get(body))!.data
  });
  expect(readonly.querySelector('.file-parse-flow-card__add')).toBeNull();
  fireEvent.click(
    readonly.querySelector('button[aria-label="配置 流程步骤 extract"]')!
  );
  expect(onSelect).toHaveBeenCalledTimes(2);
});

it('resizes an existing compact scope when its node type changes', () => {
  viewport();
  const body = createFlowNode('SEQUENCE', 'root'),
    keys = createFlowEditorKeys(),
    key = keys.get(body);
  const props = { selected: key, onSelect: vi.fn(), onAdd: vi.fn() };
  const value = { schemaVersion: 'file-parse-tool-flow/v1' as const, body };
  const view = render(
    <FileParseFlowCanvas
      {...props}
      projection={projectFileParseFlow(value, keys)}
    />
  );
  const cell = state.graphs[0]!.cells.get(key)!;
  cell.size.mockClear();
  const next = replaceEditorFlowNode(
    value,
    key,
    createFlowNode('TOOL', 'root'),
    keys
  );
  view.rerender(
    <FileParseFlowCanvas
      {...props}
      projection={projectFileParseFlow(next, keys)}
    />
  );
  expect(state.graphs).toHaveLength(1);
  expect(cell.size).toHaveBeenCalledWith(206, 76);
});
