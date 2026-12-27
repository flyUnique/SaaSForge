import { useCallback, useEffect, useRef, useState } from 'react';
import * as api from '../../shared/api/metadataApplicationApi';
import { ApiError } from '../../shared/api/httpClient';
import { applicationErrorMessage } from './applicationErrors';

export function useMetadataApplication(installationId: string) {
  const [preview, setPreview] = useState<api.ApplicationPreviewView>();
  const [history, setHistory] = useState<api.ApplicationHistoryPage>();
  const [latest, setLatest] = useState<api.ApplicationReceiptView>();
  const [readingHistory, setReadingHistory] = useState(true);
  const [historyError, setHistoryError] = useState<string>();
  const [pending, setPending] = useState<string>();
  const [error, setError] = useState<string>();
  const [uncertain, setUncertain] = useState(false);
  const generation = useRef(0);
  const busy = useRef(false);
  const historySequence = useRef(0);
  const attempt = useRef<api.ApplicationConfirmInput>();
  const pageSize = 10;
  useEffect(() => {
    generation.current += 1;
    setPreview(undefined); setLatest(undefined); setHistory(undefined); setHistoryError(undefined); setError(undefined); setUncertain(false);
    attempt.current = undefined; busy.current = false;
    return () => { generation.current += 1; };
  }, [installationId]);
  const loadHistory = useCallback(async (requestedPage: number) => {
    const current = generation.current;
    const sequence = ++historySequence.current;
    const active = () => current === generation.current && sequence === historySequence.current;
    setReadingHistory(true);
    setHistoryError(undefined);
    try {
      const value = await api.listMetadataApplications(installationId, requestedPage, pageSize);
      if (!active()) return;
      setHistory(value);
      if (requestedPage === 1) {
        const currentReceipt = value.items[0]?.current;
        if (currentReceipt) setLatest((previous) => !previous || Date.parse(previous.appliedAt) <= Date.parse(currentReceipt.appliedAt) ? currentReceipt : previous);
      }
    } catch (caught) {
      if (active()) setHistoryError(applicationErrorMessage(caught));
    } finally {
      if (active()) setReadingHistory(false);
    }
  }, [installationId]);
  useEffect(() => { void loadHistory(1); }, [loadHistory]);

  const pageNo = history?.pageNo ?? 1;
  const historyUnavailable = readingHistory || Boolean(historyError);

  async function openPreview(applicationId?: string) {
    if (busy.current || uncertain || historyUnavailable) return;
    busy.current = true; setPending('preview'); setError(undefined); setPreview(undefined); attempt.current = undefined;
    const current = generation.current;
    try {
      const value = applicationId ? await api.previewMetadataApplicationRevert(applicationId) : await api.previewMetadataApplication(installationId);
      if (current === generation.current) {
        if (value.installationId !== installationId) throw new Error('安装记录已变化，请刷新页面。');
        setPreview(value);
      }
    } catch (caught) { if (current === generation.current) setError(applicationErrorMessage(caught)); }
    finally { if (current === generation.current) { busy.current = false; setPending(undefined); } }
  }
  async function confirm(reason: string, confirmedReplacements: api.ApplicationResourceKey[]): Promise<api.ApplicationReceiptView | undefined> {
    if (!preview || busy.current) return;
    busy.current = true; setPending('confirm'); setError(undefined);
    const current = generation.current;
    attempt.current ??= { previewId: preview.previewId, digest: preview.digest, idempotencyKey: crypto.randomUUID(), reason: reason.trim(), confirmedReplacements };
    const input = attempt.current;
    const accept = (receipt: api.ApplicationReceiptView) => {
      if (current !== generation.current) return undefined;
      if (receipt.installationId !== installationId) throw new Error('安装记录已变化，请刷新页面。');
      setLatest(receipt); setPreview(undefined); setUncertain(false); attempt.current = undefined;
      void loadHistory(1);
      return receipt;
    };
    try {
      if (uncertain) {
        try {
          const saved = await api.listMetadataApplications(installationId, 1, pageSize, input.idempotencyKey);
          if (current !== generation.current) return;
          if (saved.items[0]) return accept(saved.items[0].current);
        } catch { /* Retry the same command when receipt lookup cannot establish its outcome. */ }
        if (current !== generation.current) return;
      }
      return accept(preview.operation === 'REVERT'
        ? await api.revertMetadataApplication(preview.revertsApplicationId!, input) : await api.applyMetadataApplication(installationId, input));
    } catch (caught) {
      if (current !== generation.current) return;
      const unknownResult = !(caught instanceof ApiError) || caught.kind === 'network' || caught.kind === 'server';
      if (unknownResult) {
        try {
          const saved = await api.listMetadataApplications(installationId, 1, pageSize, input.idempotencyKey);
          if (current !== generation.current) return;
          if (saved.items[0]) return accept(saved.items[0].current);
        } catch { /* A failed receipt lookup cannot prove the mutation failed. Keep the same command for retry. */ }
        if (current === generation.current) { setUncertain(true); setError('尚未确认操作结果。可重试查询并提交，系统会复用同一操作凭据。'); }
      } else {
        attempt.current = undefined;
        setUncertain(false);
        setError(applicationErrorMessage(caught));
      }
    } finally { if (current === generation.current) { busy.current = false; setPending(undefined); } }
  }
  return { preview, history, latest, pageNo, pageSize, pending, error: error ?? historyError, uncertain,
    readingHistory, historyUnavailable, setPageNo: (page: number) => { void loadHistory(page); },
    refresh: () => { setError(undefined); return loadHistory(pageNo); }, openPreview, confirm,
    closePreview: () => { if (!busy.current && !uncertain) { setPreview(undefined); setError(undefined); } } };
}
