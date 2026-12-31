import userEvent from '@testing-library/user-event';
import { Form } from 'antd';
import { DesignProvider } from '../../design/DesignProvider';
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { createRef } from 'react';
import { afterEach, expect, it, vi } from 'vitest';
import { literalEntry, schemaEntryIssues } from './jsonSchemaEditorModel';
import { jsonObjectField, JsonObjectEditor, type JsonObjectEditorHandle } from './JsonObjectEditor';

afterEach(cleanup);

it.each([false, true])('waits for a hidden panel to expand before focusing an error (moved away: %s)', moved => {
  let resizePanel: (() => void) | undefined;
  vi.stubGlobal('ResizeObserver', class {
    constructor(private readonly callback: () => void) {}
    observe(element: Element) {
      if (element.matches('.ant-collapse-content')) resizePanel = this.callback;
    }
    unobserve() {}
    disconnect() {}
  });
  try {
    const ref = createRef<JsonObjectEditorHandle>();
    const view = render(<>
      <button>下一步</button><button>取消</button>
      <div className="ant-collapse-content"><JsonObjectEditor ref={ref} value={{ limit: 1 }} /></div>
    </>);
    const panel = view.container.querySelector('.ant-collapse-content')!;
    const field = screen.getByLabelText('配置值 1');
    const next = screen.getByRole('button', { name: '下一步' });
    const cancel = screen.getByRole('button', { name: '取消' });
    fireEvent.change(field, { target: { value: 'invalid' } });
    next.focus();
    // A display:none panel cannot take native focus and has no layout yet.
    const hidden = vi.spyOn(field, 'focus').mockImplementation(() => {});
    act(() => { expect(() => ref.current!.validate()).toThrow('请输入数字'); });
    resizePanel?.();
    hidden.mockRestore();
    Object.defineProperty(panel, 'scrollHeight', { value: 160 });
    const height = vi.spyOn(panel, 'clientHeight', 'get').mockReturnValue(50);
    resizePanel?.();
    expect(next).toHaveFocus();
    if (moved) cancel.focus();
    height.mockReturnValue(160);
    resizePanel?.();
    expect(moved ? cancel : field).toHaveFocus();
  } finally {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  }
});

it('focuses only the matching object editor, preserving empty rows, invalid data and native read-only labels', async () => {
  const user = userEvent.setup();
  const ref = createRef<JsonObjectEditorHandle>();
  const onEdit = vi.fn();
  render(<DesignProvider><Form>
    <Form.Item {...jsonObjectField('通知变量')} name="variables">
      <JsonObjectEditor addButtonLabel="新增变量" ariaLabelPrefix="通知变量" onEdit={onEdit} />
    </Form.Item>
    <Form.Item {...jsonObjectField('执行参数')}>
      <JsonObjectEditor ref={ref} value={{ limit: 3 }} ariaLabelPrefix="执行参数" />
    </Form.Item>
    <Form.Item {...jsonObjectField('配置原文', 'raw-config')}>
      <textarea id="raw-config" readOnly value="{}" />
    </Form.Item>
  </Form></DesignProvider>);
  const variables = screen.getByText('通知变量');
  expect(variables).not.toHaveAttribute('for');
  await user.click(variables);
  expect(screen.getByRole('button', { name: '新增变量' })).toHaveFocus();
  expect(screen.queryByLabelText('通知变量键 1')).toBeNull();
  expect(onEdit).not.toHaveBeenCalled();
  await user.click(screen.getByText('执行参数'));
  expect(screen.getByLabelText('执行参数键 1')).toHaveFocus();
  const invalid = screen.getByLabelText('执行参数值 1');
  fireEvent.change(invalid, { target: { value: '1.00000000000000001' } });
  act(() => { expect(() => ref.current!.validate()).toThrow('数值精度'); });
  await user.click(screen.getByText('配置原文'));
  expect(screen.getByRole('textbox', { name: '配置原文' })).toHaveFocus();
  await user.click(screen.getByText('执行参数'));
  expect(invalid).toHaveFocus();
  expect(invalid).toHaveValue('1.00000000000000001');
});

it('announces inexact values, preserves the draft and only commits a corrected projection', () => {
  const ref = createRef<JsonObjectEditorHandle>();
  const onChange = vi.fn();
  const onDraftChange = vi.fn();
  render(<JsonObjectEditor ref={ref} value={{ amount: 3 }} onChange={onChange} onDraftChange={onDraftChange} />);
  const input = screen.getByLabelText('配置值 1');
  fireEvent.change(input, { target: { value: '1.00000000000000001' } });
  act(() => { expect(() => ref.current!.validate()).toThrow('数值精度'); });
  const feedback = screen.getByText(/数值精度/);
  expect(feedback).toHaveAttribute('aria-live', 'polite');
  expect(input).toHaveValue('1.00000000000000001');
  expect(onDraftChange).toHaveBeenLastCalledWith(undefined);
  expect(onChange).not.toHaveBeenCalled();
  fireEvent.change(input, { target: { value: '0.3750' } });
  expect(feedback).toBeEmptyDOMElement();
  act(() => { ref.current!.validate(); });
  expect(onChange).toHaveBeenCalledWith({ amount: 0.375 });
});

it('reports an unfinished edit for draft protection without emitting unvalidated data', () => {
  const onEdit = vi.fn();
  const onChange = vi.fn();
  const { rerender } = render(<JsonObjectEditor value={{ name: '初始' }} onEdit={onEdit} onChange={onChange} />);
  expect(onEdit).not.toHaveBeenCalled();
  fireEvent.change(screen.getByLabelText('配置键 1'), { target: { value: '' } });
  expect(onEdit).toHaveBeenCalledTimes(1);
  expect(onChange).not.toHaveBeenCalled();
  rerender(<JsonObjectEditor value={{ name: '服务端更新' }} onEdit={onEdit} onChange={onChange} />);
  expect(onEdit).toHaveBeenCalledTimes(1);
  expect(screen.getByLabelText('配置值 1')).toHaveValue('服务端更新');
});

it('projects valid drafts for conditional fields without committing or replacing the active editor row', () => {
  const onDraftChange = vi.fn();
  const onChange = vi.fn();
  render(<JsonObjectEditor value={{ details: '' }} onDraftChange={onDraftChange} onChange={onChange} />);
  const input = screen.getByLabelText('配置值 1');
  input.focus();
  fireEvent.change(input, { target: { value: '填写内容' } });
  expect(onDraftChange).toHaveBeenLastCalledWith({ details: '填写内容' });
  expect(onChange).not.toHaveBeenCalled();
  expect(screen.getByLabelText('配置值 1')).toBe(input);
  expect(input).toHaveFocus();
  fireEvent.change(screen.getByLabelText('配置键 1'), { target: { value: '' } });
  expect(onDraftChange).toHaveBeenLastCalledWith(undefined);
  expect(onChange).not.toHaveBeenCalled();
});

it.each([
  [true, undefined, true],
  [false, true, true],
  [true, false, false],
  [undefined, undefined, false]
] as const)('inherits disabled=%s with explicit=%s throughout nested rows', async (formDisabled, explicit, expected) => {
  const user = userEvent.setup();
  const { rerender } = render(<DesignProvider><Form disabled={formDisabled}><JsonObjectEditor disabled={explicit} value={{ profile: { name: 'kept' }, items: ['first'], active: true }} /></Form></DesignProvider>);
  const controls = [
    screen.getByLabelText('配置键 1'), screen.getByLabelText('配置键 1.1'), screen.getByLabelText('配置值 1.1'),
    screen.getByLabelText('配置值 2.1'), screen.getByRole('combobox', { name: '配置值 3' }),
    screen.getByRole('button', { name: '新增参数' }), screen.getByRole('button', { name: '新增子参数 1' }),
    screen.getByRole('button', { name: '新增数组项 2' }), screen.getByRole('button', { name: '删除配置 1.1' })
  ];
  for (const control of controls) {
    if (expected) expect(control).toBeDisabled(); else expect(control).not.toBeDisabled();
  }
  if (expected) {
    await user.type(screen.getByLabelText('配置值 1.1'), 'changed');
    await user.click(screen.getByRole('button', { name: '新增参数' }));
    await user.click(screen.getByRole('button', { name: '删除配置 1.1' }));
    expect(screen.getByLabelText('配置值 1.1')).toHaveValue('kept');
    expect(screen.queryByLabelText('配置键 4')).not.toBeInTheDocument();
  }
  rerender(<DesignProvider><Form disabled={false}><JsonObjectEditor value={{ profile: { name: 'kept' } }} /></Form></DesignProvider>);
  expect(screen.getByLabelText('配置值 1.1')).not.toBeDisabled();
});

it('appends missing definitions without replacing manual or unfinished rows', () => {
  const ref = createRef<JsonObjectEditorHandle>();
  const onChange = vi.fn();
  render(<JsonObjectEditor ref={ref} value={{ area: 'manual', pending: '' }} onChange={onChange} />);
  fireEvent.change(screen.getByLabelText('配置键 2'), { target: { value: '' } });
  act(() => ref.current!.appendMissing({ area: 'automatic', owner: 'name' }));
  expect(screen.getByLabelText('配置值 1')).toHaveValue('manual');
  expect(screen.getByLabelText('配置键 2')).toHaveValue('');
  expect(screen.getByLabelText('配置键 3')).toHaveValue('owner');
  expect(onChange).not.toHaveBeenCalled();
});

it('locates an invalid nested value and the duplicate key without losing valid rows', () => {
  const ref = createRef<JsonObjectEditorHandle>();
  render(<JsonObjectEditor ref={ref} value={{ title: 'draft', amounts: [3, 4] }} />);
  const number = screen.getByLabelText('配置值 2.2');
  fireEvent.change(number, { target: { value: 'invalid' } });
  act(() => { expect(() => ref.current!.validate()).toThrow('请输入数字'); });
  expect(number).toHaveAttribute('aria-invalid', 'true');
  expect(number).toHaveAccessibleDescription('请输入数字');
  expect(number).toHaveFocus();
  fireEvent.change(number, { target: { value: '4.25' } });
  const key = screen.getByLabelText('配置键 2');
  fireEvent.change(key, { target: { value: 'title' } });
  act(() => { expect(() => ref.current!.validate()).toThrow('配置 key 不能重复'); });
  expect(key).toHaveFocus();
  expect(key).toHaveAccessibleDescription('配置 key 不能重复');
  expect(number).not.toHaveAttribute('aria-describedby');
  expect(number).not.toHaveAttribute('aria-invalid', 'true');
  expect(screen.getByLabelText('配置值 1')).toHaveValue('draft');
});

it('focuses the type selector when the rejected value is a read-only null', () => {
  const ref = createRef<JsonObjectEditorHandle>();
  render(<JsonObjectEditor ref={ref} value={{ name: 'draft', limit: null }} />);
  act(() => {
    expect(() => ref.current!.validate(() => ({
      path: ['limit'], field: 'value', message: '请选择其他类型'
    }))).toThrow('请选择其他类型');
  });
  const field = screen.getByRole('combobox', { name: '配置类型 2' });
  expect(field).toHaveAttribute('aria-invalid', 'true');
  expect(field).toHaveFocus();
  expect(screen.getByLabelText('配置值 2')).toBeDisabled();
  expect(screen.getByLabelText('配置值 1')).toHaveValue('draft');
});

it('maps a rejected object path to the edited row before committing any values', () => {
  const ref = createRef<JsonObjectEditorHandle>();
  const onChange = vi.fn();
  render(<JsonObjectEditor ref={ref} value={{ notes: 'draft', link: { path: '//other' } }} onChange={onChange} />);
  // An integer key sorts before "notes" in an object but stays below it in the editor.
  fireEvent.change(screen.getByLabelText('配置键 2'), { target: { value: '1' } });
  const path = screen.getByLabelText('配置值 2.1');
  act(() => {
    expect(() => ref.current!.validate(() => ({
      path: ['1', 'path'], field: 'value', message: '无效路径'
    }))).toThrow('无效路径');
  });
  expect(path).toHaveFocus();
  expect(screen.getByLabelText('配置值 1')).toHaveValue('draft');
  expect(onChange).not.toHaveBeenCalled();
  fireEvent.change(path, { target: { value: '/tasks' } });
  expect(screen.queryByText('无效路径')).toBeNull();
  act(() => { ref.current!.validate(() => undefined); });
  expect(onChange).toHaveBeenCalledWith({ notes: 'draft', '1': { path: '/tasks' } });
});

it('distinguishes a numeric object key from an array index when focusing invalid entries', () => {
  const ref = createRef<JsonObjectEditorHandle>();
  render(<JsonObjectEditor ref={ref} value={{ '1': ['first', 'second'] }} />);
  act(() => {
    expect(() => ref.current!.validate(() => ({
      path: ['1', 1], field: 'value', message: '请更正第二项'
    }))).toThrow('请更正第二项');
  });
  expect(screen.getByLabelText('配置值 1.2')).toHaveFocus();
  expect(screen.getByLabelText('配置值 1.1')).toHaveValue('first');
});

it('focuses editing actions inside an array item before its delete button and restores focus by position', () => {
  render(<JsonObjectEditor value={{ list: [{ code: 'A' }], names: ['first', 'next', 'last'] }} />);
  const button = (name: string) => screen.getByRole('button', { name });
  fireEvent.click(button('新增数组项 1'));
  expect(button('新增子参数 1.2')).toHaveFocus();
  fireEvent.click(button('新增子参数 1.2'));
  expect(screen.getByLabelText('配置键 1.2.1')).toHaveFocus();
  fireEvent.click(button('删除配置 2.2'));
  expect(screen.getByLabelText('配置值 2.2')).toHaveValue('last');
  expect(screen.getByLabelText('配置值 2.2')).toHaveFocus();
  fireEvent.click(button('删除配置 2.2'));
  expect(screen.getByLabelText('配置值 2.1')).toHaveFocus();
  fireEvent.click(button('删除配置 2.1'));
  expect(button('新增数组项 2')).toHaveFocus();
});

it('preserves heterogeneous array items through unrelated edits, validation and row removal', () => {
  const ref = createRef<JsonObjectEditorHandle>();
  const onDraftChange = vi.fn();
  const value = {
    note: 'old',
    details: ['001', 7, false, null, { nested: [2, '3', true], tags: ['ops', 'data'] }, [null, 0]]
  };
  render(<JsonObjectEditor ref={ref} value={value} onDraftChange={onDraftChange} />);
  fireEvent.change(screen.getByLabelText('配置值 1'), { target: { value: 'new' } });
  expect(onDraftChange).toHaveBeenLastCalledWith({ ...value, note: 'new' });
  expect(screen.getByRole('combobox', { name: '数组元素类型 2.5.2' })).toBeEnabled();
  const nested = screen.getByLabelText('配置值 2.5.1.1');
  fireEvent.change(nested, { target: { value: 'invalid' } });
  act(() => { expect(() => ref.current?.validate()).toThrow('请输入数字'); });
  expect(nested).toHaveFocus();
  fireEvent.change(nested, { target: { value: '8.5' } });
  fireEvent.click(screen.getByRole('button', { name: '删除配置 2.1' }));
  act(() => {
    expect(ref.current?.validate()).toEqual({
      note: 'new', details: [7, false, null, { nested: [8.5, '3', true], tags: ['ops', 'data'] }, [null, 0]]
    });
  });
});

it('maps schema issues through arrays, numeric keys and literal dots to their editable controls', () => {
  const value = { 'a.b': [{ '0': 'wrong', other: 'keep' }, {}] };
  const schema = {
    type: 'object', properties: {
      'a.b': { type: 'array', items: {
        type: 'object', required: ['0'], properties: { '0': { type: 'number' } }, additionalProperties: false
      } }
    }
  };
  const [type, extra, missing] = schemaEntryIssues(schema, literalEntry(value));
  expect(type.path).toEqual(['a.b', 0, '0']);
  expect(missing.path).toEqual(['a.b', 1]);
  const view = render(<JsonObjectEditor value={value} issue={type} />);
  expect(screen.getByRole('combobox', { name: '配置类型 1.1.1' })).toHaveFocus();
  expect(document.activeElement).toHaveAccessibleDescription(type.message);
  view.rerender(<JsonObjectEditor value={value} issue={extra} />);
  expect(screen.getByLabelText('配置键 1.1.2')).toHaveFocus();
  expect(document.activeElement).toHaveAccessibleDescription(extra.message);
  view.rerender(<JsonObjectEditor value={value} issue={missing} />);
  expect(screen.getByRole('button', { name: '新增子参数 1.2' })).toHaveFocus();
  expect(document.activeElement).toHaveAccessibleDescription(missing.message);
  expect(screen.getByLabelText('配置值 1.1.2')).toHaveValue('keep');
  view.rerender(<JsonObjectEditor value={value} />);
  expect(screen.queryByText(/缺少必填字段/)).not.toBeInTheDocument();
});

it('associates a non-editable array value with its shared type selector and keeps unresolved errors visible', () => {
  const value = { items: [null, null] };
  const view = render(<JsonObjectEditor value={value} issue={{ path: ['items', 1], field: 'value', message: '请选择非空值' }} />);
  const type = screen.getByRole('combobox', { name: '数组元素类型 1' });
  expect(type).toHaveFocus();
  expect(type).toHaveAccessibleDescription('请选择非空值');
  expect(screen.getAllByText('请选择非空值')).toHaveLength(1);
  view.rerender(<JsonObjectEditor value={value} issue={{ path: ['gone'], field: 'key', message: '配置字段已删除' }} />);
  expect(type).not.toHaveAttribute('aria-describedby');
  expect(screen.getByText('配置字段已删除')).toBeVisible();
});

it('focuses the shared element type when a homogeneous array has no per-row type selector', () => {
  const value = { limits: ['1', '2'] };
  const [issue] = schemaEntryIssues({
    type: 'object', properties: { limits: { type: 'array', items: { type: 'integer' } } }
  }, literalEntry(value));
  render(<JsonObjectEditor value={value} issue={issue} />);
  const type = screen.getByRole('combobox', { name: '数组元素类型 1' });
  expect(type).toHaveFocus();
  expect(type).toHaveAttribute('aria-invalid', 'true');
});
