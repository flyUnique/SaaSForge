import type { ReactNode } from 'react';
import { Alert } from 'antd';

import { DashboardWidget } from './DashboardWidget';
import type {
  BiDashboardChartView,
  BiDashboardDefinition,
  BiDashboardWidget,
  BiWidgetResult
} from '../../../entities/bi/dashboardTypes';

export type DashboardRendererDataSlot = {
  slotKey: string;
  label: string;
  required: boolean;
  description?: string;
};

export type DashboardRendererOptionField = {
  optionKey: string;
  label: string;
  required?: boolean;
  placeholder?: string;
};

export type DashboardRendererSlotValue = {
  slotKey: string;
  widgetKey?: string;
  widget?: BiDashboardWidget;
  chart?: BiDashboardChartView;
  result?: BiWidgetResult;
};

export type DashboardRendererContext = {
  definition: BiDashboardDefinition;
  rendererConfig: Record<string, unknown>;
  rendererOptions: Record<string, unknown>;
  slotsByKey: Map<string, DashboardRendererSlotValue>;
  widgetsByKey: Map<string, BiWidgetResult>;
  onRetryWidget: (widgetKey: string) => void;
  onDataClick: (widgetKey: string, params: unknown) => void;
};

export type DashboardRenderer = (context: DashboardRendererContext) => ReactNode;

export type DashboardRendererRegistration = {
  rendererKey: string;
  contractVersion: string;
  label: string;
  description?: string;
  dataSlots: readonly DashboardRendererDataSlot[];
  optionFields?: readonly DashboardRendererOptionField[];
  render: DashboardRenderer;
};

const customRenderers = new Map<string, DashboardRendererRegistration>();

export function registerDashboardRenderer(registration: DashboardRendererRegistration) {
  if (!/^[A-Z][A-Z0-9_]{0,63}$/.test(registration.rendererKey)
    || !/^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$/.test(registration.contractVersion)
    || typeof registration.render !== 'function') {
    throw new Error('BI_DASHBOARD_RENDERER_CONTRACT_INVALID');
  }
  if (customRenderers.has(registration.rendererKey)) throw new Error('BI_DASHBOARD_RENDERER_DUPLICATE');
  contractFields(registration.dataSlots.map((slot) => [slot.slotKey, slot.required]));
  contractFields((registration.optionFields ?? []).map((field) => [field.optionKey, field.required ?? false]));
  const deployed = Object.freeze({
    ...registration,
    dataSlots: Object.freeze(registration.dataSlots.map((slot) => Object.freeze({ ...slot }))),
    optionFields: Object.freeze((registration.optionFields ?? []).map((field) => Object.freeze({ ...field })))
  });
  customRenderers.set(deployed.rendererKey, deployed);
  return () => {
    if (customRenderers.get(deployed.rendererKey) === deployed) {
      customRenderers.delete(registration.rendererKey);
    }
  };
}

export function dashboardRendererCatalog(): DashboardRendererRegistration[] {
  return Array.from(customRenderers.values());
}

export type DashboardRendererContract = {
  rendererKey: string;
  contractVersion: string;
  dataSlots: Record<string, boolean>;
  optionFields: Record<string, boolean>;
};

export function dashboardRendererContracts(): DashboardRendererContract[] {
  return dashboardRendererCatalog().map((registration) => ({
    rendererKey: registration.rendererKey,
    contractVersion: registration.contractVersion,
    dataSlots: contractFields(registration.dataSlots.map((slot) => [slot.slotKey, slot.required])),
    optionFields: contractFields((registration.optionFields ?? []).map((field) => [field.optionKey, field.required ?? false]))
  })).sort((left, right) => left.rendererKey.localeCompare(right.rendererKey));
}

function contractFields(fields: [string, boolean][]): Record<string, boolean> {
  if (fields.length > 100 || new Set(fields.map(([key]) => key)).size !== fields.length
    || fields.some(([key, required]) => !/^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$/.test(key) || typeof required !== 'boolean')) {
    throw new Error('BI_DASHBOARD_RENDERER_CONTRACT_INVALID');
  }
  return Object.fromEntries(fields.sort(([left], [right]) => left.localeCompare(right)));
}

export function resolveDashboardRendererRegistration(rendererKey: string | undefined): DashboardRendererRegistration | undefined {
  return rendererKey ? customRenderers.get(rendererKey) : undefined;
}

export function resolveDashboardRenderer(definition: BiDashboardDefinition): DashboardRenderer {
  if (definition.renderer.rendererType !== 'CUSTOM') {
    return DashboardGridRenderer;
  }
  const rendererKey = definition.renderer.rendererKey;
  if (!rendererKey) {
    return MissingDashboardRenderer;
  }
  return customRenderers.get(rendererKey)?.render ?? MissingDashboardRenderer;
}

export function dashboardRendererSlots(config: Record<string, unknown>): Record<string, string> {
  const configuredSlots = config.slots;
  if (isRecord(configuredSlots)) {
    return compactTextRecord(configuredSlots);
  }
  return {};
}

export function dashboardRendererOptions(config: Record<string, unknown>): Record<string, unknown> {
  const configuredOptions = config.options;
  if (isRecord(configuredOptions)) {
    return compactTextRecord(configuredOptions);
  }
  return {};
}

export function buildDashboardRendererSlots(
  definition: BiDashboardDefinition,
  widgetsByKey: Map<string, BiWidgetResult>
): Map<string, DashboardRendererSlotValue> {
  const slots = new Map<string, DashboardRendererSlotValue>();
  const configuredSlots = dashboardRendererSlots(definition.renderer.rendererConfig);
  Object.entries(configuredSlots).forEach(([slotKey, widgetKey]) => {
    const widget = definition.widgets.find((candidate) => candidate.widgetKey === widgetKey);
    slots.set(slotKey, {
      slotKey,
      widgetKey,
      widget,
      chart: widget ? definition.chartsByWidgetKey[widget.widgetKey] : undefined,
      result: widgetsByKey.get(widgetKey)
    });
  });
  return slots;
}

export function DashboardGridRenderer({
  definition,
  widgetsByKey,
  onRetryWidget,
  onDataClick
}: DashboardRendererContext) {
  return (
    <div className="bi-dashboard-grid" style={{ gridTemplateColumns: `repeat(${definition.layout.gridColumns}, minmax(0, 1fr))`, gridAutoRows: `${definition.layout.rowHeight}px`, gap: definition.layout.gridGap }}>
      {definition.widgets
        .filter((widget) => widget.visible !== false)
        .sort((left, right) => left.y - right.y || left.x - right.x)
        .map((widget) => (
          <DashboardWidget
            key={widget.widgetKey}
            widget={widget}
            layout={definition.layout}
            chart={definition.chartsByWidgetKey[widget.widgetKey]}
            result={widgetsByKey.get(widget.widgetKey)}
            onRetry={onRetryWidget}
            onDataClick={onDataClick}
          />
        ))}
    </div>
  );
}

function MissingDashboardRenderer({ definition }: DashboardRendererContext) {
  return (
    <Alert
      type="error"
      showIcon
      message="看板渲染组件不可用"
      description={`当前看板需要渲染器 ${definition.renderer.rendererKey ?? 'UNKNOWN'}，请升级前端或切换为基础网格渲染。`}
    />
  );
}

function compactTextRecord(config: Record<string, unknown>): Record<string, string> {
  return Object.fromEntries(
    Object.entries(config)
      .map(([key, value]) => [key, typeof value === 'string' ? value.trim() : ''])
      .filter(([, value]) => value !== '')
  );
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}
