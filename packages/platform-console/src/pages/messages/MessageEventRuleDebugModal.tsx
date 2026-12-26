import { NotificationCatalogNotice } from '../../features/messages/NotificationCatalogNotice';
import type { CatalogProgress } from '../../features/messages/notificationCompositionModel';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { Alert, Collapse, Form, Input, Modal, Space, Typography } from 'antd';
import { useEffect, useMemo, useState } from 'react';

import type {
  MessageChannel,
  MessageEventRule,
  MessageEventRuleTestPayload,
  MessageEventRuleTestResult,
  TriggerDefinition,
  TriggerFieldDefinition
} from '../../shared/api/notificationApi';
import { channelLabel, channelOptions } from './messageCatalog';
import {
  buildNotificationTestRecipient,
  notificationLiveSendConfirmConfig,
  NotificationTestTargetFields
} from './NotificationTestTargetFields';
import type { NotificationTestTargetFormValues } from './NotificationTestTargetFields';
import { NotificationTestResultPanel } from './NotificationTestResultPanel';

type MessageEventRuleDebugModalProps = {
  open: boolean;
  saving: boolean;
  rule: MessageEventRule | null;
  triggerCatalog?: CatalogProgress;
  triggerDefinitions: TriggerDefinition[];
  result: MessageEventRuleTestResult | null;
  onClearResult: () => void;
  onCancel: () => void;
  onSubmit: (payload: MessageEventRuleTestPayload) => Promise<void> | void;
};

type DebugFormValues = NotificationTestTargetFormValues & {
  code?: string;
  extraVariablesJson?: string;
  bizType?: string;
  bizId?: string;
};

type BoundChannelResult = {
  channels: MessageChannel[];
  error?: string;
};

const CHANNEL_ORDER = channelOptions.map(option => option.value);

function parseBoundChannels(templateBindings: string): BoundChannelResult {
  try {
    const parsed = JSON.parse(templateBindings) as unknown;
    if (!Array.isArray(parsed)) {
      throw new Error('模板绑定必须是 JSON 数组');
    }
    const channels = new Set<MessageChannel>();
    for (const binding of parsed) {
      if (!binding || typeof binding !== 'object' || Array.isArray(binding)) {
        throw new Error('模板绑定项必须是 JSON 对象');
      }
      const channel = (binding as Record<string, unknown>).channel;
      const templateCode = (binding as Record<string, unknown>).templateCode;
      if (!CHANNEL_ORDER.includes(channel as MessageChannel) || typeof templateCode !== 'string') {
        throw new Error('模板绑定项缺少有效的 channel 或 templateCode');
      }
      channels.add(channel as MessageChannel);
    }
    const orderedChannels = CHANNEL_ORDER.filter((channel) => channels.has(channel));
    if (orderedChannels.length === 0) {
      throw new Error('规则没有可调试的模板绑定');
    }
    return { channels: orderedChannels };
  } catch (error) {
    return { channels: [], error: error instanceof Error ? error.message : '模板绑定 JSON 无效' };
  }
}

function findTrigger(rule: MessageEventRule | null, triggers: TriggerDefinition[]) {
  if (!rule) {
    return undefined;
  }
  return triggers.find(
    (item) => item.kind === rule.triggerKind
      && item.code === rule.triggerCode
      && item.schemaVersion === rule.triggerSchemaVersion
      && (item.outcome ?? undefined) === (rule.triggerOutcome ?? undefined)
  );
}

function templateFields(trigger: TriggerDefinition | undefined): TriggerFieldDefinition[] {
  return (trigger?.fields ?? []).filter((field) => field.templateAllowed);
}

export function MessageEventRuleDebugModal({
  open,
  saving,
  rule,
  triggerCatalog,
  triggerDefinitions,
  result,
  onClearResult,
  onCancel,
  onSubmit
}: MessageEventRuleDebugModalProps) {
  const confirmAction = useConfirmAction();
  const [form] = Form.useForm<DebugFormValues>();
  const [advanced, setAdvanced] = useState<string[]>([]);
  const editor = useEditorInteraction({ open, identity: rule, busy: saving, onClose: onCancel });
  const trigger = useMemo(() => findTrigger(rule, triggerDefinitions), [rule, triggerDefinitions]);
  const fields = useMemo(() => templateFields(trigger), [trigger]);
  const boundChannelResult = useMemo(
    () => parseBoundChannels(rule?.templateBindings ?? '[]'),
    [rule?.templateBindings]
  );
  const hasCodeField = fields.some((field) => field.fieldName === 'code');
  const otherFields = useMemo(() => fields.filter((field) => field.fieldName !== 'code'), [fields]);
  const codeDefault = trigger?.sampleVariables?.code || '123456';
  const extraVariablesDefault = useMemo(() => `${JSON.stringify(
    Object.fromEntries(otherFields.map((field) => [
      field.fieldName,
      trigger?.sampleVariables?.[field.fieldName] ?? ''
    ])),
    null,
    2
  )}\n`, [otherFields, trigger]);

  useEffect(() => {
    if (!open || !rule || editor.dirty) {
      return;
    }
    setAdvanced([]);
    form.setFieldsValue({
      code: codeDefault,
      extraVariablesJson: extraVariablesDefault,
      bizType: rule.bizType,
      bizId: rule.bizId,
      liveSend: false,
      testChannel: undefined,
      phoneCountryCode: '+86',
      phoneLocalNumber: undefined,
      emailAddress: undefined,
      channelAccountId: undefined,
      testSignName: undefined
    });
  }, [codeDefault, editor.dirty, extraVariablesDefault, form, open, rule]);

  const liveSend = Boolean(Form.useWatch('liveSend', form));
  const testChannel = Form.useWatch('testChannel', form);

  async function handleOk() {
    const values = await form.validateFields();
    const variables: Record<string, string> = {};
    if (hasCodeField || values.code?.trim()) {
      variables.code = values.code?.trim() || '123456';
    }
    try {
      const parsed = JSON.parse(values.extraVariablesJson?.trim() || '{}') as unknown;
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
        throw new Error('额外变量必须是 JSON 对象');
      }
      for (const [key, value] of Object.entries(parsed)) {
        if (typeof value !== 'string') {
          throw new Error(`变量 ${key} 必须是字符串`);
        }
        if (key !== 'code' && value.trim()) {
          variables[key] = value;
        }
      }
    } catch (error) {
      setAdvanced(['advanced']);
      editor.reportFieldError(form, 'extraVariablesJson',
        error instanceof SyntaxError ? '额外变量不是有效 JSON' :
          error instanceof Error ? error.message : '额外变量 JSON 无效');
      return;
    }

    const payload: MessageEventRuleTestPayload = {
      variables,
      bizType: values.bizType?.trim() || undefined,
      bizId: values.bizId?.trim() || undefined,
      liveSend: Boolean(values.liveSend),
      ...buildNotificationTestRecipient(values)
    };
    if (values.liveSend && values.testChannel) {
      await confirmAction({
        ...notificationLiveSendConfirmConfig(values.testChannel, 'rule'),
        title: notificationLiveSendConfirmConfig(values.testChannel, 'rule').title,
        danger: true,
        onConfirm: async () => onSubmit(payload)
      });
      return;
    }
    try {
      await onSubmit(payload);
    } catch (error) {
      editor.setError(error instanceof Error ? error.message : '规则调试失败，请检查输入后重试。');
    }
  }

  return (
    <Modal
      title={rule ? `链路调试 · ${rule.ruleCode}` : '链路调试'}
      open={open}
      onCancel={() => void editor.close()}
      onOk={() => void editor.submit(handleOk, form)}
      confirmLoading={editor.pending}
      keyboard={!editor.pending}
      closable={!editor.pending}
      maskClosable={!editor.pending}
      cancelButtonProps={{ disabled: editor.pending }}
      okText={liveSend ? '真实发送' : '干跑校验'}
      cancelText="关闭"
      width={900}
      destroyOnHidden
    >
      {editor.error && <Alert type="error" showIcon message={editor.error} />}
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <Alert
          type="info"
          showIcon
          message="链路调试会检查事件匹配、上下文补全、模板绑定和收件人策略；真发不会修改规则配置。"
        />
        <NotificationCatalogNotice label="触发定义" progress={triggerCatalog} />
        {boundChannelResult.error ? (
          <Alert type="error" showIcon message="模板绑定配置无效，无法真实发送" description={boundChannelResult.error} />
        ) : null}
        <Form scrollToFirstError={{ focus: true }} disabled={editor.pending}
          onValuesChange={(changed) => {
            editor.markDirty();
            editor.setError(undefined);
            if (result) onClearResult();
            if ('extraVariablesJson' in changed && form.getFieldError('extraVariablesJson').length)
              form.setFields([{ name: 'extraVariablesJson', errors: [] }]);
          }}
          form={form}
          layout="vertical"
          initialValues={{ liveSend: false, phoneCountryCode: '+86', code: '123456' }}
        >
          {(hasCodeField || fields.length === 0) ? (
            <Form.Item
              label="验证码 code"
              name="code"
              rules={[{ required: true, message: '请填写验证码变量' }]}
              extra="已预填，可直接发送"
            >
              <Input placeholder="123456" />
            </Form.Item>
          ) : null}

          <NotificationTestTargetFields
            form={form}
            open={open}
            allowedChannels={boundChannelResult.channels}
            liveSend={liveSend}
            testChannel={testChannel}
            liveSendDisabledReason={boundChannelResult.error}
          />

          <Collapse
            activeKey={advanced}
            onChange={setAdvanced}
            ghost
            items={[{
              key: 'advanced',
              label: '高级选项（一般不用改）',
              forceRender: true,
              children: (
                <>
                  <Form.Item label="bizType" name="bizType"><Input placeholder="可选" allowClear /></Form.Item>
                  <Form.Item label="bizId" name="bizId"><Input placeholder="可选" allowClear /></Form.Item>
                  <Form.Item label="额外变量 JSON" name="extraVariablesJson" extra="除 code 外的变量；没有可留空对象 {}">
                    <Input.TextArea rows={4} spellCheck={false} style={{ fontFamily: 'ui-monospace, monospace' }} />
                  </Form.Item>
                </>
              )
            }]}
          />
        </Form>

        {result ? (
          <NotificationTestResultPanel
            success={result.success}
            dryRun={result.dryRun}
            status={result.status}
            message={result.message}
            requestId={result.requestId}
            deliveries={result.deliveries}
            previews={result.renderedBindings.map((binding) => ({
              key: `${binding.channel}-${binding.templateCode}-${binding.templateVersion ?? 0}`,
              label: `${channelLabel(binding.channel)} · ${binding.templateCode}${binding.templateVersion != null ? ` v${binding.templateVersion}` : ''}`,
              channel: binding.channel,
              contentFormat: binding.contentFormat,
              subject: binding.subject,
              body: binding.body
            }))}
          >
            {result.recipientDiagnostics.length > 0 ? (
              <div>
                <Typography.Text strong>收件人说明</Typography.Text>
                <ul style={{ marginTop: 8, paddingLeft: 20 }}>
                  {result.recipientDiagnostics.map((item, index) => (
                    <li key={`${item.strategyType}-${index}`}>
                      <Typography.Text>
                        {item.strategyType} · {item.status}{item.detail ? ` · ${item.detail}` : ''}
                      </Typography.Text>
                    </li>
                  ))}
                </ul>
              </div>
            ) : null}
          </NotificationTestResultPanel>
        ) : null}
      </Space>
    </Modal>
  );
}
