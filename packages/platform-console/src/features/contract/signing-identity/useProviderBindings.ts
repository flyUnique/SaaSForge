import type { TableProps } from 'antd';
import { useEffect, useMemo, useReducer, useState } from 'react';
import type { EsignProviderReadinessPayload } from '../../../entities/contract/types';
import { checkProviderReadiness, type ProviderBindingPageQuery } from '../../../shared/api/contractApi';
import type { PageResult } from '../../../shared/api/pageTypes';
import { usePageRequest } from '../../../shared/hooks/usePageRequest';
import { usePaginationState } from '../../../shared/hooks/usePaginationState';

export function useProviderBindingPage<T>(
  enabled: boolean,
  list: (query: ProviderBindingPageQuery) => Promise<PageResult<T>>,
  failure: string
) {
  const { pageQuery, onTablePageChange, setPage } = usePaginationState({ pageSize: 10 });
  const query = useMemo<ProviderBindingPageQuery>(() => ({ ...pageQuery, provider: 'ESIGNBAO' }), [pageQuery]);
  const { page, loading, error, reload } = usePageRequest(enabled, list, query, failure, setPage);
  const pagination: TableProps['pagination'] = page.total > 10 ? {
    current: page.pageNo, pageSize: page.pageSize, total: page.total,
    showSizeChanger: true, showTotal: (total: number) => `共 ${total} 条`, onChange: onTablePageChange
  } : false;
  return { error, reload, table: { dataSource: page.items, loading, pagination } };
}

export function providerRefs(entityId: string, signerId: string, sealId?: string): EsignProviderReadinessPayload {
  return {
    provider: 'ESIGNBAO',
    accountSubjectRef: { type: 'CONTRACT_SIGNER_PROFILE', id: signerId },
    organizationSubjectRef: { type: 'CONTRACT_SIGNING_ENTITY', id: entityId },
    sealSubjectRef: sealId ? { type: 'CONTRACT_SEAL_PROFILE', id: sealId } : undefined
  };
}

type Bound = { entity: boolean; signer: boolean; seal: boolean };

/** A page of binding history is not an index of the current combination. */
async function checkCombination(request: EsignProviderReadinessPayload): Promise<Bound> {
  const { errors, ready } = await checkProviderReadiness(request);
  const refs = new Map([
    ['account', request.accountSubjectRef],
    ['organization', request.organizationSubjectRef],
    ['seal', request.sealSubjectRef]
  ]);
  const missing = new Set<string>();
  for (const { slot, subjectRef } of errors) {
    const expected = refs.get(slot);
    if (!expected || expected.id !== subjectRef.id || expected.type !== subjectRef.type) {
      throw new Error('签署身份与就绪检查结果不一致');
    }
    missing.add(slot);
  }
  if (ready !== (missing.size === 0)) throw new Error('就绪检查结果不完整');
  return {
    entity: !missing.has('organization'), signer: !missing.has('account'),
    seal: Boolean(request.sealSubjectRef) && !missing.has('seal')
  };
}

export function useBindingCheck(enabled: boolean, entityId?: string, signerId?: string, sealId?: string) {
  const [attempt, retry] = useReducer((value: number) => value + 1, 0);
  const query = useMemo(() => enabled && entityId && signerId
    ? { refs: providerRefs(entityId, signerId, sealId), attempt }
    : undefined, [enabled, entityId, signerId, sealId, attempt]);
  const [answer, setAnswer] = useState<{ query: typeof query; bound?: Bound }>();
  useEffect(() => {
    if (!query) return;
    let active = true;
    void checkCombination(query.refs).then(
      bound => { if (active) setAnswer({ query, bound }); },
      () => { if (active) setAnswer({ query }); }
    );
    return () => { active = false; };
  }, [query]);
  const current = query && answer?.query === query ? answer : undefined;
  return {
    pending: Boolean(query && !current),
    failed: Boolean(current && !current.bound),
    bound: current?.bound,
    retry
  };
}
