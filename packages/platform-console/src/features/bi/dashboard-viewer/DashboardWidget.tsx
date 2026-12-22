import { Button, Card, Space, Spin, Typography } from 'antd';

import type {
  BiDashboardChartView,
  BiDashboardLayout,
  BiDashboardWidget,
  BiWidgetResult
} from '../../../entities/bi/dashboardTypes';
import { BiChartRenderer } from '../visualization/BiChartRenderer';

type DashboardWidgetProps = {
  widget: BiDashboardWidget;
  layout?: BiDashboardLayout;
  chart?: BiDashboardChartView;
  result?: BiWidgetResult;
  onRetry: (widgetKey: string) => void;
  onDataClick: (widgetKey: string, params: unknown) => void;
};

export function DashboardWidget({
  widget,
  layout,
  chart,
  result,
  onRetry,
  onDataClick
}: DashboardWidgetProps) {
  const title = widget.titleOverride ?? chart?.chartName ?? widget.widgetKey;

  return (
    <Card
      className={layout ? 'bi-dashboard-widget bi-dashboard-grid-widget' : 'bi-dashboard-widget'}
      title={title}
      styles={layout ? {
        header: { flex: '0 0 auto', minHeight: 40, paddingInline: 12 },
        body: { minWidth: 0, minHeight: 0, flex: '1 1 auto', overflow: 'auto', padding: 8, display: 'flex', flexDirection: 'column' }
      } : undefined}
      style={{
        gridColumn: `${widget.x + 1} / span ${widget.w}`,
        gridRow: layout ? `${widget.y + 1} / span ${widget.h}` : undefined,
        minHeight: layout ? 0 : widget.h * 72
      }}
      extra={result?.status === 'ERROR' ? (
        <Space className="bi-print-hidden">
          <Button size="small" aria-label={`重试 ${widget.widgetKey}`} onClick={() => onRetry(widget.widgetKey)}>
            重试
          </Button>
        </Space>
      ) : undefined}
    >
      {!chart && <Typography.Text type="danger">图表定义缺失</Typography.Text>}
      {chart && !result && <Spin />}
      {chart && result && (
        <BiChartRenderer
          chartType={chart.chartType}
          widget={result}
          title={title}
          style={chart.style}
          fitContainer={Boolean(layout)}
          onDataClick={(params) => onDataClick(widget.widgetKey, params)}
        />
      )}
    </Card>
  );
}
