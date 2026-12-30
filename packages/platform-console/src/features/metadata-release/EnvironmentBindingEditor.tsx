import { CopyableText } from '../../shared/design/CopyableText';
import { focusDrawerResult } from '../../shared/utils/overlayFocus';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { Alert, Button, Card, Descriptions, Form, Select, Space, Tag, Typography } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';

import {
  installRelease,
  listEnvironmentBindings,
  preflightInstallation,
  saveEnvironmentBinding
} from '../../shared/api/metadataReleaseApi';
import type {
  EnvironmentBindingInput,
  EnvironmentBindingView,
  EnvironmentDependencyView,
  InstallationView,
  InstallationState,
  PreflightView
} from '../../shared/api/metadataReleaseApi';
import { usePermission } from '../permissions/usePermission';
import { useReleaseScopes } from './useReleaseScopes';
import { TypedEnvironmentBindingPicker } from './TypedEnvironmentBindingPicker';
import { environmentBindingLabel } from '../../shared/api/metadataBindingContract';
import { EnvironmentDependencySetup } from './EnvironmentDependencySetup';
import { requirementNames } from './environmentRequirementLabel';
import './metadataReleaseInstallation.css';

export type EnvironmentBindingEditorProps = {
  installationId: string;
  installation?: InstallationView;
  installTaskFailed?: boolean;
  installationStarted?: boolean;
  requirements?: EnvironmentDependencyView[];
  onInstallationVariant?: (installationId: string) => void;
  onInstallSubmitted?: () => void;
  onPreflight?: (plan?: PreflightView) => void;
};

export function EnvironmentBindingEditor({ installationId, installation, installTaskFailed = false, installationStarted = false, requirements, onInstallationVariant, onInstallSubmitted, onPreflight }: EnvironmentBindingEditorProps) {
  const saveBindingLock = useSubmissionLock();
  const [form] = Form.useForm<EnvironmentBindingInput>();
  const [preflight, setPreflight] = useState<PreflightView>();
  const [bindings, setBindings] = useState<EnvironmentBindingView[]>([]);
  const [bindingsLoaded, setBindingsLoaded] = useState(false);
  const [bindingReadError, setBindingReadError] = useState<string>();
  const reads = useRequestEpoch();
  const [editing, setEditing] = useState(false);
  const [bindingChanged, setBindingChanged] = useState(false);
  const [targetUnavailable, setTargetUnavailable] = useState(false);
  const [state, setState] = useState<InstallationState>('RECEIVED');
  const [running, setRunning] = useState<'preflight' | 'binding' | 'install'>();
  const [error, setError] = useState<string>();
  const requestSeq = useRef(0);
  const editButton = useRef<HTMLButtonElement>(null);
  const checkButton = useRef<HTMLButtonElement>(null);
  const installButton = useRef<HTMLButtonElement>(null);
  const [focus, setFocus] = useState<{ target: 'edit' | 'check' | 'install' | 'logicalKey' | 'value'; trigger?: HTMLElement }>();
  const scopes = useReleaseScopes();
  const canInstallPermission = usePermission(['metadata-release:installation:install']) && scopes.installations;
  const canReadBindings = usePermission(['metadata-release:binding:read']) && scopes.bindings;
  const canBind = usePermission(['metadata-release:binding:write']) && scopes.bindings;
  const finishPreparation = useCallback(() => setRunning(undefined), []);
  const selectedLogicalKey = Form.useWatch('logicalKey', form);
  const effectiveRequirements = requirements ?? bindings.map((binding) => ({ logicalKey: binding.logicalKey, kind: binding.value.kind }));
  const dependencyName = requirementNames(effectiveRequirements);
  const selectedKind = effectiveRequirements.find((item) => item.logicalKey === selectedLogicalKey)?.kind;
  const needsBindings = requirements === undefined || requirements.length > 0;

  useEffect(() => {
    if (!focus || running || saveBindingLock.pending) return;
    if (focus.target === 'logicalKey' || focus.target === 'value') {
      if (editing && focus.target === 'value' && !selectedKind) return;
      if (editing && (document.activeElement === document.body || document.activeElement === focus.trigger)) {
        form.focusField(focus.target);
      }
    } else {
      const check = checkButton.current;
      const target = focus.target === 'install' ? installButton.current
        : focus.target === 'check' && check && !check.disabled ? check : editButton.current;
      focusDrawerResult(target, focus.trigger);
    }
    setFocus(undefined);
  }, [editing, focus, form, running, saveBindingLock.pending, selectedKind]);

  function checked(result: PreflightView) {
    setFocus({ target: result.state === 'READY_TO_INSTALL' ? 'install' : 'check', trigger: checkButton.current ?? undefined });
    setPreflight(result);
    setState(result.state);
    setBindingChanged(false);
    onPreflight?.(result);
  }

  async function runPreflight() {
    if (!canInstallPermission || running || editing) return;
    const seq = ++requestSeq.current;
    setRunning('preflight');
    setError(undefined);
    setState('PREFLIGHTING');
    try {
      const result = await preflightInstallation(installationId);
      if (requestSeq.current !== seq) return;
      checked(result);
    } catch (caught) {
      if (requestSeq.current !== seq) return;
      setState('FAILED');
      setError(messageOf(caught, '预检失败'));
      setFocus({ target: 'check' });
    } finally {
      if (requestSeq.current === seq) setRunning(undefined);
    }
  }

  // A preflight reads the persisted plan independently of the editable binding list.
  const readBindings = useCallback(async (trigger?: HTMLElement) => {
    const current = reads.begin('bindings');
    setBindingReadError(undefined);
    try {
      const items = await listEnvironmentBindings(installationId);
      if (!current()) return;
      setBindings(items);
      setBindingsLoaded(true);
      if (trigger) setFocus({ target: canBind ? 'edit' : 'check', trigger });
    } catch (caught) {
      if (current()) setBindingReadError(messageOf(caught, '环境绑定加载失败'));
    }
  }, [canBind, installationId, reads]);

  useEffect(() => {
    requestSeq.current += 1;
    setFocus(undefined);
    setPreflight(undefined);
    setBindings([]);
    setBindingsLoaded(false);
    setBindingChanged(false);
    setEditing(false);
    setRunning(undefined);
    setState(installation?.state ?? 'RECEIVED');
    setError(undefined);
    setBindingReadError(undefined);
    if (canReadBindings && needsBindings) void readBindings();
    return () => {
      requestSeq.current += 1;
      reads.invalidate('bindings');
    };
  }, [canReadBindings, canInstallPermission, installation?.state, installationId, needsBindings, readBindings, reads]);

  function saveBinding(trigger: HTMLElement) {
    if (!canBind || !canReadBindings || !bindingsLoaded || !editing || running || targetUnavailable) return;
    const sequence = requestSeq.current;
    return saveBindingLock.run(async () => {
      if (sequence !== requestSeq.current) return;
      const values = await form.validateFields().catch(() => undefined);
      if (sequence !== requestSeq.current) return;
      if (!values) {
        setFocus({ target: form.getFieldError('logicalKey').length ? 'logicalKey' : 'value', trigger });
        return;
      }
      setRunning('binding');
      setError(undefined);
      try {
        const current = bindings.find((item) => item.logicalKey === values.logicalKey);
        const updated = await saveEnvironmentBinding(installationId, {
          ...values,
          expectedRevision: current?.revision ?? '0'
        });
        if (sequence !== requestSeq.current) return;
        if (updated.installationId !== installationId) {
          if (!updated.newVariant) throw new Error('环境绑定返回了其他安装记录，请刷新发布列表。');
          if (!onInstallationVariant) {
            throw new Error(`已创建新的安装记录 ${updated.installationId}，请返回发布列表继续配置。`);
          }
          onInstallationVariant(updated.installationId);
          return;
        }
        setBindings((items) => [
          ...items.filter((item) => item.logicalKey !== updated.logicalKey),
          updated
        ].sort((left, right) => left.logicalKey.localeCompare(right.logicalKey)));
        setEditing(false);
        setFocus({ target: 'check', trigger });
        setBindingChanged(true);
        setPreflight(undefined);
        setState('RECEIVED');
        onPreflight?.();
      } catch (caught) {
        if (sequence === requestSeq.current) setError(messageOf(caught, '环境绑定保存失败'));
      } finally {
        if (sequence === requestSeq.current) setRunning(undefined);
      }
    });
  }

  async function install() {
    if (!canInstall || !preflight || running) return;
    const sequence = ++requestSeq.current;
    setRunning('install');
    setError(undefined);
    try {
      await installRelease(installationId, preflight.planRevision);
      if (sequence !== requestSeq.current) return;
      setState('INSTALLING');
      onInstallSubmitted?.();
    } catch (caught) {
      if (sequence !== requestSeq.current) return;
      setError(messageOf(caught, '安装任务提交失败'));
      setFocus({ target: 'install' });
    } finally {
      if (sequence === requestSeq.current) setRunning(undefined);
    }
  }

  const canInstall = canInstallPermission && state === 'READY_TO_INSTALL'
    && Boolean(preflight) && !bindingChanged && !installTaskFailed && !installationStarted && !editing;
  const guided = requirements !== undefined && requirements.every((item) => item.kind === 'EXCHANGE_DATA_SOURCE');
  const locked = state === 'INSTALLING' || state === 'READY' || installTaskFailed || installationStarted;
  const needsRecheck = state === 'READY_TO_INSTALL' && !preflight && !locked && !editing && canInstallPermission;
  const guidance = editing ? '请先保存或取消本次绑定修改。'
    : needsRecheck ? '请重新检查依赖后再安装。'
    : canInstall ? '准备完成，安装后再配置生效范围。' : '先完成检查，再开始安装。';
  const status = installTaskFailed ? '安装失败' : installationStarted && state === 'READY_TO_INSTALL' ? '安装中'
    : editing ? '正在修改绑定' : needsRecheck ? '待重新检查' : stateLabel(state);
  const bindingControls = <>
    {editing && canBind && canReadBindings && <Form name={`binding-${installationId}`} disabled={saveBindingLock.pending} form={form} layout="vertical">
      <Form.Item name="logicalKey" label="待绑定依赖" rules={[{ required: true, message: '请选择待绑定依赖' }]}>
        <Select showSearch options={effectiveRequirements.map(({ logicalKey }) => ({
          value: logicalKey, title: logicalKey, label: dependencyName(logicalKey)
        }))}
          filterOption={(input, option) => [option?.value, option?.label].some(text => text?.toLowerCase().includes(input.trim().toLowerCase()))}
          placeholder="选择安装包要求的依赖" onChange={key => form.setFieldValue('value', bindings.find(item => item.logicalKey === key)?.value)} />
      </Form.Item>
      {selectedLogicalKey && selectedKind && <Form.Item name="value" label="目标资源" rules={[{ required: true, message: '请选择符合要求的目标资源' }]}>
        <TypedEnvironmentBindingPicker key={`${installationId}:${selectedLogicalKey}`} installationId={installationId}
          logicalKey={selectedLogicalKey} kind={selectedKind} onUnavailableChange={setTargetUnavailable} disabled={saveBindingLock.pending} />
      </Form.Item>}
      {!requirements && <Alert type="warning" showIcon message="依赖目录尚未加载，请刷新安装记录后继续。" />}
    </Form>}
    {canBind && !canReadBindings && <Alert type="warning" showIcon message="缺少环境绑定读取权限，无法选择目标资源。" />}
    <Space wrap>
      {canBind && !editing && <Button ref={editButton} disabled={Boolean(running) || !canReadBindings || !bindingsLoaded} onClick={(event) => {
        form.resetFields();
        const missing = effectiveRequirements.filter(item => !bindings.some(binding => binding.logicalKey === item.logicalKey));
        const next = bindings.length && missing.length === 1 ? missing[0] : undefined;
        const current = !missing.length && bindings.length === 1 ? bindings[0] : undefined;
        if (next) form.setFieldValue('logicalKey', next.logicalKey);
        if (current) {
          form.setFieldValue('logicalKey', current.logicalKey);
          form.setFieldValue('value', current.value);
        }
        setEditing(true);
        setFocus({ target: current ? 'value' : 'logicalKey', trigger: event.currentTarget });
      }}>修改环境绑定</Button>}
      {editing && canBind && canReadBindings && <Button type="primary" disabled={targetUnavailable || Boolean(running)} loading={saveBindingLock.pending} onClick={(event) => void saveBinding(event.currentTarget)}>保存绑定修订</Button>}
      {editing && <Button aria-label="取消" disabled={saveBindingLock.pending} onClick={(event) => {
        setEditing(false);
        setError(undefined);
        setFocus({ target: 'edit', trigger: event.currentTarget });
      }}>取消</Button>}
    </Space>
  </>;

  return (
    <Card
      className="metadata-installation-card"
      title={locked ? '环境配置' : '检查环境依赖'}
      extra={<Tag color={installTaskFailed ? 'red' : stateColor(state)}>{status}</Tag>}
    >
      <div className="metadata-installation-stack">
        {bindingReadError && <Alert type="error" showIcon message={bindingReadError}
          action={<Button size="small" disabled={Boolean(running)} onClick={event => void readBindings(event.currentTarget)}>重新读取绑定</Button>} />}
        {error && <Alert type="error" showIcon message={error} />}
        {bindingChanged && !guided && !editing && <Alert type="warning" showIcon message="环境绑定已变更，请重新预检" />}
        {state === 'BINDING_REQUIRED' && !guided && <Alert type="warning" showIcon message="需要配置环境依赖" />}
        {canInstall && !running && <Alert type="success" showIcon message="检查通过，可以安装"
          description="依赖和版本兼容性检查已通过，点击“开始安装”继续。" />}
        {state === 'INSTALLING' && !installTaskFailed && <Alert type="info" showIcon message="安装任务已提交；安装完成后仍不会自动激活" />}
        {state === 'READY' && <Alert type="success" showIcon message="安装已就绪；当前版本尚未自动扩大生效范围" />}
        {guided && requirements !== undefined && !locked && <EnvironmentDependencySetup checkButtonRef={checkButton}
          installationId={installationId} requirements={requirements} bindings={bindings} bindingsLoaded={bindingsLoaded}
          disabled={Boolean(running) || editing} checked={canInstall}
          onPreparing={() => {
            requestSeq.current += 1;
            reads.invalidate('bindings');
            setRunning('binding');
            setFocus({ target: 'check' });
            setError(undefined);
            setPreflight(undefined);
            setBindingChanged(true);
          }}
          onBindingsChanged={(items) => { setBindings(items); setBindingsLoaded(true); setBindingReadError(undefined); }}
          onChecked={checked}
          onFinished={finishPreparation} onInstallationVariant={onInstallationVariant}
        />}
        {installation && !guided && (
          <Descriptions size="small" column={{ xs: 1, sm: 2 }} bordered>
            <Descriptions.Item label="发布包 ID">{installation.bundleId}</Descriptions.Item>
            <Descriptions.Item label="持久化计划修订">{preflight?.planRevision ?? installation.planRevision}</Descriptions.Item>
          </Descriptions>
        )}
        {installation && !guided && <details>
          <summary>技术信息：内容摘要</summary>
          <CopyableText code label="内容摘要" value={installation.contentDigest} />
        </details>}
        {preflight && !guided && (
          <Descriptions size="small" column={1} bordered>
            <Descriptions.Item label="计划修订">{preflight.planRevision}</Descriptions.Item>
            <Descriptions.Item label="计划摘要"><CopyableText code label="计划摘要" value={preflight.planDigest} /></Descriptions.Item>
            <Descriptions.Item label="问题数">{preflight.validationReport.issues.length}</Descriptions.Item>
          </Descriptions>
        )}
        {Object.entries(groupIssues(preflight?.validationReport.issues ?? [])).map(([resourceKey, issues]) => (
          <Card key={resourceKey} size="small" title={`待处理依赖 · ${dependencyName(resourceKey)}`}>
            <Space direction="vertical">
              {issues.map((issue) => <Typography.Text key={`${issue.code}:${issue.fieldPath}`}>
                {issueDescription(issue.code)}
                <details><summary>查看检查详情</summary>{resourceKey} · {issue.code} · {issue.fieldPath}</details>
              </Typography.Text>)}
            </Space>
          </Card>
        ))}
        {!guided && bindings.map((binding) => (
          <Descriptions key={binding.logicalKey} size="small" column={{ xs: 1, sm: 1, md: 2 }} title={`当前绑定 · ${dependencyName(binding.logicalKey)}`} bordered>
            <Descriptions.Item label="修订">{binding.revision}</Descriptions.Item>
            <Descriptions.Item label="目标版本">{binding.value.kind === 'CODE_EXECUTOR' ? binding.value.code : environmentBindingLabel(binding.value)}</Descriptions.Item>
            <Descriptions.Item label="配置修订">{dependencyName(binding.logicalKey) === binding.logicalKey
              ? binding.targetConfigRevision
              : <details><summary>查看绑定详情</summary>
                <div>依赖标识 <CopyableText code label="依赖标识" value={binding.logicalKey} /></div>
                <div>配置修订 <CopyableText code label="配置修订" value={binding.targetConfigRevision} /></div>
              </details>}</Descriptions.Item>
            <Descriptions.Item label="安装变体">{binding.newVariant ? '新变体' : '原安装'}</Descriptions.Item>
          </Descriptions>
        ))}
        {!guided && bindingControls}
        {!locked && <div className="metadata-installation-actions">
          <Typography.Text type="secondary">{guidance}</Typography.Text>
          <Space wrap>
            {canInstallPermission && !guided && <Button ref={checkButton} disabled={editing || Boolean(running)} loading={running === 'preflight'} onClick={() => void runPreflight()}>重新预检</Button>}
            {canInstallPermission && <Button ref={installButton} type={canInstall ? 'primary' : 'default'} loading={running === 'install'} disabled={!canInstall || Boolean(running)} onClick={() => void install()}>开始安装</Button>}
          </Space>
        </div>}
        {guided && needsBindings && canBind && <details className="metadata-installation-details metadata-installation-details-inset">
          <summary>高级设置</summary>
          <div className="metadata-installation-detail-body metadata-installation-stack">
            <Typography.Text type="secondary">手动选择目标版本与固定配置。已开始安装的记录更换绑定时，将创建新的安装记录。</Typography.Text>
            {bindings.map((binding) => <Descriptions key={binding.logicalKey} size="small" column={{ xs: 1, sm: 2 }} title={binding.logicalKey}>
              <Descriptions.Item label="目标版本">{environmentBindingLabel(binding.value)}</Descriptions.Item>
              <Descriptions.Item label="配置修订">{binding.targetConfigRevision}</Descriptions.Item>
            </Descriptions>)}
            {bindingControls}
          </div>
        </details>}
      </div>
    </Card>
  );
}

function issueDescription(code: string) {
  const messages: Record<string, string> = {
    BINDING_REQUIRED: '此依赖尚未绑定，请选择目标资源并保存绑定修订。',
    METADATA_RELEASE_BINDING_REQUIRED: '此依赖尚未绑定，请选择目标资源并保存绑定修订。',
    RELEASE_TARGET_BINDING_CHANGED: '目标资源的权限或配置已变化，请刷新候选后重新绑定并预检。',
    AGENT_RELEASE_TARGET_INVALID: 'Agent 版本未通过目标检查。请确认绑定的是部署模型，并核对目标定义和引用版本。',
    AI_PROMPT_TARGET_INVALID: '提示词版本未通过目标检查。请确认绑定的是部署模型，并核对输出额度和所需权限。',
    RELEASE_TARGET_MODEL_UNAVAILABLE: '目标模型不可用。请核对模型权限、输入类型和额度，重新选择可用模型。',
    RELEASE_TARGET_SIGNING_CHANGED: '签署资源已修改，请重新选择并保存绑定修订后再预检。',
    RELEASE_TARGET_SIGNING_UNAVAILABLE: '签署资源已停用、授权已失效或不再满足要求，请重新绑定后再预检。',
    RELEASE_TARGET_MODEL_CHANGED: '目标模型配置已变化，请重新选择模型并保存绑定修订后再预检。',
    SANDBOX_ROUTE_BINDING_UNAVAILABLE: '沙箱执行路由或关联模板已变化，请重新选择路由并保存绑定修订。',
    DATA_SOURCE_CONFIG_REVISION_DRIFT: '数据源的固定配置与目标服务当前配置不一致，请确认目标连接配置后重新固定配置。',
    DATA_SOURCE_CONFIG_REVISION_INVALID: '已绑定的数据源配置未通过完整性校验，请重新固定目标配置后检查。',
    EXCHANGE_QUERY_LOGICAL_DATA_SOURCE_MISMATCH: '目标数据源编码与发布包要求不一致，请检查绑定。',
    EXCHANGE_QUERY_OUTPUT_SCHEMA_MISMATCH: '目标数据库的查询结果字段不兼容，请检查表结构和查询配置。',
    EXCHANGE_QUERY_CODE_QUERY_MISMATCH: '目标环境已有同名代码 Query，但定义或数据源版本与发布包不一致。请核对目标代码版本和数据源绑定；系统不会自动覆盖。',
    EXCHANGE_QUERY_CODE_QUERY_NOT_PUBLISHED: '目标环境的同名代码 Query 没有可复用的已发布版本，请检查其本地发布状态。',
    EXCHANGE_QUERY_CODE_QUERY_OWNERSHIP_CONFLICT: '同名 Query 已由本地配置或待处理草稿占用，请先处理命名冲突；本次安装不会接管或覆盖。',
    EXCHANGE_QUERY_CONFIG_REVISION_UNAVAILABLE: '目标连接配置不可用，请检查数据源配置。',
    EXCHANGE_QUERY_CONFIG_REVISION_MISMATCH: '目标连接配置与所选版本不匹配，请更新绑定。'
  };
  return messages[code] ?? '此依赖未通过检查，请查看详情并修正目标配置。';
}

function stateLabel(state: InstallationState) {
  return ({
    RECEIVED: '已接收', PREFLIGHTING: '预检中', BINDING_REQUIRED: '需要环境绑定',
    READY_TO_INSTALL: '可安装', INSTALLING: '安装中', READY: '安装就绪',
    CHECK_REQUIRED: '等待目标校验', APPROVAL_REQUIRED: '等待独立审核', PREVIEW_REQUIRED: '等待目标预览',
    BLOCKED: '已阻断', FAILED: '失败'
  } satisfies Record<InstallationState, string>)[state];
}

function stateColor(state: InstallationState) {
  if (state === 'READY') return 'green';
  if (state === 'READY_TO_INSTALL') return 'blue';
  if (state === 'FAILED' || state === 'BLOCKED') return 'red';
  if (state === 'BINDING_REQUIRED') return 'orange';
  return 'default';
}

function messageOf(value: unknown, fallback: string) {
  return value instanceof Error ? value.message : fallback;
}

function groupIssues(issues: PreflightView['validationReport']['issues']) {
  return issues.reduce<Record<string, typeof issues>>((groups, issue) => {
    (groups[issue.resourceKey] ??= []).push(issue);
    return groups;
  }, {});
}
