import { Alert, Button, Card, Empty, Space, Tag, Typography } from 'antd';
import { useCallback, useState, useSyncExternalStore } from 'react';
import {
  getAuthSessionVersion,
  subscribeAuthSession
} from '../../../shared/api/authSessionStorage';
import {
  getFileParseProjectionOutput,
  listFileParseProjectionEvidence,
  getFileParseProjectionEvidenceBody,
  getFileParseProjectionStructure,
  listFileParseProjections
} from '../../../shared/api/fileParsingProjectionFlowApi';
import type {
  FileParseProjectionSummary,
  FileParseProjectionTarget,
  FileParseProjectionEvidence,
  FileParseProjectionEvidenceKind
} from '../../../shared/api/fileParsingProjectionFlowApi';
import { QueryFeedback } from '../golden/GoldenFeedback';
import { useGoldenQuery } from '../golden/useGoldenQuery';
import { FileParseFlowStaticGraph } from './FileParseFlowRuntime';
import { FileParseFlowPager } from './FileParseFlowPager';
import {
  DEFAULT_PAGE_QUERY,
  type PageQuery
} from '../../../shared/api/pageTypes';
import { FileParseFlowReadBody } from './FileParseFlowNodeDetails';
type Props = {
  target: FileParseProjectionTarget;
  onForbidden?: () => void;
  onLocateField?: (pointer: string) => void;
};
const subscribe = (notify: () => void) => subscribeAuthSession(() => notify());
/** Its identity is an actual receipt/group/stage, independent of durable Flow/attempt IDs. */
export function FileParseProjectionRuntime(props: Props) {
  const session = useSyncExternalStore(
    subscribe,
    getAuthSessionVersion,
    getAuthSessionVersion
  );
  return (
    <ProjectionSession
      key={`${session}:${props.target.requestId}:${props.target.receiptId}`}
      {...props}
    />
  );
}
function ProjectionSession({ target, onForbidden, onLocateField }: Props) {
  const [page, setPage] = useState(DEFAULT_PAGE_QUERY),
    [selection, setSelection] = useState<FileParseProjectionSummary | null>(
      null
    );
  const [body, setBody] = useState(false),
    [blocked, setBlocked] = useState(false),
    [nodePath, setNodePath] = useState<string>();
  const forbidden = useCallback(() => {
    setSelection(null);
    setBody(false);
    setNodePath(undefined);
    setBlocked(true);
    onForbidden?.();
  }, [onForbidden]);
  const loadRows = useCallback(
    (signal: AbortSignal) =>
      listFileParseProjections(
        { requestId: target.requestId, receiptId: target.receiptId },
        page,
        signal
      ),
    [target.requestId, target.receiptId, page]
  );
  const identity = selection
    ? `${selection.owner.requestId}:${selection.owner.receiptId}:${selection.owner.groupId}:${selection.owner.stage}:${selection.proofDigest}`
    : null;
  const rows = useGoldenQuery(
    blocked
      ? null
      : `${target.requestId}:${target.receiptId}:${page.pageNo}:${page.pageSize}`,
    loadRows,
    forbidden
  );
  const loadStructure = useCallback(
    (signal: AbortSignal) =>
      getFileParseProjectionStructure(selection!, signal),
    [selection]
  );
  const structure = useGoldenQuery(
    blocked ? null : identity,
    loadStructure,
    forbidden
  );
  const loadBody = useCallback(
    (signal: AbortSignal) => getFileParseProjectionOutput(selection!, signal),
    [selection]
  );
  const selectedNode = structure.data?.nodes.find(
    (node) => node.nodePath === nodePath
  );
  const changePage = (next: PageQuery) => {
    setSelection(null);
    setBody(false);
    setNodePath(undefined);
    setPage(next);
  };
  if (blocked)
    return (
      <Alert
        type="error"
        showIcon
        message="当前权限不可读取该质量重放记录"
        action={<Button onClick={() => setBlocked(false)}>重试读取</Button>}
      />
    );
  return (
    <Card size="small" title="质量重放">
      <Space direction="vertical" style={{ width: '100%' }}>
        <FileParseFlowPager
          key="pager-投影"
          label="投影"
          page={page}
          query={rows}
          onChange={changePage}
        />
        {rows.data && !rows.data.items.length ? (
          <Empty description="该阶段没有质量重放记录" />
        ) : null}
        {rows.data?.items.map((row) => (
          <Space key={`${row.owner.groupId}:${row.owner.stage}`} wrap>
            <Button
              onClick={() => {
                setSelection(row);
                setBody(false);
                setNodePath(undefined);
              }}
            >
              查看组 {row.owner.groupId} · {row.owner.stage}
            </Button>
            <Tag>PURE_REPLAY</Tag>
            <Typography.Text>轮次 {row.qualityRoundCode}</Typography.Text>
          </Space>
        ))}
        {selection ? (
          <>
            <Typography.Paragraph style={{ overflowWrap: 'anywhere' }}>
              轮次 {selection.qualityRoundCode} · 选中来源{' '}
              {selection.selectedCount} · 求值 {selection.evaluationCount} ·
              决策 {selection.decisionCount} · 工具计算{' '}
              {selection.invocationCount}
            </Typography.Paragraph>
            <QueryFeedback query={structure} />
            {structure.data ? (
              <FileParseFlowStaticGraph
                structure={structure.data}
                hint="冻结静态图（选择节点查看冻结定义）"
                onSelect={setNodePath}
              />
            ) : null}
            {selectedNode ? (
              <Typography.Text>
                {selectedNode.logicalId} · {selectedNode.kind} ·{' '}
                {selectedNode.toolCode ?? '控制节点'}{' '}
                {selectedNode.toolVersion ?? ''}
              </Typography.Text>
            ) : null}
            <Typography.Text style={{ overflowWrap: 'anywhere' }}>
              证明摘要 {selection.proofDigest}
            </Typography.Text>
            <ProjectionEvidence
              key={identity}
              projection={selection}
              identity={identity!}
              onForbidden={forbidden}
            />
            <Button aria-expanded={body} onClick={() => setBody(true)}>
              读取重放结果
            </Button>
            {body && identity ? (
              <FileParseFlowReadBody
                key={`output:${identity}`}
                identity={identity}
                title="质量重放结果"
                load={loadBody}
                onClose={() => setBody(false)}
                onForbidden={forbidden}
                onLocateField={onLocateField}
              />
            ) : null}
          </>
        ) : null}
      </Space>
    </Card>
  );
}

function ProjectionEvidence({
  projection,
  identity,
  onForbidden
}: {
  projection: FileParseProjectionSummary;
  identity: string;
  onForbidden: () => void;
}) {
  const [kind, setKind] = useState<FileParseProjectionEvidenceKind>(),
    [page, setPage] = useState(DEFAULT_PAGE_QUERY),
    [body, setBody] = useState<FileParseProjectionEvidence>();
  const load = useCallback(
    (signal: AbortSignal) =>
      listFileParseProjectionEvidence(projection, kind!, page, signal),
    [projection, kind, page]
  );
  const rows = useGoldenQuery(
    kind ? `${identity}:${kind}:${page.pageNo}:${page.pageSize}` : null,
    load,
    onForbidden
  );
  const loadBody = useCallback(
    (signal: AbortSignal) =>
      getFileParseProjectionEvidenceBody(projection, body!, signal),
    [projection, body]
  );
  const choose = (next: FileParseProjectionEvidenceKind) => {
    setBody(undefined);
    setPage(DEFAULT_PAGE_QUERY);
    setKind(next);
  };
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <Space wrap>
        <Button onClick={() => choose('EVALUATION')}>查看求值证据</Button>
        <Button onClick={() => choose('DECISION')}>查看决策证据</Button>
        <Button onClick={() => choose('INVOCATION')}>查看工具计算证据</Button>
      </Space>
      {kind ? (
        <>
          <FileParseFlowPager
            key="pager-证据"
            label="证据"
            page={page}
            query={rows}
            onChange={(next) => {
              setBody(undefined);
              setPage(next);
            }}
          />
          {rows.data?.items.length === 0 ? (
            <Empty description="该类型没有留存证据" />
          ) : null}
          {rows.data?.items.map((row) => (
            <Space key={`${row.kind}:${row.index}`} wrap>
              <Button
                disabled={!row.readable}
                aria-expanded={
                  body?.kind === row.kind && body.index === row.index
                }
                onClick={() => setBody(row)}
              >
                读取证据 {row.index + 1}
              </Button>
              <Typography.Text style={{ overflowWrap: 'anywhere' }}>
                摘要 {row.digest}
              </Typography.Text>
              {!row.readable ? <Tag>证据较大，仅展示摘要</Tag> : null}
            </Space>
          ))}
        </>
      ) : null}
      {body ? (
        <FileParseFlowReadBody
          key={`${identity}:${body.kind}:${body.index}:${body.digest}`}
          identity={`${identity}:${body.kind}:${body.index}:${body.digest}`}
          title="质量重放证据"
          load={loadBody}
          onClose={() => setBody(undefined)}
          onForbidden={onForbidden}
        />
      ) : null}
    </Space>
  );
}
