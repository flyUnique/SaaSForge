import { Alert, Button, Segmented, Select, Space, Typography } from 'antd';
import { useMemo, useRef, useState } from 'react';

import type { ReportDefinitionPayload } from '../../../entities/reporting/definitionTypes';
import type { ReportRendererCatalogItem } from '../../../entities/reporting/rendererTypes';
import {
  createDefaultReportRendererRegistry,
  getCompatibleRenderers,
  rendererRegistrationCompatibilityIssues
} from '../renderer/ReportRendererRegistry';
import { operationSummaryPageSize } from '../renderer/builtinRenderers/operationSummaryPageSize';
import { validateRendererConfig } from './rendererConfigSchemaModel';
import { RendererConfigEditor, type RendererConfigEditorHandle } from './RendererConfigEditor';
import {
  setCustomPresentation,
  setWorkbookPresentation,
  validateRendererSlotContracts
} from './reportDesignerModel';

export function ReportResultViewPanel({
  draft,
  rendererCatalog,
  showSlotDiagnostics = true,
  disabled = false,
  onChange,
  onEditingChange
}: {
  draft: ReportDefinitionPayload;
  rendererCatalog: ReportRendererCatalogItem[];
  showSlotDiagnostics?: boolean;
  disabled?: boolean;
  onEditingChange?: (editing: boolean) => void;
  onChange: (draft: ReportDefinitionPayload) => void;
}) {
  const [editing, setEditing] = useState(false);
  const [pendingConfig, setPendingConfig] = useState<Record<string, unknown>>();
  const [configError, setConfigError] = useState<string>();
  const configByRendererIdentity = useRef(new Map<string, Record<string, unknown>>());
  const lastRendererIdentity = useRef<string | undefined>(undefined);
  const rendererConfigEditorRef = useRef<RendererConfigEditorHandle>(null);
  const compatibleRenderers = useMemo(
    () => getCompatibleRenderers(rendererCatalog, createDefaultReportRendererRegistry()),
    [rendererCatalog]
  );
  const selectedRenderer = draft.presentation.viewType === 'CUSTOM'
    ? rendererCatalog.find((renderer) => renderer.rendererKey === draft.presentation.rendererKey
      && renderer.contractVersion === draft.presentation.rendererContractVersion)
    : undefined;
  const diagnostics = selectedRenderer === undefined ? [] : validateRendererSlotContracts(draft, selectedRenderer);
  const registrationIssues = selectedRenderer === undefined ? [] : rendererRegistrationCompatibilityIssues(
    selectedRenderer,
    createDefaultReportRendererRegistry().get(selectedRenderer.rendererKey, selectedRenderer.contractVersion)
  );
  const selectedRendererIdentity = selectedRenderer === undefined ? undefined : rendererIdentity(selectedRenderer);

  const tablePageSize = (pendingConfig ?? draft.presentation.rendererConfig)?.tablePageSize;
  const actualPageSize = selectedRendererIdentity === 'operation_summary:v2' && typeof tablePageSize === 'number'
    && Number.isSafeInteger(tablePageSize) ? operationSummaryPageSize(tablePageSize) : undefined;

  if (selectedRendererIdentity !== undefined) {
    lastRendererIdentity.current = selectedRendererIdentity;
  }

  function updateViewType(viewType: 'WORKBOOK' | 'CUSTOM') {
    if (viewType === 'WORKBOOK') {
      if (selectedRendererIdentity !== undefined && draft.presentation.viewType === 'CUSTOM') {
        configByRendererIdentity.current.set(selectedRendererIdentity, draft.presentation.rendererConfig);
        lastRendererIdentity.current = selectedRendererIdentity;
      }
      onChange(setWorkbookPresentation(draft));
      return;
    }
    const renderer = selectedRenderer ?? compatibleRenderers.find((candidate) => rendererIdentity(candidate) === lastRendererIdentity.current) ?? compatibleRenderers[0];
    if (renderer !== undefined) onChange(withCachedConfig(setCustomPresentation(draft, renderer), renderer));
  }

  function selectRenderer(value: string) {
    const renderer = compatibleRenderers.find((candidate) => `${candidate.rendererKey}:${candidate.contractVersion}` === value);
    if (renderer === undefined) return;
    if (selectedRendererIdentity !== undefined && draft.presentation.viewType === 'CUSTOM') {
      configByRendererIdentity.current.set(selectedRendererIdentity, draft.presentation.rendererConfig);
    }
    lastRendererIdentity.current = rendererIdentity(renderer);
    onChange(withCachedConfig(setCustomPresentation(draft, renderer), renderer));
  }

  function updateRendererConfig(rendererConfig: Record<string, unknown>) {
    if (draft.presentation.viewType !== 'CUSTOM') return;
    // Existing server diagnostics can remain on a draft. Keep newly invalid edits out of it.
    const previous = draft.presentation.rendererConfig;
    const invalid = selectedRenderer && validateRendererConfig(selectedRenderer.configSchema, rendererConfig)
      .some(({ path }) => !Object.is(configValue(previous, path), configValue(rendererConfig, path)));
    if (invalid || pendingConfig) {
      setPendingConfig(invalid ? rendererConfig : undefined);
      setEditing(Boolean(invalid));
      onEditingChange?.(Boolean(invalid));
      if (invalid) return;
    }
    if (selectedRendererIdentity !== undefined) configByRendererIdentity.current.set(selectedRendererIdentity, rendererConfig);
    onChange({
      ...draft,
      presentation: { ...draft.presentation, rendererConfig }
    });
  }

  function applyRendererConfig() {
    try {
      if (!rendererConfigEditorRef.current?.validate()) return;
      setEditing(false);
      onEditingChange?.(false);
      setConfigError(undefined);
    } catch (caught) {
      setConfigError(`Renderer 配置无效：${caught instanceof Error ? caught.message : '请检查输入'}`);
    }
  }

  function withCachedConfig(nextDraft: ReportDefinitionPayload, renderer: ReportRendererCatalogItem): ReportDefinitionPayload {
    const cachedConfig = configByRendererIdentity.current.get(rendererIdentity(renderer));
    return cachedConfig === undefined || nextDraft.presentation.viewType !== 'CUSTOM'
      ? nextDraft
      : { ...nextDraft, presentation: { ...nextDraft.presentation, rendererConfig: cachedConfig } };
  }

  return (
    <section aria-label="结果视图配置">
      <Typography.Text strong>结果视图</Typography.Text>
      <Space direction="vertical" size={8} style={{ width: '100%', marginTop: 8 }}>
        <Segmented
          options={[{ label: '工作簿', value: 'WORKBOOK' }, { label: '自定义页面', value: 'CUSTOM' }]}
          value={draft.presentation.viewType}
          onChange={(value) => updateViewType(value as 'WORKBOOK' | 'CUSTOM')}
          disabled={disabled || editing}
        />
        {draft.presentation.viewType === 'CUSTOM' && <>
          <Select showSearch optionFilterProp="label"
            aria-label="Renderer"
            style={{ width: '100%' }}
            notFoundContent="暂无兼容 Renderer"
            value={selectedRenderer === undefined ? undefined : `${selectedRenderer.rendererKey}:${selectedRenderer.contractVersion}`}
            placeholder="选择 Renderer"
            options={compatibleRenderers.map((renderer) => ({
              value: `${renderer.rendererKey}:${renderer.contractVersion}`,
              label: `${renderer.displayName} ${renderer.contractVersion}`
            }))}
            onChange={selectRenderer}
            disabled={disabled || editing}
          />
          {selectedRenderer !== undefined && <RendererContract renderer={selectedRenderer} />}
          {selectedRenderer !== undefined && <RendererConfigEditor ref={rendererConfigEditorRef} schema={selectedRenderer.configSchema} value={pendingConfig ?? draft.presentation.rendererConfig} onChange={updateRendererConfig} onEdit={() => { setEditing(true); onEditingChange?.(true); }} disabled={disabled} />}
          {actualPageSize !== undefined && actualPageSize !== tablePageSize && <Alert type="warning" showIcon
            message={`每页实际显示 ${actualPageSize} 行，配置值 ${tablePageSize} 超出明细分页范围。`} />}
          {selectedRenderer !== undefined && <Button disabled={disabled} onClick={applyRendererConfig}>应用 Renderer 配置</Button>}
          {configError && <Alert type="error" showIcon message={configError} />}
          {registrationIssues.map((issue) => <Alert key={issue} type="error" showIcon message={`Renderer 注册不兼容：${issue}`} />)}
          {showSlotDiagnostics && diagnostics.map((diagnostic) => <Alert
            key={`${diagnostic.severity}:${diagnostic.slotKey}`}
            type={diagnostic.severity === 'ERROR' ? 'error' : 'warning'}
            showIcon
            message={diagnostic.message}
          />)}
        </>}
      </Space>
    </section>
  );
}

function RendererContract({ renderer }: { renderer: ReportRendererCatalogItem }) {
  return <Space direction="vertical" size={2}>
    <Typography.Text type="secondary">必需 Slot: {renderer.requiredSlots.length === 0 ? '无' : renderer.requiredSlots.map((slot) => `${slot.slotKey} (${slot.slotType})`).join('、')}</Typography.Text>
    <Typography.Text type="secondary">可选 Slot: {renderer.optionalSlots.length === 0 ? '无' : renderer.optionalSlots.map((slot) => `${slot.slotKey} (${slot.slotType})`).join('、')}</Typography.Text>
    <Typography.Text type="secondary">能力: {renderer.capabilities.join('、')}</Typography.Text>
  </Space>;
}

function configValue(config: Record<string, unknown>, path: string): unknown {
  return path.split('.').reduce<unknown>((value, key) =>
    value && typeof value === 'object' ? (value as Record<string, unknown>)[key] : undefined, config);
}

function rendererIdentity(renderer: Pick<ReportRendererCatalogItem, 'rendererKey' | 'contractVersion'>): string {
  return `${renderer.rendererKey}:${renderer.contractVersion}`;
}
