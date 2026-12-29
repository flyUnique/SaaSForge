import { Graph } from '@antv/x6';
import { Alert, Button, Card, Empty, Space, Tag, Typography } from 'antd';
import { useEffect, useRef, useSyncExternalStore } from 'react';
import {
  getAuthSessionVersion,
  subscribeAuthSession
} from '../../../shared/api/authSessionStorage';
import type {
  FileParseFlowReadTarget,
  FileParseFlowItemView
} from '../../../shared/api/fileParsingToolFlowApi';
import {
  isFlowNodePending,
  type FileParseFlowStructure
} from '../../../shared/api/fileParsingToolFlowRuntimeContract';
import { FileParseFlowOwnerSummary } from './FileParseFlowOwnerSummary';
import { usePageStepFocus } from '../../../shared/hooks/usePageStepFocus';
import { QueryFeedback } from '../golden/GoldenFeedback';
import { useFileParseFlowRuntime } from './useFileParseFlowRuntime';
import {
  FileParseFlowNodeDetails,
  FileParseFlowPager
} from './FileParseFlowNodeDetails';
type Props = {
  target: FileParseFlowReadTarget;
  onForbidden?: () => void;
  onLocateSource?: (item: FileParseFlowItemView) => void;
  onLocateField?: (pointer: string) => void;
};
const subscribe = (notify: () => void) => subscribeAuthSession(() => notify());
export function FileParseFlowRuntime(props: Props) {
  const targetKey = JSON.stringify(props.target);
  const target = useRef({ key: targetKey, value: props.target });
  if (target.current.key !== targetKey)
    target.current = { key: targetKey, value: props.target };
  const session = useSyncExternalStore(
    subscribe,
    getAuthSessionVersion,
    getAuthSessionVersion
  );
  return (
    <RuntimeSession
      key={`${session}:${targetKey}`}
      {...props}
      target={target.current.value}
    />
  );
}
function RuntimeSession({
  target,
  onForbidden,
  onLocateSource,
  onLocateField
}: Props) {
  const runtime = useFileParseFlowRuntime(target, onForbidden);
  const refreshing =
    runtime.flows.loading || runtime.structure.loading || runtime.nodes.loading;
  const { pager: refreshControls } = usePageStepFocus(refreshing);
  return (
    <Card title="Tool Flow 执行诊断" size="small">
      <Space direction="vertical" style={{ width: '100%' }}>
        {runtime.flows.data && !runtime.visibleFlows.length ? (
          <Empty description="当前页没有匹配的持久化 Tool Flow 实例。纯计算与普通 Processor 使用所属阶段或 Run/Case 的执行证明。" />
        ) : null}
        {runtime.visibleFlows.map((flow) => (
          <Space key={flow.flowId} wrap>
            <Button
              aria-pressed={runtime.flow?.flowId === flow.flowId}
              onClick={() => runtime.openFlow(flow)}
            >
              打开 Flow {flow.flowId}
            </Button>
            <Tag>{flow.state}</Tag>
            <FileParseFlowOwnerSummary owner={flow.owner} />
            <Typography.Text>{flow.waitReason ?? '无等待原因'}</Typography.Text>
          </Space>
        ))}
        <FileParseFlowPager
          label="Flow"
          page={runtime.flows.data}
          onChange={runtime.setPage}
          loading={runtime.flows.loading}
        />
        <Space wrap {...refreshControls} aria-busy={refreshing}>
          <QueryFeedback query={runtime.flows} />
          {runtime.selectedFlowId && (
            <Button
              disabled={refreshing || !!runtime.flows.error}
              onClick={runtime.flows.reload}
            >
              刷新执行状态
            </Button>
          )}
        </Space>
        {runtime.flow ? (
          <>
            <FileParseFlowOwnerSummary owner={runtime.flow.owner} />
            <Typography.Paragraph style={{ overflowWrap: 'anywhere' }}>
              计划摘要 {runtime.flow.planDigest} · generation{' '}
              {runtime.flow.generation} · 窗口 {runtime.flow.executionWindowNo}{' '}
              · 截止 {runtime.flow.deadline}
            </Typography.Paragraph>
            {runtime.flow.state === 'BLOCKED_UNKNOWN' ? (
              <Alert
                type="warning"
                message="存在未确认原生结果，恢复只查询原始事实。"
              />
            ) : null}
            <QueryFeedback query={runtime.structure} />
            {runtime.structure.data ? (
              <FileParseFlowStaticGraph
                structure={runtime.structure.data}
                onSelect={(nodePath) =>
                  runtime.queryNodes({ pageNo: 1, pageSize: 100, nodePath })
                }
              />
            ) : null}
            <Space wrap>
              <Button
                onClick={() =>
                  runtime.queryNodes({
                    pageNo: 1,
                    pageSize: 100,
                    rootsOnly: true
                  })
                }
              >
                返回根节点
              </Button>
            </Space>
            <QueryFeedback query={runtime.nodes} />
            {runtime.nodes.data ? (
              <Typography.Text>
                本页待推进{' '}
                {runtime.nodes.data.items.filter(isFlowNodePending).length} ·
                已终止或未选择{' '}
                {
                  runtime.nodes.data.items.filter(
                    (node) => !isFlowNodePending(node)
                  ).length
                }
              </Typography.Text>
            ) : null}
            {runtime.nodes.data && !runtime.nodes.data.items.length ? (
              <Empty description="当前筛选下暂无节点实例" />
            ) : null}
            {runtime.nodes.data?.items.map((node) => (
              <Card key={node.nodeId} size="small">
                <Space wrap>
                  <Button
                    aria-pressed={runtime.node?.nodeId === node.nodeId}
                    onClick={() => runtime.selectNode(node)}
                  >
                    查看节点 {node.nodeId}
                  </Button>
                  <Tag>
                    {node.state === 'NOT_SELECTED'
                      ? '未选择 · NOT_SELECTED'
                      : node.state}
                  </Tag>
                  <span>
                    {node.kind} · {node.nodePath}
                  </span>
                  <span>集合项 {node.itemOrder ?? '无'}</span>
                  {node.kind !== 'TOOL' ? (
                    <Button
                      onClick={() =>
                        runtime.queryNodes({
                          pageNo: 1,
                          pageSize: 100,
                          parentNodeId: node.nodeId
                        })
                      }
                    >
                      展开子节点 {node.nodeId}
                    </Button>
                  ) : null}
                </Space>
                {node.errorCode ? (
                  <Typography.Paragraph>
                    {node.errorType} · {node.errorCode}
                  </Typography.Paragraph>
                ) : null}
              </Card>
            ))}
            <FileParseFlowPager
              label="节点"
              page={runtime.nodes.data}
              loading={runtime.nodes.loading}
              onChange={(pageNo) =>
                runtime.queryNodes({ ...runtime.nodeQuery, pageNo })
              }
            />
            {runtime.node ? (
              <FileParseFlowNodeDetails
                key={`${runtime.flow.flowId}:${runtime.flow.generation}:${runtime.node.nodeId}:${runtime.node.currentAttempt}:${runtime.node.acceptedAttemptId}:${runtime.node.state}`}
                target={target}
                flowId={runtime.flow.flowId}
                node={runtime.node}
                onForbidden={onForbidden}
                onLocateSource={onLocateSource}
                onLocateField={onLocateField}
                onExpandItem={(item) =>
                  runtime.queryNodes({
                    pageNo: 1,
                    pageSize: 100,
                    parentNodeId: item.foreachNodeId,
                    itemOrder: item.stableOrder
                  })
                }
              />
            ) : null}
          </>
        ) : null}
      </Space>
    </Card>
  );
}
export function FileParseFlowStaticGraph({
  structure,
  onSelect,
  hint = '冻结静态图（点击节点查看分页实例）'
}: {
  structure: FileParseFlowStructure;
  onSelect: (nodePath: string) => void;
  hint?: string;
}) {
  const element = useRef<HTMLDivElement>(null),
    select = useRef(onSelect);
  select.current = onSelect;
  useEffect(() => {
    if (!element.current) return;
    const graph = new Graph({
      container: element.current,
      width: 980,
      height: Math.max(240, structure.nodes.length * 64 + 32),
      interacting: false,
      panning: true
    });
    const depths = new Map<string, number>();
    structure.nodes.forEach((node) =>
      depths.set(
        node.nodePath,
        node.parentPath ? (depths.get(node.parentPath) ?? 0) + 1 : 0
      )
    );
    graph.fromJSON({
      nodes: structure.nodes.map((node, index) => ({
        id: node.nodePath,
        shape: 'rect',
        x: 20 + (depths.get(node.nodePath) ?? 0) * 180,
        y: 20 + index * 64,
        width: 168,
        height: 48,
        label: `${node.kind}\n${node.logicalId}`,
        attrs: { body: { rx: 6, ry: 6 }, label: { fontSize: 12 } }
      })),
      edges: structure.nodes
        .filter((node) => node.parentPath)
        .map((node) => ({ source: node.parentPath!, target: node.nodePath }))
    });
    graph.on('node:click', ({ node }) => select.current(node.id));
    return () => graph.dispose();
  }, [structure]);
  return (
    <section aria-label="冻结静态图">
      <Typography.Text>{hint}</Typography.Text>
      <div
        tabIndex={0}
        role="region"
        aria-label="静态图局部滚动区域"
        style={{ maxWidth: '100%', overflow: 'auto', maxHeight: 380 }}
      >
        <div
          ref={element}
          style={{
            width: 980,
            height: Math.max(240, structure.nodes.length * 64 + 32)
          }}
        />
      </div>
      <Space wrap>
        {structure.nodes.map((node) => (
          <Button key={node.nodePath} onClick={() => onSelect(node.nodePath)}>
            {node.logicalId} · {node.kind}
          </Button>
        ))}
      </Space>
    </section>
  );
}
