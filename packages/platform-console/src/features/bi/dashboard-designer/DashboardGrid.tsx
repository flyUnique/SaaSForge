import ReactGridLayout, { noCompactor, verticalCompactor } from 'react-grid-layout';
import type { Layout } from 'react-grid-layout';
import { useLayoutEffect, useRef, useState } from 'react';

import type { BiDashboardLayout } from '../../../entities/bi/dashboardTypes';
import type { DashboardDraftWidget } from './dashboardLayoutModel';
import 'react-grid-layout/css/styles.css';
import './dashboardDesigner.css';

type DashboardGridProps = {
  widgets: DashboardDraftWidget[];
  layoutConfig?: BiDashboardLayout;
  chartLabelByVersionId?: Record<string, string>;
  selectedWidgetKey?: string;
  canWrite: boolean;
  onLayoutChange: (layout: Layout) => void;
  onSelectWidget: (widgetKey: string) => void;
  onUserChange?: () => void;
  acceptAutomaticLayout?: boolean;
};

export function DashboardGrid({
  widgets,
  layoutConfig = { gridColumns: 12, rowHeight: 32, gridGap: 8 },
  chartLabelByVersionId = {},
  selectedWidgetKey,
  canWrite,
  onLayoutChange,
  onSelectWidget,
  onUserChange,
  acceptAutomaticLayout = false
}: DashboardGridProps) {
  const containerRef = useRef<HTMLDivElement>(null);
  const [gridWidth, setGridWidth] = useState(960);
  const [gestureEditing, setGestureEditing] = useState(false);

  useLayoutEffect(() => {
    const node = containerRef.current;
    if (!node) {
      return undefined;
    }

    const applyWidth = (width: number) => {
      const nextWidth = Math.max(320, Math.floor(width || 0));
      if (Number.isFinite(nextWidth)) {
        setGridWidth(nextWidth);
      }
    };

    const measuredWidth = node.getBoundingClientRect().width || node.clientWidth;
    if (measuredWidth > 0) {
      applyWidth(measuredWidth);
    }

    const observer = new ResizeObserver((entries) => {
      applyWidth(entries[0]?.contentRect.width ?? 0);
    });
    observer.observe(node);
    return () => observer.disconnect();
  }, []);

  return (
    <div ref={containerRef} className="bi-dashboard-grid-shell">
      <ReactGridLayout
        width={gridWidth}
        layout={widgets.map((widget) => ({
          i: widget.widgetKey,
          x: widget.x,
          y: widget.y,
          w: widget.w,
          h: widget.h,
          minW: widget.minW ?? 1, minH: widget.minH ?? 1
        }))}
        gridConfig={{ cols: layoutConfig.gridColumns, rowHeight: layoutConfig.rowHeight, margin: [layoutConfig.gridGap, layoutConfig.gridGap], containerPadding: [0, 0] }}
        dragConfig={{ enabled: canWrite, bounded: true, handle: '.bi-widget-handle' }}
        resizeConfig={{ enabled: canWrite }}
        compactor={canWrite && (acceptAutomaticLayout || gestureEditing) ? verticalCompactor : noCompactor}
        onDragStart={() => setGestureEditing(true)}
        onResizeStart={() => setGestureEditing(true)}
        onLayoutChange={layout => { if (acceptAutomaticLayout) onLayoutChange(layout); }}
        onDragStop={(layout) => { onLayoutChange(layout); onUserChange?.(); setGestureEditing(false); }}
        onResizeStop={(layout) => { onLayoutChange(layout); onUserChange?.(); setGestureEditing(false); }}
      >
        {widgets.map((widget) => (
          <div
            key={widget.widgetKey}
            className={`bi-dashboard-widget${selectedWidgetKey === widget.widgetKey ? ' is-selected' : ''}`}
            role="button"
            tabIndex={0}
            onClick={() => onSelectWidget(widget.widgetKey)}
            onKeyDown={(event) => {
              if (event.key === 'Enter' || event.key === ' ') {
                event.preventDefault();
                onSelectWidget(widget.widgetKey);
              }
            }}
          >
            <div className="bi-widget-handle">
              <span className="bi-widget-title">{widget.title || widget.widgetKey}</span>
              <span className="bi-widget-size">{widget.w}×{widget.h}</span>
            </div>
            <div className="bi-widget-body">
              <span className="bi-widget-chart-label">
                {chartLabelByVersionId[widget.chartVersionId] ?? `Chart Version ${widget.chartVersionId}`}
              </span>
            </div>
          </div>
        ))}
      </ReactGridLayout>
    </div>
  );
}
