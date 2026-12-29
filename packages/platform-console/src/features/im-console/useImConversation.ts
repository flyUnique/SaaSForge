import { useEffect, useRef, useState } from 'react';
import type { ImAcceptance, ImConversation, ImDispatch, ImMember } from '../../entities/im/messages';
import type { ImReadState } from '../../entities/im/readProjections';
import { getAuthSessionVersion } from '../../shared/api/authSessionStorage';
import { ApiError } from '../../shared/api/httpClient';
import { imApi } from '../../shared/api/im/imApi';
import { imAgUi } from '../../shared/api/im/imAgUi';
import { createImStreamSession } from '../../shared/api/im/imStream';
import { createImProvisionalGuard } from './imProvisionalGuard';
import { applyImEvent, emptyImTimeline, mergeImMessages, verifyImProvisional } from './imTimeline';
import { imCursors } from './imHelpers';
import { imAborted, imDenied, imError } from './imUi';

/** A selected conversation owns its requests, history cursor and authenticated stream. */
export function useImConversation(id: string) {
  const [conversation, setConversation] = useState<ImConversation>();
  const [members, setMembers] = useState<ImMember[]>([]);
  const [dispatches, setDispatches] = useState<ImDispatch[]>([]);
  const [readState, setReadState] = useState<ImReadState>();
  const [timeline, setTimeline] = useState(emptyImTimeline);
  const [error, setError] = useState('');
  const [readError, setReadError] = useState('');
  const [membersError, setMembersError] = useState('');
  const [messagesError, setMessagesError] = useState('');
  const [catchUpError, setCatchUpError] = useState('');
  const [messageError, setMessageError] = useState('');
  const [dispatchesError, setDispatchesError] = useState('');
  const [metadataError, setMetadataError] = useState('');
  const [blocked, setBlocked] = useState(false);
  const [connection, setConnection] = useState('正在连接');
  const [historyLoading, setHistoryLoading] = useState(true);
  const [membersLoading, setMembersLoading] = useState(true);
  const [olderMessages, setOlderMessages] = useState<'available' | 'start'>();
  const [membersBusy, setMembersBusy] = useState(true);
  const [dispatchesBusy, setDispatchesBusy] = useState(true);
  const [moreMembers, setMoreMembers] = useState(true);
  const [moreDispatches, setMoreDispatches] = useState(true);
  const runtime = useRef<{ abort: AbortController; current: () => boolean; refresh: () => void; accepted: (result: ImAcceptance) => void; markRead: (sequence?: string) => void; revalidate: () => void; messages: () => void; members: () => void; dispatches: () => void; fail: (e: unknown) => void }>();
  useEffect(() => {
    const abort = new AbortController(); const session = getAuthSessionVersion();
    // A mode or permission change replaces the projection, not the authenticated stream.
    let generation = new AbortController();
    abort.signal.addEventListener('abort', () => generation.abort(), { once: true });
    let authority: string | undefined;
    let conversationVersion: bigint | undefined;
    let latestMetadata = 0;
    let readOrder = 0; const messageReads = new Map<string, number>(); let messagesCursor = '0'; let oldestCursor = '0'; let historyReady = false; let newerBusy = false; let membersCursor = '0'; let dispatchCursor = '0';
    let watermarkBusy = false; let displayedSequence: string | undefined; let watermarkReadOrder = 0;
    let messagesBusy = false; let readingMembers = false; let dispatchBusy = false;
    let dispatchPages = 0; let dispatchExhausted = false;
    let dispatchRefreshPending = false; let retryDispatchRefresh = false;
    const trackedDispatches = new Set<string>();
    let messagesRequest: AbortController | undefined;
    const pendingMessages = new Map<string, number>();
    const replayMessages = new Map<string, string | null>();
    const messageErrors = new Map<string, string>();
    let membersRetryPending = false;
    let historyRetryPending = false;
    let catchUpRetryPending = false;
    const timers = new Set<ReturnType<typeof setTimeout>>();
    function schedule(action: () => void, delay: number) {
      const timer = setTimeout(() => { timers.delete(timer); action(); }, delay); timers.add(timer);
    }
    const current = () => !abort.signal.aborted && getAuthSessionVersion() === session;
    const fail = (e: unknown) => {
      if (!current() || imAborted(e)) return;
      setError(imError(e));
      if (imDenied(e)) {
        setBlocked(true); setTimeline(emptyImTimeline()); setMembers([]); setDispatches([]); setConversation(undefined); setReadState(undefined);
        abort.abort();
      }
    };
    const readFailure = (e: unknown, epoch: AbortController, report: (message: string) => void) => {
      if (!current() || epoch !== generation || imAborted(e)) return;
      if (imDenied(e)) fail(e); else report(imError(e));
    };
    function replayMessage(referenceId: string, sequence: string | null) {
      // A fresh stream may replay the entire durable event log. Only hydrate the open window.
      if (!historyReady) { replayMessages.set(referenceId, sequence); return; }
      if (sequence === null || oldestCursor === '0' || BigInt(sequence) >= BigInt(oldestCursor)) void loadMessage(referenceId);
    }
    async function loadMessages() {
      if (messagesBusy || !current()) return;
      const request = new AbortController(); messagesRequest = request;
      messagesBusy = true; const epoch = generation; const order = ++readOrder; setHistoryLoading(true);
      const stop = () => request.abort(); epoch.signal.addEventListener('abort', stop, { once: true });
      try {
        const rows = await imAgUi.messages(id, { before: oldestCursor, limit: 20 }, request.signal);
        if (!current() || epoch !== generation || request.signal.aborted) return;
        oldestCursor = rows[0]?.sequenceNo ?? oldestCursor;
        if (!historyReady) messagesCursor = imCursors.messages(rows, messagesCursor);
        const more = rows.length === 20 && oldestCursor !== '1';
        setOlderMessages(more ? 'available' : historyReady ? 'start' : undefined);
        historyReady = true;
        const fresh = rows.filter((row) => (messageReads.get(row.id) ?? 0) <= order);
        fresh.forEach((row) => { messageReads.set(row.id, order); if (row.role !== 'USER' && row.runId) provisionalGuard.forget(row.runId); });
        setTimeline((previous) => mergeImMessages(previous, fresh));
        historyRetryPending = false;
        setMessagesError('');
        for (const [referenceId, sequence] of replayMessages) replayMessage(referenceId, sequence);
        replayMessages.clear();
      } catch (e) {
        if (!request.signal.aborted) readFailure(e, epoch, message => {
          historyRetryPending = true;
          setMessagesError(message);
        });
      }
      finally {
        epoch.signal.removeEventListener('abort', stop);
        if (messagesRequest === request) { messagesRequest = undefined; messagesBusy = false; if (current() && epoch === generation) setHistoryLoading(false); }
      }
    }
    async function catchUpMessages() {
      if (!historyReady) { await loadMessages(); return; }
      if (newerBusy || !current()) return;
      newerBusy = true; const epoch = generation;
      try {
        // Forward recovery has its own cursor; it never consumes an older-history page.
        let more = true;
        while (more && current() && epoch === generation) {
          const after = messagesCursor; const order = ++readOrder;
          const rows = await imAgUi.messages(id, { after, limit: 20 }, epoch.signal);
          if (!current() || epoch !== generation) return;
          const next = imCursors.messages(rows, after);
          more = rows.length === 20 && BigInt(next) > BigInt(after);
          messagesCursor = next;
          const fresh = rows.filter(row => (messageReads.get(row.id) ?? 0) <= order);
          fresh.forEach(row => { messageReads.set(row.id, order); if (row.role !== 'USER' && row.runId) provisionalGuard.forget(row.runId); });
          setTimeline(previous => mergeImMessages(previous, fresh));
        }
        catchUpRetryPending = false;
        setCatchUpError('');
      } catch (e) {
        readFailure(e, epoch, message => { catchUpRetryPending = true; setCatchUpError(message); });
      } finally { if (epoch === generation) newerBusy = false; }
    }
    async function loadMessage(referenceId: string) {
      const epoch = generation; const order = ++readOrder;
      pendingMessages.set(referenceId, order);
      try {
        const message = await imAgUi.message(id, referenceId, epoch.signal);
        if (!current() || epoch !== generation || pendingMessages.get(referenceId) !== order) return;
        if ((messageReads.get(message.id) ?? 0) <= order) {
          messageReads.set(message.id, order);
          if (message.role !== 'USER' && message.runId) provisionalGuard.forget(message.runId);
          setTimeline(state => mergeImMessages(state, [message]));
        }
        pendingMessages.delete(referenceId); messageErrors.delete(referenceId);
        setMessageError(messageErrors.values().next().value ?? '');
      } catch (e) {
        if (pendingMessages.get(referenceId) !== order) return;
        readFailure(e, epoch, message => {
          pendingMessages.delete(referenceId);
          messageErrors.set(referenceId, message);
          setMessageError(message);
        });
      }
    }
    async function loadMembers() {
      if (readingMembers || !current()) return;
      readingMembers = true; setMembersBusy(true); membersRetryPending = false; const epoch = generation;
      const query = { after: membersCursor, limit: 20 };
      const concurrentSnapshot = (e: unknown) => e instanceof ApiError && e.status === 409 && e.code === 'IM_CONCURRENT_CHANGE';
      try {
        let rows: ImMember[];
        try { rows = await imApi.members(id, query, epoch.signal); }
        catch (e) {
          // A read watermark can change the member snapshot during server authorization.
          // Only this known read conflict gets one fresh request at the identical cursor.
          if (!current() || epoch !== generation || !concurrentSnapshot(e)) throw e;
          rows = await imApi.members(id, query, epoch.signal);
        }
        if (!current() || epoch !== generation) return;
        membersCursor = imCursors.ids(rows, membersCursor); setMoreMembers(rows.length > 0);
        setMembers((old) => [...new Map([...old, ...rows].map((row) => [row.id, row])).values()]);
        setMembersError('');
      } catch (e) {
        if (!current() || epoch !== generation || imAborted(e)) return;
        if (imDenied(e)) fail(e);
        else {
          membersRetryPending = true;
          setMembersError(concurrentSnapshot(e) ? '成员状态刚刚发生变化，请刷新状态重新读取' : imError(e));
        }
      } finally {
        if (current() && epoch === generation) { readingMembers = false; setMembersBusy(false); setMembersLoading(false); }
      }
    }
    async function loadDispatches(reset = false) {
      if (!current()) return;
      if (dispatchBusy) { if (reset) dispatchRefreshPending = true; return; }
      dispatchBusy = true; setDispatchesBusy(true); const epoch = generation;
      try {
        const rows: ImDispatch[] = []; let cursor = reset ? '0' : dispatchCursor; let more = true;
        // Replay the terminal probe too. An unchanged refresh must not bring back a dead next button.
        const depth = reset ? Math.max(1, dispatchPages + Number(dispatchExhausted)) : 1;
        let populated = 0;
        for (let page = 0; page < depth; page++) {
          const batch = await imApi.dispatches(id, { after: cursor, limit: 20 }, epoch.signal);
          if (!current() || epoch !== generation) return;
          const next = imCursors.ids(batch, cursor);
          more = batch.length > 0 && BigInt(next) > BigInt(cursor);
          if (more) populated++;
          rows.push(...batch); cursor = next;
          if (!more) break;
        }
        // Accepted/current dispatch IDs are trustworthy cursors even beyond loaded history.
        // Fetch one authorized row and require an exact ID match; never widen the page limit.
        const targeted = await Promise.all([...trackedDispatches].filter(target => !rows.some(row => row.id === target)).map(async target => {
          const batch = await imApi.dispatches(id, imCursors.target(target), epoch.signal);
          return batch.filter(row => row.id === target);
        }));
        if (!current() || epoch !== generation) return;
        dispatchCursor = cursor; dispatchPages = (reset ? 0 : dispatchPages) + populated;
        dispatchExhausted = !more; retryDispatchRefresh = false;
        setMoreDispatches(more);
        const refreshed = [...rows, ...targeted.flat()];
        setDispatches((old) => [...new Map([...(reset ? [] : old), ...refreshed].map((row) => [row.id, row])).values()]);
        setDispatchesError('');
      } catch (e) {
        if (epoch === generation && current()) retryDispatchRefresh = reset;
        readFailure(e, epoch, setDispatchesError);
      } finally {
        if (epoch === generation && current()) {
          dispatchBusy = false; setDispatchesBusy(false);
          if (dispatchRefreshPending) {
            dispatchRefreshPending = false;
            schedule(() => { if (epoch === generation) void loadDispatches(true); }, 0);
          }
        }
      }
    }
    function trackDispatch(dispatchId: string | null) {
      if (!dispatchId || trackedDispatches.has(dispatchId)) return;
      trackedDispatches.add(dispatchId); void loadDispatches(true);
    }
    async function metadata() {
      if (!current()) return;
      const epoch = generation; const order = ++watermarkReadOrder;
      latestMetadata = order;
      let failed = false;
      // An earlier network error on either endpoint must never swallow a later denial on the other.
      const reject = (e: unknown) => {
        failed = true;
        if (order === latestMetadata || imDenied(e)) readFailure(e, epoch, setMetadataError);
      };
      await Promise.all([
        imApi.conversation(id, epoch.signal).then(next => {
          if (!current() || epoch !== generation) return;
          const version = BigInt(next.version);
          if (conversationVersion !== undefined && version < conversationVersion) return;
          const nextAuthority = `${next.mode}:${next.handlerId}`;
          if (authority !== undefined && authority !== nextAuthority) { revalidate(); return; }
          conversationVersion = version;
          authority = nextAuthority; setConversation(next); trackDispatch(next.activeDispatchId);
        }).catch(reject),
        imApi.readState(id, epoch.signal).then(read => {
          if (current() && epoch === generation && order === watermarkReadOrder) setReadState(read);
        }).catch(reject)
      ]);
      if (!failed && current() && epoch === generation && order === latestMetadata) setMetadataError('');
    }
    async function markRead(sequence?: string) {
      if (sequence) displayedSequence = sequence;
      const target = displayedSequence;
      if (!target || watermarkBusy || !current()) return;
      watermarkBusy = true; const epoch = generation;
      try {
        await imApi.markRead(id, { sequence: target }, epoch.signal);
        if (!current() || epoch !== generation) return;
        const order = ++watermarkReadOrder;
        const state = await imApi.readState(id, epoch.signal);
        if (current() && epoch === generation) {
          if (order === watermarkReadOrder) setReadState(state);
          setReadError('');
        }
      } catch (e) {
        if (current() && epoch === generation && !imAborted(e)) {
          if (imDenied(e)) fail(e); else setReadError(imError(e));
        }
      } finally {
        if (current() && epoch === generation) {
          watermarkBusy = false;
          // A newer displayed watermark gets one follow-up; failed identical watermarks
          // only retry on the user's refresh, never an unbounded automatic loop.
          if (displayedSequence && displayedSequence !== target) void markRead();
        }
      }
    }
    const reload = () => { void metadata(); void loadDispatches(true); };
    let reloadPending = false;
    function queueReload() {
      if (reloadPending) return;
      const epoch = generation;
      reloadPending = true;
      schedule(() => {
        if (epoch !== generation || !current()) return;
        reloadPending = false;
        reload();
      }, 0);
    }
    const refresh = () => {
      reload();
      void markRead();
      if (membersRetryPending) void loadMembers();
      if (historyRetryPending) void loadMessages();
      if (catchUpRetryPending) void catchUpMessages();
      for (const referenceId of messageErrors.keys()) {
        if (!pendingMessages.has(referenceId)) void loadMessage(referenceId);
      }
    };
    const revalidate = () => {
      if (!current()) return;
      generation.abort();
      generation = new AbortController();
      authority = undefined;
      conversationVersion = undefined;
      messagesRequest = undefined;
      messagesBusy = readingMembers = dispatchBusy = newerBusy = watermarkBusy = false;
      dispatchRefreshPending = reloadPending = false;
      pendingMessages.clear(); messageErrors.clear(); setMessageError('');
      historyRetryPending = false; catchUpRetryPending = false; setMessagesError(''); setCatchUpError('');
      setHistoryLoading(true); setMembersLoading(true); setOlderMessages(undefined);
      setMoreMembers(false); setMoreDispatches(false); setMetadataError(''); setDispatchesError('');
      trackedDispatches.clear(); dispatchPages = 0; dispatchExhausted = retryDispatchRefresh = false;
      displayedSequence = undefined; setReadError(''); setMembersError(''); membersRetryPending = false;
      for (const anchor of provisionalGuard.anchors()) provisionalGuard.forget(anchor.runId!);
      messageReads.clear(); replayMessages.clear(); messagesCursor = '0'; oldestCursor = '0'; historyReady = false; membersCursor = '0'; dispatchCursor = '0';
      setConversation(undefined); setTimeline(emptyImTimeline()); setMembers([]); setDispatches([]); setReadState(undefined);
      reload(); void loadMessages(); void loadMembers();
    };
    runtime.current = { abort, current, refresh, accepted: result => { trackDispatch(result.dispatchId); void loadMessage(result.messageId); reload(); }, markRead: sequence => { void markRead(sequence); }, revalidate, messages: () => { void loadMessages(); }, members: () => { void loadMembers(); }, dispatches: () => { void loadDispatches(retryDispatchRefresh); }, fail };
    reload(); void loadMessages(); void loadMembers();
    const provisionalGuard = createImProvisionalGuard(id, { signal: abort.signal, current,
      verify: (anchor, verdict, error) => setTimeline((state) => verifyImProvisional(state, anchor, verdict, error)),
      canonical: () => { void catchUpMessages(); reload(); }
    });
    const stream = createImStreamSession(id);
    let retry = 0;
    let attempted = false;
    async function connect() {
      if (!current()) return;
      const recovering = attempted; attempted = true;
      let received = false;
      const connected = () => {
        retry = 0; setConnection('实时连接');
        if (received) return;
        received = true;
        if (recovering) {
          const epoch = generation;
          // Replay cursors acknowledge frames, while canonical history reads can
          // fail independently. Re-read history once after transport recovery.
          const refresh = () => {
            if (!current() || epoch !== generation) return;
            // An older-page request remains independent of forward recovery.
            // Only replace a stalled bootstrap, whose cursor is not established yet.
            if (!historyReady) { messagesRequest?.abort(); messagesRequest = undefined; messagesBusy = false; }
            reload(); void catchUpMessages(); if (membersRetryPending) void loadMembers();
            for (const referenceId of new Set([...pendingMessages.keys(), ...messageErrors.keys()])) void loadMessage(referenceId);
          };
          schedule(refresh, 0);
        }
      };
      void provisionalGuard.probe();
      setConnection(retry ? '连接中断，正在重连' : '正在连接');
      try {
        await stream.connect({ signal: abort.signal, isCurrent: current,
          onHeartbeat: () => { connected(); void provisionalGuard.probe(); },
          onEvent: (event) => {
            connected();
            setTimeline((state) => applyImEvent(state, event)); provisionalGuard.observe(event);
            if (event.kind === 'MESSAGE' && event.referenceId) {
              replayMessage(event.referenceId, event.sequence);
            }
            if (event.kind === 'MODE') {
              // The server projects current mode + handler, not historical mode facts.
              // Identical authority preserves history; actual/unknown authority invalidates
              // sensitive messages immediately, independently of read-state availability.
              if (authority && event.authority === authority) void metadata();
              else revalidate();
            } else if (['QUEUE', 'DELIVERY', 'RUN_TERMINAL', 'ACTION', 'MESSAGE'].includes(event.kind)) queueReload();

          }
        });
      } catch (e) {
        if (!current() || imAborted(e)) return;
        if (imDenied(e)) { fail(e); return; }
        setConnection(`实时连接中断：${imError(e)}`);
      }
      if (current()) { retry++; schedule(() => { void connect(); }, Math.min(1000 * 2 ** Math.min(retry - 1, 5), 30000)); }
    }
    void connect();
    const metadataTimer = setInterval(reload, 10000);
    return () => { clearInterval(metadataTimer); abort.abort(); timers.forEach(clearTimeout); provisionalGuard.close(); runtime.current = undefined; };
  }, [id]);
  const highestDisplayed = timeline.messages.at(-1)?.sequenceNo;
  useEffect(() => {
    if (highestDisplayed) runtime.current?.markRead(highestDisplayed);
  }, [id, highestDisplayed]);
  const primaryError = error || messageError || messagesError || catchUpError;
  return { conversation, members, dispatches, readState, timeline,
    error: primaryError || dispatchesError || metadataError || membersError || readError,
    timelineError: primaryError || metadataError || readError,
    dispatchesError, membersError, membersBusy, dispatchesBusy, blocked, connection, historyLoading, membersLoading, membersFailed: Boolean(membersError), olderMessages, moreMembers, moreDispatches,
    loadMessages: () => runtime.current?.messages(), loadMembers: () => runtime.current?.members(), loadDispatches: () => runtime.current?.dispatches(),
    accepted: (result: ImAcceptance) => runtime.current?.accepted(result), revalidate: () => runtime.current?.revalidate(), refresh: () => runtime.current?.refresh(), fail: (e: unknown) => runtime.current?.fail(e), signal: () => runtime.current?.abort.signal };
}
