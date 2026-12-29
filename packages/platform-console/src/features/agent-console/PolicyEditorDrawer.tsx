import { Alert, Button, Form, Input, InputNumber, Select, Switch } from 'antd';
import { type ReactNode, useEffect, useRef, useState } from 'react';

import { focusDrawerResult } from '../../shared/utils/overlayFocus';
import { validateForm } from '../../shared/utils/formValidation';
import type {
  AgentCapability,
  AgentDefinitionDetail,
  AgentDefinitionSummary,
  AgentPolicyScope,
  PutAgentPolicyRequest
} from '../../entities/agent/types';
import { putAgentPolicy } from '../../shared/api/agentApi';
import { normalizeTextBudget } from '../../entities/agent/budget';
import { parseBudgetInput, positiveIntegerBudgetRule, textBudgetFields, textBudgetRule } from './agentBudgetFormRules';
import { approvalModeLabels, enumOptions, riskLabels } from './agentEnumLabels';
import { CreateWizardShell } from './CreateWizardShell';

export type PolicyFormValues = PutAgentPolicyRequest & {
  targetScope: AgentPolicyScope;
  scopeRefId?: string;
  definitionId?: string;
};

export type PolicyEditorDrawerProps = {
  open: boolean;
  mode: 'create' | 'edit';
  initialValues: PolicyFormValues;
  definitions: AgentDefinitionSummary[];
  capabilities: AgentCapability[];
  referencesFooter?: ReactNode;
  loadDefinitionDetail: (definitionId: string, signal?: AbortSignal) => Promise<AgentDefinitionDetail>;
  onClose: () => void;
  onSaved: () => Promise<void>;
};

const STEPS = ['作用范围', '限额'];
const policyScopeLabels: Record<AgentPolicyScope, string> = {
  APP: '应用',
  TENANT: '租户',
  AGENT_RELEASE: 'Agent Release',
  CAPABILITY: '能力版本'
};

export function PolicyEditorDrawer({
  open,
  mode,
  initialValues,
  definitions,
  capabilities,
  referencesFooter,
  loadDefinitionDetail,
  onClose,
  onSaved
}: PolicyEditorDrawerProps) {
  const [form] = Form.useForm<PolicyFormValues>();
  const [current, setCurrent] = useState(0);
  const [error, setError] = useState<string>();
  const [submitting, setSubmitting] = useState(false);
  const [releases, setReleases] = useState<{
    definitionId: string;
    options: Array<{ value: string; label: string }>;
    error?: string;
  }>();
  const releaseField = useRef<HTMLDivElement>(null);
  const focusAfterRetry = useRef(false);
  const [attempt, setAttempt] = useState(0);
  const definitionId = Form.useWatch('definitionId', form) as string | undefined;
  const targetScope = Form.useWatch('targetScope', form) as AgentPolicyScope | undefined;
  const creating = mode === 'create';
  const selectedAgent = open && creating && targetScope === 'AGENT_RELEASE' ? definitionId : undefined;
  const currentReleases = selectedAgent && releases?.definitionId === selectedAgent ? releases : undefined;
  const waitingForTarget = Boolean(selectedAgent && !currentReleases?.options.length);

  useEffect(() => {
    if (!open) {
      return;
    }
    setError(undefined);
    setCurrent(0);
    focusAfterRetry.current = false;
    form.resetFields();
    form.setFieldsValue(initialValues);
  }, [form, initialValues, open]);

  useEffect(() => {
    setReleases(undefined);
    if (!selectedAgent) return;
    const controller = new AbortController();
    const { signal } = controller;
    loadDefinitionDetail(selectedAgent, signal).then((detail) => {
      if (signal.aborted) return;
      const options = detail.releases.map(release => ({
        value: release.releaseId, label: `${release.releaseId} / #${release.releaseNo}`
      }));
      setReleases({ definitionId: selectedAgent, options });
    }).catch((caught) => {
      if (!signal.aborted) setReleases({
        definitionId: selectedAgent, options: [],
        error: caught instanceof Error ? caught.message : '读取发布版本失败'
      });
    });
    return () => controller.abort();
  }, [selectedAgent, loadDefinitionDetail, attempt]);

  useEffect(() => {
    if (!focusAfterRetry.current || !currentReleases) return;
    focusAfterRetry.current = false;
    const control = currentReleases.options.length ? '[role="combobox"]' : 'button';
    focusDrawerResult(releaseField.current?.querySelector<HTMLElement>(control) ?? null);
  }, [currentReleases]);

  function resetTarget() {
    focusAfterRetry.current = false;
    setError(undefined);
    form.setFieldValue('scopeRefId', undefined);
  }

  async function handleNext() {
    setError(undefined);
    if (current === 0) {
      const values = form.getFieldsValue(true);
      if (creating && (values.targetScope === 'AGENT_RELEASE' || values.targetScope === 'CAPABILITY')) {
        const isRelease = values.targetScope === 'AGENT_RELEASE';
        const valid = isRelease
          ? currentReleases?.options.some(option => option.value === values.scopeRefId)
          : capabilities.some(item => item.capabilityVersionId === values.scopeRefId);
        if (!valid) {
          setError('请选择策略目标');
          form.scrollToField(isRelease && !values.definitionId ? 'definitionId' : 'scopeRefId', { focus: true });
          return;
        }
      }
      setCurrent(1);
      return;
    }
    if (!await validateForm(form)) return;
    const values = form.getFieldsValue(true);
    const scopeRefId = values.targetScope === 'APP' || values.targetScope === 'TENANT'
      ? undefined
      : values.scopeRefId;
    setSubmitting(true);
    try {
      await putAgentPolicy(values.targetScope, scopeRefId, {
        executionEnabled: values.executionEnabled,
        maxModelTurns: values.maxModelTurns,
        maxToolCalls: values.maxToolCalls,
        maxWriteActions: values.maxWriteActions,
        maxWallClockMillis: values.maxWallClockMillis,
        maxInputTokens: values.maxInputTokens,
        maxOutputTokens: values.maxOutputTokens,
        maxOutputBytes: values.maxOutputBytes,
        minimumRiskLevel: values.minimumRiskLevel,
        minimumApprovalMode: values.minimumApprovalMode,
        expectedVersion: values.expectedVersion || '0'
      });
      await onSaved();
      onClose();
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : '策略保存失败');
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <CreateWizardShell
      title={creating ? '新建 Agent 策略' : '编辑 Agent 策略'}
      open={open}
      steps={STEPS}
      current={current}
      submitting={submitting}
      nextDisabled={current === 0 && waitingForTarget}
      error={error}
      onClose={onClose}
      onBack={current > 0 ? () => setCurrent(0) : undefined}
      onNext={() => void handleNext()}
    >
      <Alert
        type="info"
        showIcon
        style={{ marginBottom: 16 }}
        message={creating
          ? '新建策略使用 expectedVersion=0；TENANT/APP 不带目标，AGENT_RELEASE/CAPABILITY 从列表选择。'
          : '保存时校验当前版本并立即发布新策略、退役旧版；执行限制立即生效。'}
      />
      <Form scrollToFirstError={{ focus: true }} form={form} layout="vertical">
        <div style={{ display: current === 0 ? 'block' : 'none' }}>
          <Form.Item label="策略范围" name="targetScope" rules={[{ required: true }]}>
            <Select disabled={!creating} options={enumOptions(policyScopeLabels)} onChange={() => {
              form.setFieldValue('definitionId', undefined);
              resetTarget();
            }} />
          </Form.Item>
          {targetScope === 'AGENT_RELEASE' ? (
            <>
              {creating && <Form.Item label="Agent Definition" name="definitionId">
                <Select
                  options={definitions.map((item) => ({ value: item.definitionId, label: `${item.name} (${item.code})` }))}
                  onChange={resetTarget}
                />
              </Form.Item>}
              <div ref={releaseField}>
                <Form.Item label="Release" name="scopeRefId">
                  <Select disabled={!creating || !currentReleases?.options.length} loading={!!selectedAgent && !currentReleases}
                    options={currentReleases?.options} onChange={() => setError(undefined)} />
                </Form.Item>
                {waitingForTarget && (currentReleases
                  ? <Alert type={currentReleases.error ? 'error' : 'info'} showIcon
                      message={currentReleases.error || '该 Agent 暂无发布版本'}
                      action={<Button onClick={() => {
                        focusAfterRetry.current = true;
                        setAttempt(value => value + 1);
                      }}>重试加载版本</Button>} />
                  : <span role="status">正在加载发布版本…</span>)}
              </div>
            </>
          ) : null}
          {targetScope === 'CAPABILITY' ? (
            <Form.Item label="能力版本" name="scopeRefId">
              <Select
                disabled={!creating}
                onChange={() => setError(undefined)}
                options={capabilities.map((capability) => ({
                  value: capability.capabilityVersionId,
                  label: `${capability.capabilityCode} / v${capability.capabilityVersion}`
                }))}
              />
            </Form.Item>
          ) : null}
          {referencesFooter}
        </div>
        <div style={{ display: current === 1 ? 'block' : 'none' }}>
          <Form.Item label="允许执行" name="executionEnabled" valuePropName="checked">
            <Switch />
          </Form.Item>
          <Form.Item label="最大模型轮次" name="maxModelTurns" rules={[positiveIntegerBudgetRule]}>
            <InputNumber min={1} changeOnBlur={false} style={{ width: '100%' }} onInput={(value) => form.setFields([{ name: 'maxModelTurns', value: parseBudgetInput(value) }])} />
          </Form.Item>
          <Form.Item label="最大工具调用数" name="maxToolCalls" rules={[positiveIntegerBudgetRule]}>
            <InputNumber min={1} changeOnBlur={false} style={{ width: '100%' }} onInput={(value) => form.setFields([{ name: 'maxToolCalls', value: parseBudgetInput(value) }])} />
          </Form.Item>
          <Form.Item label="最大写操作数" name="maxWriteActions" rules={[positiveIntegerBudgetRule]}>
            <InputNumber min={1} changeOnBlur={false} style={{ width: '100%' }} onInput={(value) => form.setFields([{ name: 'maxWriteActions', value: parseBudgetInput(value) }])} />
          </Form.Item>
          {textBudgetFields.map(({ name, label }) => (
            <Form.Item key={name} name={name} label={label} normalize={normalizeTextBudget} rules={[textBudgetRule]}>
              <Input inputMode="numeric" />
            </Form.Item>
          ))}
          <Form.Item label="最低风险等级" name="minimumRiskLevel">
            <Select options={enumOptions(riskLabels)} />
          </Form.Item>
          <Form.Item label="最低审批模式" name="minimumApprovalMode">
            <Select options={enumOptions(approvalModeLabels)} />
          </Form.Item>
        </div>
      </Form>
    </CreateWizardShell>
  );
}
