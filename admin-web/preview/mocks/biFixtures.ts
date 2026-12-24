import { MockFailure, type Fields } from './runtime';

export const datasets = [
  ['sales_daily', '销售日报'],
  ['risk_daily', '风险日报'],
  ['order_summary', '订单汇总'],
  ['revenue_monthly', '月度收入'],
  ['refund_detail', '退款明细'],
  ['channel_sales', '渠道业绩'],
  ['customer_retention', '客户留存'],
  ['visit_daily', '访问日报'],
  ['warehouse_balance', '仓库结存'],
  ['stock_age', '库存库龄'],
  ['purchase_summary', '采购汇总'],
  ['delivery_weekly', '配送周报'],
  ['sales_region', '地区销售'],
  ['product_summary', '商品汇总'],
  ['settlement_daily', '结算日报'],
  ['service_response', '服务响应'],
  ['member_growth', '会员增长'],
  ['order_return', '退货明细'],
  ['order_fulfilment', '订单履约'],
  ['collection_daily', '收款日报'],
  ['store_performance', '门店业绩'],
  ['coupon_usage', '优惠券使用'],
  ['daily_cost', '每日成本'],
  ['profit_monthly', '月度利润']
];

const types = { region: 'STRING', day: 'DATE', amount: 'DECIMAL', quantity: 'INTEGER' };
export const catalog = datasets.map(([code], index) => ({
  queryId: String(index + 1),
  queryCode: code + '_query',
  queryVersionId: String(index + 401),
  queryVersionDigest: 'demo-' + code,
  dataSourceId: '1',
  dataSourceVersionId: '601',
  dataScopeResourceCode: 'analytics:' + code,
  dataScopeEnforcement: 'SQL_GUARD',
  parameterSchemaSnapshot: JSON.stringify({
    type: 'object',
    properties: index === 1 ? { region: { type: 'string' } } : {},
    required: index === 1 ? ['region'] : []
  }),
  outputSchemaSnapshot: JSON.stringify(Object.entries(types).map(([name, type]) => ({ name, type, sensitive: false }))),
  maxRows: 500,
  queryTimeoutSeconds: 15
}));

export function querySnapshot(id: unknown, entries = catalog) {
  const query = entries.find((item) => item.queryVersionId === id);
  if (!query) throw new MockFailure('请选择已发布查询');
  const { queryVersionId, parameterSchemaSnapshot, outputSchemaSnapshot } = query;
  return { queryVersionId, parameterSchemaSnapshot, outputSchemaSnapshot };
}

export const sales = ['华东', '华南', '华北', '西南', '华中', '西北'].map((region, index) => ({
  region,
  day: '2026-12-0' + (index + 1),
  amount: [18260, 14680, 12540, 9570, 8400, 6380][index],
  quantity: String([213, 187, 152, 123, 115, 85][index])
}));

export function datasetResult(version: Fields, body: Fields) {
  const region = (body.viewerFilterValues as Fields | undefined)?.region as Fields | undefined;
  const binding = (version.bindings as Fields[]).find((item) => item.name === 'region');
  const selected = region?.value || binding?.value;
  const rows = sales
    .filter((row) => !selected || row.region === selected)
    .slice(0, Number(version.maxRows))
    .map((row) => ({
      values: Object.fromEntries(
        Object.entries(row).map(([key, value]) => [key, { type: types[key as keyof typeof types], value }])
      )
    }));
  return { rows, columns: Object.keys(types), refreshedAt: new Date().toISOString() };
}
