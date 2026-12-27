import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { JsonValueEditor } from './JsonValueEditor';
import type { JsonEntry } from './jsonObjectEditorModel';

afterEach(cleanup);
describe('JsonValueEditor source mode', () => {
  it('moves focus to a new sibling or the local add button when removing nested fields', () => {
    render(<JsonValueEditor mode="source" label="工具" value='{"tags":["a"]}' onChange={vi.fn()} />);
    const add = screen.getByRole('button', { name: '新增数组项 1.1' });
    fireEvent.click(add);
    expect(screen.getByLabelText('工具值 1.1.2')).toHaveFocus();
    fireEvent.click(screen.getByRole('button', { name: '删除工具 1.1.2' }));
    expect(screen.getByLabelText('工具值 1.1.1')).toHaveFocus();
    fireEvent.click(screen.getByRole('button', { name: '删除工具 1.1.1' }));
    expect(add).toHaveFocus();
    fireEvent.click(screen.getByRole('button', { name: '新增子参数 1' }));
    expect(screen.getByLabelText('工具键 1.2')).toHaveFocus();
    fireEvent.click(screen.getByRole('button', { name: '删除工具 1.1' }));
    expect(screen.getByLabelText('工具键 1.1')).toHaveFocus();
    expect(screen.getByLabelText('工具键 1.1')).toHaveValue('');
  });

  it('edits exact numbers and mixed nested arrays as typed structured rows', () => {
    const onChange = vi.fn();
    render(<JsonValueEditor mode="source" label="Golden" value={'{"amount":9007199254740993.01,"mixed":[0.123456789012345678901,"text",{"n":1.234567890123456789e+80},null]}'} onChange={onChange} />);
    expect(screen.getByLabelText('Golden值 1.1')).toHaveValue('9007199254740993.01');
    expect(screen.getByLabelText('Golden值 1.2.1')).toHaveValue('0.123456789012345678901');
    fireEvent.change(screen.getByLabelText('Golden值 1.2.2'), { target: { value: 'edited' } });
    expect(onChange).toHaveBeenLastCalledWith('{"amount":9007199254740993.01,"mixed":[0.123456789012345678901,"edited",{"n":1.234567890123456789e+80},null]}');
  });
  it.each(['null', '9007199254740993.01', 'true', '"text"', '[]', '{}'])('accepts root %s without coercion', value => {
    const validity = vi.fn();
    render(<JsonValueEditor mode="source" label="Golden" value={value} onChange={vi.fn()} onValidityChange={validity} />);
    expect(validity).toHaveBeenLastCalledWith(true, undefined);
    expect(screen.getByLabelText('Golden JSON 源码')).toHaveValue(value);
  });
  it('keeps incomplete numeric drafts visible and invalid instead of emitting a stale valid value', () => {
    const onChange = vi.fn(), validity = vi.fn();
    render(<JsonValueEditor mode="source" label="Golden" value="1.25" onChange={onChange} onValidityChange={validity} />);
    fireEvent.change(screen.getByLabelText('Golden值 1'), { target: { value: '1e' } });
    expect(screen.getByLabelText('Golden值 1')).toHaveValue('1e');
    expect(screen.getByLabelText('Golden值 1')).toHaveAttribute('aria-invalid', 'true');
    expect(validity).toHaveBeenLastCalledWith(false, expect.any(String));
    expect(onChange).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText('Golden值 1'), { target: { value: '1e400' } });
    expect(onChange).toHaveBeenLastCalledWith('1e400');
    expect(screen.getByLabelText('Golden值 1')).not.toHaveAttribute('aria-invalid', 'true');
  });
  it('imports exact JSON source, refuses duplicate keys and restores editing after correction', () => {
    const onChange = vi.fn(), validity = vi.fn();
    render(<JsonValueEditor mode="source" label="Golden" value="null" onChange={onChange} onValidityChange={validity} />);
    fireEvent.change(screen.getByLabelText('Golden JSON 源码'), { target: { value: '{"n":1,"n":2}' } });
    expect(validity).toHaveBeenLastCalledWith(false, expect.any(String));
    expect(onChange).not.toHaveBeenCalled();
    expect(screen.getByLabelText('Golden JSON 源码')).toHaveAttribute('aria-invalid', 'true');
    fireEvent.change(screen.getByLabelText('Golden JSON 源码'), { target: { value: '[9007199254740993.01,false]' } });
    expect(screen.getByLabelText('Golden JSON 源码')).not.toHaveAttribute('aria-invalid', 'true');
    expect(onChange).toHaveBeenLastCalledWith('[9007199254740993.01,false]');
    expect(screen.getByLabelText('Golden值 1.1')).toHaveValue('9007199254740993.01');
  });
  it('never emits a readonly update', () => {
    const onChange = vi.fn();
    render(<JsonValueEditor mode="source" label="Golden" value="9007199254740993.01" disabled onChange={onChange} />);
    expect(screen.getByLabelText('Golden值 1')).toBeDisabled();
    expect(screen.getByLabelText('Golden JSON 源码')).toBeDisabled();
    fireEvent.change(screen.getByLabelText('Golden值 1'), { target: { value: '2' } });
    expect(onChange).not.toHaveBeenCalled();
  });
  it('restores incomplete structured drafts without replacing precise siblings or reporting valid', () => {
    const validity = vi.fn(), onDraftChange = vi.fn();
    const draft: JsonEntry = { type: 'OBJECT', children: [{ key: 'amount', type: 'NUMBER', value: '9007199254740993.01' }, { key: 'pending', type: 'NUMBER', value: '-' }] };
    render(<JsonValueEditor mode="source" label="Golden" value="null" draft={draft} onChange={vi.fn()} onDraftChange={onDraftChange} onValidityChange={validity} />);
    expect(screen.getByLabelText('Golden值 1.1')).toHaveValue('9007199254740993.01');
    expect(screen.getByLabelText('Golden值 1.2')).toHaveValue('-');
    expect(screen.getByLabelText('Golden值 1.2')).toHaveAttribute('aria-invalid', 'true');
    expect(validity).toHaveBeenLastCalledWith(false, expect.any(String));
  });
  it('preserves empty/special object keys and rejects duplicate source-mode row names', () => {
    const onChange = vi.fn();
    render(<JsonValueEditor mode="source" label="Golden" value={'{"":9007199254740993.01,"__proto__":1e400}'} onChange={onChange} />);
    fireEvent.change(screen.getByLabelText('Golden值 1.1'), { target: { value: '9007199254740993.02' } });
    expect(onChange).toHaveBeenLastCalledWith('{"":9007199254740993.02,"__proto__":1e400}');
    onChange.mockClear();
    fireEvent.change(screen.getByLabelText('Golden键 1.2'), { target: { value: '' } });
    expect(screen.getByRole('alert')).toHaveTextContent('配置 key 不能重复');
    expect(screen.getByLabelText('Golden键 1.2')).toHaveAttribute('aria-invalid', 'true');
    expect(onChange).not.toHaveBeenCalled();
  });
});
