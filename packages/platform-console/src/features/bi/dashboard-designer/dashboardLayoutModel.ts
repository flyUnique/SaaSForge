import { getFirstCollision, verticalCompactor } from 'react-grid-layout';
import { BiFieldError } from '../resource-editor/biEditorFields';
import type { BiId } from '../../../entities/bi/commonTypes';

export type DashboardDraftWidget = {
  widgetKey: string;
  chartVersionId: BiId;
  x: number;
  y: number;
  w: number;
  h: number;
  title: string;
  minW?: number;
  minH?: number;
  visible?: boolean;
  refreshSeconds?: number;
};

export type DashboardDraftFilter = {
  filterKey: string;
  title: string;
  type: 'STRING' | 'NUMBER' | 'DATE' | 'DATETIME';
};

export type DashboardLayoutItem = {
  i: string;
  x: number;
  y: number;
  w: number;
  h: number;
};

export function toGridLayout(widgets: DashboardDraftWidget[]) {
  return widgets.map(({ widgetKey, x, y, w, h, minW, minH }) => ({
    i: widgetKey, x, y, w, h, minW: minW ?? 1, minH: minH ?? 1
  }));
}

// Inspector coordinates can deliberately leave empty rows. Only apply the
// grid's collision handling when an edit would place two widgets on one cell.
export function resolveWidgetCollisions(widgets: DashboardDraftWidget[]) {
  const layout = toGridLayout(widgets);
  if (!layout.some(item => getFirstCollision(layout, item))) return widgets;
  return applyGridLayout(widgets, verticalCompactor.compact(layout, 12));
}

export function applyGridLayout(
  widgets: DashboardDraftWidget[],
  layout: readonly DashboardLayoutItem[]
): DashboardDraftWidget[] {
  const byKey = new Map(layout.map((item) => [item.i, item]));
  return widgets.map((widget) => {
    const next = byKey.get(widget.widgetKey);
    if (!next) {
      return widget;
    }
    assertGridBounds(next.x, next.w);
    return {
      ...widget,
      x: next.x,
      y: Math.max(0, next.y),
      w: next.w,
      h: Math.max(1, next.h)
    };
  });
}

export function widgetKeyIssue(key: string, widgets: DashboardDraftWidget[], previous?: string) {
  if (!key.trim()) return new BiFieldError('widgetKey', '请填写包含字母或数字的 Widget key');
  if (key !== key.trim()) return new BiFieldError('widgetKey', 'Widget key 首尾不能有空格');
  if (key.length > 64) return new BiFieldError('widgetKey', 'Widget key 不能超过 64 个字符');
  if (key !== previous && widgets.some(item => item.widgetKey === key)) {
    return new BiFieldError('widgetKey', 'Widget key 必须唯一，请选择其他编码');
  }
}

export function widgetTitleIssue(title: string) {
  if (title.trim().length > 120) return new BiFieldError('widgetTitle', 'Widget 标题不能超过 120 个字符');
}

export function addWidget(
  widgets: DashboardDraftWidget[],
  widget: DashboardDraftWidget
): DashboardDraftWidget[] {
  const normalizedKey = normalizeWidgetKey(widget.widgetKey);
  const issue = widgetKeyIssue(normalizedKey, widgets) ?? widgetTitleIssue(widget.title);
  if (issue) throw issue;
  assertGridBounds(widget.x, widget.w);
  return [
    ...widgets,
    {
      ...widget,
      widgetKey: normalizedKey,
      y: Math.max(0, widget.y),
      h: Math.max(1, widget.h)
    }
  ];
}

export function dashboardCapacityIssues(input: {
  widgets: DashboardDraftWidget[];
  filters: DashboardDraftFilter[];
  uniqueDatasetVersionIds: string[];
}): string[] {
  const issues: string[] = [];
  if (input.widgets.length > 50) {
    issues.push('Widget 最多 50 个');
  }
  if (input.filters.length > 20) {
    issues.push('全局筛选器最多 20 个');
  }
  if (new Set(input.uniqueDatasetVersionIds).size > 20) {
    issues.push('唯一 Dataset Version 最多 20 个');
  }
  return issues;
}

export function normalizeWidgetKey(value: string): string {
  return value.trim()
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '');
}

function assertGridBounds(x: number, w: number) {
  if (!Number.isInteger(x) || !Number.isInteger(w) || x < 0 || w <= 0 || x + w > 12) {
    throw new Error('Widget 超出 12 列边界');
  }
}
