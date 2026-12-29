import { useCallback, useState } from 'react';
import type {
  FileParseFlowReadTarget,
  FileParseFlowNodeView,
  FileParseFlowSummary
} from '../../../shared/api/fileParsingToolFlowApi';
import {
  getFileParseFlowStructure,
  listFileParseFlowNodes,
  listFileParseFlowRuns,
  type FileParseFlowNodeQuery
} from '../../../shared/api/fileParsingToolFlowApi';
import type { PageQuery } from '../../../shared/api/pageTypes';
import { initialFlowPage } from './FileParseFlowPager';
import { useGoldenQuery } from '../golden/useGoldenQuery';
export function useFileParseFlowRuntime(
  target: FileParseFlowReadTarget,
  onForbidden?: () => void
) {
  const identity = JSON.stringify(target);
  const [page, setPage] = useState(initialFlowPage),
    [selectedFlowId, setFlowId] = useState<string>(),
    [selectedNodeId, setNodeId] = useState<string>();
  const [nodeQuery, setNodeQuery] = useState<FileParseFlowNodeQuery>({
    pageNo: 1,
    pageSize: 100,
    rootsOnly: true
  });
  const flows = useGoldenQuery(
    `${identity}:flows:${page.pageNo}:${page.pageSize}`,
    useCallback(
      (signal) => listFileParseFlowRuns(target, page, signal),
      [target, page]
    ),
    onForbidden
  );
  const visibleFlows =
    flows.data?.items.filter((item) =>
      target.kind === 'PRODUCTION'
        ? item.owner.ownerKind !== 'DEBUG_CASE' &&
          item.owner.requestId === target.requestId
        : item.owner.ownerKind === 'DEBUG_CASE' &&
          item.owner.runId === target.runId &&
          item.owner.runCaseId === target.runCaseId &&
          item.owner.side === target.side &&
          (!target.rootCode || item.owner.rootCode === target.rootCode)
    ) ?? [];
  // A parent refresh must close its children until the selection is confirmed
  // against the current result. Never fall back to a previous response.
  const flow = visibleFlows.find((item) => item.flowId === selectedFlowId);
  const structure = useGoldenQuery(
    flow ? `${identity}:${flow.flowId}:structure` : null,
    useCallback(
      (signal) => getFileParseFlowStructure(target, flow!.flowId, signal),
      [target, flow]
    ),
    onForbidden
  );
  const nodes = useGoldenQuery(
    flow
      ? `${identity}:${flow.flowId}:nodes:${JSON.stringify(nodeQuery)}`
      : null,
    useCallback(
      (signal) =>
        listFileParseFlowNodes(target, flow!.flowId, nodeQuery, signal),
      [target, flow, nodeQuery]
    ),
    onForbidden
  );
  function openFlow(value: FileParseFlowSummary) {
    setFlowId(value.flowId);
    setNodeId(undefined);
    setNodeQuery({ pageNo: 1, pageSize: 100, rootsOnly: true });
  }
  function queryNodes(query: FileParseFlowNodeQuery) {
    setNodeId(undefined);
    setNodeQuery(query);
  }
  const node = nodes.data?.items.find((item) => item.nodeId === selectedNodeId);
  return {
    flows,
    visibleFlows,
    page,
    setPage: (next: PageQuery) => {
      setPage(next);
      setFlowId(undefined);
      setNodeId(undefined);
    },
    flow,
    selectedFlowId,
    openFlow,
    structure,
    nodes,
    node,
    nodeQuery,
    selectNode: (value: FileParseFlowNodeView) => setNodeId(value.nodeId),
    queryNodes
  };
}
