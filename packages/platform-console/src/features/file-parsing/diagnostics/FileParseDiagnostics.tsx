import { diagnosticRuleDigest, diagnosticRulePath, maxOriginalPageIndex, validDiagnosticFilterText, validDiagnosticPageId } from '../../../shared/api/fileParsingDiagnosticFilters';
import { IntegerFormItem } from '../../../shared/design/IntegerFormItem';
import { optionalInternalIdRule } from '../../../shared/utils/internalId';
import { revealDiagnostic } from './revealDiagnostic';
import { focusDialogButton } from '../../../shared/utils/overlayFocus';
import { ConsoleTabs } from '../../../shared/design/ConsoleTabs';
import { FileParseFlowRuntime } from '../tool-flow/FileParseFlowRuntime';
import { FileParseFlowWorkspaceContext } from '../tool-flow/fileParseFlowWorkspaceContext';
import type { FileParseFlowItemView } from '../../../shared/api/fileParsingToolFlowApi';
import { Alert, Button, Card, Checkbox, Collapse, Form, Input, Modal, Select, Space, Tag, Typography } from 'antd';
import { useCallback, useContext, useImperativeHandle, useMemo, useRef, useState, type Ref } from 'react';
import type { FileParseDebugSide, FileParseDiagnosticEntry, FileParseDiagnosticLayer, FileParseDiagnosticQuery } from '../../../entities/file-parsing/debugTypes';
import { getFileParseDebugDiagnostics, getFileParseDebugSourceBody, getFileParseDebugTechnicalBody, getFileParseRequestDiagnostics } from '../../../shared/api/fileParsingApi';
import { getFileParseDiagnosticArtifactBody } from '../../../shared/api/fileParsingDiagnosticBodyApi';
import { QueryFeedback } from '../golden/GoldenFeedback';
import { useGoldenQuery } from '../golden/useGoldenQuery';
import { DiagnosticBody, diagnosticLayerLabels, diagnosticLayerLines, diagnosticLayers } from './DiagnosticBody';
import { diagnosticViewKey, diagnosticViews, type DiagnosticView } from './diagnosticGeometry';
import './diagnostics.css';

const failedValueStates = ['CONTENT_FAILURE', 'LOW_QUALITY', 'HARD_ERROR', 'CONTENT_FAILED', 'HARD_FAILED', 'FAILED'];
const successfulValueStates = ['SUCCEEDED', 'SELECTED'];

export type DiagnosticTarget = { kind: 'DEBUG'; runId: string; runCaseId: string; side: FileParseDebugSide } | { kind: 'PRODUCTION'; requestId: string; evidenceArtifactId: string; rootCode?: string };
export function FileParseDiagnostics({ target, onForbidden }: { target: DiagnosticTarget; onForbidden?: () => void }) {
  const embedded=useContext(FileParseFlowWorkspaceContext);
  const targetKey = JSON.stringify(target);
  const stableTarget = useRef({ key: targetKey, value: target });
  if (stableTarget.current.key !== targetKey) stableTarget.current = { key: targetKey, value: target };
  return <DiagnosticsViews key={targetKey} target={stableTarget.current.value} onForbidden={onForbidden} embedded={embedded}/>;
}
function filterRule(valid: (value: string) => boolean, message: string) {
  return {
    validator: (_: unknown, value?: string) =>
      !value || valid(value) ? Promise.resolve() : Promise.reject(new Error(message))
  };
}
const exactTextRule = filterRule(validDiagnosticFilterText, '请填写 1 至 256 个字符，不能全为空白或包含控制字符');
const pageIdRule = filterRule(validDiagnosticPageId, '原生页 ID 不能超过 200 个字符或包含控制字符');

function DiagnosticsViews({target,onForbidden,embedded}:{target:DiagnosticTarget;onForbidden?:()=>void;embedded:boolean}) {
  const [tab,setTab]=useState('evidence'),[source,setSource]=useState<FileParseFlowItemView>();
  const evidence=<DiagnosticsSession key={source?.itemId??'none'} target={target} onForbidden={onForbidden} source={source}/>;
  if(embedded||target.kind==='PRODUCTION') return evidence;
  return <ConsoleTabs tabListLabel="解析诊断" activeKey={tab} onChange={setTab} items={[{key:'evidence',label:'证据与规则',children:evidence},{key:'flow',label:'Tool Flow',children:<FileParseFlowRuntime target={target} onForbidden={onForbidden} onLocateSource={item=>{setSource(item);setTab('evidence');}}/>}]}/>;
}
function DiagnosticsSession({ target, onForbidden, source }: { target: DiagnosticTarget; onForbidden?: () => void;source?:FileParseFlowItemView }) {
  const [initialFilters] = useState<FileParseDiagnosticQuery>(() => source && ['ARTIFACT', 'DEBUG_SOURCE'].includes(source.sourceKind)
    ? { originalArtifactId: source.sourceId } : {});
  const [filters, setFilters] = useState(initialFilters);
  const [offset, setOffset] = useState(0);
  const [layers, setLayers] = useState<FileParseDiagnosticLayer[]>(diagnosticLayers);
  const [selected, setSelected] = useState<number>();
  const [form] = Form.useForm<FileParseDiagnosticQuery>();
  const identity = JSON.stringify(target);
  const load = useCallback((signal: AbortSignal) => target.kind === 'DEBUG'
    ? getFileParseDebugDiagnostics(target.runId, target.runCaseId, { ...filters, offset, limit: 100, side: target.side }, signal)
    : getFileParseRequestDiagnostics(target.requestId, target.evidenceArtifactId, { rootCode: target.rootCode, ...filters, offset, limit: 100 }, signal), [target, filters, offset]);
  const query = useGoldenQuery(`${identity}:${JSON.stringify(filters)}:${offset}`, load, onForbidden);
  const selectedEntry = selected === undefined ? undefined : query.data?.entries[selected];
  return <Card title={<span ref={target.kind === 'PRODUCTION' ? revealDiagnostic : undefined} tabIndex={-1}>证据与规则诊断</span>} className="file-parse-diagnostics">
    <Space direction="vertical" style={{ width: '100%' }} size="middle">
      {source&&!['ARTIFACT','DEBUG_SOURCE'].includes(source.sourceKind)?<Alert type="info" message={`来源 ${source.sourceKind} ${source.sourceId}：请通过原始来源证明查看对应正文；不会将此 ID 当作原文件或页索引。`}/>:null}
      <Alert type="info" message="以下原因与状态来自已存执行证据。技术提取成功不代表业务采纳；失败尝试中的 VALUE 未被接受。" />
      <Form form={form} layout="vertical" scrollToFirstError={{ focus: true, block: 'center' }} initialValues={initialFilters} onFinish={values => { setFilters(Object.fromEntries(Object.entries(values).filter(([, value]) => value != null && value !== ''))); setOffset(0); setSelected(undefined); }}>
        <div className="file-parse-diagnostics-filters">
          <Form.Item name="rulePath" label="精确规则路径" rules={[{ pattern: diagnosticRulePath, message: '请输入 /fields/ 或 /tables/ 后接 1 至 3 位数字' }]}><Input placeholder="/fields/0 或 /tables/0" /></Form.Item>
          <Form.Item name="ruleDigest" label="精确规则摘要" rules={[{ pattern: diagnosticRuleDigest, message: '请输入 64 位 SHA-256' }]}><Input /></Form.Item>
          <Form.Item name="rootCode" label="精确 ROOT 编码" rules={[exactTextRule]}><Input /></Form.Item>
          <Form.Item name="location" label="精确执行位置" rules={[exactTextRule]}><Input /></Form.Item>
          <Form.Item name="pageId" label="原生 OCR pageId" rules={[pageIdRule]}><Input /></Form.Item>
          <Form.Item name="originalArtifactId" label="原文件 Artifact ID" normalize={(id: string) => id.trim()} rules={[optionalInternalIdRule('原文件 Artifact ID')]}><Input /></Form.Item>
          <IntegerFormItem name="originalPageIndex" label="原文件页索引（从 0 开始）"
            min={0} max={maxOriginalPageIndex} required={false} inputProps={{ style: { width: '100%' } }} />
          <Form.Item name="layer" label="服务端图层筛选"><Select allowClear options={diagnosticLayers.map(value => ({ value, label: `${diagnosticLayerLabels[value]} (${value})` }))} /></Form.Item>
        </div>
        <Space wrap><Button htmlType="submit" type="primary">查询诊断</Button><Button onClick={() => { form.resetFields(); setFilters(initialFilters); setOffset(0); setSelected(undefined); }}>重置诊断筛选</Button></Space>
      </Form>
      <LayerControls layers={layers} onChange={setLayers} />
      <QueryFeedback query={query} />
      {query.data && <>
        {query.data.truncated && <Alert type="warning" message="诊断采集已截断：每规则最多 100 条，每次执行最多 1000 条；业务输出不因此截断。" description={`规则路径：${query.data.truncatedRules.join('、') || '未提供'}。分页仍独立显示。`} />}
        {query.data.contexts.map((context, index) => <Typography.Paragraph key={`context:${index}`}>{context.rootCode ?? '普通阶段'} · {context.location} · {context.state} · {context.errorCode ?? '无错误码'} · {context.rootCode !== null && <>generation {context.generation ?? '未提供'} · </>}attempt {context.attempt}</Typography.Paragraph>)}
        {!query.data.entries.length && <Alert type="info" message="没有匹配的诊断条目" />}
        {query.data.entries.map((entry, index) => <Card key={`entry:${index}`} size="small" title={<Space wrap><Tag>{diagnosticLayerLabels[entry.layer]}</Tag><span>{entry.target}</span><span>{entry.reason}</span></Space>}>
          <Typography.Paragraph>{entry.state} · {entry.rootCode ?? '普通阶段'} · {entry.location}</Typography.Paragraph>
          {entry.layer === 'VALUE' && failedValueStates.includes(entry.state) && <Alert type="warning" message="失败尝试中的值，未接受" />}
          {entry.layer === 'VALUE' && !failedValueStates.includes(entry.state) && !successfulValueStates.includes(entry.state) && <Alert type="info" message="未记录接受决策，仅供诊断" />}
          {entry.geometry.unlocatableReason && <Alert type="warning" message={`证据不可定位：${entry.geometry.unlocatableReason}`} />}
          <Space wrap><Button onClick={() => setSelected(index)} aria-label={`打开诊断预览 ${index + 1} ${entry.layer}`}>查看正文与定位</Button><Typography.Text>原文件 {entry.geometry.artifactId} · 原页索引 {entry.geometry.pageIndex ?? '无'} · 原生页 {entry.pageId ?? '无'}</Typography.Text></Space>
          <Collapse items={[{ key: 'proof', label: '规则、来源与完整派生证明', children: <DiagnosticProof entry={entry} /> }]} />
        </Card>)}
        <Space wrap><Button disabled={offset === 0} onClick={() => { setSelected(undefined); setOffset(value => Math.max(0, value - 100)); }}>上一页诊断</Button><span>偏移 {query.data.offset} · 本页 {query.data.entries.length} 条</span><Button disabled={!query.data.hasMore || offset >= 1000} onClick={() => { setSelected(undefined); setOffset(value => value + 100); }}>下一页诊断</Button></Space>
      </>}
    </Space>
    <Modal title="受保护证据预览" open={Boolean(selectedEntry)} onCancel={() => setSelected(undefined)} destroyOnHidden width="min(1100px, calc(100vw - 32px))" footer={<Button ref={focusDialogButton} onClick={() => setSelected(undefined)}>关闭预览</Button>}>
      {selectedEntry && <DiagnosticPreview key={`${identity}:${selected}`} target={target} entry={selectedEntry} entries={query.data?.entries ?? []} layers={layers} onLayers={setLayers} onForbidden={onForbidden} />}
    </Modal>
  </Card>;
}
export function DiagnosticPreview({ target, entry, entries, layers, onLayers, onForbidden, embedded, originalViewRef, onSelectEntries }: { originalViewRef?: Ref<() => void>; target: DiagnosticTarget; entry: FileParseDiagnosticEntry; entries: FileParseDiagnosticEntry[]; layers: FileParseDiagnosticLayer[]; onLayers: (layers: FileParseDiagnosticLayer[]) => void; onForbidden?: () => void; embedded?: boolean; onSelectEntries?: (entries: FileParseDiagnosticEntry[]) => void }) {
  const views = useMemo(() => diagnosticViews(entry), [entry]);
  const [selectedView, setSelectedView] = useState(diagnosticViewKey(views[0]));
  useImperativeHandle(originalViewRef, () => () => setSelectedView(diagnosticViewKey(views[0])), [views]);
  const view = views.find(item => diagnosticViewKey(item) === selectedView) ?? views[0];
  return <Space direction="vertical" className="file-parse-diagnostics" style={{ width: '100%' }}>
    {!embedded && <LayerControls layers={layers} onChange={onLayers} />}
    <Select aria-label="正文视图：原页、裁片、变体" className="file-parse-diagnostics-select" value={diagnosticViewKey(view)} options={views.map(item => ({ value: diagnosticViewKey(item), label: item.label }))} onChange={setSelectedView} />
    <Typography.Text type="secondary">{embedded && view.step === null ? `原页 ${view.pageIndex === null ? '未知或独立图片' : view.pageIndex + 1} · ${view.width ?? '未知'} × ${view.height ?? '未知'}` : `坐标空间：${view.step === null ? '原始来源 SOURCE_NORMALIZED_TOP_LEFT' : view.step === 0 ? '实际解析输入 NATIVE_INPUT_TOP_LEFT' : '派生中间页 DERIVED_INPUT_TOP_LEFT'} · ${view.width ?? '未知'} × ${view.height ?? '未知'}`}</Typography.Text>
    <PreviewBody key={diagnosticViewKey(view)} target={target} view={view} entries={entries} layers={layers} onForbidden={onForbidden} onSelectEntries={onSelectEntries} selectedEntry={entry} />
    {!embedded && <DiagnosticProof entry={entry} />}
  </Space>;
}
function PreviewBody({ target: nextTarget, view: nextView, entries, layers, onForbidden, onSelectEntries, selectedEntry }: { target: DiagnosticTarget; view: DiagnosticView; entries: FileParseDiagnosticEntry[]; layers: FileParseDiagnosticLayer[]; onForbidden?: () => void; onSelectEntries?: (entries: FileParseDiagnosticEntry[]) => void; selectedEntry?: FileParseDiagnosticEntry }) {
  const bodyKey = JSON.stringify([nextTarget, nextView]);
  const source = useRef({ key: bodyKey, target: nextTarget, view: nextView });
  if (source.current.key !== bodyKey) source.current = { key: bodyKey, target: nextTarget, view: nextView };
  const { target, view } = source.current;
  const load = useCallback((signal: AbortSignal) => {
    if (target.kind === 'PRODUCTION') return getFileParseDiagnosticArtifactBody(target.requestId, view.id, signal);
    return view.kind === 'TECHNICAL' ? getFileParseDebugTechnicalBody(target.runId, target.runCaseId, view.id, signal) : getFileParseDebugSourceBody(target.runId, target.runCaseId, view.id, signal);
  }, [target, view]);
  return <DiagnosticBody identity={JSON.stringify(target)} view={view} entries={entries} layers={layers} load={load} onForbidden={onForbidden} onSelectEntries={onSelectEntries} selectedEntry={selectedEntry} />;
}
export function DiagnosticProof({ entry }: { entry: FileParseDiagnosticEntry }) {
  return <dl className="file-parse-diagnostics-proof">
    <dt>规则路径 / 摘要</dt><dd>{entry.rulePath} / {entry.ruleDigest}</dd>
    <dt>判定</dt><dd>{entry.layer} · {entry.reason} · {entry.state} · {entry.errorCode ?? '无错误码'}</dd>
    <dt>原生指针</dt><dd>pageId {entry.pageId ?? '无'} / frameIndex {entry.frameIndex ?? '无'} / blockId {entry.blockId ?? '无'} / providerPath {entry.providerPath ?? '无'}</dd>
    <dt>来源</dt><dd>输入 Artifact {entry.sourceArtifactId} / RAW Artifact {entry.rawArtifactId ?? '无'} / RAW File {entry.debugRawFileId ?? '无'} / Evidence {entry.evidenceArtifactId ?? '无'}</dd>
    <dt>几何原点</dt><dd>{entry.geometry.artifactId} / 原页索引 {entry.geometry.pageIndex ?? '无'} / {entry.geometry.space} / {entry.geometry.width ?? '未知'} × {entry.geometry.height ?? '未知'} / {entry.geometry.unlocatableReason ?? '已提供几何'}</dd>
    <dt>派生链（解析输入 → 原始来源）</dt><dd>{entry.geometry.chain.length ? entry.geometry.chain.map((step, index) => <Card key={index} size="small" title={`${index + 1}. ${step.kind}`}><p>输出 Artifact {step.artifactId ?? '无'} / 原生 File {step.technicalFileId ?? '无'} → 来源 Artifact {step.sourceArtifactId} / 页索引 {step.pageIndex ?? '无'}</p><p>来源摘要 {step.sourceDigest}</p><p>输出摘要 {step.outputDigest}</p><p>配方摘要 {step.recipeDigest}</p><p>尺寸 {step.outputToSource.outputWidth} × {step.outputToSource.outputHeight} → {step.outputToSource.sourceWidth} × {step.outputToSource.sourceHeight}</p><p>x′ = {step.outputToSource.a}x + {step.outputToSource.c}y + {step.outputToSource.tx}; y′ = {step.outputToSource.b}x + {step.outputToSource.d}y + {step.outputToSource.ty}</p></Card>) : '没有派生步骤'}</dd>
  </dl>;
}

export function LayerControls({ layers, onChange }: { layers: FileParseDiagnosticLayer[]; onChange: (layers: FileParseDiagnosticLayer[]) => void }) {
  return <fieldset><legend>显示图层与线型图例</legend><div className="file-parse-diagnostics-legend">{diagnosticLayers.map(layer => <Checkbox key={layer} checked={layers.includes(layer)} onChange={event => onChange(event.target.checked ? [...layers, layer] : layers.filter(value => value !== layer))}><svg aria-hidden="true" viewBox="0 0 44 16"><line x1="0" x2="44" y1="8" y2="8" stroke="currentColor" strokeWidth="2" strokeDasharray={diagnosticLayerLines[layer]} /></svg>{diagnosticLayerLabels[layer]} ({layer})</Checkbox>)}</div></fieldset>;
}
export function DiagnosticValueState({ entry }: { entry: FileParseDiagnosticEntry }) {
  if (entry.layer !== 'VALUE') return null;
  if (failedValueStates.includes(entry.state)) return <Alert type="warning" message="失败尝试中的值，未接受" />;
  return successfulValueStates.includes(entry.state) ? null : <Alert type="info" message="未记录接受决策，仅供诊断" />;
}
