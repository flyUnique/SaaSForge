import { renderWithDesign as render } from '../../../../test-support/renderWithDesign';
import { cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { Modal } from 'antd';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { ReportDefinitionPayload } from '../../../../entities/reporting/definitionTypes';
import { ReportParameterDrawer, parameterDefaultValue, reportParameterValueTypes } from './ReportParameterDrawer';

describe('ReportParameterDrawer', () => {
  afterEach(() => {
    cleanup();
    Modal.destroyAll();
  });
  it.each(['cancel', 'close', 'escape'])('preserves an unapplied parameter on %s until discard is confirmed', async exit => {
    const user = userEvent.setup();
    const onClose = vi.fn();
    const onChange = vi.fn();
    const onEditingChange = vi.fn();
    render(<ReportParameterDrawer definition={emptyDefinition()} open disabled={false} onClose={onClose} onChange={onChange} onEditingChange={onEditingChange} />);
    await user.type(screen.getByLabelText('参数键'), 'unapplied');
    expect(onEditingChange).toHaveBeenLastCalledWith(true);
    const exitDrawer = async () => {
      const drawer = screen.getByRole('dialog', { name: '新增参数' });
      if (exit === 'escape') fireEvent.keyDown(drawer, { key: 'Escape', keyCode: 27, which: 27 });
      else await user.click(within(drawer).getByRole('button', { name: exit === 'cancel' ? /取\s*消/ : '关闭' }));
    };
    await exitDrawer();
    await user.click(await screen.findByRole('button', { name: '继续编辑' }));
    await waitFor(() => expect(screen.queryByText('放弃未保存的修改？')).not.toBeInTheDocument());
    expect(onClose).not.toHaveBeenCalled();
    expect(screen.getByLabelText('参数键')).toHaveValue('unapplied');
    await exitDrawer();
    await user.click(await screen.findByRole('button', { name: '放弃修改' }));
    await waitFor(() => expect(onClose).toHaveBeenCalledOnce());
    expect(onChange).not.toHaveBeenCalled();
  });

  it('retains unapplied editing status after an invalid save', async () => {
    const user = userEvent.setup();
    const onEditingChange = vi.fn();
    render(<ReportParameterDrawer definition={emptyDefinition()} open disabled={false} onClose={vi.fn()} onChange={vi.fn()} onEditingChange={onEditingChange} />);
    await user.type(screen.getByLabelText('参数键'), 'invalid key');
    await user.click(screen.getByRole('button', { name: '保存参数' }));
    expect(await screen.findByText('资源键必须匹配 [a-z][a-z0-9_]{0,63}')).toBeInTheDocument();
    expect(onEditingChange).toHaveBeenLastCalledWith(true);
  });
  it('opens the standard default date calendar', async () => {
    const user = userEvent.setup();
    render(<ReportParameterDrawer definition={emptyDefinition({ parameters: [{ parameterKey: 'cutoff', valueType: 'DATE', required: false, defaultValue: { type: 'DATE', value: '2026-10-02' } }] })} parameterKey="cutoff" open disabled={false} onClose={vi.fn()} onChange={vi.fn()} />);
    await user.click(screen.getByRole('textbox', { name: '参数默认值' }));
    expect(await screen.findByTitle('2026-10-03')).toBeInTheDocument();
  });

  it('creates a DATE parameter with a typed default', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportParameterDrawer definition={emptyDefinition()} open disabled={false} onClose={vi.fn()} onChange={onChange} />);

    await user.type(screen.getByLabelText('参数键'), 'cutoff');
    await selectOption(user, '参数类型', '日期');
    await user.type(screen.getByLabelText('参数默认值'), '2026-09-01');
    await user.click(screen.getByRole('button', { name: '保存参数' }));

    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({
      parameters: [expect.objectContaining({
        parameterKey: 'cutoff', valueType: 'DATE', defaultValue: { type: 'DATE', value: '2026-09-01' }
      })]
    }));
  });

  it('creates a NULL parameter default exactly as a NULL scalar', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportParameterDrawer definition={emptyDefinition()} open disabled={false} onClose={vi.fn()} onChange={onChange} />);

    await user.type(screen.getByLabelText('参数键'), 'optional_note');
    await selectOption(user, '参数类型', '空值');
    await user.click(screen.getByRole('button', { name: '保存参数' }));

    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({
      parameters: [expect.objectContaining({
        parameterKey: 'optional_note', valueType: 'NULL', defaultValue: { type: 'NULL' }
      })]
    }));
  });

  it('rejects a non-finite NUMBER default', async () => {
    const user = userEvent.setup();
    render(<ReportParameterDrawer definition={emptyDefinition()} open disabled={false} onClose={vi.fn()} onChange={vi.fn()} />);

    await user.type(screen.getByLabelText('参数键'), 'amount');
    await selectOption(user, '参数类型', '数字');
    await user.type(screen.getByLabelText('参数默认值'), 'Infinity');
    await user.click(screen.getByRole('button', { name: '保存参数' }));

    expect(await screen.findByText('参数默认值必须是有效数字')).toBeInTheDocument();
  });

  it('saves a BOOLEAN parameter using the four native fields without unsupported authoring flags', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportParameterDrawer definition={emptyDefinition()} open disabled={false} onClose={vi.fn()} onChange={onChange} />);

    await user.type(screen.getByLabelText('参数键'), 'include_archived');
    await selectOption(user, '参数类型', '布尔值');
    await selectOption(user, '参数默认值', '是');
    await user.click(screen.getByRole('switch', { name: '必填' }));
    await user.click(screen.getByRole('button', { name: '保存参数' }));

    expect(onChange.mock.calls[0][0].parameters).toEqual([{
      parameterKey: 'include_archived', valueType: 'BOOLEAN',
      defaultValue: { type: 'BOOLEAN', value: true }, required: true
    }]);
  });

  it('asks before clearing an incompatible default after a type change', async () => {
    const user = userEvent.setup();
    render(<ReportParameterDrawer definition={emptyDefinition({
      parameters: [{ parameterKey: 'cutoff', valueType: 'DATE', required: false, defaultValue: { type: 'DATE', value: '2026-09-01' } }]
    })} parameterKey="cutoff" open disabled={false} onClose={vi.fn()} onChange={vi.fn()} />);

    await selectOption(user, '参数类型', '数字');

    expect(await screen.findByText('切换参数类型会清除当前默认值，是否继续？')).toBeInTheDocument();
  });

  it('clears an incompatible default after confirmation and saves the selected type', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportParameterDrawer definition={emptyDefinition({
      parameters: [{ parameterKey: 'cutoff', valueType: 'DATE', required: false, defaultValue: { type: 'DATE', value: '2026-09-01' } }]
    })} parameterKey="cutoff" open disabled={false} onClose={vi.fn()} onChange={onChange} />);

    await selectOption(user, '参数类型', '数字');
    await user.click(await screen.findByRole('button', { name: /继\s*续/ }));
    expect(screen.getByLabelText('参数默认值')).toHaveValue('');
    expect(screen.getByRole('spinbutton', { name: '参数默认值' })).toHaveValue('');
    await user.click(screen.getByRole('button', { name: '保存参数' }));

    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({
      parameters: [expect.objectContaining({ parameterKey: 'cutoff', valueType: 'NUMBER', defaultValue: null })]
    }));
  });

  it('keeps the type and default after cancelling an incompatible type change', async () => {
    const user = userEvent.setup();
    render(<ReportParameterDrawer definition={emptyDefinition({
      parameters: [{ parameterKey: 'cutoff', valueType: 'DATE', required: false, defaultValue: { type: 'DATE', value: '2026-09-01' } }]
    })} parameterKey="cutoff" open disabled={false} onClose={vi.fn()} onChange={vi.fn()} />);

    await selectOption(user, '参数类型', '数字');
    const cancelButtons = await screen.findAllByRole('button', { name: /取\s*消/ });
    await user.click(cancelButtons[cancelButtons.length - 1]);

    expect(screen.getByLabelText('参数默认值')).toHaveValue('2026-09-01');
    expect(screen.getByLabelText('参数默认值').closest('.ant-picker')).not.toBeNull();
  });

  it('keeps the drawer open and explains references when a rename is blocked', async () => {
    const user = userEvent.setup();
    render(<ReportParameterDrawer definition={emptyDefinition({
      parameters: [{ parameterKey: 'cutoff', valueType: 'DATE', required: false }],
      datasets: [{ datasetKey: 'sales', datasetVersionId: '101', parameterBindings: { date: { type: 'PARAM_REF', parameterKey: 'cutoff' } }, selectedFields: [], orderBy: [], uniqueLookupFields: [], maximumRows: 100 }]
    })} parameterKey="cutoff" open disabled={false} onClose={vi.fn()} onChange={vi.fn()} />);

    await user.clear(screen.getByLabelText('参数键'));
    await user.type(screen.getByLabelText('参数键'), 'start_date');
    await user.click(screen.getByRole('button', { name: '保存参数' }));

    expect(await screen.findByText(/引用了参数 cutoff/)).toBeInTheDocument();
    expect(screen.getByRole('dialog', { name: '编辑参数' })).toBeInTheDocument();
  });

  it('edits an existing parameter in its original list position', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportParameterDrawer definition={emptyDefinition({
      parameters: [
        { parameterKey: 'first', valueType: 'TEXT', required: false },
        { parameterKey: 'second', valueType: 'NUMBER', required: false }
      ]
    })} parameterKey="first" open disabled={false} onClose={vi.fn()} onChange={onChange} />);

    await user.click(screen.getByRole('switch', { name: '必填' }));
    await user.click(screen.getByRole('button', { name: '保存参数' }));

    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({
      parameters: [
        expect.objectContaining({ parameterKey: 'first', required: true }),
        expect.objectContaining({ parameterKey: 'second', valueType: 'NUMBER' })
      ]
    }));
  });

  it('disables every mutation control in read-only mode', () => {
    render(<ReportParameterDrawer definition={emptyDefinition()} open disabled onClose={vi.fn()} onChange={vi.fn()} />);

    expect(screen.getByLabelText('参数键')).toBeDisabled();
    expect(screen.getByRole('combobox', { name: '参数类型' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '保存参数' })).toBeDisabled();
  });

  it('rejects an invalid parameter key without changing the definition', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<ReportParameterDrawer definition={emptyDefinition()} open disabled={false} onClose={vi.fn()} onChange={onChange} />);

    await user.type(screen.getByLabelText('参数键'), 'invalid key');
    await user.click(screen.getByRole('button', { name: '保存参数' }));

    expect(await screen.findByText('资源键必须匹配 [a-z][a-z0-9_]{0,63}')).toBeInTheDocument();
    expect(onChange).not.toHaveBeenCalled();
  });
});

describe('parameterDefaultValue', () => {
  it('supports the complete parameter type contract while excluding ERROR', () => {
    expect(parameterDefaultValue('NULL', undefined)).toEqual({ type: 'NULL' });
    expect(parameterDefaultValue('TEXT', 'note')).toEqual({ type: 'TEXT', value: 'note' });
    expect(parameterDefaultValue('DATE', '2026-09-01')).toEqual({ type: 'DATE', value: '2026-09-01' });
    expect(parameterDefaultValue('DATETIME', '2026-09-01T09:30')).toEqual({
      type: 'DATETIME', value: new Date(2026, 8, 1, 9, 30).toISOString()
    });
    expect(parameterDefaultValue('DATETIME', '2026-09-01T09:30:00+08:00')).toEqual({
      type: 'DATETIME', value: '2026-09-01T01:30:00.000Z'
    });
    expect(() => parameterDefaultValue('DATETIME', '2026-09-01T25:00:00')).toThrow('参数默认值必须是有效日期时间');
    expect(() => parameterDefaultValue('DATE', '2027-02-29')).toThrow('参数默认值必须是有效日期');
    expect(parameterDefaultValue('NUMBER', '9007199254740993.123456')).toEqual({
      type: 'NUMBER', value: '9007199254740993.123456'
    });
    expect(parameterDefaultValue('NUMBER', '12.5')).toEqual({ type: 'NUMBER', value: 12.5 });
    expect(parameterDefaultValue('BOOLEAN', 'true')).toEqual({ type: 'BOOLEAN', value: true });
  });

  it('offers exactly the six permitted parameter types and never ERROR', () => {
    expect(reportParameterValueTypes).toEqual(['NULL', 'NUMBER', 'TEXT', 'BOOLEAN', 'DATE', 'DATETIME']);
    expect(reportParameterValueTypes).not.toContain('ERROR');
  });
});

async function selectOption(user: ReturnType<typeof userEvent.setup>, label: string, option: string) {
  await user.click(screen.getByRole('combobox', { name: label }));
  await user.click(await screen.findByText(option));
}

function emptyDefinition(overrides: Partial<ReportDefinitionPayload> = {}): ReportDefinitionPayload {
  return {
    schemaVersion: 1,
    title: '测试报表',
    parameters: [],
    datasets: [],
    workbook: { sheets: [] },
    resultSlots: [],
    presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
    zoneId: 'Asia/Shanghai',
    locale: 'zh-CN',
    ...overrides
  };
}
