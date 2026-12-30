import { Alert, Button, Card, Checkbox, Select, Space, Typography } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';
import type { FileParseDebugMode, FileParseDebugRevision, FileParseDebugRun, FileParseDebugTargetSelection, SubmitFileParseDebugRun } from '../../../entities/file-parsing/debugTypes';
import { submitFileParseDebugRun } from '../../../shared/api/fileParsingApi';
import { serializeFileParseDebugRun } from '../../../shared/api/fileParsingDebugContract';
import { focusDrawerResult } from '../../../shared/utils/overlayFocus';
import { revealDiagnostic } from '../diagnostics/revealDiagnostic';
import { GoldenTargetPicker } from './GoldenTargetPicker';
import { MutationFeedback } from './GoldenFeedback';
import { useGoldenMutation } from './useGoldenMutation';

export function GoldenRunComposer({ revisions, canExecute, canReadProfile = true, candidateOverrides, defaultCandidate, onSubmitted, onRemove, onLocked, onPendingChange, onForbidden }: { revisions: FileParseDebugRevision[]; canExecute: boolean; canReadProfile?: boolean; candidateOverrides?: Record<string, FileParseDebugTargetSelection>; defaultCandidate?: FileParseDebugTargetSelection; onSubmitted: (run: FileParseDebugRun) => void; onRemove: (id: string) => void; onLocked: (locked: boolean) => void; onPendingChange?: (pending: boolean) => void; onForbidden?: () => void }) {
  const [mode, setMode] = useState<FileParseDebugMode>('RULE_REPLAY');
  const [targets, setTargets] = useState<Record<string, FileParseDebugTargetSelection[]>>({});
  const [frozen, setFrozen] = useState<SubmitFileParseDebugRun>();
  const command = useRef<SubmitFileParseDebugRun>();
  const [accepted, setAccepted] = useState<string>();
  const mutation = useGoldenMutation(onForbidden);
  const submitButton = useRef<HTMLButtonElement>(null);
  useEffect(() => {
    const button = submitButton.current;
    if (!mutation.error || mutation.pending || !button || button.disabled) return;
    // The error and frozen command push the focused retry action below the drawer viewport.
    focusDrawerResult(button);
    if (button.ownerDocument.activeElement === button) revealDiagnostic(button);
  }, [mutation.error, mutation.pending]);
  useEffect(() => { onPendingChange?.(mutation.pending); }, [mutation.pending, onPendingChange]);
  const locked = Boolean(frozen) || mutation.pending;
  const retainedOverrides = useRef(candidateOverrides);
  const retainedDefault = useRef(defaultCandidate);
  if (!locked) { retainedOverrides.current = candidateOverrides; retainedDefault.current = defaultCandidate; }
  const { clearError } = mutation;
  const updateTargets = useCallback((id: string, values: FileParseDebugTargetSelection[]) => {
    clearError();
    setTargets(current => ({ ...current, [id]: values }));
  }, [clearError]);
  const needsReplay = (item: FileParseDebugRevision) =>
    mode === 'RULE_REPLAY' && item.source.roots.some(root => !root.replayArtifactIds.length);
  const valid = !revisions.some(needsReplay) && revisions.length > 0 && revisions.length <= 100 && new Set(revisions.map(item => item.revisionId)).size === revisions.length
    && revisions.every(item => targets[item.revisionId]?.some(target => target.side === 'CANDIDATE') && (mode === 'RULE_REPLAY' || targets[item.revisionId]?.some(target => target.side === 'BASELINE')));
  function submit() {
    if (!canExecute || accepted || (!command.current && !valid)) return;
    const retry = Boolean(command.current);
    if (!command.current) {
      const next: SubmitFileParseDebugRun = { idempotencyKey: crypto.randomUUID(), mode, cases: revisions.map(item => ({ revisionId: item.revisionId, targets: targets[item.revisionId] })) };
      serializeFileParseDebugRun(next);
      command.current = next; setFrozen(next); onLocked(true);
    }
    const exact = command.current;
    void mutation.execute(
      signal => submitFileParseDebugRun(exact, signal),
      run => { setAccepted(run.runId); onSubmitted(run); },
      cause => {
        // Only a definitive rejection of the initial request proves it was not accepted.
        if (retry || cause.status !== 400 || cause.code !== 'BAD_REQUEST' ||
            cause.message !== 'FILE_PARSE_DEBUG_AI_DEPENDENCIES_INVALID') return;
        command.current = undefined;
        setFrozen(undefined);
        onLocked(false);
        return '请核对解析配置使用的 AI 用例、模型和模板归属，移除不匹配的模板或重新选择。';
      }
    );
  }
  const initialCandidateFor = (id: string) => retainedOverrides.current?.[id] ?? retainedDefault.current;
  return <Card className="golden-run-composer" title="创建 Golden 评估">
    <Space direction="vertical" style={{ width: '100%' }}>
      {!canExecute && <Alert type="info" message="无运行执行权限；选中版本不授予执行权限。" />}
      {!canReadProfile && <Alert type="info" message="需要配置读取权限才能从授权目录选择精确运行目标。" />}
      <Select aria-label="评估模式" disabled={locked || !canExecute} value={mode} onChange={setMode} options={[{ value: 'RULE_REPLAY', label: '规则回放（不调用外部服务）' }, { value: 'PARSE_COMPARE', label: '解析对比（两侧可能调用 OCR/AI）' }]} />
      {mode === 'PARSE_COMPARE' && <Alert type="warning" message="两侧分别执行真实解析，可能产生外部 OCR/AI 调用和费用。" />}
      <Typography.Text>选中 {revisions.length} / 100 个不同的不可变版本</Typography.Text>
      {revisions.map(item => <Card className="golden-run-revision" size="small" key={item.revisionId} title={`Golden ${item.revisionId} · v${item.revisionNo} · 来源 ${item.source.sourceRequestId}`} extra={<Button disabled={locked} onClick={() => { clearError(); setTargets(current => { const next = { ...current }; delete next[item.revisionId]; return next; }); onRemove(item.revisionId); }}>移除版本 {item.revisionId}</Button>}>
        {needsReplay(item) && <Alert type="warning" showIcon message="此版本有分组未选择回放。请切换到解析对比，或移除此版本。" />}
        {canReadProfile && <RevisionTargets key={`${item.revisionId}:${initialCandidateFor(item.revisionId)?.versionId ?? ''}:${initialCandidateFor(item.revisionId)?.rowVersion ?? ''}:${initialCandidateFor(item.revisionId)?.contentHash ?? ''}`} revisionId={item.revisionId} initialCandidate={initialCandidateFor(item.revisionId)} mode={mode} disabled={locked || !canExecute} onChange={updateTargets} onForbidden={onForbidden} />}
      </Card>)}
      <MutationFeedback mutation={mutation} />
      {frozen && <Alert type="info" message={`命令已冻结 · ${frozen.idempotencyKey}`} description="响应丢失不表示未受理。重试保持同一幂等键和精确选择；新评估会创建新的运行。" />}
      {accepted && <Alert type="success" message={`已受理 Run ${accepted}`} />}
      <Space wrap><Button ref={submitButton} type="primary" loading={mutation.pending} disabled={!canExecute || Boolean(accepted) || (!frozen && !valid)} onClick={submit}>{frozen ? '重试相同评估命令' : '提交评估'}</Button>
        {frozen && <Button disabled={mutation.pending} onClick={() => { clearError(); command.current = undefined; setFrozen(undefined); setAccepted(undefined); onLocked(false); }}>明确开始新的评估</Button>}</Space>
    </Space>
  </Card>;
}
function RevisionTargets({ revisionId, mode, disabled, onChange, onForbidden, initialCandidate }: { revisionId: string; mode: FileParseDebugMode; disabled: boolean; onChange: (id: string, targets: FileParseDebugTargetSelection[]) => void; onForbidden?: () => void; initialCandidate?: FileParseDebugTargetSelection }) {
  const [candidate, setCandidate] = useState<FileParseDebugTargetSelection | null>(initialCandidate ?? null);
  const [baseline, setBaseline] = useState<FileParseDebugTargetSelection | null>(null);
  const [withBaseline, setWithBaseline] = useState(false);
  const baselineEnabled = mode === 'PARSE_COMPARE' || withBaseline;
  // Applying a saved draft again must also discard any manually chosen profile and templates.
  const applied = useRef(initialCandidate);
  const [candidatePickerKey, setCandidatePickerKey] = useState(0);
  useEffect(() => {
    if (applied.current === initialCandidate) return;
    applied.current = initialCandidate;
    setCandidate(initialCandidate ?? null);
    setCandidatePickerKey(value => value + 1);
  }, [initialCandidate]);
  useEffect(() => {
    if (!baselineEnabled) setBaseline(null);
  }, [baselineEnabled]);
  useEffect(() => {
    if (!candidate || (baselineEnabled && !baseline)) {
      onChange(revisionId, []);
      return;
    }
    const compatible = (target: FileParseDebugTargetSelection) => mode === 'RULE_REPLAY' ? { ...target, templates: [] } : target;
    const selected = [compatible(candidate)];
    if (baselineEnabled && baseline) selected.push(compatible(baseline));
    onChange(revisionId, selected);
  }, [candidate, baseline, baselineEnabled, mode, onChange, revisionId]);
  const candidateChanged = useCallback((next: FileParseDebugTargetSelection | null) => setCandidate(next), []);
  const baselineChanged = useCallback((next: FileParseDebugTargetSelection | null) => setBaseline(next), []);
  return <Space direction="vertical" style={{ width: '100%' }}>
    {candidate && <Alert type="info" message="已选择候选配置版本" description={`版本 ${candidate.versionId} · CAS ${candidate.rowVersion} · 内容摘要 ${candidate.contentHash}`} />}
    <GoldenTargetPicker key={candidatePickerKey} side="CANDIDATE" mode={mode} onChange={candidateChanged} disabled={disabled} onForbidden={onForbidden} />
    {mode === 'RULE_REPLAY' && <Checkbox checked={withBaseline} disabled={disabled} onChange={event => { setWithBaseline(event.target.checked); setBaseline(null); }}>添加可选基线</Checkbox>}
    {baselineEnabled && !baseline && <Typography.Text type="secondary">请选择基线配置版本后再提交。</Typography.Text>}
    {baselineEnabled && <GoldenTargetPicker side="BASELINE" mode={mode} onChange={baselineChanged} disabled={disabled} onForbidden={onForbidden} />}
  </Space>;
}
