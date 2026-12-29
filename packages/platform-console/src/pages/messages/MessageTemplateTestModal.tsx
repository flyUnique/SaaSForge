import { focusDialogButton } from '../../shared/utils/overlayFocus';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { Alert, Collapse, Descriptions, Form, Input, Modal, Select, Space, Tag } from 'antd';
import { useEffect, useMemo, useState } from 'react';

import type {
  MessageTemplate,
  MessageTemplateTestPayload,
  MessageTemplateTestResult
} from '../../shared/api/notificationApi';
import { channelLabel } from './messageCatalog';
import {
  buildNotificationTestRecipient,
  notificationLiveSendConfirmConfig,
  NotificationTestTargetFields
} from './NotificationTestTargetFields';
import type { NotificationTestTargetFormValues } from './NotificationTestTargetFields';
import { NotificationTestResultPanel } from './NotificationTestResultPanel';
import {
  buildTemplateTestVariables,
  parseTemplateTestVariableSchema
} from '../../features/messages/messageTemplateTestModel';
import type { TemplateTestVariableField } from '../../features/messages/messageTemplateTestModel';
import { normalizeTemplateTestVariables, TemplateVariableError } from '../../features/messages/templateTestValues';

type MessageTemplateTestModalProps = {
  open: boolean;
  saving: boolean;
  template: MessageTemplate | null;
  result: MessageTemplateTestResult | null;
  onClearResult: () => void;
  onCancel: () => void;
  afterClose?: () => void;
  onSubmit: (payload: MessageTemplateTestPayload) => Promise<void> | void;
};

type TemplateTestFormValues = NotificationTestTargetFormValues & {
  variables: Record<string, string | undefined>;
  advancedVariablesJson?: string;
};

export function MessageTemplateTestModal({
  open,
  saving,
  template,
  result,
  onClearResult,
  onCancel,
  afterClose,
  onSubmit
}: MessageTemplateTestModalProps) {
  const confirmAction = useConfirmAction();
  const [form] = Form.useForm<TemplateTestFormValues>();
  const editor = useEditorInteraction({ open, identity: template, busy: saving, onClose: onCancel });
  const [advanced, setAdvanced] = useState<string[]>([]);
  const schema = useMemo(() => parseSchema(template?.variablesSchema), [template?.variablesSchema]);
  const liveSend = Boolean(Form.useWatch('liveSend', form));
  const testChannel = Form.useWatch('testChannel', form);

  useEffect(() => {
    if (!open || !template) {
      return;
    }
    const variableDefaults = Object.fromEntries(schema.fields.map((field) => [
      field.name,
      field.name === 'code' ? '123456' : undefined
    ]));
    form.setFieldsValue({
      variables: variableDefaults,
      advancedVariablesJson: '{}',
      liveSend: false,
      testChannel: undefined,
      phoneCountryCode: '+86',
      phoneLocalNumber: undefined,
      emailAddress: undefined,
      channelAccountId: undefined,
      testSignName: undefined
    });
    setAdvanced([]);
  }, [form, open, schema.fields, template]);

  async function handleOk() {
    if (!template || schema.error) return;
    const values = await form.validateFields();
    if (template.status === 'ARCHIVED' && values.liveSend) {
      editor.setError('归档版本仅支持预览');
      return;
    }
    let variables: Record<string, string>;
    try {
      const supplied = buildTemplateTestVariables(schema.fields, values.variables ?? {}, values.advancedVariablesJson);
      variables = normalizeTemplateTestVariables(schema.fields, supplied);
    } catch (error) {
      if (error instanceof TemplateVariableError &&
          (error.code === 'NOTIFICATION_TEMPLATE_VARIABLE_MISSING' || values.variables?.[error.variable]?.trim())) {
        editor.reportFieldError(form, ['variables', error.variable], error.message);
        return;
      }
      setAdvanced(['advanced-variables']);
      editor.reportFieldError(form, 'advancedVariablesJson',
        error instanceof Error ? error.message : '高级变量 JSON 无效');
      return;
    }
    const submit = async () => onSubmit({
      variables,
      liveSend: Boolean(values.liveSend),
      ...buildNotificationTestRecipient(values)
    });
    if (values.liveSend && values.testChannel) {
      await confirmAction({
        ...notificationLiveSendConfirmConfig(values.testChannel, 'template'),
        danger: true,
        onConfirm: submit
      });
      return;
    }
    try {
      await submit();
    } catch (error) {
      editor.setError(error instanceof Error ? error.message : '模板预览失败，请检查输入后重试。');
    }
  }

  return (
    <Modal
      title={template ? `模板预览/试发 · ${template.templateCode} v${template.version}` : '模板预览/试发'}
      open={open}
      afterClose={afterClose}
      onCancel={() => void editor.close()}
      onOk={() => void editor.submit(handleOk, form)}
      confirmLoading={editor.pending}
      keyboard={!editor.pending}
      closable={!editor.pending}
      maskClosable={!editor.pending}
      cancelButtonProps={{ disabled: editor.pending }}
      okButtonProps={{ disabled: Boolean(schema.error) }}
      okText={liveSend ? '真实发送' : '服务端预览'}
      cancelText={<span ref={focusDialogButton}>关闭</span>}
      width={960}
      destroyOnHidden
    >
      {editor.error && <Alert type="error" showIcon message={editor.error} />}
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <Alert
          type="info"
          showIcon
          message="这里使用服务端最终渲染，包含变量校验、邮件签名和附件解析；真实试发不会修改模板状态。"
        />
        {template ? (
          <Descriptions size="small" bordered column={2}>
            <Descriptions.Item label="模板编码">{template.templateCode}</Descriptions.Item>
            <Descriptions.Item label="版本">v{template.version}</Descriptions.Item>
            <Descriptions.Item label="状态"><Tag>{template.status}</Tag></Descriptions.Item>
            <Descriptions.Item label="支持通道">
              {template.channels.map(channelLabel).join('、')}
            </Descriptions.Item>
          </Descriptions>
        ) : null}
        {schema.error ? <Alert type="error" showIcon message="模板变量 Schema 无效" description={schema.error} /> : null}

        <Form scrollToFirstError={{ focus: true }} disabled={editor.pending}
          onValuesChange={() => {
            editor.markDirty();
            editor.setError(undefined);
            if (result) onClearResult();
            for (const { name: [section, key], errors } of form.getFieldsError()) {
              if (!errors.length) continue;
              if (section === 'advancedVariablesJson') form.setFields([{ name: section, errors: [] }]);
              if (section === 'variables' && typeof key === 'string')
                form.setFields([{ name: ['variables', key], errors: [] }]);
            }
          }}
          form={form}
          layout="vertical"
          initialValues={{ variables: {}, advancedVariablesJson: '{}', liveSend: false, phoneCountryCode: '+86' }}
        >
          {schema.fields.map((field) => (
            <VariableInput key={field.name} field={field} />
          ))}
          {schema.fields.length === 0 && !schema.error ? (
            <Alert type="info" showIcon message="该模板未声明变量，可直接预览。" style={{ marginBottom: 16 }} />
          ) : null}

          <Collapse
            activeKey={advanced}
            onChange={setAdvanced}
            ghost
            items={[{
              key: 'advanced-variables',
              label: '高级变量 JSON',
              forceRender: true,
              children: (
                <Form.Item
                  name="advancedVariablesJson"
                  extra="仅可填写 Schema 已声明且未在上方填写的变量，所有值必须是字符串。"
                >
                  <Input.TextArea aria-label="高级变量 JSON" rows={4} spellCheck={false} style={{ fontFamily: 'ui-monospace, monospace' }} />
                </Form.Item>
              )
            }]}
          />

          <NotificationTestTargetFields
            form={form}
            open={open}
            allowedChannels={template?.channels ?? []}
            liveSend={liveSend}
            testChannel={testChannel}
            liveSendDisabledReason={schema.error
              ? '请先修正模板变量定义，再预览或试发。'
              : template?.status === 'ARCHIVED' ? '归档版本仅支持预览' : undefined}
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
            previews={result.renderedTemplates.map((preview) => ({
              key: `${preview.channel}-${result.templateId}-${result.templateVersion}`,
              label: `${channelLabel(preview.channel)} · ${result.templateCode} v${result.templateVersion}`,
              channel: preview.channel,
              contentFormat: preview.contentFormat,
              subject: preview.subject,
              body: preview.body,
              emailSignature: {
                inlineImages: preview.inlineImages.map((image) => ({ cid: image.cid, filename: image.filename }))
              },
              attachments: preview.attachments.map((attachment) => ({
                filename: attachment.filename,
                contentType: attachment.contentType,
                resolutionStatus: attachment.resolutionStatus,
                errorCode: attachment.errorCode
              }))
            }))}
          />
        ) : null}
      </Space>
    </Modal>
  );
}

function VariableInput({ field }: { field: TemplateTestVariableField }) {
  // Requiredness is checked after merging the ordinary fields with the advanced JSON.
  if (field.type === 'BOOLEAN') {
    return (
      <Form.Item label={`${field.name} · ${field.type}`} name={['variables', field.name]} required={field.required}>
        <Select allowClear options={[{ label: 'true', value: 'true' }, { label: 'false', value: 'false' }]} />
      </Form.Item>
    );
  }
  return (
    <Form.Item label={`${field.name} · ${field.type}`} name={['variables', field.name]} required={field.required}>
      <Input placeholder={variablePlaceholder(field)} allowClear />
    </Form.Item>
  );
}

function variablePlaceholder(field: TemplateTestVariableField) {
  switch (field.type) {
    case 'DATE': return '2026-08-08';
    case 'DATETIME': return '2026-08-08T12:00:00+08:00';
    case 'LONG_ID': return '9007199254740993';
    case 'DECIMAL': return '100.00';
    default: return field.name === 'code' ? '123456' : `请输入 ${field.name}`;
  }
}

function parseSchema(schema?: string): { fields: TemplateTestVariableField[]; error?: string } {
  if (schema == null) {
    return { fields: [], error: '缺少模板变量 Schema' };
  }
  try {
    return { fields: parseTemplateTestVariableSchema(schema) };
  } catch (error) {
    return { fields: [], error: error instanceof Error ? error.message : '模板变量 Schema 无效' };
  }
}
