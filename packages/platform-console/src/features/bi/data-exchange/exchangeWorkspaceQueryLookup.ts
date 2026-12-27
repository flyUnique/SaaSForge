import { isMutationRejected } from '../../../shared/api/mutationOutcome';
import {
  approveExchangeQueryVersion, submitExchangeQueryVersion, getExchangeQueryVersion, getLatestOpenExchangeQueryVersionId, listExchangeQueries, listExchangeQueriesForManagement,
  type ExchangeQuery, type ExchangeQueryVersion
} from '../../../shared/api/dataExchangeApi';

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

export function requireQueryVersion(version: ExchangeQueryVersion, queryId: string, versionId?: string, status?: ExchangeQueryVersion['status']) {
  if (versionId && version.versionId !== versionId) throw new Error('版本标识与请求不一致');
  if (version.resourceId !== queryId || version.resourceType !== 'QUERY') throw new Error('版本归属与当前 Query 不一致');
  if (status && version.status !== status) throw new Error('查询版本状态未确认，请重新打开查询核对');
}

export async function loadEditorQueryVersion(query: ExchangeQuery, explicitVersion: string | undefined,
  canApprove: boolean, isCurrent: () => boolean) {
  const open = !explicitVersion && canApprove ? await getLatestOpenExchangeQueryVersionId(query.id) : undefined;
  const published = query.currentPublishedVersionId;
  const id = explicitVersion ?? open ?? published;
  if (!id || !isCurrent()) return;
  const version = await getExchangeQueryVersion(id);
  if (!isCurrent()) return;
  requireQueryVersion(version, query.id, id);
  // A new save creates another draft. Older drafts can remain open after a later version is published.
  if (open && published && open !== published && version.status === 'DRAFT') {
    const current = await getExchangeQueryVersion(published);
    if (!isCurrent()) return;
    requireQueryVersion(current, query.id, published, 'PUBLISHED');
    if (current.versionNo > version.versionNo) return current;
  }
  return version;
}

export class QueryStatusUnknown extends Error {
  readonly versionId: string;

  constructor(versionId: string) {
    super('查询版本状态未确认，请重试读取原版本后再操作');
    this.versionId = versionId;
  }
}

/** A transition has a known native ID. Read that ID once after an uncertain write, without replaying the action. */
export async function transitionEditorQuery(version: ExchangeQueryVersion, next: 'PENDING_REVIEW' | 'PUBLISHED',
  isCurrent: () => boolean) {
  const submit = next === 'PENDING_REVIEW';
  const write = submit ? submitExchangeQueryVersion : approveExchangeQueryVersion;
  const { resourceId, versionId } = version;
  try {
    const result = await write(versionId);
    requireQueryVersion(result, resourceId, versionId, next);
    return result;
  } catch (cause) {
    if (!isCurrent() || isMutationRejected(cause)) throw cause;
    let actual: ExchangeQueryVersion;
    try {
      actual = await getExchangeQueryVersion(versionId);
      requireQueryVersion(actual, resourceId, versionId);
    } catch {
      throw new QueryStatusUnknown(versionId);
    }
    if (actual.status === next) return actual;
    if (actual.status !== version.status || actual.contentDigest !== version.contentDigest) {
      throw new QueryStatusUnknown(versionId);
    }
    throw new Error(submit ? '送审未完成，草稿已保留，请重新提交审核' : '审批未完成，原版本仍在待审核状态，请重新审批');
  }
}
