import { useCallback, useLayoutEffect, useState } from 'react';
import { Alert, Button, Card, Input, Space, Tag, Typography } from 'antd';
import { useFlowBodyReader } from './useFlowBodyReader';
import { revealDiagnostic } from '../diagnostics/revealDiagnostic';
import { useOverlayFocusRestore } from '../../../shared/hooks/useOverlayFocusRestore';
import type {
  FileParseFlowReadTarget,
  FileParseFlowNodeView,
  FileParseFlowItemView
} from '../../../shared/api/fileParsingToolFlowApi';
import {
  getFileParseFlowDecisionEvidence,
  getFileParseFlowOutput,
  listFileParseFlowAttempts,
  listFileParseFlowDecisions,
  listFileParseFlowDependencies,
  listFileParseFlowItems
} from '../../../shared/api/fileParsingToolFlowApi';
import { QueryFeedback } from '../golden/GoldenFeedback';
import { useGoldenQuery } from '../golden/useGoldenQuery';
import { FileParseFlowPager, initialFlowPage } from './FileParseFlowPager';
export function FileParseFlowNodeDetails({
  target,
  flowId,
  node,
  onForbidden,
  onExpandItem,
  onLocateSource,
  onLocateField
}: {
  target: FileParseFlowReadTarget;
  flowId: string;
  node: FileParseFlowNodeView;
  onForbidden?: () => void;
  onExpandItem: (item: FileParseFlowItemView) => void;
  onLocateSource?: (item: FileParseFlowItemView) => void;
  onLocateField?: (pointer: string) => void;
}) {
  const identity = `${JSON.stringify(target)}:${flowId}:${node.nodeId}`;
  const [attemptPage, setAttemptPage] = useState(initialFlowPage),
    [decisionPage, setDecisionPage] = useState(initialFlowPage),
    [itemPage, setItemPage] = useState(initialFlowPage),
    [dependencyPage, setDependencyPage] = useState(initialFlowPage);
  const { body, setBody, readButton, panel } = useFlowBodyReader<string>();

  const attempts = useGoldenQuery(
    `${identity}:attempts:${attemptPage.pageNo}:${attemptPage.pageSize}`,
    useCallback(
      (signal) =>
        listFileParseFlowAttempts(
          target,
          flowId,
          node.nodeId,
          attemptPage,
          signal
        ),
      [target, flowId, node.nodeId, attemptPage]
    ),
    onForbidden
  );
  const decisions = useGoldenQuery(
    `${identity}:decisions:${decisionPage.pageNo}:${decisionPage.pageSize}`,
    useCallback(
      (signal) =>
        listFileParseFlowDecisions(
          target,
          flowId,
          node.nodeId,
          decisionPage,
          signal
        ),
      [target, flowId, node.nodeId, decisionPage]
    ),
    onForbidden
  );
  const items = useGoldenQuery(
    node.kind === 'FOREACH'
      ? `${identity}:items:${itemPage.pageNo}:${itemPage.pageSize}`
      : null,
    useCallback(
      (signal) =>
        listFileParseFlowItems(target, flowId, node.nodeId, itemPage, signal),
      [target, flowId, node.nodeId, itemPage]
    ),
    onForbidden
  );
  const dependencies = useGoldenQuery(
    `${identity}:dependencies:${dependencyPage.pageNo}:${dependencyPage.pageSize}`,
    useCallback(
      (signal) =>
        listFileParseFlowDependencies(
          target,
          flowId,
          node.nodeId,
          dependencyPage,
          signal
        ),
      [target, flowId, node.nodeId, dependencyPage]
    ),
    onForbidden
  );
  return (
    <Card size="small" title={`节点 ${node.nodeId} · ${node.kind}`}>
      <div
        style={{
          display: 'flex',
          flexDirection: 'column',
          gap: 8,
          width: '100%'
        }}
      >
        <Typography.Text>
          {node.nodePath} · {node.state} · 实例顺序 {node.itemOrder ?? '无'}
        </Typography.Text>
        {node.state === 'BLOCKED_UNKNOWN' ? (
          <Alert
            type="warning"
            message="原生调用结果未知，等待所属系统确认；不会重放或自动切备用。"
          />
        ) : null}
        {node.errorCode ? (
          <Alert
            type="error"
            message={`${node.errorType ?? ''} ${node.errorCode}`}
          />
        ) : null}
        {node.nextRunAt ? (
          <Typography.Text>下次可推进时间 {node.nextRunAt}</Typography.Text>
        ) : null}
        {node.reuseDecisionId ? (
          <Typography.Text>复用决策 {node.reuseDecisionId}</Typography.Text>
        ) : null}
        <Typography.Title level={5}>实际尝试</Typography.Title>
        <FileParseFlowPager
          key="pager-尝试"
          label="尝试"
          query={attempts}
          page={attemptPage}
          onChange={setAttemptPage}
        />
        {attempts.data?.items.map((attempt) => (
          <Card key={attempt.attemptId} size="small">
            <Space wrap>
              <Tag>{attempt.outcome}</Tag>
              <span>
                尝试 {attempt.attemptNo} · {attempt.attemptId}
              </span>
              <span>
                Job {attempt.jobId}/{attempt.jobAttempt}
              </span>
            </Space>
            {attempt.nativeReference ? (
              <Typography.Paragraph>
                原生调用 {attempt.nativeReference.kind}{' '}
                {attempt.nativeReference.id} · {attempt.nativeReference.use} ·
                slot {attempt.nativeReference.slot}
              </Typography.Paragraph>
            ) : (
              <Typography.Paragraph>
                本地计算，无原生副作用
              </Typography.Paragraph>
            )}
            <Typography.Paragraph>
              窗口 {attempt.executionWindowNo} · generation{' '}
              {attempt.flowGeneration} · {attempt.errorCode ?? '无错误码'}
              {attempt.reusedFromAttemptId
                ? ` · 原始尝试 ${attempt.reusedFromAttemptId}`
                : ''}
            </Typography.Paragraph>
          </Card>
        ))}
        {attempts.data && !attempts.data.items.length ? (
          <Typography.Text type="secondary">
            暂无 Tool 尝试；控制节点的依据见决策。
          </Typography.Text>
        ) : null}
        <Typography.Title level={5}>决策与 EVAL 依据</Typography.Title>
        <FileParseFlowPager
          key="pager-决策"
          label="决策"
          query={decisions}
          page={decisionPage}
          onChange={(next) => {
            setBody((current) => (current === 'OUTPUT' ? current : undefined));
            setDecisionPage(next);
          }}
        />
        {decisions.data?.items.map((decision) => (
          <Card key={decision.decisionId} size="small">
            <Typography.Paragraph>
              {decision.type} · {decision.selectedCode ?? '无分支选择'} ·{' '}
              {decision.occurredAt}
            </Typography.Paragraph>
            <Typography.Paragraph style={{ overflowWrap: 'anywhere' }}>
              规则 {decision.ruleDigest} · 输入 {decision.inputDigest} · 证据{' '}
              {decision.evidenceDigest}
            </Typography.Paragraph>
            {decision.originalAttemptId ? (
              <Typography.Paragraph>
                原始尝试 {decision.originalAttemptId} · 来源决策{' '}
                {decision.reuseSourceDecisionId ?? '无'}
              </Typography.Paragraph>
            ) : null}
            <Button {...readButton(decision.decisionId)}>
              读取决策依据 {decision.decisionId}
            </Button>
          </Card>
        ))}
        {node.kind === 'FOREACH' ? (
          <>
            <Typography.Title level={5}>
              冻结集合（按原始稳定顺序）
            </Typography.Title>
            <FileParseFlowPager
              key="pager-集合项"
              label="集合项"
              query={items}
              page={itemPage}
              onChange={setItemPage}
            />
            {items.data?.items.map((item) => (
              <Card key={item.itemId} size="small">
                <Typography.Paragraph>
                  集合项 {item.stableOrder} · 来源 {item.sourceKind}{' '}
                  {item.sourceId}
                </Typography.Paragraph>
                <Typography.Paragraph style={{ overflowWrap: 'anywhere' }}>
                  来源摘要 {item.sourceDigest}
                </Typography.Paragraph>
                <Space wrap>
                  <Button onClick={() => onExpandItem(item)}>
                    查看集合项 {item.stableOrder} 的节点
                  </Button>
                  {onLocateSource ? (
                    <Button onClick={() => onLocateSource(item)}>
                      定位来源 {item.sourceId}
                    </Button>
                  ) : null}
                </Space>
              </Card>
            ))}
          </>
        ) : null}
        <Typography.Title level={5}>依赖与来源</Typography.Title>
        <FileParseFlowPager
          key="pager-依赖"
          label="依赖"
          query={dependencies}
          page={dependencyPage}
          onChange={setDependencyPage}
        />
        {dependencies.data?.items.map((dependency) => (
          <Typography.Paragraph
            key={dependency.dependencyId}
            style={{ overflowWrap: 'anywhere' }}
          >
            {dependency.referenceRole} · {dependency.referenceKind}{' '}
            {dependency.referenceId} · {dependency.contentDigest}
          </Typography.Paragraph>
        ))}
        <Button disabled={node.state !== 'SUCCEEDED'} {...readButton('OUTPUT')}>
          读取节点正文
        </Button>
        {body ? (
          <FlowProtectedBody
            key={`${identity}:${body}`}
            target={target}
            flowId={flowId}
            nodeId={node.nodeId}
            decisionId={body === 'OUTPUT' ? undefined : body}
            {...panel}
            onForbidden={onForbidden}
            onLocateField={onLocateField}
          />
        ) : null}
      </div>
    </Card>
  );
}
function FlowProtectedBody({
  target,
  flowId,
  nodeId,
  decisionId,
  id,
  onClose,
  onForbidden,
  onLocateField
}: {
  target: FileParseFlowReadTarget;
  flowId: string;
  nodeId: string;
  decisionId?: string;
  id: string;
  onClose: () => void;
  onForbidden?: () => void;
  onLocateField?: (pointer: string) => void;
}) {
  const identity = JSON.stringify({ target, flowId, nodeId, decisionId });
  const load = useCallback(
    (signal: AbortSignal) =>
      decisionId
        ? getFileParseFlowDecisionEvidence(target, flowId, decisionId, signal)
        : getFileParseFlowOutput(target, flowId, nodeId, signal),
    [target, flowId, nodeId, decisionId]
  );
  return (
    <FileParseFlowReadBody
      identity={identity}
      title={decisionId ? '受保护决策依据' : '受保护节点正文'}
      load={load}
      id={id}
      onClose={onClose}
      onForbidden={onForbidden}
      onLocateField={onLocateField}
    />
  );
}
export function FileParseFlowReadBody({
  identity,
  title,
  load,
  id,
  onClose,
  onForbidden,
  onLocateField
}: {
  identity: string;
  title: string;
  load: (
    signal: AbortSignal
  ) => Promise<
    import('../../../shared/api/fileParsingToolFlowRuntimeContract').FileParseFlowReadBody
  >;
  id: string;
  onClose: () => void;
  onForbidden?: () => void;
  onLocateField?: (pointer: string) => void;
}) {
  const titleId = id + '-title';
  useOverlayFocusRestore();
  const query = useGoldenQuery(identity, load, onForbidden);
  const [pointer, setPointer] = useState('');
  // The drawer may already be at the end of its scroll range while only the
  // spinner is mounted. Reveal the full card once its content has a height.
  useLayoutEffect(() => {
    if (query.loading || document.activeElement?.id !== titleId) return;
    document
      .getElementById(id)
      ?.scrollIntoView?.({ block: 'start', inline: 'nearest' });
  }, [id, titleId, query.loading]);
  return (
    <Card
      size="small"
      id={id}
      title={
        <span ref={revealDiagnostic} tabIndex={-1} id={titleId}>
          {title}
        </span>
      }
      onKeyDown={(event) => {
        if (
          event.key !== 'Escape' ||
          event.defaultPrevented ||
          event.nativeEvent.isComposing
        )
          return;
        event.stopPropagation();
        event.preventDefault();
        onClose();
      }}
      role="region"
      aria-labelledby={titleId}
      extra={
        <Button aria-describedby={titleId} onClick={onClose}>
          关闭正文
        </Button>
      }
    >
      <QueryFeedback
        query={{
          ...query,
          reload: () => {
            revealDiagnostic(document.getElementById(titleId));
            query.reload();
          }
        }}
      />
      {query.data ? (
        <>
          <Typography.Paragraph style={{ overflowWrap: 'anywhere' }}>
            摘要 {query.data.digest}
          </Typography.Paragraph>
          <pre
            style={{
              whiteSpace: 'pre-wrap',
              overflowWrap: 'anywhere',
              maxHeight: 440,
              overflow: 'auto'
            }}
          >
            {query.data.valueSource}
          </pre>
          {onLocateField ? (
            <Space wrap>
              <Input
                aria-label="结果字段 JSON Pointer"
                value={pointer}
                onChange={(event) => setPointer(event.target.value)}
              />
              <Button
                disabled={
                  pointer !== '' &&
                  (!pointer.startsWith('/') || /~(?![01])/.test(pointer))
                }
                onClick={() => onLocateField(pointer)}
              >
                定位结果字段
              </Button>
            </Space>
          ) : null}
        </>
      ) : null}
    </Card>
  );
}
