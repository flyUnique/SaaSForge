import { createContext, useContext, useEffect, useLayoutEffect, useMemo, useRef } from 'react';
import type { ReactNode } from 'react';
import { UNSAFE_DataRouterContext, useBlocker } from 'react-router-dom';
import { useConfirmAction, useFeedback } from '../design/useFeedback';

const leaveOptions = {
  title: '离开当前页面？',
  content: '当前有未保存的修改，离开后将丢失本次输入。',
  okText: '离开',
  cancelText: '继续编辑'
};

type DraftGuard = { pending: boolean };
type DraftRegistry = {
  editors: Set<DraftGuard>;
  allowTenantChange: (tenantName?: string) => Promise<boolean>;
};

const DraftContext = createContext<DraftRegistry | null>(null);

/** A tenant change can replace the entire route tree without a router transition. */
export function DraftNavigationProvider({ children }: { children: ReactNode }) {
  const confirm = useConfirmAction();
  const { message } = useFeedback();
  const editors = useRef(new Set<DraftGuard>()).current;
  const registry = useMemo<DraftRegistry>(() => {
    function busy() {
      if (![...editors].some(editor => editor.pending)) return false;
      message.warning('当前操作尚未完成，请完成后再切换租户。');
      return true;
    }
    return {
      editors,
      async allowTenantChange(tenantName) {
        if (busy()) return false;
        if (!editors.size) return true;
        const approved = await confirm({
          title: tenantName ? `切换到租户“${tenantName}”？` : '切换租户？',
          content: '切换成功后，当前页面未保存的修改将丢失。',
          okText: '放弃并切换',
          cancelText: '继续编辑',
          danger: true
        });
        // An autosave may have started while the dialog was open.
        return approved && !busy();
      }
    };
  }, [confirm, editors, message]);
  return <DraftContext.Provider value={registry}>{children}</DraftContext.Provider>;
}

export function useTenantChangeGuard() {
  return useContext(DraftContext)?.allowTenantChange;
}

export function useDraftNavigationGuard(blocked: boolean, onBack?: () => void, { pending = false }: { pending?: boolean } = {}) {
  const hasRouter = useContext(UNSAFE_DataRouterContext) !== null;
  const confirm = useConfirmAction();
  const confirming = useRef(false);
  const registry = useContext(DraftContext);
  useLayoutEffect(() => {
    if (!registry || (!blocked && !pending)) return;
    const state = { pending };
    registry.editors.add(state);
    return () => { registry.editors.delete(state); };
  }, [blocked, pending, registry]);
  useEffect(() => {
    if (!blocked && !pending) return;
    const preventUnload = (event: BeforeUnloadEvent) => { event.preventDefault(); event.returnValue = ''; };
    window.addEventListener('beforeunload', preventUnload);
    return () => window.removeEventListener('beforeunload', preventUnload);
  }, [blocked, pending]);
  return { hasRouter, onBack: async () => {
    if (pending || confirming.current) return;
    if (hasRouter || !blocked) { onBack?.(); return; }
    confirming.current = true;
    try { if (await confirm(leaveOptions)) onBack?.(); }
    finally { confirming.current = false; }
  } };
}

export function DraftRouteGuard({ blocked, pending = false }: { blocked: boolean; pending?: boolean }) {
  // Inactive sibling overlays must not register an empty blocker over the active editor.
  return blocked || pending ? <ActiveDraftRouteGuard blocked={blocked} pending={pending} /> : null;
}

function ActiveDraftRouteGuard({ blocked, pending }: { blocked: boolean; pending: boolean }) {
  const blocker = useBlocker(blocked || pending);
  const confirm = useConfirmAction();
  const active = useRef(false);
  const ownerGeneration = useRef(0);
  const confirmation = useRef<AbortController>();
  const latestPending = useRef(pending);
  latestPending.current = pending;
  useEffect(() => {
    ownerGeneration.current += 1;
    return () => { ownerGeneration.current += 1; active.current = false; confirmation.current?.abort(); };
  }, []);
  const latest = useRef(blocker);
  latest.current = blocker;
  useEffect(() => {
    if (pending || !blocked) {
      confirmation.current?.abort();
      if (blocker.state === 'blocked') blocker.reset();
      return;
    }
    if (blocker.state !== 'blocked' || active.current) return;
    active.current = true;
    const generation = ownerGeneration.current;
    const controller = new AbortController();
    confirmation.current = controller;
    void confirm({ ...leaveOptions, signal: controller.signal }).then(leave => {
      if (generation !== ownerGeneration.current) return;
      active.current = false;
      if (confirmation.current === controller) confirmation.current = undefined;
      if (latest.current.state !== 'blocked') return;
      if (leave && !latestPending.current && !controller.signal.aborted) latest.current.proceed();
      else latest.current.reset();
    });
  }, [blocked, blocker, confirm, pending]);
  return null;
}
