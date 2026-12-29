import { Modal } from 'antd';
import userEvent from '@testing-library/user-event';
import {
  render,
  screen,
  fireEvent,
  within,
  waitFor
} from '@testing-library/react';
import { createRef } from 'react';
import { describe, expect, it, vi } from 'vitest';
import {
  FileParseToolFlowEditor,
  type FileParseToolFlowEditorHandle
} from './FileParseToolFlowEditor';
import {
  createFlowNode,
  flattenFlowNodes,
  connectFlowNode,
  defaultFlowCondition
} from './fileParseToolFlowModel';
import { serializeFileParseFlowDefinition } from '../../../shared/api/fileParsingToolFlowContract';
vi.mock('@antv/x6', () => ({
  Shape: { HTML: { register() {} } },
  Graph: class {
    static registerNode() {}
    getCells() {
      return [];
    }
    getCellById() {
      return undefined;
    }
    addNode() {
      return { setData() {}, isNode: () => true, size() {} };
    }
    addEdge() {}
    zoom() {
      return 1;
    }
    zoomToFit() {}
    centerCell() {}
    on() {}
    dispose() {}
    fromJSON() {}
    resize() {}
  }
}));
describe('six node Flow editor', () => {
  it('creates, connects, and removes nodes through the structural model without layout in transport', () => {
    const root = createFlowNode('SEQUENCE', 'root');
    const flow = {
      schemaVersion: 'file-parse-tool-flow/v1' as const,
      body: root
    };
    for (const type of [
      'TOOL',
      'SWITCH',
      'PARALLEL',
      'FOREACH',
      'FALLBACK'
    ] as const) {
      const next = createFlowNode(type, type.toLowerCase());
      if (root.type === 'SEQUENCE') root.steps.push(next);
    }
    expect(
      new Set(flattenFlowNodes(flow).map((row) => row.node.type)).size
    ).toBe(6);
    const moved = connectFlowNode(flow, 'tool', 'foreach');
    expect(
      flattenFlowNodes(moved).find((row) => row.node.id === 'tool')?.parentId
    ).toBe('foreach');
    expect(serializeFileParseFlowDefinition(moved)).not.toContain('layout');
  });
  it('allows node library insertion and keyboard deletion from the canvas', () => {
    const onChange = vi.fn();
    render(
      <FileParseToolFlowEditor
        value={{
          schemaVersion: 'file-parse-tool-flow/v1',
          body: createFlowNode('SEQUENCE', 'root')
        }}
        onChange={onChange}
      />
    );
    fireEvent.click(screen.getByRole('button', { name: '添加 TOOL 节点' }));
    expect(
      screen.getByRole('button', { name: /选择节点 tool_1/ })
    ).toBeInTheDocument();
    fireEvent.keyDown(
      screen.getByRole('region', { name: 'Flow 画布（可局部滚动）' }),
      { key: 'Delete' }
    );
    expect(
      screen.queryByRole('button', { name: /选择节点 tool_1/ })
    ).not.toBeInTheDocument();
  });
  it('edits an explicit collection bound through the keyboard-accessible inspector', () => {
    const onChange = vi.fn();
    render(
      <FileParseToolFlowEditor
        value={{
          schemaVersion: 'file-parse-tool-flow/v1',
          body: createFlowNode('FOREACH', 'pages')
        }}
        onChange={onChange}
      />
    );
    const bound = screen.getByRole('spinbutton', { name: '集合项数上限' });
    fireEvent.change(bound, { target: { value: '7' } });
    expect(
      serializeFileParseFlowDefinition(onChange.mock.lastCall?.[0])
    ).toContain('"maximumItems":7');
  });

  it('keeps an incomplete named input when switching nodes and preserves focus while renaming', () => {
    const first = createFlowNode('TOOL', 'first'),
      second = createFlowNode('TOOL', 'second');
    if (first.type === 'TOOL')
      first.inputs = {
        amount: {
          type: 'CONSTANT',
          value: { literal: '1', children: {}, entries: [] }
        }
      };
    const root = createFlowNode('SEQUENCE', 'root');
    if (root.type === 'SEQUENCE') root.steps = [first, second];
    const ref = createRef<FileParseToolFlowEditorHandle>();
    render(
      <FileParseToolFlowEditor
        ref={ref}
        value={{ schemaVersion: 'file-parse-tool-flow/v1', body: root }}
        onChange={vi.fn()}
      />
    );
    fireEvent.click(
      screen.getByRole('button', { name: '选择节点 first TOOL' })
    );
    fireEvent.change(screen.getByLabelText('Tool 输入 amount 名称'), {
      target: { value: '' }
    });
    fireEvent.click(
      screen.getByRole('button', { name: '选择节点 second TOOL' })
    );
    fireEvent.click(
      screen.getByRole('button', { name: '选择节点 first TOOL' })
    );
    expect(screen.getByLabelText('Tool 输入 amount 名称')).toHaveValue('');
    expect(() => ref.current!.validate()).toThrow();
    const id = screen.getByLabelText('节点 ID');
    id.focus();
    fireEvent.change(id, { target: { value: 'renamed' } });
    expect(screen.getByLabelText('节点 ID')).toBe(id);
    expect(id).toHaveFocus();
  });
  it('preserves incomplete forms and blocks validation instead of losing the draft', () => {
    const valid = vi.fn();
    render(
      <FileParseToolFlowEditor
        value={{
          schemaVersion: 'file-parse-tool-flow/v1',
          body: createFlowNode('TOOL', 'read')
        }}
        onChange={vi.fn()}
        onValidate={valid}
      />
    );
    fireEvent.change(screen.getByLabelText('节点 ID'), {
      target: { value: '' }
    });
    expect(screen.getByLabelText('节点 ID')).toHaveValue('');
    expect(valid).toHaveBeenLastCalledWith(false, expect.any(String));
  });
});

it('uses the selected exact Tool parameter Schema and retains an incomplete draft across nodes', async () => {
  const { authoringTool } = await import(
    './fileParseToolFlowAuthoringFixtures'
  );
  const { parseJsonSource } = await import('../../../shared/utils/jsonSource');
  const first = createFlowNode('TOOL', 'first'),
    second = createFlowNode('TOOL', 'second');
  if (first.type !== 'TOOL') throw new Error('fixture');
  first.tool = { code: 'fixture.read', version: '1' };
  first.parameters = parseJsonSource('{"amount":9007199254740993}');
  const root = createFlowNode('SEQUENCE', 'root');
  if (root.type !== 'SEQUENCE') throw new Error('fixture');
  root.steps = [first, second];
  const ref = createRef<FileParseToolFlowEditorHandle>();
  render(
    <FileParseToolFlowEditor
      ref={ref}
      value={{ schemaVersion: 'file-parse-tool-flow/v1', body: root }}
      onChange={vi.fn()}
      tools={[authoringTool]}
    />
  );
  fireEvent.click(screen.getByRole('button', { name: '选择节点 first TOOL' }));
  const amount = screen.getByLabelText('Tool 参数.amount');
  expect(amount).toHaveValue('9007199254740993');
  fireEvent.change(amount, { target: { value: '1e-' } });
  fireEvent.click(screen.getByRole('button', { name: '选择节点 second TOOL' }));
  fireEvent.click(screen.getByRole('button', { name: '选择节点 first TOOL' }));
  expect(screen.getByLabelText('Tool 参数.amount')).toHaveValue('1e-');
  expect(() => ref.current!.validate()).toThrow();
});

it('serializes Schema edits into the exact logical Flow without UI metadata', async () => {
  const { authoringTool } = await import(
    './fileParseToolFlowAuthoringFixtures'
  );
  const { parseJsonSource } = await import('../../../shared/utils/jsonSource');
  const node = createFlowNode('TOOL', 'read');
  if (node.type !== 'TOOL') throw new Error('fixture');
  node.tool = { code: 'fixture.read', version: '1' };
  node.parameters = parseJsonSource('{"amount":1}');
  node.inputs = {
    page: { type: 'CONSTANT', value: parseJsonSource('"page-1"') }
  };
  const ref = createRef<FileParseToolFlowEditorHandle>();
  render(
    <FileParseToolFlowEditor
      ref={ref}
      value={{ schemaVersion: 'file-parse-tool-flow/v1', body: node }}
      onChange={vi.fn()}
      tools={[authoringTool]}
    />
  );
  fireEvent.change(screen.getByLabelText('Tool 参数.amount'), {
    target: { value: '9007199254740993.1234567890123456789' }
  });
  const source = serializeFileParseFlowDefinition(ref.current!.validate());
  expect(source).toContain('"amount":9007199254740993.1234567890123456789');
  expect(source).not.toMatch(/inputSchema|parameterSchema|layout|draft/);
});

it('clears an unfinished optional input draft when the author explicitly deletes that input', async () => {
  const { authoringTool } = await import(
    './fileParseToolFlowAuthoringFixtures'
  );
  const { parseJsonSource } = await import('../../../shared/utils/jsonSource');
  const tool = {
    ...authoringTool,
    descriptor: {
      ...authoringTool.descriptor,
      inputSchema: {
        type: 'object',
        additionalProperties: false,
        required: [],
        properties: { amount: { type: 'number' } }
      }
    }
  };
  const node = createFlowNode('TOOL', 'read');
  if (node.type !== 'TOOL') throw new Error('fixture');
  node.tool = { code: 'fixture.read', version: '1' };
  node.parameters = parseJsonSource('{"amount":1}');
  node.inputs = { amount: { type: 'CONSTANT', value: parseJsonSource('1') } };
  const ref = createRef<FileParseToolFlowEditorHandle>();
  render(
    <FileParseToolFlowEditor
      ref={ref}
      value={{ schemaVersion: 'file-parse-tool-flow/v1', body: node }}
      onChange={vi.fn()}
      tools={[tool]}
    />
  );
  fireEvent.change(screen.getByLabelText('Tool 输入 amount 常量'), {
    target: { value: '1e-' }
  });
  expect(() => ref.current!.validate()).toThrow();
  fireEvent.click(screen.getByRole('button', { name: '删除输入 amount' }));
  expect(ref.current!.validate().body).toMatchObject({ inputs: {} });
});
it('keeps an incomplete input-name draft editable when its Tool Schema arrives', async () => {
  const { authoringTool } = await import(
    './fileParseToolFlowAuthoringFixtures'
  );
  const { parseJsonSource } = await import('../../../shared/utils/jsonSource');
  const node = createFlowNode('TOOL', 'read');
  if (node.type !== 'TOOL') throw new Error('fixture');
  node.tool = { code: 'fixture.read', version: '1' };
  node.parameters = parseJsonSource('{"amount":1}');
  node.inputs = {
    page: { type: 'CONSTANT', value: parseJsonSource('"page-1"') }
  };
  const value = {
    schemaVersion: 'file-parse-tool-flow/v1' as const,
    body: node
  };
  const view = render(
    <FileParseToolFlowEditor value={value} onChange={vi.fn()} tools={[]} />
  );
  fireEvent.change(screen.getByLabelText('Tool 输入 page 名称'), {
    target: { value: '' }
  });
  view.rerender(
    <FileParseToolFlowEditor
      value={value}
      onChange={vi.fn()}
      tools={[authoringTool]}
    />
  );
  expect(screen.getByLabelText('Tool 输入 page 名称')).toHaveValue('');
  fireEvent.change(screen.getByLabelText('Tool 输入 page 名称'), {
    target: { value: 'page' }
  });
  expect(
    screen.queryByLabelText('Tool 输入 page 名称')
  ).not.toBeInTheDocument();
});

it('offers a workflow-style library, canvas, inspector and history toolbar', () => {
  render(
    <FileParseToolFlowEditor
      value={{
        schemaVersion: 'file-parse-tool-flow/v1',
        body: createFlowNode('SEQUENCE', 'root')
      }}
      onChange={vi.fn()}
    />
  );
  expect(
    screen.getByRole('region', { name: 'Flow 节点库' })
  ).toBeInTheDocument();
  expect(screen.getByRole('region', { name: 'Flow 属性' })).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '撤销' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '适应画布' })).toBeEnabled();
});
it('undoes node removal with its unfinished input draft and can redo without losing other nodes', () => {
  const root = createFlowNode('SEQUENCE', 'root'),
    first = createFlowNode('TOOL', 'first');
  if (root.type !== 'SEQUENCE' || first.type !== 'TOOL') throw Error('fixture');
  first.inputs = {
    amount: {
      type: 'CONSTANT',
      value: { literal: '1', children: {}, entries: [] }
    }
  };
  root.steps = [first, createFlowNode('TOOL', 'second')];
  const ref = createRef<FileParseToolFlowEditorHandle>();
  render(
    <FileParseToolFlowEditor
      ref={ref}
      value={{ schemaVersion: 'file-parse-tool-flow/v1', body: root }}
      onChange={vi.fn()}
    />
  );
  fireEvent.click(screen.getByRole('button', { name: '选择节点 first TOOL' }));
  fireEvent.change(screen.getByLabelText('Tool 输入 amount 名称'), {
    target: { value: '' }
  });
  fireEvent.keyDown(
    screen.getByRole('region', { name: 'Flow 画布（可局部滚动）' }),
    { key: 'Delete' }
  );
  fireEvent.click(screen.getByRole('button', { name: '撤销' }));
  fireEvent.click(screen.getByRole('button', { name: '选择节点 first TOOL' }));
  expect(screen.getByLabelText('Tool 输入 amount 名称')).toHaveValue('');
  expect(() => ref.current!.validate()).toThrow();
  fireEvent.click(screen.getByRole('button', { name: '重做' }));
  expect(
    screen.queryByRole('button', { name: '选择节点 first TOOL' })
  ).not.toBeInTheDocument();
  expect(ref.current!.validate().body.type).toBe('SEQUENCE');
});
it('inserts after a selected leaf and locates an incomplete ID through the problem list', () => {
  const root = createFlowNode('SEQUENCE', 'root');
  if (root.type !== 'SEQUENCE') throw Error('fixture');
  root.steps = [
    createFlowNode('TOOL', 'first'),
    createFlowNode('TOOL', 'last')
  ];
  const ref = createRef<FileParseToolFlowEditorHandle>();
  render(
    <FileParseToolFlowEditor
      ref={ref}
      value={{ schemaVersion: 'file-parse-tool-flow/v1', body: root }}
      onChange={vi.fn()}
    />
  );
  fireEvent.click(screen.getByRole('button', { name: '选择节点 first TOOL' }));
  fireEvent.click(screen.getByRole('button', { name: '添加 TOOL 节点' }));
  const wire = ref.current!.validate();
  if (wire.body.type !== 'SEQUENCE') throw Error('fixture');
  expect(wire.body.steps.map((node) => node.id)).toEqual([
    'first',
    'tool_1',
    'last'
  ]);
  fireEvent.change(screen.getByLabelText('节点 ID'), { target: { value: '' } });
  fireEvent.click(screen.getByRole('button', { name: '选择节点 last TOOL' }));
  fireEvent.click(screen.getByRole('button', { name: '检查问题' }));
  fireEvent.click(screen.getByRole('button', { name: /定位问题.*节点 ID/ }));
  expect(screen.getByLabelText('节点 ID')).toHaveValue('');
});
it('edits only the chosen node when two editable IDs are temporarily equal', () => {
  const root = createFlowNode('SEQUENCE', 'root');
  if (root.type !== 'SEQUENCE') throw Error('fixture');
  root.steps = [createFlowNode('TOOL', 'same'), createFlowNode('TOOL', 'same')];
  render(
    <FileParseToolFlowEditor
      value={{ schemaVersion: 'file-parse-tool-flow/v1', body: root }}
      onChange={vi.fn()}
    />
  );
  fireEvent.click(
    screen.getAllByRole('button', { name: '选择节点 same TOOL' })[1]!
  );
  fireEvent.change(screen.getByLabelText('节点 ID'), {
    target: { value: 'second' }
  });
  expect(
    screen.getAllByRole('button', { name: '选择节点 same TOOL' })
  ).toHaveLength(1);
  expect(
    screen.getByRole('button', { name: '选择节点 second TOOL' })
  ).toBeInTheDocument();
});

it('keeps an unfinished branch condition when selecting its child and returning', () => {
  const root = createFlowNode('SWITCH', 'choice');
  if (root.type !== 'SWITCH') throw Error('fixture');
  root.cases = ['a', 'b'].map((code) => ({
    code,
    body: createFlowNode('TOOL', code),
    when: {
      ...defaultFlowCondition(),
      inputs: {
        amount: {
          type: 'CONSTANT' as const,
          value: { literal: '1', children: {}, entries: [] }
        }
      }
    }
  }));
  render(
    <FileParseToolFlowEditor
      value={{ schemaVersion: 'file-parse-tool-flow/v1', body: root }}
      onChange={vi.fn()}
    />
  );
  fireEvent.change(screen.getAllByLabelText(/输入 amount 名称/)[0]!, {
    target: { value: '' }
  });
  fireEvent.click(screen.getByRole('button', { name: '选择节点 b TOOL' }));
  fireEvent.click(
    screen.getByRole('button', { name: '选择节点 choice SWITCH' })
  );
  const code = screen.getByLabelText('分支 1 代码');
  expect(code).toHaveValue('a');
  expect(
    within(code.closest('section')!).getByLabelText(/输入 amount 名称/)
  ).toHaveValue('');
});
function branchDraftSubject() {
  const root = createFlowNode('SWITCH', 'choice');
  if (root.type !== 'SWITCH') throw Error('fixture');
  root.cases = [
    {
      code: 'a',
      body: createFlowNode('TOOL', 'body'),
      when: {
        ...defaultFlowCondition(),
        inputs: {
          amount: {
            type: 'CONSTANT',
            value: { literal: '1', children: {}, entries: [] }
          }
        }
      }
    }
  ];
  render(
    <FileParseToolFlowEditor
      value={{ schemaVersion: 'file-parse-tool-flow/v1', body: root }}
      onChange={vi.fn()}
    />
  );
  fireEvent.change(screen.getByLabelText(/输入 amount 名称/), {
    target: { value: '' }
  });
}
it('retains a parent branch condition draft when its body is wrapped by insertion', () => {
  branchDraftSubject();
  fireEvent.click(screen.getByRole('button', { name: '选择节点 body TOOL' }));
  fireEvent.click(screen.getByRole('button', { name: '添加 TOOL 节点' }));
  fireEvent.click(
    screen.getByRole('button', { name: '选择节点 choice SWITCH' })
  );
  expect(screen.getByLabelText(/输入 amount 名称/)).toHaveValue('');
});
it('retains a parent branch condition draft when the body type is changed', () => {
  branchDraftSubject();
  fireEvent.click(screen.getByRole('button', { name: '选择节点 body TOOL' }));
  fireEvent.mouseDown(screen.getByRole('combobox', { name: '节点类型' }));
  fireEvent.click(screen.getAllByText('步骤组').at(-1)!);
  fireEvent.click(
    screen.getByRole('button', { name: '选择节点 choice SWITCH' })
  );
  expect(screen.getByLabelText(/输入 amount 名称/)).toHaveValue('');
});
it('locates an unfinished branch condition in the containing control node', () => {
  branchDraftSubject();
  fireEvent.click(screen.getByRole('button', { name: '选择节点 body TOOL' }));
  fireEvent.click(screen.getByRole('button', { name: '检查问题' }));
  fireEvent.click(screen.getByRole('button', { name: /定位问题.*存在未完成/ }));
  expect(screen.getByLabelText('节点 ID')).toHaveValue('choice');
});

it('opens a visible quick-add picker even when the library is already expanded', async () => {
  const ref = createRef<FileParseToolFlowEditorHandle>();
  render(
    <FileParseToolFlowEditor
      ref={ref}
      value={{
        schemaVersion: 'file-parse-tool-flow/v1',
        body: createFlowNode('SEQUENCE', 'root')
      }}
      onChange={vi.fn()}
    />
  );
  expect(screen.getByRole('region', { name: 'Flow 节点库' })).toBeVisible();
  await userEvent.click(screen.getByRole('button', { name: '添加节点' }));
  const picker = screen.getByRole('dialog', { name: '选择 Flow 节点' });
  expect(
    within(picker).getByRole('searchbox', { name: '搜索可添加的 Flow 节点' })
  ).toHaveFocus();
  await userEvent.click(
    within(picker).getByRole('button', { name: '选择 SEQUENCE 节点' })
  );
  expect(
    screen.queryByRole('dialog', { name: '选择 Flow 节点' })
  ).not.toBeInTheDocument();
  expect(ref.current!.validate().body).toMatchObject({
    type: 'SEQUENCE',
    steps: [{ id: 'sequence_1', type: 'SEQUENCE' }]
  });
});
it('cancels quick add with Escape without closing the Flow modal or modifying its draft', async () => {
  const close = vi.fn(),
    change = vi.fn();
  render(
    <Modal open title="测试 Flow 弹框" onCancel={close} footer={null}>
      <FileParseToolFlowEditor
        value={{
          schemaVersion: 'file-parse-tool-flow/v1',
          body: createFlowNode('SEQUENCE', 'root')
        }}
        onChange={change}
      />
    </Modal>
  );
  const trigger = screen.getByRole('button', { name: '添加节点' });
  await userEvent.click(trigger);
  const picker = screen.getByRole('dialog', { name: '选择 Flow 节点' });
  await userEvent.type(
    within(picker).getByRole('searchbox', { name: '搜索可添加的 Flow 节点' }),
    '条件'
  );
  await userEvent.keyboard('{Escape}');
  expect(
    screen.queryByRole('dialog', { name: '选择 Flow 节点' })
  ).not.toBeInTheDocument();
  expect(screen.getByRole('dialog', { name: '测试 Flow 弹框' })).toBeVisible();
  expect(close).not.toHaveBeenCalled();
  expect(change).not.toHaveBeenCalled();
  await waitFor(() => expect(trigger).toHaveFocus());
});

it('limits removal to editable children and guards read-only and structural nodes from the canvas shortcut', () => {
  const root = createFlowNode('SEQUENCE', 'root');
  if (root.type !== 'SEQUENCE') throw Error('fixture');
  root.steps = [createFlowNode('SWITCH', 'switch'), createFlowNode('FOREACH', 'loop')];
  const onChange = vi.fn();
  const props = {
    value: { schemaVersion: 'file-parse-tool-flow/v1' as const, body: root },
    onChange
  };
  const view = render(<FileParseToolFlowEditor {...props} />);
  const canvas = screen.getByRole('region', { name: /Flow 画布/ });
  const remove = () => screen.queryByRole('button', { name: /^删除节点 / });
  for (const row of ['root SEQUENCE', 'switch.default TOOL', 'loop.body TOOL']) {
    fireEvent.click(screen.getByRole('button', { name: '选择节点 ' + row }));
    expect(remove()).not.toBeInTheDocument();
    fireEvent.keyDown(canvas, { key: 'Delete' });
    expect(onChange).not.toHaveBeenCalled();
  }
  fireEvent.click(screen.getByRole('button', { name: '选择节点 loop FOREACH' }));
  expect(remove()).toHaveAccessibleName('删除节点 loop');
  view.rerender(<FileParseToolFlowEditor {...props} disabled />);
  expect(remove()).not.toBeInTheDocument();
  fireEvent.keyDown(canvas, { key: 'Delete' });
  expect(onChange).not.toHaveBeenCalled();
});

it('keeps retries outside the selected Tool version contract in local editor state only', async () => {
  const { authoringTool } = await import('./fileParseToolFlowAuthoringFixtures');
  const node = createFlowNode('TOOL', 'read');
  if (node.type !== 'TOOL') throw new Error('fixture');
  node.tool = { code: 'fixture.read', version: '1' };
  const { descriptor } = authoringTool;
  const other = {
    ...authoringTool,
    descriptor: {
      ...descriptor,
      version: '2',
      retryContract: { ...descriptor.retryContract, maximumAttempts: 3 }
    }
  };
  const onChange = vi.fn();
  const onValidate = vi.fn();
  render(
    <FileParseToolFlowEditor
      value={{ schemaVersion: 'file-parse-tool-flow/v1', body: node }}
      onChange={onChange}
      onValidate={onValidate}
      tools={[other, authoringTool]}
    />
  );
  const retries = screen.getByRole('spinbutton', { name: '最大尝试次数' });
  expect(retries).toHaveAttribute('aria-valuemax', '1');
  for (const value of ['2', '', '1.5']) {
    fireEvent.change(retries, { target: { value } });
    fireEvent.blur(retries);
    expect(retries).toHaveValue(value);
    expect(onValidate).toHaveBeenLastCalledWith(false, 'read 的最大尝试次数必须为 1');
    expect(onChange).not.toHaveBeenCalled();
  }
  fireEvent.change(retries, { target: { value: '1' } });
  expect(onChange).toHaveBeenCalledTimes(1);
  expect(onChange.mock.lastCall?.[0].body.retry).toEqual({ maxAttempts: 1 });
});

it('sizes quick-add in the layout space when the stage modal is still scaling', async () => {
  render(
    <FileParseToolFlowEditor
      value={{
        schemaVersion: 'file-parse-tool-flow/v1',
        body: createFlowNode('SEQUENCE', 'root')
      }}
      onChange={vi.fn()}
    />
  );
  const host = screen.getByRole('region', { name: 'Stage Tool Flow 编辑器' });
  Object.defineProperties(host, {
    clientWidth: { value: 640 },
    clientHeight: { value: 700 },
    getBoundingClientRect: { value: () => new DOMRect(0, 0, 128, 140) }
  });
  const add = screen.getByRole('button', { name: '添加节点' });
  add.getBoundingClientRect = () => new DOMRect(28, 2, 12, 6);
  await userEvent.click(add);
  const picker = screen.getByRole('dialog', { name: '选择 Flow 节点' });
  expect(picker).toHaveStyle({
    width: '360px',
    left: '140px',
    top: '80px',
    'max-height': '440px'
  });
});
