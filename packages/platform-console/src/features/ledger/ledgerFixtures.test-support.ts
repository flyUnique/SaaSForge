import type { LedgerDefinitionView, LedgerLineage, LedgerPage } from './types';

export const definition: LedgerDefinitionView = {
  code: 'sample', version: '1', label: '示例台账',
  columns: [{ key: 'currency', label: '币种', type: 'TEXT' }, { key: 'category', label: '类别', type: 'TEXT' }, { key: 'amount', label: '金额', type: 'NUMBER' }],
  dimensions: ['currency', 'category'],
  metrics: [{ key: 'sum', label: '金额合计', aggregate: 'SUM', field: 'amount', unitDimensions: ['currency'] }],
  parameters: [{ key: 'minimum', type: 'NUMBER' }, { key: 'active', type: 'BOOLEAN' }, { key: 'date', type: 'DATE' }, { key: 'at', type: 'DATETIME' }]
};
export function page(overrides: Partial<LedgerPage> = {}): LedgerPage {
  return {
    viewId: '90071992547409931', snapshotId: '90071992547409932', definition, groupBy: ['currency', 'category'], path: [],
    rows: [{ key: 'row-a', values: { currency: { type: 'TEXT', value: 'HKD' }, category: { type: 'NULL' } }, metrics: { sum: { type: 'NUMBER', value: '9007199254740993.123456789' } }, drillable: true, traceable: false }],
    totals: { sum: { type: 'NULL' } }, total: '2', pageNo: 1, pageSize: 1,
    refreshedAt: '2026-09-20T00:00:00Z', expiresAt: '2026-09-21T00:00:00Z', ...overrides
  };
}
export const lineage: LedgerLineage = {
  root: { type: 'SOURCE', id: 'source-1', version: 'v1' },
  nodes: [{ reference: { type: 'SOURCE', id: 'source-1', version: 'v1' }, label: '已核实来源', kind: '原始凭据', occurredAt: '2026-09-20T00:00:00Z', actorLabel: '审核人' }],
  edges: [], truncated: false
};
