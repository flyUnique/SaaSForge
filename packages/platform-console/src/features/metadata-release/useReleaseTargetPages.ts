import { useEffect, useMemo, useState } from 'react';
import { listReleaseTargets, type ReleaseTargetView } from '../../shared/api/metadataReleaseApi';
import { usePagedOptions } from '../../shared/hooks/usePagedOptions';
import type { ReleaseBundleAccess } from './useReleaseBundleAccess';

const targetId = (target: ReleaseTargetView) => target.targetId;

function available(target: ReleaseTargetView, appCode: string) {
  return target.status === 'ACTIVE' && target.targetAppCode === appCode;
}

export function useReleaseTargetPages(open: boolean, { appCode, canReadTargets }: ReleaseBundleAccess) {
  const loader = useMemo(() => open && appCode && canReadTargets ? async (pageNo: number, signal: AbortSignal) => {
    const page = await listReleaseTargets(pageNo, 20, signal);
    return { ...page, items: page.items.filter(target => available(target, appCode)) };
  } : undefined, [open, appCode, canReadTargets]);
  const { items, reload, ...paging } = usePagedOptions(loader, targetId);
  const [created, setCreated] = useState<ReleaseTargetView[]>([]);
  const [selected, select] = useState<string>();

  useEffect(() => {
    select(undefined);
    setCreated([]);
  }, [loader]);

  const targets = !loader ? [] : !created.length ? items :
    [...created, ...items.filter(item => !created.some(target => target.targetId === item.targetId))];

  function add(target: ReleaseTargetView) {
    if (!loader || !appCode || !available(target, appCode)) return;
    setCreated(previous => [target, ...previous.filter(item => item.targetId !== target.targetId)]);
    select(target.targetId);
  }

  function refresh() {
    select(undefined);
    setCreated([]);
    reload();
  }

  return { ...paging, refresh, targets, selected: targets.find(target => target.targetId === selected)?.targetId, select, add };
}
