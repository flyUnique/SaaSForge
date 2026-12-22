import { requestJson, requestJsonSource } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageResult, PageQuery } from './pageTypes';
import * as c from './fileParsingToolFlowRuntimeContract';
import * as w from './wire';
function parseFlowPage<T>(value: unknown, parse: w.Parser<T>): PageResult<T> {
  const page = parsePageResult(value, parse);
  if (page.pageSize > 100 || page.items.length > page.pageSize)
    throw new w.WireContractError('bounded Flow page');
  return page;
}
function base(target: c.FileParseFlowReadTarget) {
  return target.kind === 'PRODUCTION'
    ? `/file-parsing/requests/${w.id(target.requestId)}`
    : `/file-parsing/debug/runs/${w.id(target.runId)}/cases/${w.id(target.runCaseId)}`;
}
function path(target: c.FileParseFlowReadTarget, flowId: string) {
  return `${base(target)}/flows/${w.id(flowId)}`;
}
export async function listFileParseFlowRuns(
  target: c.FileParseFlowReadTarget,
  page: PageQuery,
  signal?: AbortSignal
) {
  const url =
    target.kind === 'PRODUCTION'
      ? `${base(target)}/stages/${w.id(target.receiptId)}/flows`
      : `${base(target)}/flows`;
  return requestJson<unknown>(`${url}?${toPageQuerySearchParams(page)}`, {
    signal
  }).then((value) => parseFlowPage(value, c.parseFlowSummary));
}
export async function getFileParseFlowStructure(
  target: c.FileParseFlowReadTarget,
  flowId: string,
  signal?: AbortSignal
) {
  return requestJson<unknown>(`${path(target, flowId)}/structure`, {
    signal
  }).then((value) => {
    const parsed = c.parseFlowStructure(value);
    if (parsed.nodes.length > 256)
      throw new w.WireContractError('static Flow budget');
    return parsed;
  });
}
export type FileParseFlowNodeQuery = PageQuery & {
  parentNodeId?: string;
  rootsOnly?: boolean;
  nodePath?: string;
  state?: c.FileParseFlowNodeView['state'];
  itemOrder?: number;
};
export async function listFileParseFlowNodes(
  target: c.FileParseFlowReadTarget,
  flowId: string,
  query: FileParseFlowNodeQuery,
  signal?: AbortSignal
) {
  const params = toPageQuerySearchParams(query);
  if (query.parentNodeId !== undefined)
    params.set('parentNodeId', w.id(query.parentNodeId));
  if (query.rootsOnly !== undefined)
    params.set('rootsOnly', String(w.boolean(query.rootsOnly)));
  if (query.nodePath !== undefined)
    params.set('nodePath', w.text(query.nodePath));
  if (query.state !== undefined)
    params.set('state', w.oneOf(c.flowNodeStates)(query.state));
  if (query.itemOrder !== undefined) {
    if (query.parentNodeId === undefined || w.integer(query.itemOrder) > 9999)
      throw new w.WireContractError('Flow item order');
    params.set('itemOrder', String(query.itemOrder));
  }
  return requestJson<unknown>(`${path(target, flowId)}/nodes?${params}`, {
    signal
  }).then((value) => parseFlowPage(value, c.parseFlowNode));
}
export async function listFileParseFlowAttempts(
  target: c.FileParseFlowReadTarget,
  flowId: string,
  nodeId: string,
  page: PageQuery,
  signal?: AbortSignal
) {
  return requestJson<unknown>(
    `${path(target, flowId)}/nodes/${w.id(nodeId)}/attempts?${toPageQuerySearchParams(page)}`,
    { signal }
  ).then((value) => parseFlowPage(value, c.parseFlowAttempt));
}
export async function listFileParseFlowItems(
  target: c.FileParseFlowReadTarget,
  flowId: string,
  nodeId: string,
  page: PageQuery,
  signal?: AbortSignal
) {
  return requestJson<unknown>(
    `${path(target, flowId)}/nodes/${w.id(nodeId)}/items?${toPageQuerySearchParams(page)}`,
    { signal }
  ).then((value) => parseFlowPage(value, c.parseFlowItem));
}
export async function listFileParseFlowDecisions(
  target: c.FileParseFlowReadTarget,
  flowId: string,
  nodeId: string,
  page: PageQuery,
  signal?: AbortSignal
) {
  return requestJson<unknown>(
    `${path(target, flowId)}/decisions?${toPageQuerySearchParams(page)}&nodeId=${w.id(nodeId)}`,
    { signal }
  ).then((value) => parseFlowPage(value, c.parseFlowDecision));
}
export async function listFileParseFlowDependencies(
  target: c.FileParseFlowReadTarget,
  flowId: string,
  nodeId: string,
  page: PageQuery,
  signal?: AbortSignal
) {
  return requestJson<unknown>(
    `${path(target, flowId)}/dependencies?${toPageQuerySearchParams(page)}&nodeId=${w.id(nodeId)}`,
    { signal }
  ).then((value) => parseFlowPage(value, c.parseFlowDependency));
}
export async function getFileParseFlowOutput(
  target: c.FileParseFlowReadTarget,
  flowId: string,
  nodeId: string,
  signal?: AbortSignal
) {
  return requestJsonSource(
    `${path(target, flowId)}/nodes/${w.id(nodeId)}/output`,
    { signal }
  ).then(c.parseFlowReadBody);
}
export async function getFileParseFlowDecisionEvidence(
  target: c.FileParseFlowReadTarget,
  flowId: string,
  decisionId: string,
  signal?: AbortSignal
) {
  return requestJsonSource(
    `${path(target, flowId)}/decisions/${w.id(decisionId)}/evidence`,
    { signal }
  ).then(c.parseFlowReadBody);
}
