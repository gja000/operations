/**
 * ECharts 统一入口（按需引入）。
 *
 * AGENTS.md §0.10：图表库只此一套，禁止再引入第二套；按需注册以控制体积。
 * 新增图表类型时在此登记，禁止在业务组件里直接 import 'echarts'。
 */
import * as echarts from 'echarts/core'
// GraphChart 供监控拓扑视图（FR-OM-04）使用：CMDB 依赖关系渲染为关系图
import { BarChart, GraphChart, LineChart, PieChart } from 'echarts/charts'
import {
  DatasetComponent,
  GridComponent,
  LegendComponent,
  TitleComponent,
  TooltipComponent,
} from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

echarts.use([
  BarChart,
  GraphChart,
  LineChart,
  PieChart,
  DatasetComponent,
  GridComponent,
  LegendComponent,
  TitleComponent,
  TooltipComponent,
  CanvasRenderer,
])

export default echarts
