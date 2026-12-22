import { Alert, Card, Collapse, Select, Space, Tag, Typography } from 'antd';
import { Fragment, useCallback, useState } from 'react';
import type {
  FileParseDebugSide,
  FileParseDebugRunCase,
  FileParseGoldenComparison
} from '../../../entities/file-parsing/debugTypes';
import {
  getFileParseDebugDiff,
  getFileParseDebugOutput
} from '../../../shared/api/fileParsingApi';
import type {
  GoldenDiagnosticRenderer,
  GoldenDiagnosticSelection
} from './GoldenRuns';
import { QueryFeedback } from './GoldenFeedback';
import { useGoldenQuery } from './useGoldenQuery';
import { GoldenDifferenceValue } from './GoldenDifferenceValue';
export function GoldenRunCaseResult({
  runId,
  runCaseId,
  hasBaseline,
  state,
  resultAvailable,
  errorCode,
  onForbidden,
  renderDiagnostics
}: {
  runId: string;
  runCaseId: string;
  hasBaseline: boolean;
  state: FileParseDebugRunCase['state'];
  resultAvailable: boolean;
  errorCode: string | null;
  onForbidden?: () => void;
  renderDiagnostics?: GoldenDiagnosticRenderer;
}) {
  const [side, setSide] = useState<FileParseDebugSide>('CANDIDATE');
  if (!['PASS', 'FAIL', 'ERROR'].includes(state)) {
    return <Alert type="info" message={state === 'CANCELLED' ? '本执行项已取消，未生成评估结果。' : '本执行项正在处理，完成后会自动显示评估结果。'} />;
  }
  if (!resultAvailable) {
    return <Alert type="error" message={`本执行项未生成评估结果：${errorCode ?? '结果尚不可用'}`} />;
  }
  return (
    <Card size="small" title={`执行项 ${runCaseId} 输出和差异`}>
      <Select
        aria-label="结果侧"
        value={side}
        onChange={setSide}
        options={[
          { value: 'CANDIDATE', label: '候选' },
          ...(hasBaseline ? [{ value: 'BASELINE', label: '基线' }] : [])
        ]}
      />
      <RunCaseBodies
        key={`body:${side}`}
        runId={runId}
        runCaseId={runCaseId}
        side={side}
        onForbidden={onForbidden}
      />
      <Fragment key={`diagnostics:${side}`}>
        {renderDiagnostics?.({ runId, runCaseId, side }, { onForbidden })}
      </Fragment>
    </Card>
  );
}
function RunCaseBodies({
  runId,
  runCaseId,
  side,
  onForbidden
}: GoldenDiagnosticSelection & { onForbidden?: () => void }) {
  const loadOutput = useCallback(
    (signal: AbortSignal) => getFileParseDebugOutput(runId, runCaseId, signal),
    [runId, runCaseId]
  );
  const loadDiff = useCallback(
    (signal: AbortSignal) => getFileParseDebugDiff(runId, runCaseId, signal),
    [runId, runCaseId]
  );
  const output = useGoldenQuery(
    `${runId}:${runCaseId}:${side}:output`,
    loadOutput,
    onForbidden
  );
  const diff = useGoldenQuery(
    `${runId}:${runCaseId}:${side}:diff`,
    loadDiff,
    onForbidden
  );
  const outcome =
    side === 'CANDIDATE' ? output.data?.candidate : output.data?.baseline;
  const value =
    side === 'CANDIDATE'
      ? output.data?.candidateValue
      : output.data?.baselineValue;
  return (
    <Space direction="vertical" style={{ width: '100%' }}>
      <QueryFeedback query={output} />
      {outcome && (
        <>
          <Tag>{outcome.completeness}</Tag>
          <Typography.Text>
            页 {outcome.counts.pageCount} · 候选 {outcome.counts.candidateCount}
          </Typography.Text>
          <pre style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>
            {value?.literal}
          </pre>
          {outcome.candidates.map((candidate, index) => (
            <Card
              size="small"
              key={`${candidate.rootCode}:${index}`}
              title={`${candidate.rootCode} · 分组 ${candidate.sourceGroupId ?? '无'} · ${candidate.sourceRefs.join(', ')}`}
            >
              <pre style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>
                {candidate.value.literal}
              </pre>
              <pre style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>
                {candidate.evidence.literal}
              </pre>
            </Card>
          ))}
          {outcome.issues.map((issue, index) => (
            <Alert
              key={index}
              type={issue.blocking ? 'error' : 'warning'}
              message={`${issue.code} · ${issue.path ?? ''} · ${issue.message}`}
            />
          ))}
          {outcome.decisions.map((decision, index) => (
            <Typography.Paragraph key={index}>
              {decision.rootCode} / {decision.location} /{' '}
              {decision.strategyCode ?? ''} / {decision.state} /{' '}
              {decision.errorCode ?? ''}
            </Typography.Paragraph>
          ))}
          <Collapse
            items={[
              {
                key: 'transformations',
                label: '原始转换结果',
                children: (
                  <pre
                    style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}
                  >
                    {outcome.transformations.literal}
                  </pre>
                )
              },
              {
                key: 'diagnostics',
                label: '原始诊断数据',
                children: (
                  <pre
                    style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}
                  >
                    {outcome.diagnostics.literal}
                  </pre>
                )
              }
            ]}
          />
        </>
      )}
      <QueryFeedback query={diff} />
      {diff.data && (
        <>
          <Comparison name="候选与期望" value={diff.data.candidateGolden} />
          <Comparison name="基线与期望" value={diff.data.baselineGolden} />
          <Comparison name="基线与候选" value={diff.data.baselineCandidate} />
        </>
      )}
    </Space>
  );
}
function Comparison({
  name,
  value
}: {
  name: string;
  value?: FileParseGoldenComparison;
}) {
  return (
    <Card size="small" title={name}>
      {value ? (
        <Space direction="vertical" style={{ width: '100%' }}>
          <Tag>{value.status}</Tag>
          {value.errorCode && <Alert type="error" message={value.errorCode} />}
          {value.truncated && (
            <Alert type="warning" message="差异已达到采集上限，结果已截断" />
          )}
          {value.differences.map((difference, index) => (
            <div key={index}>
              <Typography.Text>
                {difference.path || '(根)'} · {difference.reason}
              </Typography.Text>
              <GoldenDifferenceValue kind={difference.expectedKind} value={difference.expected} />
              <GoldenDifferenceValue kind={difference.actualKind} value={difference.actual} />
            </div>
          ))}
        </Space>
      ) : (
        <Typography.Text>此运行没有该比较结果</Typography.Text>
      )}
    </Card>
  );
}
