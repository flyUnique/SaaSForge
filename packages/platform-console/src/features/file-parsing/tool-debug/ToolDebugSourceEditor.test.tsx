import { cleanup, fireEvent, screen } from '@testing-library/react';
import { useState } from 'react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { ToolDebugSourceEditor } from './ToolDebugSourceEditor';

afterEach(cleanup);

it('keeps incomplete source in place instead of switching back to an older valid value', () => {
  const onValidityChange = vi.fn();
  function Editor() {
    const [value, setValue] = useState('{}');
    return <ToolDebugSourceEditor label="测试输入" value={value} schema={{ type: 'object' }}
      onChange={setValue} onDirty={vi.fn()} onValidityChange={onValidityChange} />;
  }
  renderWithDesign(<Editor />);
  const raw = screen.getByLabelText('测试输入 JSON 源码');
  const schema = screen.getByRole('radio', { name: 'Schema 表单' });
  const original = '{"id":9007199254740993';
  fireEvent.change(raw, { target: { value: original } });
  expect(schema).toBeDisabled();
  expect(raw).toHaveValue(original);
  expect(onValidityChange).toHaveBeenLastCalledWith(false, expect.any(String));
  fireEvent.change(raw, { target: { value: original + '}' } });
  expect(schema).toBeEnabled();
  fireEvent.click(schema);
  expect(schema).toBeChecked();
  fireEvent.click(screen.getByRole('radio', { name: '结构化 JSON' }));
  expect(screen.getByLabelText('测试输入 JSON 源码')).toHaveValue(original + '}');
});

it('keeps an unfinished nested source when a sibling changes and prevents reuse of the old form', () => {
  const onValidityChange = vi.fn();
  const onChange = vi.fn();
  const schema = {
    type: 'object',
    additionalProperties: false,
    properties: { options: { type: 'object' }, name: { type: 'string' } }
  };
  function Editor() {
    const [value, setValue] = useState('{"options":{},"name":"A"}');
    return <ToolDebugSourceEditor label="参数" value={value} schema={schema}
      onChange={(next) => { setValue(next); onChange(next); }} onDirty={vi.fn()} onValidityChange={onValidityChange} />;
  }
  renderWithDesign(<Editor />);
  fireEvent.click(screen.getByRole('radio', { name: 'Schema 表单' }));
  const back = screen.getByRole('radio', { name: '结构化 JSON' });
  const raw = screen.getByLabelText('参数.options JSON 源码');
  fireEvent.change(raw, { target: { value: '{"max":' } });
  expect(back).toBeDisabled();
  expect(onValidityChange).toHaveBeenLastCalledWith(false);
  fireEvent.change(screen.getByLabelText('参数.name'), { target: { value: 'B' } });
  expect(raw).toHaveValue('{"max":');
  expect(back).toBeDisabled();
  expect(onChange).not.toHaveBeenCalled();
  fireEvent.change(raw, { target: { value: '{"max":9007199254740993}' } });
  expect(back).toBeEnabled();
  expect(onValidityChange).toHaveBeenLastCalledWith(true);
  expect(onChange).toHaveBeenLastCalledWith('{"options":{"max":9007199254740993},"name":"B"}');
});
