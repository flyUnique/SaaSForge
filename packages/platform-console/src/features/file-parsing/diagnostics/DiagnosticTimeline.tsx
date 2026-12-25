import { revealDiagnostic } from './revealDiagnostic';
import { focusDialogButton } from '../../../shared/utils/overlayFocus';
import { Alert, Button, Card, Collapse, Modal, Space, Typography } from 'antd';
import { useCallback, useRef, useState } from 'react';
import { getFileParseDebugTechnicalBody, getFileParseDebugTimeline, getFileParseFailedDiagnostics, getFileParseRequestDiagnosticTimeline } from '../../../shared/api/fileParsingApi';
import { QueryFeedback } from '../golden/GoldenFeedback';
import { useGoldenQuery } from '../golden/useGoldenQuery';
import { FileParseDiagnostics } from './FileParseDiagnostics';
import { DiagnosticBody } from './DiagnosticBody';
import type { DiagnosticView } from './diagnosticGeometry';

type TimelineTarget = { kind: 'DEBUG'; runId: string; runCaseId: string } | { kind: 'PRODUCTION'; requestId: string };
export function DiagnosticTimeline({ target, onForbidden }: { target: TimelineTarget; onForbidden?: () => void }) {
  const targetKey = JSON.stringify(target);
  const stableTarget = useRef({ key: targetKey, value: target });
  if (stableTarget.current.key !== targetKey) stableTarget.current = { key: targetKey, value: target };
  return <TimelineSession key={targetKey} target={stableTarget.current.value} onForbidden={onForbidden} />;
}
function TimelineSession({ target, onForbidden }: { target: TimelineTarget; onForbidden?: () => void }) {
  const [offset, setOffset] = useState(0);
  const [history, setHistory] = useState<{ code: string; opener: HTMLElement }>();
  const [fileId, setFileId] = useState<string>();
  const load = useCallback((signal: AbortSignal) => target.kind === 'DEBUG' ? getFileParseDebugTimeline(target.runId, target.runCaseId, { offset, limit: 100 }, signal) : getFileParseRequestDiagnosticTimeline(target.requestId, { offset, limit: 100 }, signal), [target, offset]);
  const query = useGoldenQuery(`${JSON.stringify(target)}:${offset}`, load, onForbidden);
  return <Card title="实际执行时间线与失败历史" className="file-parse-diagnostics" aria-busy={query.loading}>
    <Space direction="vertical" style={{ width: '100%' }}>
      <Alert type="info" message="只展示已有执行事实。UNKNOWN 不触发重发；技术 SUCCEEDED 不表示 Golden PASS 或业务采纳。未记录的时刻保持未知。" />
      <QueryFeedback query={query} />
      {query.data && <>
        {query.data.truncated && <Alert type="warning" message="时间线集合已截断" />}
        {!query.data.entries.length && <Alert type="info" message="本页没有执行记录" />}
        {query.data.entries.map((entry, index) => <Card key={`${entry.kind}:${entry.id}:${index}`} size="small" title={`${entry.kind} · ${entry.code ?? entry.id ?? '无标识'} · ${entry.state}`}>
          <Typography.Paragraph>attempt {entry.attempt} · {entry.classification ?? '无分类'} · {entry.errorCode ?? '无错误码'}</Typography.Paragraph>
          <Typography.Paragraph>发生时间 {entry.at ?? '未记录'} · 下次执行 {entry.nextRunAt ?? '未记录'}</Typography.Paragraph>
          <Typography.Paragraph>关联 {entry.relatedId ?? '无'} · 策略 {entry.strategyCode ?? '无'} · 原生 File {entry.nativeFileId ?? '无'}</Typography.Paragraph>
          {entry.inputDigest && <Typography.Paragraph>输入摘要 {entry.inputDigest}</Typography.Paragraph>}
          {target.kind === 'PRODUCTION' && entry.kind === 'ROOT' && entry.code && <Button aria-expanded={history?.code === entry.code} onClick={event => setHistory({ code: entry.code!, opener: event.currentTarget })}>查看 {entry.code} 失败历史</Button>}
          {target.kind === 'DEBUG' && entry.kind === 'TECHNICAL_FILE' && entry.nativeFileId && <Button onClick={() => setFileId(entry.nativeFileId!)}>查看原生 File {entry.nativeFileId}</Button>}
        </Card>)}
        <Space wrap><Button disabled={offset === 0} onClick={() => { setHistory(undefined); setFileId(undefined); setOffset(value => Math.max(0, value - 100)); }}>上一页时间线</Button><span>偏移 {query.data.offset} · {query.data.entries.length} 条</span><Button disabled={!query.data.hasMore || offset >= 1000} onClick={() => { setHistory(undefined); setFileId(undefined); setOffset(value => value + 100); }}>下一页时间线</Button></Space>
      </>}
      {target.kind === 'PRODUCTION' && history && <FailureHistory key={history.code} requestId={target.requestId} rootCode={history.code} onForbidden={onForbidden} onClose={() => {
        revealDiagnostic(history.opener);
        setHistory(undefined);
      }} />}
    </Space>
    <Modal title="原生技术正文" open={Boolean(fileId)} onCancel={() => setFileId(undefined)} destroyOnHidden width="min(1000px, calc(100vw - 32px))" footer={<Button ref={focusDialogButton} onClick={() => setFileId(undefined)}>关闭技术正文</Button>}>
      {target.kind === 'DEBUG' && fileId && <TechnicalBody key={fileId} runId={target.runId} runCaseId={target.runCaseId} fileId={fileId} onForbidden={onForbidden} />}
    </Modal>
  </Card>;
}
function TechnicalBody({ runId, runCaseId, fileId, onForbidden }: { runId: string; runCaseId: string; fileId: string; onForbidden?: () => void }) {
  const load = useCallback((signal: AbortSignal) => getFileParseDebugTechnicalBody(runId, runCaseId, fileId, signal), [runId, runCaseId, fileId]);
  const [view] = useState<DiagnosticView>({ kind: 'TECHNICAL', id: fileId, pageIndex: null, width: null, height: null, digest: null, label: '技术正文', step: null });
  return <><Alert type="info" message="这是受保护的技术正文；没有关联诊断几何时仅展示正文，不生成定位框。" /><DiagnosticBody identity={`${runId}:${runCaseId}`} view={view} entries={[]} layers={[]} load={load} onForbidden={onForbidden} /></>;
}
function FailureHistory({ requestId, rootCode, onForbidden, onClose }: { requestId: string; rootCode: string; onForbidden?: () => void; onClose: () => void }) {
  const [afterId, setAfterId] = useState('0');
  const [evidence, setEvidence] = useState<string>();
  const load = useCallback((signal: AbortSignal) => getFileParseFailedDiagnostics(requestId, { rootCode, afterId, limit: 100 }, signal), [requestId, rootCode, afterId]);
  const query = useGoldenQuery(`${requestId}:${rootCode}:${afterId}`, load, onForbidden);
  return <Card className="file-parse-history" aria-busy={query.loading} title={<span ref={revealDiagnostic} tabIndex={-1}>{rootCode} 不可变失败历史</span>} extra={<Button onClick={onClose}>关闭失败历史</Button>}>
    <Space direction="vertical" style={{ width: '100%' }}><QueryFeedback query={query} />
      {query.data && <>
        {!query.data.entries.length && <Alert type="info" message="本页没有失败关联" />}
        {query.data.entries.map(fact => <Card key={fact.id} size="small" title={`${fact.failureKind} · ${fact.errorCode} · ${fact.failedAt}`}>
          <Typography.Paragraph>捕获 generation {fact.generation} · attempt {fact.attempt} · {fact.retryable ? '可重试' : '不可重试'}</Typography.Paragraph>
          <Typography.Paragraph>EVIDENCE receipt {fact.stageReceiptId} · RAW receipt {fact.rawStageReceiptId}</Typography.Paragraph>
          <Typography.Paragraph>来源 {fact.sourceArtifactId} → RAW {fact.rawArtifactId} → Evidence {fact.evidenceArtifactId}</Typography.Paragraph>
          <Collapse items={[{ key: 'capture', label: '捕获时的身份与摘要', children: <dl className="file-parse-diagnostics-proof"><dt>失败关联 / 单元 / 来源</dt><dd>{fact.id} / {fact.unitId} / {fact.executionReference}</dd><dt>冻结计划摘要</dt><dd>{fact.planDigest}</dd><dt>来源摘要</dt><dd>{fact.sourceDigest}</dd><dt>RAW 摘要</dt><dd>{fact.rawDigest}</dd><dt>EVIDENCE 摘要</dt><dd>{fact.evidenceDigest}</dd></dl> }]} />
          <Button onClick={() => setEvidence(fact.evidenceArtifactId)}>查看历史诊断 {fact.evidenceArtifactId}</Button>
        </Card>)}
        <Space wrap><Button disabled={afterId === '0'} onClick={() => { setEvidence(undefined); setAfterId('0'); }}>返回首屏失败历史</Button><Button disabled={!query.data.hasMore || !query.data.nextAfterId} onClick={() => { setEvidence(undefined); setAfterId(query.data!.nextAfterId!); }}>下一页失败历史</Button></Space>
      </>}
      {evidence && query.data?.entries.some(fact => fact.evidenceArtifactId === evidence) && <FileParseDiagnostics key={`history:${evidence}`} target={{ kind: 'PRODUCTION', requestId, rootCode, evidenceArtifactId: evidence }} onForbidden={onForbidden} />}
    </Space>
  </Card>;
}
