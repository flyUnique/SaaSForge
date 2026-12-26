import { Alert, Form, Input, InputNumber, Select, Switch } from 'antd';
import { type ReactNode, useEffect, useState } from 'react';

import { validateForm } from '../../shared/utils/formValidation';
import type {
  AgentCapability,
  AgentDefinitionDetail,
  AgentDefinitionSummary,
  AgentPolicyScope,
  PutAgentPolicyRequest
} from '../../entities/agent/types';
import { putAgentPolicy } from '../../shared/api/agentApi';
import { parseBudgetInput, positiveIntegerBudgetRule } from './agentBudgetFormRules';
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
  loadDefinitionDetail: (definitionId: string) => Promise<AgentDefinitionDetail>;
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
  const [releaseOptions, setReleaseOptions] = useState<Array<{ value: string; label: string }>>([]);
  const targetScope = Form.useWatch('targetScope', form) as AgentPolicyScope | undefined;
  const creating = mode === 'create';

  useEffect(() => {
    if (!open) {
      return;
    }
    setError(undefined);
    setCurrent(0);
    setReleaseOptions([]);
    form.setFieldsValue(initialValues);
  }, [form, initialValues, open]);

  async function handleDefinitionChange(definitionId: string) {
    form.setFieldValue('scopeRefId', undefined);
    const detail = await loadDefinitionDetail(definitionId);
    setReleaseOptions(detail.releases.map((release) => ({
      value: release.releaseId,
      label: `${release.releaseId} / #${release.releaseNo}`
    })));
  }

  async function handleNext() {
    setError(undefined);
    if (current === 0) {
      const values = form.getFieldsValue(true);
      if ((values.targetScope === 'AGENT_RELEASE' || values.targetScope === 'CAPABILITY') && !values.scopeRefId) {
        setError('请选择策略目标');
        return;
      }
      setCurrent(1);
      return;
    }
    if (!await validateForm(form, ['maxModelTurns', 'maxToolCalls', 'maxWriteActions'])) return;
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
            <Select disabled={!creating} options={enumOptions(policyScopeLabels)} />
          </Form.Item>
          {targetScope === 'AGENT_RELEASE' ? (
            <>
              <Form.Item label="Agent Definition" name="definitionId">
                <Select
                  options={definitions.map((item) => ({ value: item.definitionId, label: `${item.name} (${item.code})` }))}
                  onChange={(value) => void handleDefinitionChange(value)}
                />
              </Form.Item>
              <Form.Item label="Release" name="scopeRefId">
                <Select options={releaseOptions} />
              </Form.Item>
            </>
          ) : null}
          {targetScope === 'CAPABILITY' ? (
            <Form.Item label="能力版本" name="scopeRefId">
              <Select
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
          <Form.Item label="最大耗时 ms" name="maxWallClockMillis" rules={[{ required: true }]}>
            <Input />
          </Form.Item>
          <Form.Item label="最大输入 Token" name="maxInputTokens">
            <Input />
          </Form.Item>
          <Form.Item label="最大输出 Token" name="maxOutputTokens">
            <Input />
          </Form.Item>
          <Form.Item label="最大输出字节" name="maxOutputBytes">
            <Input />
          </Form.Item>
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
