import { listExchangeQueries, listExchangeQueriesForManagement } from '../../../shared/api/dataExchangeApi';

/** No exact summary endpoint exists: walk the normal authorized pages and compare the native ID. */
export async function findWorkspaceQuery(id: string, canApprove: boolean, search: string, isCurrent: () => boolean = () => true) {
  const params = new URLSearchParams(search);
  const keyword = params.get('code')?.trim() || undefined;
  const pageSize = keyword ? 20 : 100;
  const list = canApprove ? listExchangeQueriesForManagement : listExchangeQueries;
  for (let pageNo = 1; ; pageNo += 1) {
    if (!isCurrent()) throw new Error('查询工作区上下文已变化');
    const result = await list({ pageNo, pageSize, keyword });
    if (!isCurrent()) throw new Error('查询工作区上下文已变化');
    if (result.pageNo !== pageNo || result.pageSize !== pageSize
      || result.totalPages !== Math.ceil(result.total / pageSize)
      || result.hasNext !== (pageNo < result.totalPages)) {
      throw new Error('查询分页响应不完整，请刷新后重试。');
    }
    const query = result.items.find(item => item.id === id);
    if (query) {
      const scope = params.get('scope');
      if (scope && scope !== query.metadataScope) throw new Error('Query 归属范围已变化，请返回列表重新打开。');
      return query;
    }
    if (!result.hasNext) break;
  }
  throw new Error('未在当前授权查询中找到该 Query。请返回列表定位该查询后重新打开工作区。');
}
