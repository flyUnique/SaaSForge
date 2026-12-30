import { DiagnosticPager, initialDiagnosticPage } from '../diagnostics/DiagnosticPager';
import { usePageStepFocus } from '../../../shared/hooks/usePageStepFocus';
import { useGoldenSelection } from './useGoldenSelection';
import { ConsoleTabs } from '../../../shared/design/ConsoleTabs';
import { FileParseFlowRuntime } from '../tool-flow/FileParseFlowRuntime';
import { FileParseFlowWorkspaceContext } from '../tool-flow/fileParseFlowWorkspaceContext';
import { DetailDrawer as Drawer } from '../../../shared/design/DetailDrawer';
import { SearchOutlined } from '@ant-design/icons';
import type { InputRef } from 'antd';
import { Alert, Button, Checkbox, Collapse, Empty, Input, Modal, Popover, Segmented, Select, Space, Tag, Typography } from 'antd';
import { useCallback, useId, useMemo, useRef, useState } from 'react';
import { getPopupContainer } from '../../../shared/utils/popupContainer';
import type { ReactNode } from 'react';
import type { FileParseDiagnosticEntry, FileParseDiagnosticLayer } from '../../../entities/file-parsing/debugTypes';
import { getFileParseDebugDiagnostics, getFileParseDebugDiff, getFileParseDebugOutput } from '../../../shared/api/fileParsingApi';
import { DiagnosticPreview, DiagnosticValueState, LayerControls } from '../diagnostics/FileParseDiagnostics';
import { revealDiagnostic } from '../diagnostics/revealDiagnostic';
import { diagnosticLayerLabels } from '../diagnostics/DiagnosticBody';
import { QueryFeedback } from './GoldenFeedback';
import { GoldenComparisonPanel, GoldenSourcePanel } from './GoldenResultPanels';
import type { GoldenDiagnosticSelection } from './GoldenRuns';
import { type DiagnosticSource, matchingSourceEntries, automaticDiagnostic, diagnosticIdentity, diagnosticRuleIdentity, findDiagnosticField, findDifferenceField, goldenFieldDiagnostics, goldenFields } from './goldenResultModel';
import { useGoldenQuery } from './useGoldenQuery';

type Props = { selection: GoldenDiagnosticSelection; onForbidden?: () => void; renderRules?: (entry?: FileParseDiagnosticEntry) => ReactNode; execution?: ReactNode };
export function GoldenResultWorkspace(props: Props) {
  return <ResultSession key={JSON.stringify(props.selection)} {...props} />;
}
function ResultSession({ selection, onForbidden, renderRules, execution }: Props) {
  const identity = JSON.stringify(selection);
  const diagnosticTarget = useMemo(() => ({ kind: 'DEBUG' as const, runId: selection.runId, runCaseId: selection.runCaseId, side: selection.side }), [selection.runId, selection.runCaseId, selection.side]);
  const loadOutput = useCallback((signal: AbortSignal) => getFileParseDebugOutput(selection.runId, selection.runCaseId, signal), [selection.runId, selection.runCaseId]);
  const loadDiff = useCallback((signal: AbortSignal) => getFileParseDebugDiff(selection.runId, selection.runCaseId, signal), [selection.runId, selection.runCaseId]);
  const [diagnosticPage, setDiagnosticPage] = useState(initialDiagnosticPage);
  const loadDiagnostics = useCallback((signal: AbortSignal) => getFileParseDebugDiagnostics(selection.runId, selection.runCaseId, { side: selection.side, ...diagnosticPage }, signal), [selection.runId, selection.runCaseId, selection.side, diagnosticPage]);
  const output = useGoldenQuery(`${identity}:output`, loadOutput, onForbidden);
  const diff = useGoldenQuery(`${identity}:diff`, loadDiff, onForbidden);
  const diagnostics = useGoldenQuery(`${identity}:diagnostics:${diagnosticPage.offset}:${diagnosticPage.limit}`, loadDiagnostics, onForbidden);
  const outcome = selection.side === 'CANDIDATE' ? output.data?.candidate : output.data?.baseline;
  const [candidateIndex, setCandidateIndex] = useState(0);
  const candidate = outcome?.candidates[candidateIndex];
  const [fieldOffset, setFieldOffset] = useState(0);
  const [fieldLimit, setFieldLimit] = useState(100);
  const { pager: fieldPager, rememberSize } = usePageStepFocus(false);
  const [fullOutput, setFullOutput] = useState(false);
  const [fieldFilter, setFieldFilter] = useState('');
  const [pointer, setPointer] = useState<string>();
  const fieldRoot = !fullOutput && candidate?.value.children.fields ? candidate.value.children.fields : candidate?.value;
  const prefix = fieldRoot && fieldRoot !== candidate?.value ? '/fields' : '';
  const filterInput = useRef<InputRef>(null);
  const { fields: fieldWindow, hasMore: hasMoreFields } = useMemo(() => {
    if (!fieldRoot) return { fields: [], hasMore: false };
    const page = goldenFields(fieldRoot, fieldOffset, fieldLimit);
    return { ...page, fields: page.fields.map(row => ({ ...row, pointer: prefix + row.pointer })) };
  }, [fieldRoot, fieldOffset, fieldLimit, prefix]);
  const visibleFields = fieldWindow.filter(row => row.pointer.includes(fieldFilter));
  const field = visibleFields.find(row => row.pointer === pointer) ?? visibleFields.find(row => !row.container) ?? visibleFields[0];
  const fieldList = useGoldenSelection(fieldOffset, field?.pointer, fieldFilter);
  const entries = diagnostics.data?.entries ?? [];
  const linked = field && outcome && candidate ? goldenFieldDiagnostics(outcome, candidate, field, entries) : [];
  const [selectedKey, setSelectedKey] = useState<string>();
  const automatic = automaticDiagnostic(linked);
  const [pendingSource, setPendingSource] = useState<DiagnosticSource>();
  const sourceStatus = useRef<HTMLDivElement>(null);
  const matches = pendingSource ? matchingSourceEntries(entries, pendingSource) : [];
  const currentEntry = selectedKey === undefined ? automatic : entries.find(entry => diagnosticIdentity(entry) === selectedKey);
  const selected = pendingSource ? undefined : currentEntry;
  const [overlap, setOverlap] = useState<FileParseDiagnosticEntry[]>([]);
  const [layers, setLayers] = useState<FileParseDiagnosticLayer[]>(['VALUE', 'ANCHOR']);
  const [canvas, setCanvas] = useState('document');
  const [inspector, setInspector] = useState('fields');
  const [technical, setTechnical] = useState(false);
  const [smallPane, setSmallPane] = useState('document');
  const viewport = useRef<HTMLElement>(null);
  const originalView = useRef<() => void>(null);
  const inspectorPane = useRef<HTMLElement>(null);
  function selectedFieldButton() {
    return fieldList.current?.querySelector<HTMLButtonElement>('button[aria-pressed="true"]');
  }
  function revealDocument() {
    setCanvas('document');
    setSmallPane('document');
    requestAnimationFrame(() => revealDiagnostic(viewport.current));
  }
  function locateOriginal() {
    originalView.current?.();
    revealDocument();
  }
  function revealField() {
    setSmallPane('inspector');
    requestAnimationFrame(() => revealDiagnostic(selectedFieldButton() ?? inspectorPane.current));
  }
  const [showOtherFields, setShowOtherFields] = useState(false);
  const [differenceNotice, setDifferenceNotice] = useState<{ message: string; nearFields?: boolean }>();
  const previewEntries = showOtherFields || !selected ? entries : entries.filter(entry => diagnosticRuleIdentity(entry) === diagnosticRuleIdentity(selected));
  function chooseField(next?: string) {
    setPendingSource(undefined);
    setPointer(next);
    setSelectedKey(undefined);
    setOverlap([]);
    setShowOtherFields(false);
    setDifferenceNotice(undefined);
  }
  function filterFields(value: string) {
    setFieldFilter(value);
    chooseField(field?.pointer.includes(value) ? field.pointer : undefined);
  }
  function changeFieldPage(offset: number, next?: string) {
    setFieldOffset(offset);
    setFieldFilter('');
    chooseField(next);
  }
  function openResultField(location: NonNullable<ReturnType<typeof findDifferenceField>>) {
    setCandidateIndex(location.candidateIndex);
    setFullOutput(true);
    changeFieldPage(location.offset, location.pointer);
    setInspector('fields');
  }
  const selectEntry = (entry: FileParseDiagnosticEntry) => {
    setPendingSource(undefined);
    setSelectedKey(diagnosticIdentity(entry)); setOverlap([]);
    if (outcome && candidate && fieldRoot) {
      const match = findDiagnosticField(outcome, candidate, entry, { root: fieldRoot, prefix, limit: fieldLimit });
      if (match) {
        if (match.offset !== fieldOffset || !match.pointer.includes(fieldFilter)) setFieldFilter('');
        setFieldOffset(match.offset);
        setPointer(match.pointer);
        setDifferenceNotice(undefined);
      }
    }
  };
  function locateSource(source: DiagnosticSource) {
    const hits = matchingSourceEntries(entries, source);
    setDifferenceNotice(undefined);
    setPendingSource(hits.length ? undefined : { sourceKind: source.sourceKind, sourceId: source.sourceId });
    setOverlap(hits.length > 1 ? hits : []);
    if (hits.length === 1) selectEntry(hits[0]);
    setCanvas('document');
    setSmallPane('document');
    if (hits.length < 2) requestAnimationFrame(() => revealDiagnostic(sourceStatus.current ?? viewport.current));
  }
  const options = entries.map((entry, index) => ({ value: diagnosticIdentity(entry), label: `${index + 1}. ${diagnosticLayerLabels[entry.layer]} · ${entry.target} · ${entry.location} · ${entry.state}` }));
  const canvasBody = <Space direction="vertical" className="golden-full-width" size="middle">
    {pendingSource && <div ref={sourceStatus} role="region" aria-label={`查找来源 ${pendingSource.sourceId}`} tabIndex={-1}>
      <Alert type={matches.length ? 'success' : 'info'} message={<span role="status">
        来源 {pendingSource.sourceId} · {pendingSource.sourceKind === 'INPUT_ITEM' || pendingSource.sourceKind === 'GROUP'
          ? '此来源没有可直接定位的原文标识，请手动选择诊断目标'
          : diagnostics.loading ? '正在查找' : diagnostics.error ? '诊断加载失败，请重试'
          : matches.length ? `本页有 ${matches.length} 条匹配诊断`
          : diagnosticPage.offset || diagnostics.data?.hasMore ? '当前诊断页没有此来源，请翻页查找' : '当前诊断没有此来源'}
      </span>} description={<Space wrap>
        {!!matches.length && <Button size="small" type="primary" onClick={() => locateSource(pendingSource)}>定位到来源 {pendingSource.sourceId}</Button>}
        <Button size="small" onClick={() => { setPendingSource(undefined); revealDocument(); }}>取消查找</Button>
      </Space>} />
    </div>}
    <DiagnosticPager compact label="诊断" query={diagnostics} page={diagnosticPage} onChange={page => {
      setSelectedKey(undefined);
      setOverlap([]);
      setDiagnosticPage(page);
    }} />
    {diagnostics.data?.truncated && <Alert type="warning" message="诊断采集已截断，缺失条目不会补造来源" />}
    <div className="golden-canvas-controls"><Select disabled={!entries.length} aria-label="选择诊断目标" placeholder="按提取目标选择原文与执行位置" value={selected ? diagnosticIdentity(selected) : undefined} showSearch optionFilterProp="label" options={options} onChange={key => { const entry = entries.find(item => diagnosticIdentity(item) === key); if (entry) selectEntry(entry); }} /><LayerPicker>
      <LayerControls layers={layers} onChange={setLayers} />
      <Checkbox checked={showOtherFields} onChange={event => setShowOtherFields(event.target.checked)}>显示本页其他字段证据</Checkbox>
    </LayerPicker></div>
    {diagnostics.data && !pendingSource && (selected ? <><DiagnosticValueState entry={selected} /><DiagnosticPreview originalViewRef={originalView} key={`${identity}:${diagnosticIdentity(selected)}`} embedded target={diagnosticTarget} entry={selected} entries={previewEntries} layers={layers} onLayers={setLayers} onForbidden={onForbidden} onSelectEntries={hits => { if (hits.length === 1) selectEntry(hits[0]); else setOverlap(hits); }} /></> : <Empty description="没有可验证的原文定位"><Typography.Text type="secondary">结果字段仍可读取。可选择诊断目标；没有唯一来源时不会绘制推测框。</Typography.Text></Empty>)}
  </Space>;
  const notice = differenceNotice && <Alert type="info" className="golden-difference-notice" message={differenceNotice.message} closable onClose={() => setDifferenceNotice(undefined)} />;
  return <FileParseFlowWorkspaceContext.Provider value={true}><div className="golden-result-workspace">
    {!differenceNotice?.nearFields && notice}
    <div className="golden-mobile-pane"><Segmented aria-label="工作区内容" block value={smallPane} onChange={value => setSmallPane(String(value))} options={[{ label: '原文与差异', value: 'document' }, { label: '字段、规则与来源', value: 'inspector' }]} /></div>
    <section ref={viewport} tabIndex={-1} className="golden-result-viewport" data-active={smallPane === 'document'} aria-label="原文与差异">
      <ConsoleTabs tabListLabel="结果视图" activeKey={canvas} onChange={key => { setPendingSource(undefined); setCanvas(key); }} items={[
        { key: 'document', label: '原文联动', children: <div className="golden-canvas-scroll">{canvasBody}</div> },
        { key: 'compare', label: '版本差异', children: <div className="golden-canvas-scroll"><QueryFeedback query={diff} /><GoldenComparisonPanel side={selection.side} value={diff.data} onDirectionChange={() => setDifferenceNotice(undefined)} onLocate={(kind, path) => {
          if ((kind === 'candidateGolden' && selection.side !== 'CANDIDATE') || (kind === 'baselineGolden' && selection.side !== 'BASELINE')) { setDifferenceNotice({ message: '此比较对应另一个结果侧，请先切换结果侧。' }); return; }
          const located = outcome ? findDifferenceField(outcome, path, fieldLimit) : null;
          if (!outcome || !located) {
            setDifferenceNotice({ message: `差异路径 ${path || '(根)'} 在当前结果中不存在，未能定位；当前字段和来源选择保持不变。`, nearFields: true });
            setSmallPane('inspector');
            requestAnimationFrame(() => revealDiagnostic(inspectorPane.current));
            return;
          }
          openResultField(located);
          const evidence = goldenFieldDiagnostics(outcome, outcome.candidates[located.candidateIndex], located, entries);
          if (automaticDiagnostic(evidence)) revealDocument();
          else {
            setCanvas('document');
            revealField();
          }
        }} /></div> },
        { key: 'execution', label: '执行诊断', children: <div className="golden-canvas-scroll"><FileParseFlowRuntime target={{kind:'DEBUG',...selection}} onForbidden={onForbidden} onLocateSource={locateSource} onLocateField={path=>{
          const located=outcome?findDifferenceField(outcome, path, fieldLimit):null;
          if (!located) return '当前结果不存在此字段路径，未更改字段或来源选择。';
          openResultField(located);
          revealField();
          return undefined;
        }}/>{execution ?? <Empty description="从运行记录查看本次执行过程" />}</div> }
      ]} />
    </section>
    <aside ref={inspectorPane} tabIndex={-1} className="golden-result-inspector" data-active={smallPane === 'inspector'} aria-label="字段规则与来源">
      <div className="golden-inspector-title"><Typography.Title level={2} className="console-section-heading">解析结果</Typography.Title><Button type="text" size="small" onClick={() => setTechnical(true)}>技术详情</Button></div>
      <ConsoleTabs tabListLabel="检查面板" focusOnActiveChange={inspector !== 'fields'} activeKey={inspector} onChange={setInspector}
        renderTabBar={(props, TabBar) => <>
          <TabBar {...props} mobile={false} />
          {/* Output and group counts arrive independently. Keep the active tab under the pointer. */}
          <div className="golden-inspector-context">
            {differenceNotice?.nearFields && notice}
            <QueryFeedback query={output} />
            {outcome && <Space wrap className="golden-inspector-summary"><Tag>{outcome.completeness}</Tag><Typography.Text type="secondary">页 {outcome.counts.pageCount} · 候选 {outcome.counts.candidateCount}</Typography.Text></Space>}
            {outcome && outcome.candidates.length > 1 && <Select aria-label="结果分组" className="golden-full-width" value={candidateIndex} options={outcome.candidates.map((item, index) => ({ value: index, label: `${item.rootCode} · 分组 ${item.sourceGroupId ?? '未提供'} · 候选 ${index + 1}` }))} onChange={index => { setCandidateIndex(index); changeFieldPage(0); }} />}
          </div>
        </>}
        items={[
        { key: 'fields', label: '字段', children: <div className="golden-field-panel">
          <Checkbox checked={fullOutput} onChange={event => { setFullOutput(event.target.checked); changeFieldPage(0); }}>显示完整输出</Checkbox>
          <Input.Search ref={filterInput} aria-label="筛选本页字段" placeholder="筛选本页字段路径" allowClear
            value={fieldFilter} onChange={event => filterFields(event.target.value)}
            enterButton={<Button aria-label="定位筛选字段" disabled={!field} icon={<SearchOutlined aria-hidden />} />}
            onSearch={(_value, _event, info) => {
              if (info?.source === 'clear' || !field) return;
              chooseField(field.pointer);
              selectedFieldButton()?.focus();
            }} />
          {candidate && <div role="region" aria-label="结果字段分页" className="golden-field-pagination" {...fieldPager}>
            <Typography.Text role="status" type="secondary">第 {fieldOffset / fieldLimit + 1} 页 · 本页 {fieldWindow.length} 项</Typography.Text>
            {(fieldOffset > 0 || fieldWindow.length > 10 || hasMoreFields) && <Select
              aria-label="字段每页条数" size="small" style={{width: 110}} value={fieldLimit}
              options={[10,20,50,100].map(value => ({ value, label: `${value} 条 / 页` }))}
              onChange={limit => { rememberSize(); setFieldLimit(limit); changeFieldPage(0); }}
            />}
            <Space wrap>
              <Button size="small" disabled={!fieldOffset} onClick={() => changeFieldPage(Math.max(0, fieldOffset - fieldLimit))}>上一页字段</Button>
              <Button size="small" disabled={!hasMoreFields} onClick={() => changeFieldPage(fieldOffset + fieldLimit)}>下一页字段</Button>
            </Space>
          </div>}
          <div ref={fieldList} className="golden-field-list">
            {fieldFilter && !field && <Space wrap>
              <span role="status">本页没有匹配的字段</span>
              <Button size="small" onClick={() => { filterFields(''); filterInput.current?.focus(); }}>清空字段筛选</Button>
            </Space>}
            {visibleFields.map(row => (
              <Button type="text" block key={row.pointer} aria-label={`选择字段 ${row.pointer || '(根)'}`}
                aria-pressed={field === row}
                className={`golden-field-row${field === row ? ' is-selected' : ''}`} onClick={() => chooseField(row.pointer)}>
                <span><small>{row.pointer || '(根)'}</small>
                  <span className="golden-field-value">{row.container ? `${row.node.literal.trimStart().startsWith('[') ? '数组' : '对象'} · ${row.node.entries.length} 项` : row.node.literal}</span>
                </span>
              </Button>
            ))}
          </div>
          {field && <section className="golden-field-detail"><Typography.Text strong>{field.pointer || '根字段'}</Typography.Text><pre className="golden-literal">{field.node.literal}</pre>{!automatic && <Alert type="info" message="当前字段没有唯一可验证的来源关联" description="转换后字段或缺少完整来源证明时，可手动查看执行诊断。" />}{selectedKey !== undefined && selected && !linked.some(entry => diagnosticIdentity(entry) === selectedKey) && <Alert type="warning" message="正在手动查看诊断，未将其标记为当前字段来源" />}<Space wrap><Button size="small" onClick={() => setInspector('rules')}>查看规则</Button><Button size="small" onClick={() => setInspector('source')}>追溯来源</Button></Space></section>}
          {outcome?.issues.filter(issue => !issue.rootCode || issue.rootCode === candidate?.rootCode).map((issue, index) => <Alert key={index} type={issue.blocking ? 'error' : 'warning'} message={`${issue.code} · ${issue.path ?? ''}`} description={issue.message} />)}
        </div> },
        { key: 'rules', label: '规则', children: <div className="golden-inspector-scroll">{renderRules ? renderRules(selected) : selected ? <Space direction="vertical"><Typography.Text strong>{selected.target}</Typography.Text><Typography.Text>规则 {selected.rulePath}</Typography.Text><Typography.Text type="secondary">实际执行位置 {selected.location}</Typography.Text><Collapse items={[{ key: 'hash', label: '规则摘要', children: <Typography.Text code>{selected.ruleDigest}</Typography.Text> }]} /></Space> : <Empty description="选择诊断目标后查看实际规则" />}</div> },
        { key: 'source', label: '来源', children: <div className="golden-inspector-scroll"><GoldenSourcePanel entry={selected} onLocate={locateOriginal} /></div> }
      ]} />
    </aside>
    <Modal title="此处有多条重叠证据" open={overlap.length > 1} onCancel={() => setOverlap([])} footer={<Button onClick={() => setOverlap([])}>关闭选择</Button>}><Space direction="vertical">{overlap.map((entry, index) => <Button key={`${diagnosticIdentity(entry)}:${index}`} onClick={() => selectEntry(entry)}>{diagnosticLayerLabels[entry.layer]} · {entry.target} · {entry.location} · {entry.state}</Button>)}</Space></Modal>
    <Drawer title="运行技术详情" width="min(800px, calc(100vw - 24px))" open={technical} onClose={() => setTechnical(false)}><Space direction="vertical" className="golden-full-width">{candidate && <><Typography.Text>结果范围 {candidate.rootCode} · 分组 {candidate.sourceGroupId ?? '无'}</Typography.Text><Typography.Text>来源 {candidate.sourceRefs.join('、') || '未提供'}</Typography.Text><Collapse items={[{ key: 'value', label: '完整候选原文', children: <pre className="golden-literal">{candidate.value.literal}</pre> }, { key: 'evidence', label: '候选来源原文', children: <pre className="golden-literal">{candidate.evidence.literal}</pre> }]} /></>}{outcome && <Collapse items={[{ key: 'transforms', label: '转换记录', children: <pre className="golden-literal">{outcome.transformations.literal}</pre> }, { key: 'diagnostics', label: '原始诊断', children: <pre className="golden-literal">{outcome.diagnostics.literal}</pre> }, { key: 'decisions', label: '实际路由决策', children: outcome.decisions.map((decision, index) => <Typography.Paragraph key={index}>{decision.rootCode} · {decision.location} · {decision.strategyCode ?? '未提供策略'} · {decision.state} · {decision.errorCode ?? '无错误码'}</Typography.Paragraph>) }]} />}</Space></Drawer>
  </div></FileParseFlowWorkspaceContext.Provider>;
}

function LayerPicker({ children }: { children: ReactNode }) {
  const [open, setOpen] = useState(false);
  const panel = useRef<HTMLDivElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const id = useId();
  return <Popover trigger="click" placement="bottomRight" open={open} onOpenChange={setOpen}
    getPopupContainer={getPopupContainer} styles={{ root: { width: 'min(424px, calc(100vw - 24px))' } }}
    afterOpenChange={visible => {
      if (visible) panel.current?.querySelector<HTMLInputElement>('input[type="checkbox"]')?.focus();
    }}
    content={<div role="group" aria-label="图层选项" id={id} ref={panel}
      onBlur={event => {
        const next = event.relatedTarget;
        if (next && next !== trigger.current && !event.currentTarget.contains(next)) setOpen(false);
      }}
      onKeyDown={event => {
        if (event.key === 'Tab') {
          const inputs = event.currentTarget.querySelectorAll('input[type="checkbox"]:enabled');
          if (event.target !== inputs[event.shiftKey ? 0 : inputs.length - 1]) return;
          // Resume the document tab order from the trigger, not the end of the portal.
          if (event.shiftKey) event.preventDefault();
        } else if (event.key === 'Escape') {
          event.preventDefault();
          event.stopPropagation();
        } else return;
        setOpen(false);
        trigger.current?.focus();
      }}>
      <Space direction="vertical">{children}</Space>
    </div>}>
    <Button ref={trigger} aria-expanded={open} aria-controls={open ? id : undefined}>图层</Button>
  </Popover>;
}
