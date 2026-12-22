import { Alert, Button, Card, Descriptions, Space } from 'antd';
import type { AgentRunDetail, AgentRunReplay } from '../../entities/agent/types';
import { useNarrowContainer } from '../../shared/hooks/useNarrowContainer';
import { type RunInvocations, useAgentRunInvocations } from './useAgentRunInvocations';
import { isAgentRunActive, useAgentRunPolling } from './useAgentRunPolling';

type ComparisonProps = {
  selected: AgentRunDetail;
  pair: AgentRunReplay;
  selectedCalls?: RunInvocations;
};

function duration({ run }: AgentRunDetail) {
  if (!run.terminalAt) return undefined;
  const elapsed = Date.parse(run.terminalAt) - Date.parse(run.startedAt ?? run.createdAt);
  return Number.isFinite(elapsed) && elapsed >= 0 ? elapsed : undefined;
}

function tokenText(calls: RunInvocations) {
  if (calls.error) return '读取失败';
  if (calls.busy) return '读取中';
  if (calls.calls?.hasNext) return '未加载完整';
  if (!calls.calls) return '待运行结束';
  return calls.tokens?.toString() ?? '缺少统计';
}

export function AgentRunComparison({ selected, pair, selectedCalls }: ComparisonProps) {
  const { ref, narrow } = useNarrowContainer(740);
  const fromSource = selected.run.runId === pair.sourceRunId;
  const otherId = fromSource ? pair.replayRunId : pair.sourceRunId;
  const { detail: other, error, refresh } = useAgentRunPolling(true, otherId);
  const complete = other && !isAgentRunActive(other.run.status);
  const otherCalls = useAgentRunInvocations(selectedCalls && complete ? otherId : undefined, !!complete);
  if (error) return <Alert type="warning" message={error} action={<Button onClick={refresh}>重试对比</Button>} />;
  if (!other) return <Card size="small" loading />;

  const [source, replay] = fromSource ? [selected, other] : [other, selected];
  const [original, repeated] = fromSource ? [selectedCalls, otherCalls] : [otherCalls, selectedCalls];
  const before = duration(source);
  const after = duration(replay);
  const side = fromSource ? '重放' : '原运行';
  return (
    <Card size="small" title={`结果对比 · ${pair.sourceRunId} → ${pair.replayRunId}`}
      styles={{ header: { whiteSpace: 'normal' }, title: { whiteSpace: 'normal', overflowWrap: 'anywhere' } }}>
      <Space ref={ref} direction="vertical" style={{ width: '100%', overflowWrap: 'anywhere' }}>
        <Descriptions bordered size="small" column={narrow ? 1 : 3}>
          <Descriptions.Item label="原运行状态">{source.run.status}</Descriptions.Item>
          <Descriptions.Item label="重放状态">{replay.run.status}</Descriptions.Item>
          <Descriptions.Item label="状态变化">{source.run.status === replay.run.status ? '一致' : '不同'}</Descriptions.Item>
          <Descriptions.Item label="原运行耗时">{before == null ? '—' : `${before} ms`}</Descriptions.Item>
          <Descriptions.Item label="重放耗时">{after == null ? '—' : `${after} ms`}</Descriptions.Item>
          <Descriptions.Item label="耗时差">{before != null && after != null ? `${after - before} ms` : '—'}</Descriptions.Item>
          {original && repeated && <Descriptions.Item label="原运行 Token">{tokenText(original)}</Descriptions.Item>}
          {original && repeated && <Descriptions.Item label="重放 Token">{tokenText(repeated)}</Descriptions.Item>}
          {original && repeated && <Descriptions.Item label="Token 差">
            {original.tokens != null && repeated.tokens != null ? (repeated.tokens - original.tokens).toString() : '—'}
          </Descriptions.Item>}
          <Descriptions.Item label="原运行错误">{source.run.safeErrorCode ?? '—'}</Descriptions.Item>
          <Descriptions.Item label="重放错误">{replay.run.safeErrorCode ?? '—'}</Descriptions.Item>
          <Descriptions.Item label="错误变化">{source.run.safeErrorCode === replay.run.safeErrorCode ? '一致' : '不同'}</Descriptions.Item>
        </Descriptions>
        {otherCalls.error && <Alert type="warning" message={otherCalls.error}
          action={<Button onClick={otherCalls.refresh}>重试{side}用量</Button>} />}
        {otherCalls.calls?.hasNext && <Button loading={otherCalls.busy} onClick={otherCalls.next}>
          加载更多{side}用量（{otherCalls.calls.items.length} / {otherCalls.calls.total}）
        </Button>}
      </Space>
    </Card>
  );
}
