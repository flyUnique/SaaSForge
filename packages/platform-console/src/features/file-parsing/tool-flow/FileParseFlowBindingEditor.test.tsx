import { fireEvent, render, screen } from '@testing-library/react';
import { useState } from 'react';
import { expect, it, vi } from 'vitest';
import {
  FileParseNamedBindings,
  FileParseFlowBindingEditor
} from './FileParseFlowBindingEditor';
import { FlowBindingSchemaContext } from './fileParseFlowSchemaContext';
import type { FileParseFlowBinding } from '../../../entities/file-parsing/toolFlowTypes';
import { authoringTool } from './fileParseToolFlowAuthoringFixtures';

it('offers declared Tool inputs and reports missing required ports instead of requiring handwritten names', () => {
  const valid = vi.fn();
  function Harness() {
    const [value, setValue] = useState<Record<string, FileParseFlowBinding>>(
      {}
    );
    return (
      <FileParseNamedBindings
        label="Tool 输入"
        value={value}
        onChange={setValue}
        schema={authoringTool.descriptor.inputSchema}
        onValidityChange={valid}
      />
    );
  }
  render(<Harness />);
  expect(screen.getByText(/缺少必填输入 page/)).toBeVisible();
  fireEvent.click(screen.getByRole('button', { name: '添加 Tool 输入 page' }));
  expect(
    screen.getByRole('combobox', { name: 'Tool 输入 page 绑定类型' })
  ).toBeInTheDocument();
  expect(
    screen.queryByLabelText('Tool 输入 page 名称')
  ).not.toBeInTheDocument();
  expect(
    screen.queryByRole('button', { name: '新增Tool 输入' })
  ).not.toBeInTheDocument();
});
it('selects a visible upstream node field from its Schema and retains a stale inaccessible reference as invalid', async () => {
  const change = vi.fn(),
    valid = vi.fn();
  render(
    <FlowBindingSchemaContext.Provider
      value={{
        nodes: [{ id: 'first', schema: authoringTool.descriptor.outputSchema }],
        loops: [],
        outputs: {}
      }}
    >
      <FileParseFlowBindingEditor
        label="输入"
        value={{
          type: 'REFERENCE',
          from: 'NODE_OUTPUT',
          node: 'first',
          pointer: ''
        }}
        onChange={change}
        onValidityChange={valid}
      />
    </FlowBindingSchemaContext.Provider>
  );
  fireEvent.mouseDown(
    screen.getByRole('combobox', { name: '输入 Schema 字段' })
  );
  fireEvent.click(
    await screen.findByText('/text · string', {
      selector: '.ant-select-item-option-content'
    })
  );
  expect(change).toHaveBeenLastCalledWith(
    expect.objectContaining({ node: 'first', pointer: '/text' })
  );
});
it('validates bounded array positions against the source Schema', () => {
  const valid = vi.fn();
  render(
    <FlowBindingSchemaContext.Provider
      value={{
        stageInput: {
          type: 'object',
          properties: {
            pages: { type: 'array', maxItems: 2, items: { type: 'string' } }
          }
        },
        nodes: [],
        loops: [],
        outputs: {}
      }}
    >
      <FileParseFlowBindingEditor
        label="输入"
        value={{ type: 'REFERENCE', from: 'STAGE_INPUT', pointer: '/pages/2' }}
        onChange={vi.fn()}
        onValidityChange={valid}
      />
    </FlowBindingSchemaContext.Provider>
  );
  expect(valid).toHaveBeenLastCalledWith(false);
  expect(screen.getByRole('alert')).toHaveTextContent('路径不在声明 Schema 内');
});

it('keeps an inaccessible reference invalid even when its optional default is valid JSON', () => {
  const valid = vi.fn();
  render(
    <FlowBindingSchemaContext.Provider
      value={{ nodes: [], loops: [], outputs: {} }}
    >
      <FileParseFlowBindingEditor
        label="输入"
        value={{
          type: 'REFERENCE',
          from: 'NODE_OUTPUT',
          node: 'hidden',
          pointer: '',
          optional: true,
          default: { literal: 'null', children: {}, entries: [] }
        }}
        onChange={vi.fn()}
        onValidityChange={valid}
      />
    </FlowBindingSchemaContext.Provider>
  );
  expect(valid).toHaveBeenLastCalledWith(false);
});
