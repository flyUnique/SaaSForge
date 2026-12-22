import { useEffect } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';

import { DEFAULT_PAGE_QUERY, MAX_PAGE_SIZE } from '../../shared/api/pageTypes';
import type { PageQuery } from '../../shared/api/pageTypes';

export function readWorkflowListPage(params: URLSearchParams): PageQuery {
  const pageNo = Number(params.get('pageNo'));
  const pageSize = Number(params.get('pageSize'));
  return {
    pageNo: Number.isSafeInteger(pageNo) && pageNo > 0 ? pageNo : DEFAULT_PAGE_QUERY.pageNo,
    pageSize: Number.isSafeInteger(pageSize) && pageSize > 0 && pageSize <= MAX_PAGE_SIZE
      ? pageSize
      : DEFAULT_PAGE_QUERY.pageSize
  };
}

export function readWorkflowListOption<T extends string>(params: URLSearchParams, key: string, options: readonly T[]): T | undefined {
  const value = params.get(key);
  return options.find((option) => option === value);
}

export function useWorkflowListLocation(
  path: '/platform/workflow-templates' | '/platform/workflow-runs',
  filters: Record<string, string | undefined>,
  page: PageQuery
) {
  const location = useLocation();
  const navigate = useNavigate();
  const params = new URLSearchParams();
  for (const [key, value] of Object.entries(filters)) {
    if (value) params.set(key, value);
  }
  if (page.pageNo !== DEFAULT_PAGE_QUERY.pageNo) params.set('pageNo', String(page.pageNo));
  if (page.pageSize !== DEFAULT_PAGE_QUERY.pageSize) params.set('pageSize', String(page.pageSize));
  const query = params.toString();
  const returnTo = `${path}${query ? `?${query}` : ''}`;

  useEffect(() => {
    if (location.pathname === path && `${location.pathname}${location.search}` !== returnTo) {
      navigate(returnTo, { replace: true });
    }
  }, [location.pathname, location.search, navigate, path, returnTo]);

  return returnTo;
}
