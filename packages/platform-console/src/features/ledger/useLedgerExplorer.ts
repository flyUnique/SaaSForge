import { useEffect, useRef, useState } from 'react';
import { createIdempotencyKey } from '../agent-console/createIdempotencyKey';
import { initialLedgerParameters, ledgerDecimalPattern, normalizeLedgerGrouping } from './ledgerValues';
import type { LedgerDefinitionView, LedgerGateway, LedgerLineage, LedgerPage, LedgerQuery, LedgerValue } from './types';

type Retry = { label: string; run: () => void };
export function useLedgerExplorer(gateway: LedgerGateway, initialCode?: string, initialVersion?: string) {
  const generations = useRef({ page: 0, lineage: 0 });
  const pendingGeneration = useRef<number>();
  const [catalogAttempt, setCatalogAttempt] = useState(0);
  const [definitions, setDefinitions] = useState<LedgerDefinitionView[]>([]);
  const [selected, setSelected] = useState<LedgerDefinitionView>();
  const [parameters, setParameters] = useState<Record<string, LedgerValue>>({});
  const [groupBy, setGroupBy] = useState<string[]>([]);
  const [catalogLoading, setCatalogLoading] = useState(true);
  const [catalogError, setCatalogError] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const [retry, setRetry] = useState<Retry>();
  const [trail, setTrail] = useState<LedgerPage[]>([]);
  const [page, setPage] = useState<LedgerPage>();
  const [lineage, setLineage] = useState<LedgerLineage>();
  const [lineageOpen, setLineageOpen] = useState(false);
  const [lineageLoading, setLineageLoading] = useState(false);
  const [lineageError, setLineageError] = useState(false);
  const lineageTarget = useRef<{ viewId: string; rowKey: string }>();

  useEffect(() => {
    const counters = generations.current;
    const current = ++generations.current.page; ++generations.current.lineage;
    setCatalogLoading(true); setCatalogError(false); setDefinitions([]); setSelected(undefined);
    setPage(undefined); setTrail([]); setParameters({}); setGroupBy([]); setBusy(false);
    setError(undefined); setRetry(undefined); setLineageOpen(false); setLineage(undefined);
    gateway.catalog().then(items => {
      if (current !== generations.current.page) return;
      const first = initialCode ? items.find(item => item.code === initialCode && (!initialVersion || item.version === initialVersion)) : items[0];
      setDefinitions(items); setSelected(first); setParameters(initialLedgerParameters(first)); setGroupBy(first?.dimensions ?? []); setCatalogLoading(false);
    }).catch(() => { if (current === generations.current.page) { setCatalogError(true); setCatalogLoading(false); } });
    return () => { ++counters.page; ++counters.lineage; };
  }, [gateway, initialCode, initialVersion, catalogAttempt]);

  function closeLineage() {
    ++generations.current.lineage; setLineageOpen(false); setLineage(undefined); setLineageLoading(false);
    setLineageError(false); lineageTarget.current = undefined;
  }
  function invalidate() {
    ++generations.current.page; setPage(undefined); setTrail([]); setBusy(false); setError(undefined); setRetry(undefined); closeLineage();
  }
  function choose(definition: LedgerDefinitionView) {
    invalidate(); setSelected(definition); setParameters(initialLedgerParameters(definition)); setGroupBy(definition.dimensions);
  }
  function changeParameter(key: string, value: LedgerValue | undefined) {
    invalidate(); setParameters(previous => {
      const next = { ...previous }; if (value === undefined) delete next[key]; else next[key] = value; return next;
    });
  }
  function changeGrouping(next: string[]) { invalidate(); setGroupBy(normalizeLedgerGrouping(selected, next)); }
  function execute(load: () => Promise<LedgerPage>, ancestors: LedgerPage[], retryLabel: string) {
    if (pendingGeneration.current === generations.current.page) return;
    const current = ++generations.current.page; pendingGeneration.current = current; setBusy(true); setPage(undefined); setError(undefined); setRetry(undefined); closeLineage();
    let response: Promise<LedgerPage>;
    try { response = load(); } catch (caught) { response = Promise.reject(caught); }
    response.then(result => {
      if (current !== generations.current.page) return;
      pendingGeneration.current = undefined;
      setPage(result); setTrail([...ancestors, result]); setBusy(false);
    }).catch(() => {
      if (current !== generations.current.page) return;
      pendingGeneration.current = undefined;
      setBusy(false); setError('台账加载失败，请重试。若持续失败，请确认访问权限或重新查询。');
      setRetry({ label: retryLabel, run: () => execute(load, ancestors, retryLabel) });
    });
  }
  function query() {
    if (!selected || busy) return;
    const invalid = Object.entries(parameters).find(([, value]) => value.type === 'NUMBER' && !ledgerDecimalPattern.test(value.value));
    if (invalid) { setError(`${invalid[0]}：请输入有效数字`); return; }
    const command: LedgerQuery = { version: selected.version, parameters, groupBy, idempotencyKey: createIdempotencyKey('ledger') };
    execute(() => gateway.query(selected.code, command), [], '重试查询');
  }
  function drill(rowKey: string) {
    if (!page || busy) return;
    const parent = page; execute(() => gateway.drill(parent.viewId, rowKey), trail, '重试下钻');
  }
  function paginate(pageNo: number, pageSize: number) {
    if (!page || busy) return;
    const current = page; execute(() => gateway.view(current.viewId, pageNo, pageSize), trail.slice(0, -1), '重试加载');
  }
  function back(index: number) {
    const target = trail[index]; if (!target || busy) return;
    execute(() => gateway.view(target.viewId, target.pageNo, target.pageSize), trail.slice(0, index), '重试加载');
  }
  function loadLineage(target: { viewId: string; rowKey: string }) {
    const current = ++generations.current.lineage; lineageTarget.current = target;
    setLineageOpen(true); setLineageLoading(true); setLineageError(false); setLineage(undefined);
    gateway.lineage(target.viewId, target.rowKey).then(result => {
      if (current !== generations.current.lineage) return;
      setLineage(result); setLineageLoading(false);
    }).catch(() => { if (current === generations.current.lineage) { setLineageError(true); setLineageLoading(false); } });
  }
  return {
    definitions, selected, parameters, groupBy, catalogLoading, catalogError, busy, error, retry, page, trail,
    lineage, lineageOpen, lineageLoading, lineageError, choose, changeParameter, changeGrouping, query, drill, paginate, back, closeLineage,
    retryCatalog: () => setCatalogAttempt(value => value + 1),
    showLineage: (rowKey: string) => { if (page) loadLineage({ viewId: page.viewId, rowKey }); },
    retryLineage: () => { if (lineageTarget.current) loadLineage(lineageTarget.current); }
  };
}
