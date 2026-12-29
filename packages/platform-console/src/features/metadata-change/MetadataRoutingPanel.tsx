import { ConsolePagination } from '../../shared/design/ConsolePagination';
import { ActionPopconfirm } from '../../shared/design/ActionPopconfirm';
import { useReorderButtons } from '../../shared/hooks/useReorderButtons';
import { focusDrawerResult } from '../../shared/utils/overlayFocus';
import { formatDateTime } from '../../shared/utils/dateTime';
import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { Alert, Button, Card, Collapse, Descriptions, Empty, Input, InputNumber, Radio, Select, Space, Spin, Tag, Typography } from 'antd';
import type { ReactNode } from 'react';
import { useCallback, useEffect, useId, useRef, useState } from 'react';
import type { MetadataIdentity } from '../../entities/metadata-change/types';
import type { RouteDecision, RoutePolicyInput, RouteRevision, RouteState, RouteVersionReference, RouteObservation, RouteCondition } from '../../entities/metadata-change/routingTypes';
import { changeMetadataRoute, explainMetadataRoute, getMetadataRoute, listMetadataRouteRevisions, saveMetadataRoute, saveFullAudienceRoute, observeMetadataRoute } from '../../shared/api/metadataRoutingApi';
import { isInternalId } from '../../shared/utils/internalId';
import { routePolicyIssue, type RouteFieldIssue } from './routePolicyValidation';
import { RouteConditionEditor } from './RouteConditionEditor';

type Props = { identity: MetadataIdentity; contextKey?: string; candidate?: RouteVersionReference | null; onChanged?: () => void;
  conditionValueEditor?: (condition: RouteCondition, onChange: (condition: RouteCondition) => void, disabled: boolean) => ReactNode;
  permissions?: { write?: boolean; activate?: boolean; pause?: boolean; rollback?: boolean } };
const emptyPermissions = {};
const outcomes: Record<RouteObservation['outcome'], string> = {
  WAIT: '观测中', INSUFFICIENT_SAMPLES: '样本不足', HEALTHY: '健康',
  PAUSED: '已暂停', ROLLED_BACK: '已撤回候选', SUPERSEDED: '已被新修订替代'
};
const reasons: Record<string, string> = { NATIVE_CURRENT: '当前发布版本', FIXED: '经授权指定版本', STABLE: '稳定版本', CANDIDATE: '命中灰度候选版本', RULE_REMAINDER: '命中规则的稳定版本区间', EXCLUDED: '已排除灰度', PAUSED_STABLE: '灰度已暂停，使用稳定版本' };

/** Only explicitly registered resources expose this panel; typed installation candidates come from the server. */
export function MetadataRoutingPanel({ identity, contextKey = '', candidate = null, onChanged, conditionValueEditor, permissions = emptyPermissions }: Props) {
  const [state, setState] = useState<RouteState>();
  const [draft, setDraft] = useState<RoutePolicyInput>();
  const [dirty, setDirty] = useState(false);
  const [reason, setReason] = useState('');
  const [error, setError] = useState<string>();
  const [issue, setIssue] = useState<RouteFieldIssue>();
  const fieldId = useId();
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(true);
  const [retry, setRetry] = useState(0);
  const [mode, setMode] = useState<'FOLLOW' | 'FIXED'>('FOLLOW');
  const [fixed, setFixed] = useState('');
  const [decision, setDecision] = useState<RouteDecision>();
  const [observation,setObservation] = useState<RouteObservation>();
  const [history, setHistory] = useState<RouteRevision[]>([]);
  const [historyPage, setHistoryPage] = useState(1);
  const [historyTotal, setHistoryTotal] = useState(0);
  const [historyOpen, setHistoryOpen] = useState(false);
  const activateButton = useRef<HTMLButtonElement>(null);
  const historyButton = useRef<HTMLButtonElement>(null);
  const [opener, setOpener] = useState<HTMLElement>();
  const generation = useRef(0);
  const requestSerial = useRef(0);
  const historySerial = useRef(0);
  const { scope, resourceType, resourceKey } = identity;

  const candidateRef = useRef(candidate);
  candidateRef.current = candidate;
  const apply = useCallback((value: RouteState) => {
    const candidate = candidateRef.current;
    setState(value); setDraft(value.policy?.current?.policy ?? { stableVersion: null,
      bucketDimension: value.descriptor.bucketDimensions[0] ?? '', salt: 'route-v1', excluded: null, rules: candidate ? [{key:'pilot',condition:null,candidates:[{reference:candidate,basisPoints:10000}]}] : [], health: null });
    setIssue(undefined); setDirty(false); setDecision(undefined); setObservation(undefined); setHistoryOpen(false); setHistory([]);
  }, []);
  useEffect(() => {
    const current = ++generation.current;
    setOpener(undefined); setIssue(undefined); setState(undefined); setDraft(undefined); setDecision(undefined); setObservation(undefined); setError(undefined); setReason('');
    setHistory([]); setHistoryOpen(false); setFixed(''); setMode('FOLLOW'); setBusy(false); setLoading(true);
    void getMetadataRoute({ scope, resourceType, resourceKey }).then(value => { if (current === generation.current) apply(value); })
      .catch(failure => { if (current === generation.current) setError(message(failure)); })
      .finally(() => { if (current === generation.current) setLoading(false); });
    return () => { generation.current = current + 1; };
  }, [scope, resourceType, resourceKey, contextKey, retry, apply]);

  useEffect(() => {
    if (issue && !issue.condition) document.getElementById(fieldId)?.focus();
  }, [fieldId, issue]);

  useEffect(() => {
    if (!opener || busy) return;
    const fallback = activateButton.current && !activateButton.current.disabled ? activateButton.current : historyButton.current;
    focusDrawerResult(opener.matches(':disabled') || !opener.isConnected ? fallback : opener, opener);
    setOpener(undefined);
  }, [busy, opener]);

  function start(trigger?: HTMLElement) {
    setOpener(trigger);
    setBusy(true);
    setError(undefined);
  }
  function field(label: string) {
    return issue?.field === label
      ? { 'aria-label': label, id: fieldId, 'aria-invalid': true, 'aria-describedby': fieldId + '-error', status: 'error' as const }
      : { 'aria-label': label };
  }
  function feedback(label: string) {
    return issue?.field === label ? <Typography.Text role="alert" type="danger" id={fieldId + '-error'}
      style={{ display: 'block', maxWidth: 320 }}>{issue.message}</Typography.Text> : null;
  }
  function clearError() { setIssue(undefined); setError(undefined); }
  function validate(policy?: RoutePolicyInput, fullAudience = false) {
    const invalid = !reason.trim() ? { field: '变更说明', message: '请填写变更说明' }
      : reason !== reason.trim() ? { field: '变更说明', message: '变更说明首尾不能有空格' }
      : policy ? routePolicyIssue(policy, fullAudience) : undefined;
    setIssue(invalid);
    setError(undefined);
    return !invalid;
  }
  function edit(value: RoutePolicyInput) { clearError(); setDraft(value); setDirty(true); setDecision(undefined); setObservation(undefined); }
  async function mutate(action: 'save' | 'activate' | 'pause' | 'rollback', target?: string, trigger?: HTMLElement) {
    if (!state || !draft || busy) return;
    if (!validate(action === 'save' ? draft : undefined)) return;
    const current = generation.current;
    start(trigger);
    try {
      const value = action === 'save'
        ? await saveMetadataRoute(identity, state.policy?.versionNo ?? '0', draft, reason)
        : await changeMetadataRoute(identity, action, state.policy?.versionNo ?? '0', reason, target);
      if (current === generation.current) { apply(value); onChanged?.(); }
    } catch (failure) { if (current === generation.current) setError(message(failure)); }
    finally { if (current === generation.current) setBusy(false); }
  }
  async function explain(trigger: HTMLElement) {
    clearError();
    if (mode === 'FIXED' && !isInternalId(fixed)) {
      setIssue({ field: '指定版本引用', message: '指定版本必须为正整数' });
      return;
    }
    const current = generation.current, request = ++requestSerial.current;
    start(trigger); setDecision(undefined);
    try { const result = await explainMetadataRoute(identity, mode, mode==='FIXED'?{origin:'NATIVE',version:fixed,preparation:null}:null); if (current === generation.current && request === requestSerial.current) setDecision(result); }
    catch (failure) { if (current === generation.current && request === requestSerial.current) setError(message(failure)); }
    finally { if (current === generation.current && request === requestSerial.current) setBusy(false); }
  }
  async function fullAudience() {
    if (!state || !draft || !candidate || busy || !validate(draft, true)) return;
    const current=generation.current;setBusy(true);setError(undefined);
    try { const value=await saveFullAudienceRoute(identity,state.policy?.versionNo??'0',{stableVersion:draft.stableVersion,candidate,dimension:draft.bucketDimension,salt:draft.salt,health:draft.health,reason});if(current===generation.current){apply(value);onChanged?.();} }
    catch(failure){if(current===generation.current)setError(message(failure));}finally{if(current===generation.current)setBusy(false);}
  }
  async function observe(trigger: HTMLElement) {
    if (!policy?.activeRevision || busy || dirty) return;
    const current = generation.current;
    start(trigger); setObservation(undefined);
    try {
      const result = await observeMetadataRoute(identity, policy.activeRevision);
      if (current !== generation.current) return;
      if (['PAUSED', 'ROLLED_BACK', 'SUPERSEDED'].includes(result.outcome)) {
        setDecision(undefined);
        const latest = await getMetadataRoute(identity);
        if (current !== generation.current) return;
        apply(latest);
      }
      setObservation(result);
      onChanged?.();
    } catch (failure) { if (current === generation.current) setError(message(failure)); }
    finally { if (current === generation.current) setBusy(false); }
  }
  async function loadHistory(page = 1, trigger?: HTMLElement) {
    const current = generation.current, request = ++historySerial.current;
    start(trigger);
    try {
      const result = await listMetadataRouteRevisions(identity, { pageNo: page, pageSize: 10 });
      if (current === generation.current && request === historySerial.current) {
        setHistory(result.items); setHistoryTotal(result.total); setHistoryPage(page); setHistoryOpen(true);
      }
    } catch (failure) { if (current === generation.current && request === historySerial.current) setError(message(failure)); }
    finally { if (current === generation.current && request === historySerial.current) setBusy(false); }
  }
  function candidateFields(rule: RoutePolicyInput['rules'][number], index: number, position: number) {
    const entry = rule.candidates[position];
    const version = `规则 ${index + 1} 目标版本 ${position + 1}`;
    const share = `规则 ${index + 1} 分流比例 ${position + 1}`;
    function update(next: typeof entry) {
      if (!draft) return;
      const candidates = rule.candidates.map((item, i) => i === position ? next : item);
      edit({ ...draft, rules: draft.rules.map((item, i) => i === index ? { ...item, candidates } : item) });
    }
    return <>
      <div><Input {...field(version)} value={entry.reference.version} disabled={disabled} placeholder="原生版本 ID" style={{ width: 240 }}
        onChange={event => {
          const value = event.target.value;
          // Only a server-provided candidate can restore the preparation reference.
          const reference: RouteVersionReference = candidate?.version === value ? candidate
            : { origin: 'NATIVE', version: value, preparation: null };
          update({ ...entry, reference });
        }} />{feedback(version)}</div>
      <div><InputNumber {...field(share)} disabled={disabled} min={0} max={100} step={0.01} addonAfter="%"
        {...numberInput(entry.basisPoints / 100, value => {
          const amount = Math.round(value * 100);
          update({ ...entry, basisPoints: amount / 100 === value ? amount : value * 100 });
        })}
        changeOnBlur={Number.isInteger(entry.basisPoints) && entry.basisPoints >= 0 && entry.basisPoints <= 10000} />
        {feedback(share)}</div>
    </>;
  }
  const disabled = busy || !permissions.write;
  const moveRule = useReorderButtons(draft?.rules ?? [], rules => {
    if (draft) edit({ ...draft, rules });
  }, disabled);

  if (loading) return <div role="status" aria-live="polite"><Spin /> 正在加载发布规则…</div>;
  if (!state || !draft) return <Alert type={error ? 'error' : 'info'} showIcon message={error ?? '资源尚未启用发布路由'}
    action={error ? <Button aria-label="重试加载发布规则" onClick={() => setRetry(value => value + 1)}>重试</Button> : undefined} />;
  const policy = state.policy;
  const hasSavedPolicy = Boolean(policy?.current?.policy);
  const canActivate = permissions.activate && hasSavedPolicy && !dirty && !busy;
  return <Space direction="vertical" size="middle" style={{ width: '100%' }}>
    {error && <Alert type="error" showIcon message={error} />}
    <Space wrap>
      <Typography.Title level={5} style={{ margin: 0 }}>{state.descriptor.label} · 发布规则</Typography.Title>
      {policy?.current?.action === 'NATIVE_CURRENT' ? <Tag>使用本地发布版本 · 修订 {policy.currentRevision}</Tag> : <>
        {policy ? <Tag>已保存修订 {policy.currentRevision}</Tag> : <Tag>尚未配置</Tag>}
        {policy?.activeRevision ? <Tag color={policy.paused ? 'orange' : 'green'}>{policy.paused ? '已暂停' : '已激活'} · 修订 {policy.activeRevision}</Tag> : <Tag>尚未激活</Tag>}
      </>}
      {dirty && <Tag color="gold">有未保存修改</Tag>}
    </Space>
    <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>规则按顺序匹配，未分配的流量使用稳定版本。保存后需激活才会影响新请求；已有任务保留原版本。没有稳定基线时，未命中明确受众的请求不可执行。</Typography.Paragraph>
    <Collapse size="small" items={[{
      key: 'routing-policy',
      label: permissions.write ? '配置灰度规则' : '查看灰度规则',
      styles: { body: { padding: 8 } },
      children: <Space direction="vertical" size="small" style={{ width: '100%' }}>
        <Card size="small" title="稳定版本与分流">
          <Space wrap align="start" size="large">
            <label>稳定版本<Input {...field('稳定版本')} value={draft.stableVersion?.version ?? ''} disabled={disabled} placeholder="原生版本 ID" onChange={event => edit({ ...draft, stableVersion: event.target.value?{origin:'NATIVE',version:event.target.value,preparation:null}:null })} />{feedback('稳定版本')}</label>
            <label>分桶维度<Select aria-label="分桶维度" style={{ display: 'block', minWidth: 170 }} value={draft.bucketDimension} disabled={disabled || hasSavedPolicy}
              options={state.descriptor.bucketDimensions.map(key => ({ value: key, label: state.descriptor.dimensions.find(d => d.key === key)?.label ?? key }))}
              onChange={bucketDimension => edit({ ...draft, bucketDimension })} /></label>
            <label>分桶标识<Input {...field('分桶标识')} value={draft.salt} disabled={disabled || hasSavedPolicy} onChange={event => edit({ ...draft, salt: event.target.value })} />{feedback('分桶标识')}</label>
          </Space>
          <Typography.Paragraph type="secondary" style={{ marginTop: 12, marginBottom: 0 }}>分桶标识在放量期间保持不变，同一主体会稳定命中同一分组。</Typography.Paragraph>
        </Card>
        <Card size="small" title="排除灰度" extra={<Typography.Text type="secondary">优先返回稳定版本</Typography.Text>}>
          <RouteConditionEditor issue={issue} valueEditor={conditionValueEditor} value={draft.excluded} descriptor={state.descriptor} disabled={disabled} emptyLabel="不排除任何主体" onChange={excluded => edit({ ...draft, excluded })} />
        </Card>
        {draft.rules.map((rule, index) => <Card key={rule.key} size="small" title={`规则 ${index + 1}`} extra={<Space>
          <Button size="small" {...moveRule(index, -1)}>上移</Button>
          <Button size="small" disabled={disabled} onClick={() => edit({ ...draft, rules: draft.rules.filter((_, i) => i !== index) })}>删除规则</Button>
        </Space>}>
          <RouteConditionEditor issue={issue} valueEditor={conditionValueEditor} value={rule.condition} descriptor={state.descriptor} disabled={disabled} onChange={condition => edit({ ...draft, rules: draft.rules.map((item, i) => i === index ? { ...item, condition } : item) })} />
          <div style={{ marginTop: 16 }}>
            {rule.candidates.map((_, candidateIndex) => <Space key={candidateIndex} wrap style={{ display: 'flex', marginBottom: 8 }}>
              {candidateFields(rule, index, candidateIndex)}
              <Button size="small" disabled={disabled} onClick={() => edit({ ...draft, rules: draft.rules.map((item, i) => i === index ? { ...item, candidates: item.candidates.filter((_, j) => j !== candidateIndex) } : item) })}>移除版本</Button>
            </Space>)}
            <Space wrap><Button size="small" disabled={disabled || rule.candidates.length >= 16} onClick={() => edit({ ...draft, rules: draft.rules.map((item, i) => i === index ? { ...item, candidates: [...item.candidates, { reference: candidate ?? {origin:'NATIVE',version:'',preparation:null}, basisPoints: 0 }] } : item) })}>添加候选版本</Button>
              <Typography.Text type="secondary">本规则剩余 {rule.candidates.every(c => Number.isInteger(c.basisPoints) && c.basisPoints >= 0)
                ? Math.max(0, 10000 - rule.candidates.reduce((sum, c) => sum + c.basisPoints, 0)) / 100 : '—'}% 使用稳定版本</Typography.Text></Space>
          </div>
        </Card>)}
        {permissions.write && <Button disabled={busy || draft.rules.length >= 32} onClick={() => {
          let suffix = 1; while (draft.rules.some(rule => rule.key === `rule-${suffix}`)) suffix++;
          edit({ ...draft, rules: [...draft.rules, { key: `rule-${suffix}`, condition: null, candidates: [{ reference: candidate ?? {origin:'NATIVE',version:'',preparation:null}, basisPoints: 1000 }] }] });
        }}>添加灰度规则</Button>}
        <Card size="small" title="健康观测">
          <Space wrap><Button disabled={disabled} onClick={()=>edit({...draft,health:draft.health?null:{windowSeconds:300,minimumSamples:'10',maximumFailureBasisPoints:1000,automaticRollback:false}})}>{draft.health?'关闭健康观测':'配置健康观测'}</Button>
            {draft.health&&<><label>观察秒数<InputNumber {...field('观察秒数')} min={1} max={86400} disabled={disabled}
              {...numberInput(draft.health.windowSeconds, value => edit({ ...draft, health: { ...draft.health!, windowSeconds: value } }))} />
              {feedback('观察秒数')}</label>
            <label>最少样本<Input {...field('最少样本')} value={draft.health.minimumSamples} disabled={disabled} onChange={e=>edit({...draft,health:{...draft.health!,minimumSamples:e.target.value}})}/>{feedback('最少样本')}</label>
            <label>失败比例（万分比）<InputNumber {...field('失败阈值')} min={0} max={10000} disabled={disabled}
              {...numberInput(draft.health.maximumFailureBasisPoints, value => edit({ ...draft, health: { ...draft.health!, maximumFailureBasisPoints: value } }))} />
              {feedback('失败阈值')}</label>
            <Button disabled={disabled} onClick={()=>edit({...draft,health:{...draft.health!,automaticRollback:!draft.health!.automaticRollback}})}>{draft.health.automaticRollback?'超限撤回候选':'超限暂停'}</Button></>}
            {policy?.active?.policy?.health&&<Button disabled={busy || dirty} onClick={event => void observe(event.currentTarget)}>查看当前观测</Button>}
          </Space>{observation&&<Typography.Paragraph>样本 {observation.sampleCount} · 失败 {observation.failureCount} · {outcomes[observation.outcome]}</Typography.Paragraph>}
        </Card>
        <label>变更说明<Input.TextArea {...field('变更说明')} value={reason} maxLength={500} disabled={busy} rows={2} onChange={event => { clearError(); setReason(event.target.value); }} placeholder="记录本次调整的目的" />{feedback('变更说明')}</label>
        <Space wrap>
          {permissions.write && <Button type="primary" disabled={busy || (!dirty && hasSavedPolicy)} loading={busy} onClick={event => void mutate('save', undefined, event.currentTarget)}>保存草稿</Button>}
          {permissions.write&&candidate&&<ActionPopconfirm title="服务器将当前完整受众冻结为新草稿，未来新增主体不会自动纳入。" onConfirm={()=>fullAudience()}><Button disabled={busy}>保存当前全量受众草稿</Button></ActionPopconfirm>}
          {permissions.activate && <ActionPopconfirm title="激活已保存规则，影响后续新请求？" onConfirm={() => mutate('activate')} disabled={!canActivate}>
            <Button ref={activateButton} disabled={!canActivate}>激活已保存规则</Button>
          </ActionPopconfirm>}
          {permissions.pause && <ActionPopconfirm title="暂停候选，新请求使用稳定版本；无稳定基线的请求将不可执行。" onConfirm={() => mutate('pause')} disabled={busy || !policy?.activeRevision || policy.paused}>
            <Button disabled={busy || !policy?.activeRevision || policy.paused}>暂停灰度</Button>
          </ActionPopconfirm>}
          <Button ref={historyButton} disabled={busy || !policy} onClick={event => void loadHistory(1, event.currentTarget)}>策略修订</Button>
        </Space>
        {historyOpen && <Card size="small" title="策略修订历史">
          <ResponsiveTable<RouteRevision>
            recordLayout={{ title: 'revision', showTitleLabel: true, fields: ['live', 'changedAt'] }}
            rowKey="revision" size="small" pagination={false} scroll={{ x: 'max-content' }} dataSource={history} columns={[
            { title: '修订', dataIndex: 'revision' },
            { title: '稳定版本', key: 'live', render: (_, row) => row.action === 'NATIVE_CURRENT' ? '本地发布版本' : row.policy?.stableVersion?.version ?? '无稳定基线' },
            { title: '说明', dataIndex: 'reason', render: (_, row) => row.action === 'NATIVE_CURRENT'
              ? row.executionReference?.replace(/^metadata-application:/, '正式应用记录 ') ?? '切换至本地发布版本' : row.reason },
            { title: '时间', dataIndex: 'changedAt', render: formatDateTime },
            { title: '操作', key: 'actions', render: (_, row) => permissions.rollback && row.policy && row.revision !== policy?.currentRevision ? <ActionPopconfirm returnFocusTo={() => historyButton.current} title={`用修订 ${row.revision} 创建并激活新的策略？`} onConfirm={() => mutate('rollback', row.revision)}>
              <Button type="link" disabled={busy || dirty}>回滚至此规则</Button></ActionPopconfirm> : null }
          ]} />
          <ConsolePagination loading={busy} size="small" current={historyPage} total={historyTotal} pageSize={10} showSizeChanger={false} onChange={page => void loadHistory(page)} disabled={busy} />
        </Card>}
      </Space>
    }]} />
    <Card size="small" title="版本命中解释">
      <Space wrap><Radio.Group value={mode} disabled={busy} onChange={event => { clearError(); setMode(event.target.value as 'FOLLOW' | 'FIXED'); setDecision(undefined); }}>
        <Radio.Button value="FOLLOW">跟随发布策略</Radio.Button><Radio.Button value="FIXED" disabled={!state.descriptor.fixedSupported}>指定版本</Radio.Button>
      </Radio.Group>
        {mode === 'FIXED' && <div><Input {...field('指定版本引用')} value={fixed} disabled={busy} style={{ width: 240 }} onChange={event => { clearError(); setFixed(event.target.value); setDecision(undefined); }} placeholder="原生版本 ID" />{feedback('指定版本引用')}</div>}
        <Button disabled={busy || (mode === 'FIXED' && !fixed.trim())} onClick={event => void explain(event.currentTarget)}>解释当前上下文</Button>
      </Space>
      <Typography.Paragraph type="secondary" style={{ marginTop: 12 }}>使用当前应用、租户与身份的已保存规则进行解释，不创建执行任务。</Typography.Paragraph>
      {decision ? <Descriptions size="small" column={{ xs: 1, sm: 2 }} items={[
        { key: 'version', label: '实际命中版本', children: decision.version.reference.version },
        { key: 'mode', label: '选择方式', children: decision.mode === 'FIXED' ? '指定版本' : '跟随发布策略' },
        { key: 'reason', label: '命中原因', children: reasons[decision.reason] ?? decision.reason },
        { key: 'rule', label: '规则', children: decision.ruleKey ?? '—' },
        { key: 'revision', label: '策略修订', children: decision.policyRevision ?? '—' },
        { key: 'content', label: '内容修订', children: decision.version.contentRevision }
      ]} /> : <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="解释后查看实际命中版本与原因" />}
    </Card>
  </Space>;
}

// Keep typed values until validation. InputNumber otherwise clamps on blur before save.
function numberInput(value: number, update: (value: number) => void) {
  return {
    value: Number.isFinite(value) ? value : null,
    changeOnBlur: false,
    onInput: (raw: string) => update(/^-?(?:\d+\.?\d*|\.\d+)$/.test(raw) ? Number(raw) : Number.NaN),
    onStep: (step: number) => update(step)
  };
}

function message(failure: unknown) { return failure instanceof Error ? failure.message : '发布规则操作失败，请重试'; }
