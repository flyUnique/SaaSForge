import type {
  BiDatasetQueryColumn,
  DatasetParameterBinding
} from '../../../packages/platform-console/src/entities/bi/catalogTypes';
import { biScalarTypes, type BiScalarPayload } from '../../../packages/platform-console/src/entities/bi/commonTypes';
import {
  datasetColumnsFromOutputSchema,
  datasetLimits,
  datasetParametersFromSchema,
  parameterScalarType
} from '../../../packages/platform-console/src/features/bi/dataset-editor/datasetFormModel';
import { MockFailure, type Fields } from './runtime';

export const datasets = [
  ['SALES_DAILY', '销售日报'],
  ['RISK_DAILY', '风险日报'],
  ['ORDER_SUMMARY', '订单汇总'],
  ['REVENUE_MONTHLY', '月度收入'],
  ['REFUND_DETAIL', '退款明细'],
  ['CHANNEL_SALES', '渠道业绩'],
  ['CUSTOMER_RETENTION', '客户留存'],
  ['VISIT_DAILY', '访问日报'],
  ['WAREHOUSE_BALANCE', '仓库结存'],
  ['STOCK_AGE', '库存库龄'],
  ['PURCHASE_SUMMARY', '采购汇总'],
  ['DELIVERY_WEEKLY', '配送周报'],
  ['SALES_REGION', '地区销售'],
  ['PRODUCT_SUMMARY', '商品汇总'],
  ['SETTLEMENT_DAILY', '结算日报'],
  ['SERVICE_RESPONSE', '服务响应'],
  ['MEMBER_GROWTH', '会员增长'],
  ['ORDER_RETURN', '退货明细'],
  ['ORDER_FULFILMENT', '订单履约'],
  ['COLLECTION_DAILY', '收款日报'],
  ['STORE_PERFORMANCE', '门店业绩'],
  ['COUPON_USAGE', '优惠券使用'],
  ['DAILY_COST', '每日成本'],
  ['PROFIT_MONTHLY', '月度利润']
];

const types = { region: 'STRING', day: 'DATE', amount: 'DECIMAL', quantity: 'INTEGER' };
export const catalog = datasets.map(([code], index) => ({
  queryId: String(index + 1),
  queryCode: code.toLowerCase() + '_query',
  queryVersionId: String(index + 401),
  queryVersionDigest: 'demo-' + code,
  dataSourceId: '1',
  dataSourceVersionId: '601',
  dataScopeResourceCode: 'analytics:' + code.toLowerCase().replace(/_/g, '-'),
  dataScopeEnforcement: 'SQL_GUARD',
  parameterSchemaSnapshot: JSON.stringify({
    type: 'object',
    properties: ['RISK_DAILY', 'ORDER_SUMMARY', 'SALES_REGION'].includes(code) ? { region: { type: 'string' } } : {},
    required: ['RISK_DAILY', 'ORDER_SUMMARY'].includes(code) ? ['region'] : []
  }),
  outputSchemaSnapshot: JSON.stringify(
    Object.entries(code === 'VISIT_DAILY' ? { ...types, visited_at: 'DATETIME' } : types).map(([name, type]) => ({
      name,
      type,
      sensitive: false
    }))
  ),
  maxRows: 500,
  queryTimeoutSeconds: 15
}));

function currentQuery(id: unknown, entries: typeof catalog) {
  const query = entries.find((item) => item.queryVersionId === id);
  if (!query) throw new MockFailure('查询版本已不可用，请选择当前发布版本', 409, 'BI_DEPENDENCY_CHANGED');
  return query;
}

export function querySnapshot(id: unknown, entries = catalog, draft?: Fields) {
  const query = currentQuery(id, entries);
  if (draft) {
    const integer = (value: unknown) => (typeof value === 'number' ? value : null);
    try {
      datasetLimits(
        {
          maxRows: integer(draft.maxRows),
          queryTimeoutSeconds: integer(draft.queryTimeoutSeconds),
          cacheTtlSeconds: integer(draft.cacheTtlSeconds)
        },
        query
      );
    } catch (error) {
      if (!(error instanceof Error)) throw error;
      throw new MockFailure(error.message, 400, 'BI_DATASET_LIMIT_INVALID');
    }
  }
  const { queryVersionId, parameterSchemaSnapshot, outputSchemaSnapshot } = query;
  return { queryVersionId, parameterSchemaSnapshot, outputSchemaSnapshot };
}

export const sales = ['华东', '华南', '华北', '西南', '华中', '西北'].map((region, index) => ({
  region,
  day: '2026-12-0' + (index + 1),
  amount: [18260, 14680, 12540, 9570, 8400, 6380][index],
  quantity: String([213, 187, 152, 123, 115, 85][index])
}));

// Exchange writes JSON Schema names (number, string, ...), BI responses use typed scalars.
export function outputColumns(snapshot: string) {
  return datasetColumnsFromOutputSchema(snapshot).map((column) => {
    const raw = column.type.toUpperCase();
    const type = (raw === 'NUMBER' ? 'DECIMAL' : raw) as BiDatasetQueryColumn['type'];
    return { ...column, type };
  });
}

export type BiIssue = { code: string; message: string; path: string };
export function datasetIssues(version: Fields, entries: typeof catalog): BiIssue[] {
  const query = currentQuery(version.queryVersionId, entries);
  const issues: BiIssue[] = [];
  if (Number(version.maxRows) > query.maxRows || Number(version.queryTimeoutSeconds) > query.queryTimeoutSeconds) {
    issues.push({
      code: 'BI_DATASET_LIMIT_INVALID',
      message: '最大行数不得超过 ' + query.maxRows + '，查询超时不得超过 ' + query.queryTimeoutSeconds + ' 秒',
      path: 'limits'
    });
  }
  const fields = outputColumns(query.outputSchemaSnapshot);
  if (
    !fields.length ||
    new Set(fields.map((f) => f.name)).size !== fields.length ||
    fields.some((f) => f.sensitive || !biScalarTypes.includes(f.type))
  ) {
    issues.push({
      code: 'BI_DATASET_SCHEMA_INVALID',
      message: '请检查查询的输出列、数据类型和敏感字段',
      path: 'schema'
    });
  }
  const bindings = version.bindings as DatasetParameterBinding[];
  for (const parameter of datasetParametersFromSchema(query.parameterSchemaSnapshot)) {
    if (parameter.name.startsWith('__')) continue;
    const binding = bindings.find((b) => b.name === parameter.name);
    if (parameter.required && !binding)
      issues.push({
        code: 'BI_DATASET_PARAMETER_MISSING',
        message: '缺少绑定参数 ' + parameter.name,
        path: 'bindings'
      });
    if (binding && (binding.required !== parameter.required || (binding.type === 'FIXED' && binding.value == null)))
      issues.push({
        code: 'BI_DATASET_PARAMETER_TYPE_MISMATCH',
        message: '参数绑定与来源查询不匹配',
        path: parameter.name
      });
  }
  return issues;
}

type Sale = (typeof sales)[number];
function sampleColumn(name: string): name is keyof Sale {
  return Object.keys(types).includes(name);
}

// Values are local samples. Only the selected Query's declared output is returned.
function sampleValue({ name, type }: BiDatasetQueryColumn, row: Sale): BiScalarPayload {
  switch (type) {
    case 'DATE':
      return { type, value: row.day };
    case 'DATETIME':
      return { type: 'INSTANT', value: row.day + 'T00:00:00Z' };
    case 'BOOLEAN':
      return { type, value: row.amount >= 10000 };
    case 'INTEGER':
      return { type, value: name === 'amount' ? String(row.amount) : row.quantity };
    case 'DECIMAL':
      return { type, value: name === 'quantity' ? row.quantity : row.amount };
    case 'STRING':
      return { type, value: sampleColumn(name) ? String(row[name]) : row.region };
  }
}

export function datasetResult(
  version: Fields,
  body: Fields,
  rowLimitFailure = () => new MockFailure('BI result is too large', 400, 'BI_RESULT_TOO_LARGE')
) {
  const filters = (body.viewerFilterValues ?? {}) as Record<string, BiScalarPayload>;
  const parameters = datasetParametersFromSchema(String(version.parameterSchemaSnapshot));
  const columns = outputColumns(String(version.outputSchemaSnapshot));
  const allowed = new Set<string>();
  const invalid = () => new MockFailure('请检查预览参数的名称和类型', 400, 'BI_FILTER_INVALID');
  let data = sales;
  for (const binding of version.bindings as DatasetParameterBinding[]) {
    const { name, type, viewerFilterKey = name } = binding;
    let value = binding.value;
    if (type === 'VIEWER_FILTER') {
      allowed.add(viewerFilterKey);
      if (Object.prototype.hasOwnProperty.call(filters, viewerFilterKey)) {
        const input = filters[viewerFilterKey];
        if (input.value == null || input.type !== parameterScalarType(parameters.find((p) => p.name === name)))
          throw invalid();
        value = input.value;
      }
    }
    if (value == null) {
      if (binding.required) throw new MockFailure('缺少必填预览参数 ' + name, 400, 'BI_DATASET_PARAMETER_MISSING');
      continue;
    }
    if (sampleColumn(name)) data = data.filter((row) => String(row[name]) === String(value));
  }
  if (Object.keys(filters).some((key) => !allowed.has(key))) throw invalid();
  // JDBC rejects excess rows after query parameters have been applied. Returning a prefix changes aggregates.
  if (data.length > Number(version.maxRows)) throw rowLimitFailure();
  const rows = data.map((row) => ({
    values: Object.fromEntries(columns.map((col) => [col.name, sampleValue(col, row)]))
  }));
  return { rows, columns: columns.map((col) => col.name), refreshedAt: new Date().toISOString() };
}
