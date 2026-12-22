import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it } from 'vitest';

import type { BiDashboardDefinition } from '../../../entities/bi/dashboardTypes';
import { dashboardRendererSlots, resolveDashboardRenderer } from './dashboardRenderers';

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
});
