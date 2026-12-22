import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';

import type { BiDashboardDefinition } from '../../../entities/bi/dashboardTypes';
import { DashboardGridRenderer, buildDashboardRendererSlots, dashboardRendererContracts, dashboardRendererSlots, registerDashboardRenderer, resolveDashboardRenderer } from './dashboardRenderers';

describe('dashboard renderer boundary', () => {
  afterEach(cleanup);

  it('requires a retired business renderer to be explicitly registered', () => {
    const definition = {
      renderer: { rendererType: 'CUSTOM', rendererKey: 'DAILY_OPERATION_REPORT', rendererConfig: {} }
    } as BiDashboardDefinition;
    const Renderer = resolveDashboardRenderer(definition);
    render(<Renderer definition={definition} rendererConfig={{}} rendererOptions={{}}
      slotsByKey={new Map()} widgetsByKey={new Map()} onRetryWidget={() => undefined} onDataClick={() => undefined} />);
    expect(screen.getByText('看板渲染组件不可用')).toBeInTheDocument();
  });

  it('binds only explicit slot names rather than legacy business widget fields', () => {
    expect(dashboardRendererSlots({ overviewWidgetKey: 'widget-1', orderFunnelWidgetKey: 'widget-2' })).toEqual({});
    expect(dashboardRendererSlots({ slots: { result: ' widget-1 ' } })).toEqual({ result: 'widget-1' });
  });

  it('exports only contracts for actual registered programs and rejects duplicate programs', () => {
    const registration = {
      rendererKey: 'CONTRACT_EXTENSION', contractVersion: 'v2', label: '扩展',
      dataSlots: [{ slotKey: 'main', label: '主内容', required: true }, { slotKey: 'secondary', label: '其他', required: false }],
      optionFields: [{ optionKey: 'density', label: '密度', required: true }],
      render: () => <p>扩展</p>
    };
    const unregister = registerDashboardRenderer(registration);
    try {
      expect(dashboardRendererContracts()).toContainEqual({
        rendererKey: 'CONTRACT_EXTENSION', contractVersion: 'v2',
        dataSlots: { main: true, secondary: false }, optionFields: { density: true }
      });
      expect(() => registerDashboardRenderer(registration)).toThrow('BI_DASHBOARD_RENDERER_DUPLICATE');
    } finally { unregister(); }
    expect(dashboardRendererContracts().some((entry) => entry.rendererKey === 'CONTRACT_EXTENSION')).toBe(false);
  });

  it('renders an explicitly registered extension with configured data and removes it on disposal', () => {
    const definition: BiDashboardDefinition = {
      dashboardId: '1', dashboardCode: 'TEST', dashboardName: '测试看板', dashboardVersionId: '2', revisionNo: 1,
      title: '测试看板', layout: { gridColumns: 12, rowHeight: 32, gridGap: 8 },
      renderer: { rendererType: 'CUSTOM', rendererKey: 'TEST_EXTENSION', rendererConfig: { slots: { value: 'widget-1' } } },
      widgets: [{ widgetKey: 'widget-1', chartVersionId: 'version-1', x: 0, y: 0, w: 4, h: 3 }],
      chartsByWidgetKey: {}, filters: [], filterBindings: [], isDefault: false, displayOrder: 0
    };
    const unregister = registerDashboardRenderer({
      rendererKey: 'TEST_EXTENSION', contractVersion: 'v1', label: '测试扩展', dataSlots: [{ slotKey: 'value', label: '值', required: true }],
      render: ({ slotsByKey }) => <p>{slotsByKey.get('value')?.widgetKey}</p>
    });
    try {
      const Renderer = resolveDashboardRenderer(definition);
      render(<Renderer definition={definition} rendererConfig={{}} rendererOptions={{}}
        slotsByKey={buildDashboardRendererSlots(definition, new Map())} widgetsByKey={new Map()}
        onRetryWidget={() => undefined} onDataClick={() => undefined} />);
      expect(screen.getByText('widget-1')).toBeInTheDocument();
    } finally {
      unregister();
    }
    cleanup();
    const Renderer = resolveDashboardRenderer(definition);
    render(<Renderer definition={definition} rendererConfig={{}} rendererOptions={{}}
      slotsByKey={new Map()} widgetsByKey={new Map()} onRetryWidget={() => undefined} onDataClick={() => undefined} />);
    expect(screen.getByText('看板渲染组件不可用')).toBeInTheDocument();
  });
  it('renders a native GRID definition with exact layout units and stable visual reading order', () => {
    const definition: BiDashboardDefinition = {
      dashboardId: '701', dashboardCode: 'native', dashboardName: 'Native', dashboardVersionId: '702', revisionNo: 2,
      title: 'Native', layout: { gridColumns: 12, rowHeight: 40, gridGap: 12 }, renderer: { rendererType: 'GRID', rendererConfig: {} },
      widgets: [
        { widgetKey: 'later', chartVersionId: '602', x: 0, y: 5, w: 6, h: 3, titleOverride: 'Later' },
        { widgetKey: 'first', chartVersionId: '601', x: 6, y: 1, w: 6, h: 2, titleOverride: 'First' },
        { widgetKey: 'hidden', chartVersionId: '603', x: 0, y: 1, w: 6, h: 2, visible: false }
      ], chartsByWidgetKey: {}, filters: [], filterBindings: [], isDefault: false, displayOrder: 0
    };
    const { container } = render(<DashboardGridRenderer definition={definition} rendererConfig={{}} rendererOptions={{}} slotsByKey={new Map()} widgetsByKey={new Map()} onRetryWidget={() => undefined} onDataClick={() => undefined} />);
    expect(container.querySelector('.bi-dashboard-grid')).toHaveStyle({ gridTemplateColumns: 'repeat(12, minmax(0, 1fr))', gridAutoRows: '40px', gap: '12px' });
    const cards = container.querySelectorAll('.bi-dashboard-widget');
    expect(cards).toHaveLength(2);
    expect(cards[0]).toHaveTextContent('First');
    expect((cards[0].querySelector('.ant-card-body') as HTMLElement).style.overflow).toBe('auto');
    expect(cards[0]).toHaveStyle({ gridColumn: '7 / span 6', gridRow: '2 / span 2' });
    expect(cards[1]).toHaveTextContent('Later');
    expect(cards[1]).toHaveStyle({ gridColumn: '1 / span 6', gridRow: '6 / span 3' });
  });

});
