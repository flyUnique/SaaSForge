import { Form } from 'antd';
import { DesignProvider } from '../../design/DesignProvider';
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { JsonValueEditor } from './JsonValueEditor';
import type { JsonEntry } from './jsonObjectEditorModel';

afterEach(cleanup);

describe('JsonValueEditor', () => {
  it('edits root objects through structured rows and emits validated values', () => {
    const onChange = vi.fn();
    render(<JsonValueEditor label="参数" kind="object" value={{ name: 'old', count: 2 }} onChange={onChange} />);
    expect(onChange).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText('参数值 1'), { target: { value: 'new' } });
    expect(onChange).toHaveBeenLastCalledWith({ name: 'new', count: 2 });
  });

  it.each(['9007199254740993', '1e-400', '1.00000000000000001', '0.1234567890123456789'])(
    'keeps an inexact number %s as entered until it can be safely sent', (value) => {
      const onChange = vi.fn();
      const onDraftChange = vi.fn();
      render(<JsonValueEditor label="参数" kind="object" value={{ count: 2 }} onChange={onChange} onDraftChange={onDraftChange} />);
      const input = screen.getByLabelText('参数值 1');
      fireEvent.change(input, { target: { value } });
      expect(screen.getByRole('alert')).toHaveTextContent('数值精度');
      expect(input).toHaveValue(value);
      expect(onChange).not.toHaveBeenCalled();
      expect(onDraftChange).toHaveBeenCalledWith(
        expect.objectContaining({ children: [expect.objectContaining({ value })] }), expect.stringContaining('数值精度'));
      fireEvent.change(input, { target: { value: '1.25e-2' } });
      expect(onChange).toHaveBeenCalledWith({ count: 0.0125 });
      expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    }
  );

  it('retains invalid number text and reports a restorable draft without emitting old data', () => {
    const onChange = vi.fn();
    const onDraftChange = vi.fn();
    render(<JsonValueEditor label="参数" kind="object" value={{ count: 2 }} onChange={onChange} onDraftChange={onDraftChange} />);
    const input = screen.getByLabelText('参数值 1');
    input.focus();
    fireEvent.change(input, { target: { value: '2e' } });
    expect(input).toHaveValue('2e');
    expect(input).toHaveAttribute('aria-invalid', 'true');
    expect(input).toHaveFocus();
    expect(screen.getByRole('alert')).toHaveTextContent('请输入数字');
    expect(onChange).not.toHaveBeenCalled();
    expect(onDraftChange).toHaveBeenLastCalledWith({ type: 'OBJECT', children: [{ key: 'count', type: 'NUMBER', value: '2e' }] }, '请输入数字');
    fireEvent.change(input, { target: { value: '20' } });
    expect(onChange).toHaveBeenLastCalledWith({ count: 20 });
    expect(input).not.toHaveAttribute('aria-invalid', 'true');
    expect(onDraftChange).toHaveBeenLastCalledWith(undefined, undefined);
  });

  it('rejects duplicate object keys instead of overwriting a sibling value', () => {
    const onChange = vi.fn();
    render(<JsonValueEditor label="参数" kind="object" value={{ left: 1, right: 2 }} onChange={onChange} />);
    fireEvent.change(screen.getByLabelText('参数键 2'), { target: { value: 'left' } });
    expect(screen.getByRole('alert')).toHaveTextContent('配置 key 不能重复');
    expect(screen.getByLabelText('参数键 2')).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByLabelText('参数键 1')).not.toHaveAttribute('aria-invalid', 'true');
    expect(onChange).not.toHaveBeenCalled();
  });

  it('edits homogeneous root arrays with a single element type', () => {
    const onChange = vi.fn();
    render(<JsonValueEditor label="结果" kind="array" value={[1, 2]} onChange={onChange} />);
    expect(screen.getByRole('combobox', { name: '数组元素类型 结果' })).toBeInTheDocument();
    expect(screen.queryByLabelText('结果类型 1')).not.toBeInTheDocument();
    fireEvent.change(screen.getByLabelText('结果值 2'), { target: { value: '3' } });
    expect(onChange).toHaveBeenLastCalledWith([1, 3]);
  });

  it('restores invalid drafts on remount and preserves them across equivalent value updates', () => {
    const onChange = vi.fn();
    const onValidityChange = vi.fn();
    const draft: JsonEntry = { type: 'ARRAY', arrayItemType: 'NUMBER', children: [{ type: 'NUMBER', value: '-' }] };
    const view = render(<JsonValueEditor label="结果" kind="array" value={[1]} draft={draft} onChange={onChange} onValidityChange={onValidityChange} />);
    const input = screen.getByLabelText('结果值 1');
    expect(input).toHaveValue('-');
    expect(onValidityChange).toHaveBeenLastCalledWith(false, '请输入数字');
    input.focus();
    view.rerender(<JsonValueEditor label="结果" kind="array" value={[1]} draft={structuredClone(draft)} onChange={onChange} onValidityChange={onValidityChange} />);
    expect(screen.getByLabelText('结果值 1')).toBe(input);
    expect(input).toHaveFocus();
    view.unmount();
    render(<JsonValueEditor label="结果" kind="array" value={[1]} draft={draft} onChange={onChange} />);
    expect(screen.getByLabelText('结果值 1')).toHaveValue('-');
    expect(onChange).not.toHaveBeenCalled();
  });

  it.each([[[1, 'two']], [[{ nested: [1, 'two'] }]]])('preserves mixed arrays until explicit redefinition', (value) => {
    const onChange = vi.fn();
    render(<JsonValueEditor label="结果" kind="array" value={value} onChange={onChange} />);
    expect(screen.getByText(/原值已保留/)).toBeInTheDocument();
    expect(screen.queryByLabelText('结果值 1')).not.toBeInTheDocument();
    expect(onChange).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '清空并重新定义 结果' }));
    expect(onChange).toHaveBeenLastCalledWith([]);
    expect(screen.getByRole('combobox', { name: '数组元素类型 结果' })).toBeInTheDocument();
  });

  it('keeps nested mixed arrays intact when editing an object root', () => {
    const onChange = vi.fn();
    render(<JsonValueEditor label="参数" kind="object" value={{ mixed: [1, false] }} onChange={onChange} />);
    expect(screen.getByText(/原值已保留/)).toBeInTheDocument();
    expect(onChange).not.toHaveBeenCalled();
  });

  it('preserves special JSON keys as own properties without changing the result prototype', () => {
    const onChange = vi.fn();
    render(<JsonValueEditor label="参数" kind="object" value={{ name: 'value' }} onChange={onChange} />);
    fireEvent.change(screen.getByLabelText('参数键 1'), { target: { value: '__proto__' } });
    const emitted = onChange.mock.calls.at(-1)?.[0];
    expect(Object.prototype.hasOwnProperty.call(emitted, '__proto__')).toBe(true);
    expect(JSON.stringify(emitted)).toBe('{"__proto__":"value"}');
    expect(Object.getPrototypeOf(emitted)).toBe(Object.prototype);
  });

  it('does not publish changes from readonly rows or a readonly incompatible value', () => {
    const onChange = vi.fn();
    const view = render(<JsonValueEditor label="参数" kind="object" value={{ count: 2 }} disabled onChange={onChange} />);
    expect(screen.getByLabelText('参数值 1')).toBeDisabled();
    fireEvent.change(screen.getByLabelText('参数值 1'), { target: { value: '3' } });
    expect(onChange).not.toHaveBeenCalled();
    view.rerender(<JsonValueEditor label="参数" kind="array" value={[1, 'two']} disabled onChange={onChange} />);
    expect(screen.queryByRole('button', { name: '清空并重新定义 参数' })).not.toBeInTheDocument();
    expect(onChange).not.toHaveBeenCalled();
  });
});

it('inherits a disabled Form through the value editor and its recovery action', () => {
  const onChange = vi.fn();
  const { rerender } = render(<DesignProvider><Form disabled><JsonValueEditor label="参数" kind="object" value={{ profile: { name: 'kept' } }} onChange={onChange} /></Form></DesignProvider>);
  expect(screen.getByLabelText('参数值 1.1')).toBeDisabled();
  expect(screen.getByRole('button', { name: '新增子参数 1' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '删除参数 1.1' })).toBeDisabled();
  rerender(<DesignProvider><Form disabled><JsonValueEditor label="参数" kind="object" value="legacy" onChange={onChange} /></Form></DesignProvider>);
  expect(screen.getByRole('button', { name: '清空并重新定义 参数' })).toBeDisabled();
  rerender(<DesignProvider><Form disabled><JsonValueEditor label="参数" kind="object" value="legacy" disabled={false} onChange={onChange} /></Form></DesignProvider>);
  expect(screen.getByRole('button', { name: '清空并重新定义 参数' })).not.toBeDisabled();
});
