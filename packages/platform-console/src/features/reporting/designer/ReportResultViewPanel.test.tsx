import { cleanup, render, screen } from '@testing-library/react';
import { useState } from 'react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import type { ReportDefinitionPayload } from '../../../entities/reporting/definitionTypes';
import type { ReportRendererCatalogItem } from '../../../entities/reporting/rendererTypes';
import { ReportResultViewPanel } from './ReportResultViewPanel';

describe('ReportResultViewPanel', () => {
  afterEach(cleanup);

  it('reports unapplied JSON edits and keeps invalid entries out of the draft', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    const onEditingChange = vi.fn();
    render(<ReportResultViewPanel draft={draftWithoutRevenueSlot()} rendererCatalog={rendererCatalog()} onChange={onChange} onEditingChange={onEditingChange} />);
    await user.click(screen.getByRole('button', { name: /新增 Renderer 配置/ }));
    expect(onEditingChange).toHaveBeenLastCalledWith(true);
    expect(onChange).not.toHaveBeenCalled();
    await user.click(screen.getByRole('button', { name: '应用 Renderer 配置' }));
    expect(screen.getByRole('alert')).toHaveTextContent(/配置无效/);
    expect(onEditingChange).toHaveBeenLastCalledWith(true);
    await user.type(screen.getByLabelText('Renderer 配置键 1'), 'layout');
    await user.type(screen.getByLabelText('Renderer 配置值 1'), 'compact');
    await user.click(screen.getByRole('button', { name: '应用 Renderer 配置' }));
    expect(onEditingChange).toHaveBeenLastCalledWith(false);
    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({ presentation: expect.objectContaining({ rendererConfig: { layout: 'compact' } }) }));
  });
  it('selects a compatible renderer and writes semantic custom presentation', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    render(<StatefulPanel draft={draftWithSlots()} rendererCatalog={rendererCatalog()} onChange={onChange} />);

    await user.click(screen.getByText('自定义页面'));
    await user.click(screen.getByRole('combobox', { name: 'Renderer' }));
    await user.click(screen.getByRole('option', { name: '经营日报 v1' }));

    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({
      presentation: expect.objectContaining({
        viewType: 'CUSTOM',
        rendererKey: 'operation_summary',
        rendererContractVersion: 'v1'
      })
    }));
  });

  it('shows backend/local registration contract mismatches instead of silently hiding them', () => {
    render(<ReportResultViewPanel draft={draftWithoutRevenueSlot()} rendererCatalog={[{ ...rendererCatalog()[0], requiredSlots: [{ slotKey: 'revenue_table', slotType: 'TABLE' }] }]} onChange={vi.fn()} />);

    expect(screen.getByText('Renderer 注册不兼容：requiredSlots 与本地注册不一致')).toBeInTheDocument();
  });

  it('does not offer catalog renderers missing from the frontend registry', async () => {
    const user = userEvent.setup();
    render(<StatefulPanel draft={draftWithSlots()} rendererCatalog={[...rendererCatalog(), serverOnlyRenderer()]} onChange={vi.fn()} />);

    await user.click(screen.getByText('自定义页面'));
    await user.click(screen.getByRole('combobox', { name: 'Renderer' }));

    expect(screen.queryByRole('option', { name: '仅服务端 v1' })).not.toBeInTheDocument();
  });

  it('restores an unsaved config when switching from WORKBOOK back to the same compatible renderer version', async () => {
    const user = userEvent.setup();
    render(<StatefulPanel draft={draftWithSlots()} rendererCatalog={rendererCatalogWithV2()} onChange={vi.fn()} />);

    await user.click(screen.getByText('自定义页面'));
    await user.click(screen.getByRole('combobox', { name: 'Renderer' }));
    await user.click(screen.getByRole('option', { name: '经营日报 v1' }));
    await user.clear(screen.getByRole('textbox', { name: 'Renderer 配置值 1' }));
    await user.type(screen.getByRole('textbox', { name: 'Renderer 配置值 1' }), 'compact');
    await user.click(screen.getByRole('button', { name: '应用 Renderer 配置' }));
    await user.click(screen.getByText('工作簿'));
    await user.click(screen.getByText('自定义页面'));

    expect(screen.getByDisplayValue('compact')).toBeInTheDocument();
  });

  it('keeps unfinished numeric edits local and applies adjacent changes together after correction', async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    const onEditingChange = vi.fn();
    render(<ReportResultViewPanel draft={{
      ...draftWithSlots(),
      presentation: {
        viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v2',
        rendererConfig: { density: 'COMPACT', showSlotTitles: true, emptyText: '无', tablePageSize: 20 }
      }
    }} rendererCatalog={rendererCatalogWithV2()} onChange={onChange} onEditingChange={onEditingChange} />);

    const size = screen.getByRole('spinbutton', { name: 'Renderer 配置 tablePageSize' });
    await user.clear(size);
    await user.click(screen.getByRole('switch', { name: 'Renderer 配置 showSlotTitles' }));
    await user.click(screen.getByRole('button', { name: '应用 Renderer 配置' }));
    expect(size).toHaveFocus();
    expect(onChange).not.toHaveBeenCalled();
    expect(onEditingChange).toHaveBeenLastCalledWith(true);
    await user.keyboard('2');
    expect(onChange).toHaveBeenCalledOnce();
    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({
      presentation: expect.objectContaining({ rendererConfig: expect.objectContaining({ tablePageSize: 2, showSlotTitles: false }) })
    }));
    expect(onEditingChange).toHaveBeenLastCalledWith(false);
  });

  it('shows renderer config errors in the local resource diagnostics as errors', () => {
    render(<ReportResultViewPanel draft={{
      ...draftWithSlots(),
      presentation: {
        viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v2',
        rendererConfig: { density: 'WIDE', showSlotTitles: true, emptyText: '无', tablePageSize: 20 }
      }
    }} rendererCatalog={rendererCatalogWithV2()} onChange={vi.fn()} />);

    expect(screen.getByRole('alert')).toHaveTextContent('值不在允许范围内');
  });
});

function draftWithSlots(): ReportDefinitionPayload {
  return draft([{ slotKey: 'revenue_table', type: 'TABLE', datasetKey: 'revenue' }]);
}

function draftWithoutRevenueSlot(): ReportDefinitionPayload {
  return {
    ...draft([]),
    presentation: { viewType: 'CUSTOM', rendererKey: 'operation_summary', rendererContractVersion: 'v1', rendererConfig: {} }
  };
}

function draft(resultSlots: ReportDefinitionPayload['resultSlots']): ReportDefinitionPayload {
  return {
    schemaVersion: 1,
    title: '经营日报',
    parameters: [],
    datasets: [],
    workbook: { sheets: [] },
    resultSlots,
    presentation: { viewType: 'WORKBOOK', rendererKey: null, rendererContractVersion: null, rendererConfig: null },
    zoneId: 'Asia/Shanghai',
    locale: 'zh-CN'
  };
}

function StatefulPanel({
  draft: initialDraft,
  rendererCatalog,
  onChange
}: {
  draft: ReportDefinitionPayload;
  rendererCatalog: ReportRendererCatalogItem[];
  onChange: (draft: ReportDefinitionPayload) => void;
}) {
  const [draft, setDraft] = useState(initialDraft);
  return <ReportResultViewPanel draft={draft} rendererCatalog={rendererCatalog} onChange={(nextDraft) => {
    setDraft(nextDraft);
    onChange(nextDraft);
  }} />;
}

function rendererCatalog(): ReportRendererCatalogItem[] {
  return [{
    rendererKey: 'operation_summary',
    contractVersion: 'v1',
    displayName: '经营日报',
    requiredSlots: [],
    optionalSlots: [],
    capabilities: ['SCREEN'],
    configSchema: {},
    defaultConfig: { layout: 'summary' }
  }];
}

function rendererCatalogWithV2(): ReportRendererCatalogItem[] {
  return [...rendererCatalog(), {
    ...rendererCatalog()[0],
    contractVersion: 'v2',
    capabilities: ['SCREEN', 'PRINT'],
    requiredSlots: [],
    configSchema: {
      type: 'object', required: ['density', 'showSlotTitles', 'emptyText', 'tablePageSize'], additionalProperties: false,
      properties: {
        density: { type: 'string', enum: ['COMPACT', 'COMFORTABLE'] },
        showSlotTitles: { type: 'boolean' }, emptyText: { type: 'string' }, tablePageSize: { type: 'integer' }
      }
    },
    defaultConfig: { density: 'COMFORTABLE', showSlotTitles: true, emptyText: '暂无数据', tablePageSize: 20 }
  }];
}

function serverOnlyRenderer(): ReportRendererCatalogItem {
  return {
    rendererKey: 'server_only',
    contractVersion: 'v1',
    displayName: '仅服务端',
    requiredSlots: [],
    optionalSlots: [],
    capabilities: ['SCREEN'],
    configSchema: {},
    defaultConfig: {}
  };
}
