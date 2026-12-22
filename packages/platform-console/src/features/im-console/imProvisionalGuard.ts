import type { ImEvent } from '../../entities/im/events';
import { imAgUi } from '../../shared/api/im/imAgUi';
import { imError } from './imUi';
import type { ImVerification } from './imTimeline';

type Consumer = { signal: AbortSignal; current: () => boolean;
  verify: (anchor: ImEvent, verdict: ImVerification, error?: string) => void; canonical: () => void };
/** Reauthorizes cached display independently of the SSE cursor. Retains metadata, never another text copy. */
export function createImProvisionalGuard(conversationId: string, consumer: Consumer) {
  const attempts = new Map<string, ImEvent>();
  let closed = false; let probing: Promise<void> | undefined; let batchAbort: AbortController | undefined;
  const current = () => !closed && !consumer.signal.aborted && consumer.current();
  const matches = (anchor: ImEvent) => {
    const latest = attempts.get(anchor.runId!);
    return current() && latest?.cursor === anchor.cursor && latest.invocationId === anchor.invocationId && latest.attemptNo === anchor.attemptNo;
  };
  function apply(anchor: ImEvent, verdict: ImVerification, error?: string) {
    if (!matches(anchor)) return;
    consumer.verify(anchor, verdict, error);
    if (['ABORTED', 'EXPIRED', 'SOURCE_UNAVAILABLE', 'CANONICAL'].includes(verdict)) attempts.delete(anchor.runId!);
    if (verdict === 'CANONICAL') consumer.canonical();
  }
  async function runProbe() {
    const anchors = [...attempts.values()];
    if (!anchors.length || !current()) return;
    const abort = new AbortController(); batchAbort = abort; let timedOut = false;
    const parentAbort = () => abort.abort(); consumer.signal.addEventListener('abort', parentAbort, { once: true });
    const timer = setTimeout(() => { timedOut = true; abort.abort(); }, 5000);
    const aborted = new Promise<never>((_resolve, reject) => abort.signal.addEventListener('abort', () => reject(new DOMException('Probe aborted', 'AbortError')), { once: true }));
    try {
      await Promise.all(anchors.map(async (anchor) => {
        try {
          const page = await Promise.race([imAgUi.events(conversationId, { after: (BigInt(anchor.cursor) - BigInt('1')).toString(), limit: 1 }, abort.signal), aborted]);
          if (!matches(anchor)) return;
          const event = page.items.find((item) => item.cursor === anchor.cursor && item.runId === anchor.runId
            && item.invocationId === anchor.invocationId && item.attemptNo === anchor.attemptNo);
          const lifecycle = event?.lifecycle;
          if (!event || !lifecycle || lifecycle === 'ABORTED' || lifecycle === 'EXPIRED' || lifecycle === 'SOURCE_UNAVAILABLE' || lifecycle === 'CANONICAL') {
            apply(anchor, lifecycle === 'EXPIRED' || lifecycle === 'SOURCE_UNAVAILABLE' || lifecycle === 'CANONICAL' ? lifecycle : 'ABORTED');
          } else if (document.visibilityState === 'visible') apply(anchor, lifecycle);
        } catch (error) {
          apply(anchor, 'ERROR', timedOut ? '临时内容重新验证超时，已隐藏' : `临时内容重新验证失败，已隐藏：${imError(error)}`);
        }
      }));
    } finally { clearTimeout(timer); consumer.signal.removeEventListener('abort', parentAbort); batchAbort = undefined; }
  }
  function probe(): Promise<void> {
    if (probing) return probing;
    probing = runProbe().finally(() => { probing = undefined; });
    return probing;
  }
  function visibility() {
    for (const anchor of attempts.values()) apply(anchor, 'RECHECK');
    if (document.visibilityState === 'visible') void probe();
  }
  const watchdog = setInterval(() => { void probe(); }, 10000);
  document.addEventListener('visibilitychange', visibility);
  function close() {
    closed = true; clearInterval(watchdog); document.removeEventListener('visibilitychange', visibility);
    consumer.signal.removeEventListener('abort', close); batchAbort?.abort(); attempts.clear();
  }
  if (consumer.signal.aborted) close(); else consumer.signal.addEventListener('abort', close, { once: true });
  return {
    probe,
    anchors: () => [...attempts.values()],
    forget: (runId: string) => { attempts.delete(runId); },
    observe(event: ImEvent) {
      if (!current() || !event.runId) return;
      if (event.kind === 'MESSAGE' || event.lifecycle === 'CANONICAL') {
        const previous = attempts.get(event.runId); if (previous) apply(previous, 'CANONICAL'); return;
      }
      if (event.kind === 'RUN_TERMINAL') { if (event.state !== 'SUCCEEDED') attempts.delete(event.runId); return; }
      if (!event.kind.startsWith('STREAM_') || !event.invocationId) return;
      const previous = attempts.get(event.runId);
      if (previous && previous.invocationId !== event.invocationId && event.kind !== 'STREAM_STARTED') return;
      if (previous?.invocationId === event.invocationId && (event.attemptNo ?? 0) < (previous.attemptNo ?? 0)) return;
      if (['ABORTED', 'EXPIRED', 'SOURCE_UNAVAILABLE'].includes(event.lifecycle ?? '')) { attempts.delete(event.runId); return; }
      attempts.set(event.runId, { ...event, text: null });
      while (attempts.size > 16) attempts.delete(attempts.keys().next().value!);
    },
    close
  };
}
