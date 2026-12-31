import { createContext, useContext, useEffect, useId, useLayoutEffect, useMemo, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { UNSAFE_DataRouterContext, UNSAFE_DataRouterStateContext } from 'react-router-dom';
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
  hasPending: () => boolean;
  register: (editor: DraftGuard) => () => void;
  allowTenantChange: (tenantName?: string) => Promise<boolean>;
};

const DraftPendingContext = createContext(false);
const DraftContext = createContext<DraftRegistry | null>(null);

/** Tenant switches and logout can replace the route tree before router blockers run. */
export function DraftNavigationProvider({ children }: { children: ReactNode }) {
  const confirm = useConfirmAction();
  const { message } = useFeedback();
  const [pending, setPending] = useState(false);
  const editors = useRef(new Set<DraftGuard>()).current;
  const registry = useMemo<DraftRegistry>(() => {
    const hasPending = () => [...editors].some(editor => editor.pending);
    function busy() {
      if (!hasPending()) return false;
      message.warning('当前操作尚未完成，请完成后再切换租户。');
      return true;
    }
    return {
      editors,
      hasPending,
      register(editor) {
        editors.add(editor);
        if (editor.pending) setPending(true);
        return () => {
          editors.delete(editor);
          if (editor.pending) setPending(hasPending());
        };
      },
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
  return <DraftContext.Provider value={registry}>
    <DraftPendingContext.Provider value={pending}>{children}</DraftPendingContext.Provider>
  </DraftContext.Provider>;
}

export function useTenantChangeGuard() {
  return useContext(DraftContext)?.allowTenantChange;
}

/** Guard only user-initiated logout. Recovery and invalidated sessions must still clear immediately. */
export function useGuardedLogout(logout: () => void, sessionVersion: string | null) {
  const registry = useContext(DraftContext);
  const logoutBlocked = useContext(DraftPendingContext);
  const confirm = useConfirmAction();
  const confirmation = useRef<AbortController>();

  useLayoutEffect(() => () => {
    confirmation.current?.abort();
    confirmation.current = undefined;
  }, [logoutBlocked, sessionVersion]);

  function requestLogout() {
    if (confirmation.current || logoutBlocked || registry?.hasPending()) return;
    if (!registry?.editors.size) {
      logout();
      return;
    }
    const controller = new AbortController();
    confirmation.current = controller;
    void confirm({
      title: '放弃修改并退出登录？',
      content: '当前页面有未保存的修改，退出后将丢失本次输入。',
      okText: '放弃并退出',
      cancelText: '继续编辑',
      danger: true,
      signal: controller.signal
    }).then(approved => {
      if (confirmation.current !== controller) return;
      confirmation.current = undefined;
      if (approved && !registry.hasPending()) logout();
    });
  }

  return { requestLogout, logoutBlocked };
}

export function useDraftNavigationGuard(blocked: boolean, onBack?: () => void, { pending = false }: { pending?: boolean } = {}) {
  const hasRouter = useContext(UNSAFE_DataRouterContext) !== null;
  const confirm = useConfirmAction();
  const confirming = useRef(false);
  const registry = useContext(DraftContext);
  useLayoutEffect(() => {
    if (!registry || (!blocked && !pending)) return;
    return registry.register({ pending });
  }, [blocked, pending, registry]);
  useLayoutEffect(() => {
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

type DraftNavigationProps = { blocked: boolean; pending?: boolean };

/** Editors without a custom back button still need the router, session and unload guards together. */
export function DraftNavigationGuard({ blocked, pending = false }: DraftNavigationProps) {
  const { hasRouter } = useDraftNavigationGuard(blocked, undefined, { pending });
  return hasRouter ? <DraftRouteGuard blocked={blocked} pending={pending} /> : null;
}

export function DraftRouteGuard({ blocked, pending = false }: DraftNavigationProps) {
  // Inactive sibling overlays must not register an empty blocker over the active editor.
  return blocked || pending ? <ActiveDraftRouteGuard blocked={blocked} pending={pending} /> : null;
}

function ActiveDraftRouteGuard({ blocked, pending }: { blocked: boolean; pending: boolean }) {
  const router = useContext(UNSAFE_DataRouterContext)?.router;
  const key = useId();
  const blocker = useContext(UNSAFE_DataRouterStateContext)?.blockers.get(key);
  const confirm = useConfirmAction();
  const active = useRef(false);
  const ownerGeneration = useRef(0);
  const confirmation = useRef<AbortController>();
  const latestPending = useRef(pending);
  latestPending.current = pending;
  // React Router 6's useBlocker allocates its key in a passive effect. A Back
  // immediately after the first edit can arrive before its second render.
  // This component only exists while dirty or pending. Register at commit.
  useLayoutEffect(() => {
    if (!router) return;
    ownerGeneration.current += 1;
    router.getBlocker(key, () => true);
    return () => {
      router.deleteBlocker(key);
      ownerGeneration.current += 1;
      active.current = false;
      confirmation.current?.abort();
    };
  }, [key, router]);
  const latest = useRef(blocker);
  latest.current = blocker;
  useEffect(() => {
    if (pending || !blocked) {
      confirmation.current?.abort();
      if (blocker?.state === 'blocked') blocker.reset();
      return;
    }
    if (blocker?.state !== 'blocked' || active.current) return;
    active.current = true;
    const generation = ownerGeneration.current;
    const controller = new AbortController();
    confirmation.current = controller;
    void confirm({ ...leaveOptions, signal: controller.signal }).then(leave => {
      if (generation !== ownerGeneration.current) return;
      active.current = false;
      if (confirmation.current === controller) confirmation.current = undefined;
      if (latest.current?.state !== 'blocked') return;
      if (leave && !latestPending.current && !controller.signal.aborted) latest.current.proceed();
      else latest.current.reset();
    });
  }, [blocked, blocker, confirm, pending]);
  return null;
}
