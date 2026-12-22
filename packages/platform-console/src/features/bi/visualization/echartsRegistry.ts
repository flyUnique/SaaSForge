import { BarChart, LineChart, PieChart } from 'echarts/charts';
import { AriaComponent, GridComponent, LegendComponent, TitleComponent, TooltipComponent } from 'echarts/components';
import { use } from 'echarts/core';
import { CanvasRenderer } from 'echarts/renderers';

let registered = false;

export function ensureEChartsRegistered() {
  if (registered) {
    return;
  }
  use([
    LineChart,
    BarChart,
    PieChart,
    GridComponent,
    TitleComponent,
    TooltipComponent,
    LegendComponent,
    AriaComponent,
    CanvasRenderer
  ]);
  registered = true;
}
