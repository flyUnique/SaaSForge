import { requestJson } from './httpClient';
import { ledgerDecimalPattern } from './ledgerTypes';
import type { LedgerDefinitionView, LedgerGateway, LedgerLineage, LedgerPage, LedgerReference, LedgerValue, LedgerValueType } from './ledgerTypes';

const invalid = () => new Error('台账响应格式无效');
function object(raw: unknown): Record<string, unknown> {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) throw invalid();
  return raw as Record<string, unknown>;
}
function string(raw: unknown): string { if (typeof raw !== 'string') throw invalid(); return raw; }
function nonempty(raw: unknown): string { const value = string(raw); if (!value) throw invalid(); return value; }
function boolean(raw: unknown): boolean { if (typeof raw !== 'boolean') throw invalid(); return raw; }
function integer(raw: unknown): number { if (typeof raw !== 'number' || !Number.isSafeInteger(raw) || raw < 1) throw invalid(); return raw; }
function nullableString(raw: unknown): string | null { return raw === null ? null : string(raw); }
function array<T>(raw: unknown, parse: (value: unknown) => T): T[] { if (!Array.isArray(raw)) throw invalid(); return raw.map(parse); }
function valueType(raw: unknown): LedgerValueType {
  if (raw !== 'NULL' && raw !== 'TEXT' && raw !== 'NUMBER' && raw !== 'BOOLEAN' && raw !== 'DATE' && raw !== 'DATETIME') throw invalid();
  return raw;
}
function value(raw: unknown): LedgerValue {
  const item = object(raw); const type = valueType(item.type);
  if (type === 'NULL') { if (item.value != null) throw invalid(); return { type }; }
  const content = string(item.value);
  if (type === 'NUMBER' && !ledgerDecimalPattern.test(content)) throw invalid();
  if (type === 'BOOLEAN' && content !== 'true' && content !== 'false') throw invalid();
  if (type === 'DATE' && !/^\d{4}-\d{2}-\d{2}$/.test(content)) throw invalid();
  if ((type === 'DATE' || type === 'DATETIME') && !Number.isFinite(Date.parse(content))) throw invalid();
  return { type, value: content };
}
function values(raw: unknown): Record<string, LedgerValue> {
  return Object.fromEntries(Object.entries(object(raw)).map(([key, item]) => [key, value(item)]));
}
function definition(raw: unknown): LedgerDefinitionView {
  const item = object(raw);
  return {
    code: nonempty(item.code), version: nonempty(item.version), label: string(item.label),
    columns: array(item.columns, raw => { const column = object(raw); return { key: nonempty(column.key), label: string(column.label), type: valueType(column.type) }; }),
    dimensions: array(item.dimensions, nonempty),
    metrics: array(item.metrics, raw => {
      const metric = object(raw); if (metric.aggregate !== 'SUM' && metric.aggregate !== 'COUNT') throw invalid();
      return { key: nonempty(metric.key), label: string(metric.label), aggregate: metric.aggregate, field: nullableString(metric.field), unitDimensions: array(metric.unitDimensions, nonempty) };
    }),
    parameters: array(item.parameters, raw => { const parameter = object(raw); return { key: nonempty(parameter.key), type: valueType(parameter.type) }; })
  };
}
function page(raw: unknown): LedgerPage {
  const item = object(raw); const total = string(item.total); if (!/^\d+$/.test(total)) throw invalid();
  const pageSize = integer(item.pageSize); if (pageSize > 100) throw invalid();
  return {
    viewId: nonempty(item.viewId), snapshotId: nonempty(item.snapshotId), definition: definition(item.definition),
    groupBy: array(item.groupBy, nonempty), path: array(item.path, value), totals: values(item.totals),
    rows: array(item.rows, raw => { const row = object(raw); return { key: nonempty(row.key), values: values(row.values), metrics: values(row.metrics), drillable: boolean(row.drillable), traceable: boolean(row.traceable) }; }),
    total, pageNo: integer(item.pageNo), pageSize, refreshedAt: nonempty(item.refreshedAt), expiresAt: nonempty(item.expiresAt)
  };
}
function reference(raw: unknown): LedgerReference {
  const item = object(raw); return { type: nonempty(item.type), id: nonempty(item.id), version: nonempty(item.version) };
}
function lineage(raw: unknown): LedgerLineage {
  const item = object(raw);
  return {
    root: reference(item.root), truncated: boolean(item.truncated),
    nodes: array(item.nodes, raw => { const node = object(raw); return { reference: reference(node.reference), label: string(node.label), kind: string(node.kind), occurredAt: nullableString(node.occurredAt), actorLabel: nullableString(node.actorLabel) }; }),
    edges: array(item.edges, raw => { const edge = object(raw); return { from: reference(edge.from), to: reference(edge.to), relation: string(edge.relation) }; })
  };
}
const encode = encodeURIComponent;
const post = (body: unknown): RequestInit => ({ method: 'POST', body: JSON.stringify(body) });
export const defaultLedgerGateway: LedgerGateway = {
  catalog: async () => array(await requestJson<unknown>('/ledgers'), definition),
  query: async (code, command) => page(await requestJson<unknown>(`/ledgers/${encode(code)}/queries`, post(command))),
  view: async (id, pageNo, pageSize) => page(await requestJson<unknown>(`/ledger-views/${encode(id)}?${new URLSearchParams({ pageNo: String(pageNo), pageSize: String(pageSize) })}`)),
  drill: async (id, rowKey) => page(await requestJson<unknown>(`/ledger-views/${encode(id)}/drill`, post({ rowKey }))),
  lineage: async (id, rowKey) => lineage(await requestJson<unknown>(`/ledger-views/${encode(id)}/rows/${encode(rowKey)}/lineage`))
};
