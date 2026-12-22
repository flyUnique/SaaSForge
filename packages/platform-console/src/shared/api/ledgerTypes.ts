export type LedgerValueType = 'NULL' | 'TEXT' | 'NUMBER' | 'BOOLEAN' | 'DATE' | 'DATETIME';
export type LedgerValue = { type: 'NULL'; value?: never } | { type: Exclude<LedgerValueType, 'NULL'>; value: string };
export type LedgerDefinitionView = {
  code: string;
  version: string;
  label: string;
  columns: { key: string; label: string; type: LedgerValueType }[];
  dimensions: string[];
  metrics: { key: string; label: string; aggregate: 'SUM' | 'COUNT'; field: string | null; unitDimensions: string[] }[];
  parameters: { key: string; type: LedgerValueType }[];
};
export type LedgerQuery = { version: string; parameters: Record<string, LedgerValue>; groupBy: string[]; idempotencyKey: string };
export type LedgerRow = { key: string; values: Record<string, LedgerValue>; metrics: Record<string, LedgerValue>; drillable: boolean; traceable: boolean };
export type LedgerPage = {
  viewId: string;
  snapshotId: string;
  definition: LedgerDefinitionView;
  groupBy: string[];
  path: LedgerValue[];
  rows: LedgerRow[];
  totals: Record<string, LedgerValue>;
  total: string;
  pageNo: number;
  pageSize: number;
  refreshedAt: string;
  expiresAt: string;
};
export type LedgerReference = { type: string; id: string; version: string };
export type LedgerLineage = {
  root: LedgerReference;
  nodes: { reference: LedgerReference; label: string; kind: string; occurredAt: string | null; actorLabel: string | null }[];
  edges: { from: LedgerReference; to: LedgerReference; relation: string }[];
  truncated: boolean;
};
/** Gateways enforce current authorization on every operation, including stored views. */
export type LedgerGateway = {
  catalog: () => Promise<LedgerDefinitionView[]>;
  query: (code: string, command: LedgerQuery) => Promise<LedgerPage>;
  view: (id: string, pageNo: number, pageSize: number) => Promise<LedgerPage>;
  drill: (id: string, rowKey: string) => Promise<LedgerPage>;
  lineage: (id: string, rowKey: string) => Promise<LedgerLineage>;
};

export const ledgerDecimalPattern = /^[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?$/;
