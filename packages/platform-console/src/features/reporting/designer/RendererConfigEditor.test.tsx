import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { describe, expect, it } from 'vitest';

import { RendererConfigEditor } from './RendererConfigEditor';

describe('RendererConfigEditor', () => {
  it('renders v2 schema fields and applies immutable typed config changes', async () => {
    const user = userEvent.setup();
    render(<StatefulEditor schema={operationSummarySchema()} value={{
      density: 'COMFORTABLE', showSlotTitles: true, emptyText: '暂无数据', tablePageSize: 20
    }} />);

    expect(screen.getByRole('combobox', { name: 'Renderer 配置 density' })).toBeInTheDocument();
    expect(screen.getByRole('switch', { name: 'Renderer 配置 showSlotTitles' })).toBeChecked();
    expect(screen.getByRole('spinbutton', { name: 'Renderer 配置 tablePageSize' })).toHaveValue('20');
    expect(screen.getByRole('textbox', { name: 'Renderer 配置 emptyText' })).toHaveValue('暂无数据');

    await user.click(screen.getByRole('combobox', { name: 'Renderer 配置 density' }));
    await user.click(await screen.findByTitle('COMPACT'));
    await waitFor(() => expect(screen.getByTestId('renderer-config-value')).toHaveTextContent('"density":"COMPACT"'));
    await user.click(screen.getByRole('switch', { name: 'Renderer 配置 showSlotTitles' }));
    await user.clear(screen.getByRole('spinbutton', { name: 'Renderer 配置 tablePageSize' }));
    await user.type(screen.getByRole('spinbutton', { name: 'Renderer 配置 tablePageSize' }), '40');
    await user.clear(screen.getByRole('textbox', { name: 'Renderer 配置 emptyText' }));
    await user.type(screen.getByRole('textbox', { name: 'Renderer 配置 emptyText' }), '没有结果');

    await waitFor(() => expect(screen.getByTestId('renderer-config-value')).toHaveTextContent(JSON.stringify({
      density: 'COMPACT', showSlotTitles: false, emptyText: '没有结果', tablePageSize: 40
    })));
  });

  it('keeps missing, fractional and imprecise numbers visible until a valid integer replaces them', async () => {
    const user = userEvent.setup();
    render(<StatefulEditor schema={operationSummarySchema()} value={{
      density: 'COMPACT', showSlotTitles: false, emptyText: '', tablePageSize: 20
    }} />);
    const size = screen.getByRole('spinbutton', { name: 'Renderer 配置 tablePageSize' });
    await user.clear(size);
    await user.tab();
    expect(screen.getByRole('alert')).toHaveTextContent('tablePageSize: 必填字段不能为空');
    expect(screen.getByTestId('renderer-config-value')).not.toHaveTextContent('tablePageSize');

    await user.type(size, '1.25');
    await user.tab();
    expect(size).toHaveValue('1.25');
    expect(size).toHaveAttribute('aria-invalid', 'true');
    expect(screen.getByRole('alert')).toHaveTextContent('tablePageSize: 类型应为 integer');
    await user.clear(size);
    await user.type(size, '9007199254740993');
    await user.tab();
    expect(size).toHaveValue('9007199254740993');
    expect(screen.getByRole('alert')).toHaveTextContent('超出可保证的数值精度');

    await user.clear(size);
    await user.type(size, '7{ArrowDown}');
    expect(screen.getByTestId('renderer-config-value')).toHaveTextContent('"tablePageSize":6');
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });

  it('falls back to JsonObjectEditor for an unsupported array schema', () => {
    render(<StatefulEditor schema={{ type: 'object', properties: { rows: { type: 'array', items: { type: 'string' } } } }} value={{ rows: [] }} />);

    expect(screen.getAllByText('此字段使用高级配置')).not.toHaveLength(0);
    expect(screen.getAllByRole('button', { name: '新增 Renderer 配置' })).not.toHaveLength(0);
  });

  it('falls back to JsonObjectEditor when nested object constraints omit type object', () => {
    render(<StatefulEditor schema={{
      type: 'object',
      properties: { details: { properties: { title: { type: 'string' } }, required: ['title'] } }
    }} value={{ details: {} }} />);

    expect(screen.getAllByText('此字段使用高级配置')).not.toHaveLength(0);
    expect(screen.getAllByRole('button', { name: '新增 Renderer 配置' })).not.toHaveLength(0);
    expect(screen.queryByRole('textbox', { name: 'Renderer 配置 details' })).not.toBeInTheDocument();
  });

  it('renders every child issue for supported explicit nested object schemas', () => {
    const view = render(<StatefulEditor schema={{
      type: 'object',
      additionalProperties: false,
      properties: {
        details: {
          type: 'object',
          required: ['title'],
          additionalProperties: false,
          properties: { title: { type: 'string' } }
        }
      }
    }} value={{ details: { title: 1, extra: true } }} />);

    expect(within(view.container).getAllByRole('alert').map((alert) => alert.textContent)).toEqual(expect.arrayContaining([
      expect.stringContaining('details.title: 类型应为 string'),
      expect.stringContaining('details.extra: 不允许额外字段')
    ]));
  });

  it('deletes optional integer and boolean properties instead of serializing null or false', async () => {
    const user = userEvent.setup();
    const view = render(<StatefulEditor schema={{
      type: 'object',
      additionalProperties: false,
      properties: {
        count: { type: 'integer' },
        enabled: { type: 'boolean' }
      }
    }} value={{ count: 2, enabled: true }} />);
    const editor = within(view.container);

    await user.clear(editor.getByRole('spinbutton', { name: 'Renderer 配置 count' }));
    await waitFor(() => expect(editor.getByTestId('renderer-config-value')).not.toHaveTextContent('"count"'));
    expect(editor.getByTestId('renderer-config-value')).not.toHaveTextContent('null');

    await user.click(editor.getByRole('button', { name: '清除 Renderer 配置 enabled' }));
    await waitFor(() => expect(editor.getByTestId('renderer-config-value')).toHaveTextContent('{}'));
  });
});

function StatefulEditor({ schema, value }: { schema: Record<string, unknown>; value: Record<string, unknown> }) {
  const [config, setConfig] = useState(value);
  return <><RendererConfigEditor schema={schema} value={config} onChange={setConfig} /><output data-testid="renderer-config-value">{JSON.stringify(config)}</output></>;
}

function operationSummarySchema() {
  return {
    type: 'object',
    required: ['density', 'showSlotTitles', 'emptyText', 'tablePageSize'],
    additionalProperties: false,
    properties: {
      title: { type: 'string' },
      density: { type: 'string', enum: ['COMPACT', 'COMFORTABLE'] },
      showSlotTitles: { type: 'boolean' },
      emptyText: { type: 'string' },
      tablePageSize: { type: 'integer' }
    }
  };
}
