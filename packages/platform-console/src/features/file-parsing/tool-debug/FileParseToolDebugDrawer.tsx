import { useCallback, useLayoutEffect, useMemo, useRef, useState, useSyncExternalStore } from 'react';
import { Alert, App, Button, Card, Collapse, Input, Space, Spin, Typography, Upload } from 'antd';
import { UploadOutlined } from '@ant-design/icons';
import type { FileParseToolOption } from '../../../shared/api/fileParsingToolFlowApi';
import { fileParsingToolDebugApi, type FileParsingToolDebugApi, type ToolDebugTarget } from '../../../shared/api/fileParsingToolDebugApi';
import { getAuthSessionRevision, subscribeAuthSession } from '../../../shared/api/authSessionStorage';
import { confirmCancelProps } from '../../../shared/design/confirmCancelProps';
import { DetailDrawer, type DrawerFocusReturnTarget } from '../../../shared/design/DetailDrawer';
import { focusDrawerResult } from '../../../shared/utils/overlayFocus';
import { parseJsonSchemaSource } from '../../../shared/utils/jsonSchemaSource';
import { parseJsonSource } from '../../../shared/utils/jsonSource';
import { toolPresentation } from '../tool-catalog/fileParseToolCatalogModel';
import { ToolDebugSourceEditor } from './ToolDebugSourceEditor';
import { ToolDebugRunView } from './ToolDebugRunView';
import { useToolDebugHistory } from './useToolDebugHistory';
import { ToolDebugTargetPicker } from './ToolDebugTargetPicker';
import { ToolDebugExpressionFields } from './ToolDebugExpressionFields';
import { activeToolDebugStates, mergeToolDebugSources, toolDebugError, useFileParseToolDebug } from './useFileParseToolDebug';
import './fileParseToolDebug.css';

const subscribe = (notify: () => void) => subscribeAuthSession(() => notify());
type Props = { tool: FileParseToolOption; identity: string; canExecute: boolean; canRead: boolean; api?: FileParsingToolDebugApi; onClose: () => void; returnFocusTo?: DrawerFocusReturnTarget; fixtureLabel?: string };
export function FileParseToolDebugDrawer(props: Props) {
  const revision = useSyncExternalStore(subscribe, getAuthSessionRevision, getAuthSessionRevision);
  return <ToolDebugOwner key={JSON.stringify([props.identity, revision, props.tool.descriptor.code, props.tool.descriptor.version, props.tool.descriptor.implementationDigest])} {...props} />;
}
function ToolDebugOwner({ tool, api = fileParsingToolDebugApi, canExecute, canRead, onClose, returnFocusTo, fixtureLabel }: Props) {
  const debug = useFileParseToolDebug(tool, api, canExecute, canRead);
  const history = useToolDebugHistory(api, canRead);
  const { modal } = App.useApp();
  const [inputSource, setInputSource] = useState('{}');
  const [parametersSource, setParametersSource] = useState('{}');
  const [configurationSource, setConfigurationSource] = useState('{}');
  const [outputSchema, setOutputSchema] = useState('{"type":"object","properties":{}}');
  const [variablesSource, setVariablesSource] = useState('{}');
  const [expressionSource, setExpressionSource] = useState('{}');
  const [targets, setTargets] = useState<Partial<Record<'OCR' | 'AI', ToolDebugTarget>>>({});
  const [validity, setValidity] = useState<Record<string, boolean>>({});
  const [dirty, setDirty] = useState(false);
  const [lastRunDirty, setLastRunDirty] = useState(false);
  const [localError, setLocalError] = useState<string>();
  const [lookupId, setLookupId] = useState('');
  const resultHeading = useRef<HTMLSpanElement>(null);
  const errorFeedback = useRef<HTMLDivElement>(null);
  const [submission, setSubmission] = useState<{ accepted: boolean; trigger: HTMLElement }>();
  useLayoutEffect(() => {
    if (!submission) return;
    focusDrawerResult(submission.accepted ? resultHeading.current : errorFeedback.current, submission.trigger);
  }, [submission]);
  const { clearValidation } = debug;
  const markDirty = useCallback(() => {
    setDirty(true);
    setLastRunDirty(true);
    setLocalError(undefined);
    clearValidation();
  }, [clearValidation]);
  const expressionValidity = useCallback((value: boolean) => setValidity(previous => ({ ...previous, expression: value })), []);
  const capability = debug.capability;
  const inputLabel = capability?.inputKind === 'FILE' ? '文件输入选项' : '测试输入';
  const variablesSchema = useMemo(() => { const source = targets.AI ? parseJsonSource(targets.AI.executionSource).children.variablesSchema : undefined; return source ? parseJsonSchemaSource(source) : undefined; }, [targets.AI]);
  const disabled = !canExecute || debug.pending || debug.uncertain;
  const active = !!debug.run && activeToolDebugStates.has(debug.run.state);
  const targetMissing = capability?.targetKinds.some(kind => !targets[kind]);
  const ready = canExecute && capability?.supported && !debug.loading && !targetMissing && !Object.values(validity).includes(false) && (capability.inputKind !== 'FILE' || !!debug.file || (!!debug.sourceArtifact && canRead)) && !active;
  function close() {
    if (debug.pending) return;
    if (debug.uncertain) {
      modal.confirm({ title: '提交结果尚未确认，仍然关闭？', content: '关闭不会取消已受理任务。建议先查回本次运行，以免重复执行。', okText: '结束查看', ...confirmCancelProps('继续查回'), onOk: onClose });
    } else if (dirty) {
      modal.confirm({ title: '放弃未提交的输入？', content: '关闭后将开始新的编辑会话。已受理任务会继续执行，可凭运行编号查看。', okText: '放弃并关闭', ...confirmCancelProps('继续编辑'), onOk: onClose });
    } else onClose();
  }
  function buildCommand() {
    if (!parseJsonSource(inputSource).literal.startsWith('{')) throw new Error(inputLabel + '必须是 JSON 对象');
    if (!parseJsonSource(parametersSource).literal.startsWith('{')) throw new Error('工具参数必须是 JSON 对象');
    const chosen = (capability?.targetKinds ?? []).map(kind => {
      const source = parseJsonSource(targets[kind]!.executionSource);
      const profile = source.children.executionProfile;
      if (!profile) throw new Error('目标缺少有效执行配置，请刷新授权目录');
      return `{"executionProfile":${profile.literal}}`;
    });
    const extraction = capability?.requiresOutputSchema ? `{"outputSchema":${outputSchema}${capability.targetKinds.includes('AI') ? `,"variables":${variablesSource}` : ''}}` : '{}';
    const executionSource = mergeToolDebugSources(...chosen, configurationSource, extraction, capability?.inputKind === 'EXPRESSION' ? expressionSource : '{}');
    return { inputSource, parametersSource, executionSource };
  }
  async function execute(trigger: HTMLElement, recover = false) {
    setLocalError(undefined);
    let accepted = false;
    try {
      accepted = !!(await debug.submit(recover ? undefined : buildCommand()));
      if (accepted) { setDirty(false); setLastRunDirty(false); }
    } catch (failure) { setLocalError(toolDebugError(failure)); }
    setSubmission({ accepted, trigger });
  }
  function editor(label: string, value: string, update: (value: string) => void, schema?: Record<string, unknown>) {
    return <ToolDebugSourceEditor label={label} value={value} schema={schema} disabled={disabled} onChange={update} onDirty={markDirty} onValidityChange={value => setValidity(previous => previous[label] === value ? previous : ({ ...previous, [label]: value }))} />;
  }
  return <DetailDrawer open title={`在线调试：${tool.descriptor.code}@${tool.descriptor.version}`} width={1120} styles={{ wrapper: { maxWidth: '100vw' } }} onClose={close} closable={!debug.pending} keyboard={!debug.pending} maskClosable={!debug.pending} returnFocusTo={returnFocusTo} destroyOnHidden footer={<Space wrap><Button aria-label="关闭" disabled={debug.pending} onClick={close}>关闭</Button>{debug.uncertain ? <Button type="primary" loading={debug.pending} onClick={event => { void execute(event.currentTarget, true); }}>查回本次运行</Button> : <Button type="primary" aria-label="执行工具" disabled={!ready || debug.pending} loading={debug.pending} onClick={event => { void execute(event.currentTarget); }}>{debug.acceptedId ? '再次执行工具' : '执行工具'}</Button>}</Space>}>
    <Space direction="vertical" size={16} style={{ width: '100%', minWidth: 0 }}>
      {fixtureLabel && <Alert type="warning" showIcon message={`交互原型 · ${fixtureLabel}`} description="本页面使用明确的 fixture transport，不调用后端或供应商。" />}
      <div><Typography.Title level={3} className="console-section-heading" style={{ margin: 0 }}>{toolPresentation(tool).name}</Typography.Title><Typography.Text type="secondary">固定工具 {tool.descriptor.code} · 精确版本 {tool.descriptor.version}</Typography.Text></div>
      {!canExecute && <Alert type="info" showIcon message="当前没有单工具执行权限，可以凭运行编号读取本人结果。" />}
      {!canRead && <Alert type="info" showIcon message="当前没有结果读取权限。提交后仅显示受理编号。" />}
      {debug.loading && <Spin aria-label="读取调试能力" />}
      {(debug.error || localError) && <div ref={errorFeedback} role="group" aria-label="工具调试反馈" tabIndex={-1}><Alert type="error" showIcon message={localError ?? debug.error} action={!capability ? <Button onClick={debug.reload}>重试能力查询</Button> : undefined} /></div>}
      {capability && !capability.supported && <Alert type="warning" showIcon message={capability.unavailableReason ?? '此精确版本不支持独立调试'} description="请检查当前工具的调试能力与授权执行目标是否可用；仍可在下方读取本人历史运行。" />}
      {debug.uncertain && <Alert type="warning" showIcon message="提交响应尚未确认" description="本次输入已冻结。查回会使用原命令和原幂等键，不会发起新一轮执行。" />}
      <div className={`file-parse-tool-debug-grid${capability?.supported ? '' : ' file-parse-tool-debug-grid--read'}`}>
        {capability?.supported && <Space direction="vertical" size={16} style={{ minWidth: 0, width: '100%' }}>
          <Card size="small" title={capability.inputKind === 'FILE' ? '1 · 上传测试文件' : '1 · 测试输入'}>
            {capability.inputKind === 'FILE' ? <Space direction="vertical" style={{ width: '100%' }}>
              <Typography.Text type="secondary">支持 {capability.contentTypes.join('、') || '工具声明的文件格式'}；上限 {capability.maximumInputBytes} 字节。文件仅绑定本次调试会话。</Typography.Text>
              <Upload accept={capability.contentTypes.join(',')} maxCount={1} showUploadList={false} disabled={disabled} beforeUpload={file => { markDirty(); void debug.upload(file); return false; }}><Button aria-label="选择并上传文件" disabled={disabled} icon={<UploadOutlined />}>选择并上传文件</Button></Upload>
              {debug.file && <Typography.Text>{debug.file.originalFilename} · {debug.file.sizeBytes} 字节 · 已上传</Typography.Text>}
              {debug.sourceArtifact && <Typography.Text style={{ overflowWrap: 'anywhere' }}>来源产物：{debug.sourceArtifact.filename} · 产物编号 {debug.sourceArtifact.artifactId} · {debug.sourceArtifact.sizeBytes} 字节</Typography.Text>}
              {debug.sourceArtifact && <Typography.Text style={{ overflowWrap: 'anywhere' }}>来源工具：{debug.sourceArtifact.sourceToolCode}@{debug.sourceArtifact.sourceToolVersion} · 来源运行 {debug.sourceArtifact.sourceRunId}</Typography.Text>}
              {debug.sourceArtifact && !canRead && <Alert type="warning" message="使用既有产物需要当前结果读取权限，请重新上传文件或恢复权限。" />}
              {editor(inputLabel, inputSource, setInputSource, capability.inputSchema)}
            </Space> : <>{capability.inputKind === 'EXPRESSION' && <Typography.Paragraph type="secondary">此处填写表达式变量对象。</Typography.Paragraph>}{editor(inputLabel, inputSource, setInputSource, capability.inputSchema)}</>}
          </Card>
          <Card size="small" title="2 · 工具参数">{editor('工具参数', parametersSource, setParametersSource, capability.parameterSchema)}</Card>
          {(capability.targetKinds.length > 0 || capability.requiresOutputSchema || capability.inputKind === 'EXPRESSION') && <Card size="small" title="3 · 执行配置"><Space direction="vertical" size={16} style={{ width: '100%' }}>
            {capability.targetKinds.map(kind => <ToolDebugTargetPicker key={kind} kind={kind} api={api} disabled={disabled} onChange={value => { markDirty(); setTargets(previous => ({ ...previous, [kind]: value })); }} />)}
            {capability.requiresOutputSchema && <><Typography.Text strong>显式抽取定义</Typography.Text>{editor('输出结构', outputSchema, setOutputSchema)}{capability.targetKinds.includes('AI') && editor('模板变量', variablesSource, setVariablesSource, variablesSchema)}</>}
            {capability.inputKind === 'EXPRESSION' && <ToolDebugExpressionFields outputSchema={tool.descriptor.outputSchema} api={api} disabled={disabled} onChange={setExpressionSource} onValidityChange={expressionValidity} onDirty={markDirty} />}
            {capability.targetKinds.length > 0 && <Alert type="warning" showIcon message="执行将调用所选 OCR / AI 服务，并可能产生服务费用。" />}
          </Space></Card>}
          <Collapse items={[{ key: 'advanced', label: '高级执行配置', children: editor('其他执行配置', configurationSource, setConfigurationSource) }]} />
        </Space>}
        <Space direction="vertical" size={16} style={{ minWidth: 0, width: '100%', alignSelf: 'start' }}>
          <Card size="small" title={<span ref={resultHeading} tabIndex={-1}>{lastRunDirty && debug.acceptedId ? '上次运行' : '当前工具运行'}</span>} style={{ minWidth: 0 }}>
            <Space direction="vertical" size={12} style={{ width: '100%' }}>
              {!debug.acceptedId && <Typography.Text type="secondary">{capability?.supported ? '填写输入并执行，结果将显示在这里。' : '当前执行不可用，仍可在下方读取本人历史运行。'}</Typography.Text>}
              {debug.acceptedId && !canRead && <Alert type="success" message={`已受理，运行编号：${debug.acceptedId}`} />}
              {debug.run && canRead && <ToolDebugRunView run={debug.run} output={debug.output} api={api} capability={capability} canUseAsInput={canRead && canExecute && !!capability?.supported} disabled={disabled} readDisabled={debug.pending} onRefresh={() => { void debug.refreshRun(debug.run!.runId); }} onUseAsInput={artifact => { debug.selectArtifact(artifact, debug.run!); markDirty(); }} />}
            </Space>
          </Card>
          {canRead && <Card size="small" title="历史运行与输入来源" style={{ minWidth: 0 }}>
            <Space direction="vertical" size={12} style={{ width: '100%' }}>
              <Typography.Text type="secondary">凭本人运行编号查看结果。其他工具的产物可作为输入来源，选择来源不会执行当前工具。</Typography.Text>
              <Input aria-label="继续查看运行编号" value={lookupId} placeholder="填写本人已受理的运行编号" onChange={event => setLookupId(event.target.value)} />
              <Button disabled={!/^[1-9][0-9]*$/.test(lookupId) || debug.pending} onClick={() => { void history.read(lookupId); }}>继续查看运行</Button>
              {history.loading && <Spin aria-label="读取历史运行" />}
              {history.outputLoading && <Spin aria-label="读取历史输出" />}
              {history.error && <Alert type="error" showIcon message={history.error} />}
              {history.run && <ToolDebugRunView history run={history.run} output={history.output} api={api} capability={capability} canUseAsInput={canRead && canExecute && !!capability?.supported} disabled={disabled} readDisabled={debug.pending} onRefresh={() => { void history.read(history.run!.runId); }} onUseAsInput={artifact => { debug.selectArtifact(artifact, history.run!); markDirty(); }} />}
            </Space>
          </Card>}
        </Space>
      </div>
    </Space>
  </DetailDrawer>;
}
