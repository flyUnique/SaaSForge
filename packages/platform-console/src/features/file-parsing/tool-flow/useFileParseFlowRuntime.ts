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
import { useGoldenQuery } from '../golden/useGoldenQuery';
export function useFileParseFlowRuntime(
  target: FileParseFlowReadTarget,
  onForbidden?: () => void
) {
  const identity = JSON.stringify(target);
  const [pageNo, setPage] = useState(1),
    [flow, setFlow] = useState<FileParseFlowSummary>(),
    [node, setNode] = useState<FileParseFlowNodeView>();
  const [nodeQuery, setNodeQuery] = useState<FileParseFlowNodeQuery>({
    pageNo: 1,
    pageSize: 100,
    rootsOnly: true
  });
  const flows = useGoldenQuery(
    `${identity}:flows:${pageNo}`,
    useCallback(
      (signal) =>
        listFileParseFlowRuns(target, { pageNo, pageSize: 100 }, signal),
      [target, pageNo]
    ),
    onForbidden
  );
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
  function openFlow(value: FileParseFlowSummary) {
    setFlow(value);
    setNode(undefined);
    setNodeQuery({ pageNo: 1, pageSize: 100, rootsOnly: true });
  }
  function queryNodes(query: FileParseFlowNodeQuery) {
    setNode(undefined);
    setNodeQuery(query);
  }
  const currentFlow =
    visibleFlows.find((value) => value.flowId === flow?.flowId) ?? flow;
  const currentNode =
    nodes.data?.items.find((value) => value.nodeId === node?.nodeId) ?? node;
  return {
    flows,
    visibleFlows,
    pageNo,
    setPage: (page: number) => {
      setPage(page);
      setFlow(undefined);
      setNode(undefined);
    },
    flow: currentFlow,
    openFlow,
    structure,
    nodes,
    node: currentNode,
    nodeQuery,
    selectNode: setNode,
    queryNodes
  };
}
