import { DetailDrawer as Drawer } from '../../../shared/design/DetailDrawer';
import { Alert, Button, Empty, Select, Space, Tag, Typography } from 'antd';
import { useCallback, useEffect, useMemo, useState } from 'react';
import type { ReactNode } from 'react';
import type { FileParseDebugRevision, FileParseDiagnosticEntry } from '../../../entities/file-parsing/debugTypes';
import { getFileParseDebugRevision } from '../../../shared/api/fileParsingApi';
import { QueryFeedback } from './GoldenFeedback';
import { GoldenResultWorkspace } from './GoldenResultWorkspace';
import { GoldenRulePanel } from './GoldenRulePanel';
import type { GoldenDiagnosticSelection } from './GoldenRuns';
import { useGoldenQuery } from './useGoldenQuery';
import { useGoldenRun } from './useGoldenRun';

export type GoldenWorkspaceRunSelection = { runId: string; runCaseId?: string; side: GoldenDiagnosticSelection['side'] };
type Props = { selection: GoldenWorkspaceRunSelection; onSelect: (selection: GoldenWorkspaceRunSelection) => void; canReadProfile: boolean; canWriteProfile: boolean; onForbidden?: () => void; onEditDraft?: (profileCode: string, entry?: FileParseDiagnosticEntry) => void; onRevisionRead?: (selection: GoldenDiagnosticSelection, revision: FileParseDebugRevision) => void; renderExecution?: (selection: GoldenDiagnosticSelection) => ReactNode; onViewHistory?: () => void };
export function GoldenRunWorkspace({ selection, onSelect, canReadProfile, canWriteProfile, onForbidden, onEditDraft, onRevisionRead, renderExecution, onViewHistory }: Props) {
  const query = useGoldenRun(selection.runId, onForbidden);
  const run = query.data?.run;
  const cases = useMemo(() => query.data?.cases ?? [], [query.data?.cases]);
  const selected = cases.find(item => item.runCaseId === selection.runCaseId);
  const frozen = selected && run?.selections.find(item => item.caseOrder === selected.caseOrder && item.revisionId === selected.revisionId);
  const target = frozen?.targets.find(item => item.side === selection.side);
  const [page, setPage] = useState(0);
  const [samples, setSamples] = useState(false);
  const revisionId = selected?.revisionId;
  const loadRevision = useCallback((signal: AbortSignal) => getFileParseDebugRevision(revisionId!, signal), [revisionId]);
  const revision = useGoldenQuery(selected && frozen ? `run-revision:${selected.revisionId}` : null, loadRevision, onForbidden);
  useEffect(() => {
    if (!selection.runCaseId && cases[0]) onSelect({ ...selection, runCaseId: cases[0].runCaseId });
  }, [selection, cases, onSelect]);
  useEffect(() => {
    if (selected && revision.data) onRevisionRead?.({ runId: selection.runId, runCaseId: selected.runCaseId, side: selection.side }, revision.data);
  }, [selected, revision.data, selection.runId, selection.side, onRevisionRead]);
  const caseList = <Space direction="vertical" className="golden-full-width"><Typography.Title level={2} className="console-section-heading">本次运行的样本</Typography.Title>{cases.slice(page * 20, (page + 1) * 20).map(item => <Button block type="text" className={`golden-sample-item${item.runCaseId === selected?.runCaseId ? ' is-selected' : ''}`} aria-label={`打开运行样本 ${item.caseOrder + 1}`} key={item.runCaseId} onClick={() => { onSelect({ runId: selection.runId, runCaseId: item.runCaseId, side: 'CANDIDATE' }); setSamples(false); }}><span><strong>样本 {item.caseOrder + 1}</strong><small>{item.state} · 第 {item.attempt} 次尝试</small></span></Button>)}<Space wrap><Button size="small" disabled={page === 0} onClick={() => setPage(value => value - 1)}>上一页</Button><Button size="small" disabled={(page + 1) * 20 >= cases.length} onClick={() => setPage(value => value + 1)}>下一页</Button></Space></Space>;
  const exact = selected ? { runId: selection.runId, runCaseId: selected.runCaseId, side: selection.side } : undefined;
  return <div className="golden-run-workspace"><div className="golden-run-context"><Space wrap><Button className="golden-sample-switch" onClick={() => setSamples(true)}>切换运行样本</Button><Typography.Text strong>Run {selection.runId}</Typography.Text>{run && <><Tag>{run.state}</Tag><Typography.Text type="secondary">通过 {run.passCount} · 差异 {run.failCount} · 异常 {run.errorCount}</Typography.Text></>}{revision.data && <Tag>Golden v{revision.data.revisionNo}</Tag>}</Space><Space wrap><Select aria-label="工作区结果侧" value={selection.side} style={{ width: 100 }} onChange={side => onSelect({ ...selection, side })} options={[{ value: 'CANDIDATE', label: '候选' }, ...(frozen?.targets.some(item => item.side === 'BASELINE') ? [{ value: 'BASELINE', label: '基线' }] : [])]} />{onViewHistory && <Button onClick={onViewHistory}>运行详情</Button>}</Space></div>
    <QueryFeedback query={query} /><QueryFeedback query={revision} />
    <div className="golden-workspace-layout"><aside className="golden-workspace-samples">{caseList}</aside><div className="golden-workspace-center">
      {selection.runCaseId && query.data && !selected ? <Alert type="warning" message="当前运行中没有可读取的该执行项" /> : selected && !frozen ? <Alert type="error" message="执行项与冻结版本不一致，未读取其结果" /> : selected && selection.side === 'BASELINE' && !target ? <Alert type="info" message="此执行项没有基线目标" /> : selected && !['PASS', 'FAIL', 'ERROR'].includes(selected.state) ? <Alert type="info" message={selected.state === 'CANCELLED' ? '本执行项已取消，未生成评估结果。' : '本执行项正在处理，完成后会自动显示评估结果。'} /> : selected && !selected.resultAvailable ? <Alert type="error" message={`本执行项未生成评估结果：${selected.errorCode ?? '结果尚不可用'}`} /> : selected && exact ? <GoldenResultWorkspace key={`${selection.runId}:${selected.runCaseId}:${selected.state}:${selected.attempt}`} selection={exact} onForbidden={onForbidden} renderRules={entry => <GoldenRulePanel entry={entry} target={target} canReadProfile={canReadProfile} canWriteProfile={canWriteProfile} onEditDraft={onEditDraft} onForbidden={onForbidden} />} execution={renderExecution?.(exact)} /> : !query.loading && <Empty description="此运行暂时没有可读取的执行项" />}
    </div></div><Drawer title="本次运行的样本" open={samples} width="min(360px, calc(100vw - 24px))" onClose={() => setSamples(false)}>{caseList}</Drawer>
  </div>;
}
