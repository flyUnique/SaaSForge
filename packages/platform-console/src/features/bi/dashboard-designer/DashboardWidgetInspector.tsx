import { Form, Input, InputNumber, Select } from 'antd';

import type { PagedCatalog } from '../../../shared/hooks/usePagedCatalog';
import type { BiChartSummary } from '../../../entities/bi/visualizationTypes';
import type { DashboardDraftWidget } from './dashboardLayoutModel';

type DashboardWidgetInspectorProps = {
  widget: DashboardDraftWidget;
  charts: BiChartSummary[];
  search?: PagedCatalog<BiChartSummary>;
  pinnedLabel?: string;
  readonly: boolean;
  onChange: (widget: DashboardDraftWidget) => void;
};

export function DashboardWidgetInspector({
  widget,
  charts,
  search,
  pinnedLabel,
  readonly,
  onChange
}: DashboardWidgetInspectorProps) {
  const chartOptions = charts
    .filter((chart) => chart.currentPublishedVersionId)
    .map((chart) => ({
      label: `${chart.name} (${chart.code})`,
      value: chart.currentPublishedVersionId ?? ''
    }));

  return (
    <Form scrollToFirstError={{ focus: true }} layout="vertical" className="bi-dashboard-widget-form">
      <Form.Item label="Widget key">
        <Input aria-label="Widget key" value={widget.widgetKey} disabled={readonly} onChange={(event) => onChange({ ...widget, widgetKey: event.target.value })} />
      </Form.Item>
      <Form.Item label="Chart">
        <Select
          style={{ width: '100%' }}
          {...(search?.selectProps ?? { showSearch: true, optionFilterProp: 'label', notFoundContent: '暂无已发布 Chart' })}
          labelRender={({ label, value }) => pinnedLabel ?? label ?? value}
          aria-label="Chart"
          value={widget.chartVersionId || undefined}
          disabled={readonly}
          placeholder="请选择 Chart"
          options={chartOptions}
          onChange={(value) => onChange({ ...widget, chartVersionId: value })}
        />
        {!readonly && search?.footer}
      </Form.Item>
      <Form.Item label="Widget 标题">
        <Input aria-label="Widget 标题" value={widget.title} disabled={readonly} onChange={(event) => onChange({ ...widget, title: event.target.value })} />
      </Form.Item>
      <div className="bi-dashboard-widget-size-row">
        <Form.Item label="起始列">
          <InputNumber aria-label="起始列" value={widget.x} min={0} max={12 - widget.w} precision={0} disabled={readonly} onChange={(value) => onChange({ ...widget, x: value ?? widget.x })} />
        </Form.Item>
        <Form.Item label="起始行">
          <InputNumber aria-label="起始行" value={widget.y} min={0} precision={0} disabled={readonly} onChange={(value) => onChange({ ...widget, y: value ?? widget.y })} />
        </Form.Item>
      </div>
      <div className="bi-dashboard-widget-size-row">
        <Form.Item label="宽度">
          <InputNumber aria-label="宽度" value={widget.w} min={widget.minW ?? 1} max={12 - widget.x} precision={0} disabled={readonly} onChange={(value) => onChange({ ...widget, w: Number(value ?? widget.w) })} />
        </Form.Item>
        <Form.Item label="高度">
          <InputNumber aria-label="高度" value={widget.h} min={widget.minH ?? 1} precision={0} disabled={readonly} onChange={(value) => onChange({ ...widget, h: Number(value ?? widget.h) })} />
        </Form.Item>
      </div>
    </Form>
  );
}
