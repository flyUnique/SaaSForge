import { NotificationCatalogNotice } from '../../features/messages/NotificationCatalogNotice';
import type { CatalogProgress } from '../../features/messages/notificationCompositionModel';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import type { MessageTemplateModalMode, MessageTemplateSubmitOptions, PendingEmailTemplateFileUpload } from '../../features/messages/messageManagementTypes';
export type { MessageTemplateModalMode, MessageTemplateSubmitOptions, PendingEmailTemplateFileUpload } from '../../features/messages/messageManagementTypes';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useFeedback } from '../../shared/design/useFeedback';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons';
import {
  Alert,
  AutoComplete,
  Button,
  Checkbox,
  Col,
  Form,
  Input,
  InputNumber,
  Row,
  Select,
  Space,
  Typography} from 'antd';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';

import type {
  MessageChannel,
  NotificationMetadataOwnerScope,
  MessageContentFormat,
  MessageTemplate,
  MessageTemplatePayload,
  MessageType,
  TriggerDefinition,
  TriggerVariableDefinition
} from '../../shared/api/notificationApi';
import type { JsonObjectEditorHandle } from '../../shared/ui/JsonEditor/JsonObjectEditor';
import { JsonObjectEditor } from '../../shared/ui/JsonEditor/JsonObjectEditor';
import {
  channelOptions,
  channelLabel,
  inferSmsRegion,
  knownTriggerPresets,
  languageTagOptions,
  messageTypeOptions,
  smsProviderSendModeOptions,
  smsRegionOptions,
  supportedContentFormats,
  type SmsRegion
} from './messageCatalog';
import {
  NotificationFileCodePicker,
  type NotificationFileSelection
} from './NotificationFileCodePicker';
import {
  generateCid,
  insertCidImage,
  normalizeCid
} from './emailInlineImageHelpers';
import { NotificationTemplatePreview } from './NotificationTemplatePreview';


type EmailSignatureMode = 'NONE' | 'ACCOUNT_DEFAULT' | 'TEMPLATE_CUSTOM';
type EmailAttachmentSource = 'STATIC_FILE' | 'CONTEXT_FILE';

type EmailAttachmentFormItem = NotificationFileSelection & {
  source?: EmailAttachmentSource;
  variableName?: string;
  displayName?: string;
  required?: boolean;
  bizTypeField?: string;
  bizIdField?: string;
  bizRole?: string;
};

type EmailInlineImageFormItem = NotificationFileSelection & {
  cid?: string;
};

export type MessageTemplateFormValues = {
  ownerScope: NotificationMetadataOwnerScope;
  presetKey?: string;
  templateTriggerSelection?: string;
  templateCode?: string;
  templateName: string;
  channels: MessageChannel[];
  contentFormat?: MessageContentFormat;
  messageType: MessageType;
  languageTag: string;
  version?: number;
  subjectTemplate?: string;
  bodyTemplate: string;
  providerTemplateId?: string;
  signName?: string;
  providerSendMode?: string;
  smsRegion?: SmsRegion;
  providerSmsType?: string;
  globalFrom?: string;
  emailSignatureMode?: EmailSignatureMode;
  emailSignatureContentTemplate?: string;
  emailSignatureInlineImages?: EmailInlineImageFormItem[];
  emailAttachments?: EmailAttachmentFormItem[];
};

type MessageTemplateModalProps = {
  ownerScope: NotificationMetadataOwnerScope;
  open: boolean;
  saving: boolean;
  mode: MessageTemplateModalMode;
  template: MessageTemplate | null;
  triggerCatalog?: CatalogProgress;
  triggerDefinitions?: TriggerDefinition[];
  onCancel: () => void;
  onSubmit: (
    payload: MessageTemplatePayload,
    options?: MessageTemplateSubmitOptions
  ) => Promise<MessageTemplate | void> | MessageTemplate | void;
  onCreateNextVersion?: () => void;
};



const providerSmsTypeOptions = [
  { label: '验证码 (OTP)', value: 'OTP' },
  { label: '通知 (NOTIFY)', value: 'NOTIFY' }
];

const emailSignatureModeOptions: Array<{ label: string; value: EmailSignatureMode }> = [
  { label: '不追加签名', value: 'NONE' },
  { label: '使用邮箱账号默认签名', value: 'ACCOUNT_DEFAULT' },
  { label: '模板自定义签名', value: 'TEMPLATE_CUSTOM' }
];

const emailAttachmentSourceOptions: Array<{ label: string; value: EmailAttachmentSource }> = [
  { label: '固定文件编码', value: 'STATIC_FILE' },
  { label: '上下文文件变量', value: 'CONTEXT_FILE' }
];

const emailInlineImageCidPattern = /^[A-Za-z0-9._-]{1,80}$/;

const defaultValues: MessageTemplateFormValues = {
  ownerScope: 'TENANT',
  templateCode: undefined,
  templateName: '',
  channels: ['INBOX'],
  contentFormat: 'PLAIN_TEXT',
  messageType: 'TRANSACTIONAL',
  languageTag: 'zh-CN',
  version: 1,
  subjectTemplate: undefined,
  bodyTemplate: '',
  providerTemplateId: undefined,
  signName: undefined,
  providerSendMode: 'TEMPLATE_CODE',
  smsRegion: 'MAINLAND',
  providerSmsType: 'OTP',
  globalFrom: undefined,
  emailSignatureMode: 'NONE',
  emailSignatureContentTemplate: undefined,
  emailSignatureInlineImages: [],
  emailAttachments: []
};

export function MessageTemplateModal({
  ownerScope,
  open,
  saving,
  mode,
  template,
  triggerCatalog,
  triggerDefinitions = [],
  onCancel,
  onSubmit,
  onCreateNextVersion
}: MessageTemplateModalProps) {
  const { message } = useFeedback();
  const [form] = Form.useForm<MessageTemplateFormValues>();
  const editor = useEditorInteraction({ open, identity: template, busy: saving, onClose: onCancel });
  const navigation = useDraftNavigationGuard(open && (editor.dirty || editor.pending), undefined, { pending: open && editor.pending });
  const variablesSchemaRef = useRef<JsonObjectEditorHandle>(null);
  const configPayloadRef = useRef<JsonObjectEditorHandle>(null);
  const [variablesSchema, setVariablesSchema] = useState<Record<string, unknown>>({});
  const [configPayload, setConfigPayload] = useState<Record<string, unknown>>({});
  const [selectedTrigger, setSelectedTrigger] = useState<TriggerDefinition>();
  const [selectedVariableNames, setSelectedVariableNames] = useState<string[]>([]);
  const [variablesEditorKey, setVariablesEditorKey] = useState(0);
  const [configEditorKey, setConfigEditorKey] = useState(0);
  const watchedChannels = Form.useWatch('channels', form);
  const channels = useMemo(() => watchedChannels ?? [], [watchedChannels]);
  const contentFormat = Form.useWatch('contentFormat', form);
  const providerSendMode = Form.useWatch('providerSendMode', form);
  const smsRegion = Form.useWatch('smsRegion', form) ?? 'MAINLAND';
  const subjectTemplateValue = Form.useWatch('subjectTemplate', form);
  const bodyTemplateValue = Form.useWatch('bodyTemplate', form);
  const emailSignatureMode = Form.useWatch('emailSignatureMode', form) ?? 'NONE';
  const emailSignatureContentValue = Form.useWatch('emailSignatureContentTemplate', form);
  const emailSignatureInlineImages = Form.useWatch('emailSignatureInlineImages', form) ?? [];
  const emailAttachments = Form.useWatch('emailAttachments', form) ?? [];
  const includesSms = channels.includes('SMS');
  const includesEmail = channels.includes('EMAIL');
  const contentFormatOptions = useMemo(
    () => supportedContentFormats(channels).map((format) => ({
      label: contentFormatLabel(format),
      value: format
    })),
    [channels]
  );
  const isHongKong = smsRegion === 'HONG_KONG';
  const readOnly = mode === 'view';
  const lockTemplateCode = mode === 'edit' || mode === 'revise' || mode === 'view';
  const templateFileBizId = mode === 'edit' && template ? template.id : undefined;
  const triggerOptions = useMemo(
    () => triggerDefinitions.map((definition) => ({
      label: `${definition.displayName} (${definition.code} · v${definition.schemaVersion})`,
      value: triggerSelectionValue(definition)
    })),
    [triggerDefinitions]
  );
  const selectedTriggerVariables = useMemo(
    () => (selectedTrigger ? triggerTemplateVariables(selectedTrigger) : []),
    [selectedTrigger]
  );
  const availableTemplateVariables = useMemo(
    () => mergeTemplateVariableDefinitions([
      ...selectedTriggerVariables,
      ...schemaTemplateVariables(variablesSchema)
    ]),
    [selectedTriggerVariables, variablesSchema]
  );
  const templateVariableOptions = useMemo(
    () => availableTemplateVariables.map((field) => ({
      value: field.fieldName,
      label: field.description ? `${field.fieldName} · ${field.description}` : field.fieldName
    })),
    [availableTemplateVariables]
  );
  const syncTemplateVariablesToSchema = useCallback((
    subjectTemplate?: string,
    bodyTemplate?: string,
    signatureTemplate?: string
  ) => {
    if (!open || readOnly) {
      return;
    }
    setVariablesSchema((current) => {
      const result = schemaWithTemplateVariables(
        current,
        [subjectTemplate, bodyTemplate, signatureTemplate],
        selectedTriggerVariables
      );
      if (!result.changed) {
        return current;
      }
      setVariablesEditorKey((key) => key + 1);
      return result.schema;
    });
  }, [open, readOnly, selectedTriggerVariables]);

  useEffect(() => {
    if (!open) {
      return;
    }
    if (template && (mode === 'edit' || mode === 'view' || mode === 'revise')) {
      const config = parseJsonObject(template.configPayload);
      const region = inferSmsRegion(config);
      const emailConfig = parseEmailConfig(config);
      form.setFieldsValue({
        ownerScope: template.tenantId === null ? 'APP' : 'TENANT',
        templateCode: template.templateCode,
        templateName: template.templateName,
        channels: template.channels,
        contentFormat: template.contentFormat,
        messageType: template.messageType,
        languageTag: template.languageTag || 'zh-CN',
        version: mode === 'revise'
          ? (template.latestVersion ?? template.version) + 1
          : template.version,
        subjectTemplate: template.subjectTemplate,
        bodyTemplate: template.bodyTemplate,
        providerTemplateId: template.providerTemplateId,
        signName: configSignName(config),
        providerSendMode:
          typeof config.providerSendMode === 'string' ? config.providerSendMode : 'TEMPLATE_CODE',
        smsRegion: region,
        providerSmsType:
          typeof config.providerSmsType === 'string' ? config.providerSmsType : 'OTP',
        globalFrom: typeof config.globalFrom === 'string' ? config.globalFrom : undefined,
        emailSignatureMode: emailConfig.signatureMode,
        emailSignatureContentTemplate: emailConfig.signatureContentTemplate,
        emailSignatureInlineImages: emailConfig.signatureInlineImages,
        emailAttachments: emailConfig.attachments
      });
      setVariablesSchema(parseJsonObject(template.variablesSchema));
      setConfigPayload(config);
      setSelectedTrigger(undefined);
      setSelectedVariableNames([]);
      setVariablesEditorKey((current) => current + 1);
      setConfigEditorKey((current) => current + 1);
      return;
    }
    form.setFieldsValue({ ...defaultValues, ownerScope });
    setVariablesSchema({});
    setConfigPayload({});
    setSelectedTrigger(undefined);
    setSelectedVariableNames([]);
    setVariablesEditorKey((current) => current + 1);
    setConfigEditorKey((current) => current + 1);
  }, [form, mode, open, template, ownerScope]);

  useEffect(() => {
    if (!open || readOnly) {
      return;
    }
    syncTemplateVariablesToSchema(subjectTemplateValue, bodyTemplateValue, emailSignatureContentValue);
  }, [
    bodyTemplateValue,
    emailSignatureContentValue,
    open,
    readOnly,
    subjectTemplateValue,
    syncTemplateVariablesToSchema
  ]);

  async function handleOk() {
    if (readOnly) {
      onCancel();
      return;
    }
    let values: MessageTemplateFormValues;
    try {
      values = await form.validateFields();
    } catch {
      return;
    }
    let nextVariablesSchema: Record<string, unknown>;
    let nextConfigPayload: Record<string, unknown>;
    try {
      nextVariablesSchema = variablesSchemaRef.current?.validate() ?? {};
      nextConfigPayload = configPayloadRef.current?.validate() ?? {};
    } catch {
      return;
    }
    nextVariablesSchema = schemaWithTemplateVariables(
      nextVariablesSchema,
      [values.subjectTemplate, values.bodyTemplate, values.emailSignatureContentTemplate],
      selectedTriggerVariables
    ).schema;
    if (includesSms) {
      const region = values.smsRegion ?? 'MAINLAND';
      if (region === 'HONG_KONG') {
        nextConfigPayload = {
          ...nextConfigPayload,
          providerSendMode: 'DIRECT_CONTENT',
          providerSmsType: values.providerSmsType?.trim() || 'OTP'
        };
        delete nextConfigPayload.providerParameterKeys;
        delete nextConfigPayload.signName;
        delete nextConfigPayload.providerSignName;
        const globalFrom = optionalText(values.globalFrom);
        if (globalFrom) {
          nextConfigPayload.globalFrom = globalFrom;
        } else {
          delete nextConfigPayload.globalFrom;
        }
        delete nextConfigPayload.providerRoute;
      } else {
        nextConfigPayload = {
          ...nextConfigPayload,
          providerSendMode: values.providerSendMode || 'TEMPLATE_CODE'
        };
        delete nextConfigPayload.providerSmsType;
        delete nextConfigPayload.globalFrom;
        delete nextConfigPayload.providerSignName;
        const signName = optionalText(values.signName);
        if (signName) {
          nextConfigPayload.signName = signName;
        } else {
          delete nextConfigPayload.signName;
        }
        if (
          nextConfigPayload.providerSendMode === 'TEMPLATE_CODE'
          && !Array.isArray(nextConfigPayload.providerParameterKeys)
        ) {
          nextConfigPayload = {
            ...nextConfigPayload,
            providerParameterKeys: ['code']
          };
        }
      }
    }
    if (includesEmail) {
      nextConfigPayload = {
        ...nextConfigPayload,
        email: buildEmailConfig(values)
      };
    } else {
      delete nextConfigPayload.email;
    }
    const payload: MessageTemplatePayload = {
      ownerScope: values.ownerScope,
      templateCode: optionalText(values.templateCode),
      templateName: values.templateName.trim(),
      channels: values.channels,
      contentFormat: values.contentFormat as MessageContentFormat,
      messageType: values.messageType,
      languageTag: values.languageTag,
      version: values.version,
      subjectTemplate: optionalText(values.subjectTemplate),
      bodyTemplate: values.bodyTemplate.trim(),
      providerTemplateId: includesSms && (values.smsRegion ?? 'MAINLAND') === 'HONG_KONG'
        ? undefined
        : optionalText(values.providerTemplateId),
      variablesSchema: JSON.stringify(nextVariablesSchema),
      configPayload: JSON.stringify(nextConfigPayload)
    };
    const pendingEmailFiles = collectPendingEmailFiles(values);
    if (pendingEmailFiles.length > 0) {
      await onSubmit(payload, { pendingEmailFiles });
    } else {
      await onSubmit(payload);
    }
  }

  function applySmsRegion(region: SmsRegion) {
    if (region === 'HONG_KONG') {
      form.setFieldsValue({
        smsRegion: region,
        providerSendMode: 'DIRECT_CONTENT',
        providerTemplateId: undefined,
        signName: undefined,
        providerSmsType: form.getFieldValue('providerSmsType') || 'OTP'
      });
      return;
    }
    form.setFieldsValue({
      smsRegion: region,
      providerSendMode: 'TEMPLATE_CODE'
    });
  }

  function handleChannelsChange(nextChannels: MessageChannel[]) {
    const currentFormat = form.getFieldValue('contentFormat');
    if (currentFormat && !supportedContentFormats(nextChannels).includes(currentFormat)) {
      form.setFieldValue('contentFormat', undefined);
      message.warning('当前正文格式不支持新选择的通道，请重新选择正文格式');
    }
  }

  function applyPreset(presetKey?: string) {
    const preset = knownTriggerPresets.find((item) => item.key === presetKey);
    if (!preset) {
      return;
    }
    const region = preset.smsRegion;
    const emailConfig = parseEmailConfig(preset.configPayload);
    const presetTrigger = triggerDefinitions.find((definition) =>
      definition.kind === preset.triggerKind
      && definition.code === preset.triggerCode
      && definition.schemaVersion === preset.triggerSchemaVersion);
    form.setFieldsValue({
      presetKey,
      templateTriggerSelection: presetTrigger ? triggerSelectionValue(presetTrigger) : undefined,
      templateCode: preset.templateCode,
      templateName: preset.templateName,
      channels: [...preset.channels],
      contentFormat: 'PLAIN_TEXT',
      messageType: preset.messageType,
      languageTag: preset.languageTag,
      version: 1,
      bodyTemplate: preset.bodyTemplate,
      smsRegion: region,
      providerSendMode: region === 'HONG_KONG' ? 'DIRECT_CONTENT' : 'TEMPLATE_CODE',
      providerTemplateId: undefined,
      signName: configSignName(preset.configPayload),
      providerSmsType: region === 'HONG_KONG' ? 'OTP' : undefined,
      globalFrom: undefined,
      emailSignatureMode: emailConfig.signatureMode,
      emailSignatureContentTemplate: emailConfig.signatureContentTemplate,
      emailSignatureInlineImages: emailConfig.signatureInlineImages,
      emailAttachments: emailConfig.attachments
    });
    setVariablesSchema({ ...preset.variablesSchema });
    setConfigPayload({ ...preset.configPayload });
    setSelectedTrigger(presetTrigger);
    setSelectedVariableNames(presetTrigger
      ? defaultSelectedTemplateVariableNames(triggerTemplateVariables(presetTrigger))
      : []);
    setVariablesEditorKey((current) => current + 1);
    setConfigEditorKey((current) => current + 1);
  }

  function onTriggerSelect(optionValue?: string) {
    if (!optionValue) {
      setSelectedTrigger(undefined);
      setSelectedVariableNames([]);
      form.setFieldValue('templateTriggerSelection', undefined);
      return;
    }
    const triggerDefinition = triggerDefinitions.find((item) =>
      triggerSelectionValue(item) === optionValue);
    setSelectedTrigger(triggerDefinition);
    setSelectedVariableNames(triggerDefinition
      ? defaultSelectedTemplateVariableNames(triggerTemplateVariables(triggerDefinition))
      : []);
  }

  function applySelectedTriggerVariables() {
    const nextSchema = selectedTriggerVariables
      .filter((field) => selectedVariableNames.includes(field.fieldName))
      .reduce<Record<string, unknown>>((schema, field) => {
        schema[field.fieldName] = triggerVariableSchemaEntry(field);
        return schema;
    }, {});
    setVariablesSchema(nextSchema);
    setVariablesEditorKey((current) => current + 1);
  }

  function insertTemplateVariable(
    target: 'subjectTemplate' | 'bodyTemplate' | 'emailSignatureContentTemplate',
    field: TriggerVariableDefinition
  ) {
    const current = form.getFieldValue(target) as string | undefined;
    form.setFieldValue(target, `${current ?? ''}{{${field.fieldName}}}`);
    mergeTemplateVariableToSchema(field);
  }

  function mergeTemplateVariableToSchema(field: TriggerVariableDefinition) {
    setVariablesSchema((current) => ({
      ...current,
      [field.fieldName]: current[field.fieldName] ?? triggerVariableSchemaEntry(field)
    }));
    setVariablesEditorKey((current) => current + 1);
  }

  function renderVariableInsertButtons(target: 'subjectTemplate' | 'bodyTemplate' | 'emailSignatureContentTemplate') {
    if (availableTemplateVariables.length === 0) {
      return undefined;
    }
    const targetLabel = target === 'subjectTemplate'
      ? '标题'
      : target === 'bodyTemplate'
        ? '正文'
        : '签名';
    return (
      <Space size={8} wrap>
        {availableTemplateVariables.map((field) => (
          <Button
            key={`${target}-${field.fieldName}`}
            size="small"
            onClick={() => insertTemplateVariable(target, field)}
          >
            插入{targetLabel} {field.fieldName}
          </Button>
        ))}
      </Space>
    );
  }

  function handleTemplateInlineImageSelection(index: number, selection: NotificationFileSelection) {
    const inlineImages = form.getFieldValue('emailSignatureInlineImages') ?? [];
    const current = inlineImages[index] ?? {};
    const existingCids = inlineImages.flatMap((item: EmailInlineImageFormItem, itemIndex: number) => {
      const cid = itemIndex === index ? undefined : normalizeCid(item.cid);
      return cid ? [cid] : [];
    });
    const filename = selection.file?.originalFilename
      ?? selection.pendingFile?.name
      ?? selection.fileCode
      ?? current.fileCode;
    const cid = normalizeCid(current.cid) ?? generateCid(filename, existingCids);
    form.setFieldValue(['emailSignatureInlineImages', index], {
      ...current,
      ...selection,
      cid
    });
  }

  function insertTemplateInlineImage(index: number) {
    const inlineImages = form.getFieldValue('emailSignatureInlineImages') ?? [];
    const current = inlineImages[index] as EmailInlineImageFormItem | undefined;
    if (!current) {
      return;
    }
    const existingCids = inlineImages.flatMap((item: EmailInlineImageFormItem, itemIndex: number) => {
      const cid = itemIndex === index ? undefined : normalizeCid(item.cid);
      return cid ? [cid] : [];
    });
    const filename = current.file?.originalFilename
      ?? current.pendingFile?.name
      ?? current.fileCode
      ?? 'signature-image';
    const cid = normalizeCid(current.cid) ?? generateCid(filename, existingCids);
    form.setFieldValue(['emailSignatureInlineImages', index, 'cid'], cid);
    form.setFieldValue(
      'emailSignatureContentTemplate',
      insertCidImage(form.getFieldValue('emailSignatureContentTemplate'), cid, filename)
    );
  }

  function handleTemplateAttachmentSelection(index: number, selection: NotificationFileSelection) {
    const attachments = form.getFieldValue('emailAttachments') ?? [];
    const current = attachments[index] ?? {};
    form.setFieldValue(['emailAttachments', index], {
      ...current,
      ...selection
    });
  }

  const previewVariables = selectedTrigger?.sampleVariables ?? {};
  const previewSignature = emailSignatureMode === 'TEMPLATE_CUSTOM'
    ? {
      content: emailSignatureContentValue,
      inlineImages: emailSignatureInlineImages
        .filter((item): item is EmailInlineImageFormItem => item != null)
        .map((item, index) => ({
          cid: normalizeCid(item.cid) ?? `image-${index + 1}`,
          filename: item.file?.originalFilename
            ?? item.pendingFile?.name
            ?? item.fileCode
            ?? `签名图片 ${index + 1}`
        }))
    }
    : emailSignatureMode === 'ACCOUNT_DEFAULT'
      ? { content: '（发送时使用邮箱账号默认签名）' }
      : undefined;
  const previewAttachments = emailAttachments
    .filter((item): item is EmailAttachmentFormItem => item != null)
    .map((item, index) => ({
      filename: optionalText(item.displayName)
        ?? item.file?.originalFilename
        ?? item.pendingFile?.name
        ?? item.fileCode
        ?? item.variableName
        ?? `附件 ${index + 1}`,
      contentType: item.file?.contentType ?? item.pendingFile?.type ?? undefined
    }));
  const previewItems = channels.map((channel) => ({
    key: channel,
    label: channelLabel(channel),
    children: contentFormat ? (
      <NotificationTemplatePreview
        channel={channel}
        contentFormat={contentFormat}
        subject={subjectTemplateValue}
        body={bodyTemplateValue ?? ''}
        variables={previewVariables}
        emailSignature={channel === 'EMAIL' ? previewSignature : undefined}
        attachments={channel === 'EMAIL' ? previewAttachments : undefined}
      />
    ) : (
      <Alert type="warning" showIcon message="请选择正文格式后预览" />
    )
  }));

  const titleByMode: Record<MessageTemplateModalMode, string> = {
    create: '新增消息模板',
    edit: '编辑消息模板',
    view: '消息模板详情',
    revise: '新建下一版模板'
  };

  return (
    <>
    {navigation.hasRouter && <DraftRouteGuard blocked={open && (editor.dirty || editor.pending)} pending={open && editor.pending} />}
    <Drawer
      title={titleByMode[mode]}
      open={open}
      width={736}
      keyboard={!editor.pending}
      closable={!editor.pending}
      maskClosable={!editor.pending}
      destroyOnHidden
      onClose={() => void editor.close()}
      footer={
        readOnly ? (
          <Space wrap>
            {onCreateNextVersion && (template?.status === 'PUBLISHED' || template?.status === 'ARCHIVED') ? (
              <Button onClick={onCreateNextVersion}>基于此版本新建下一版</Button>
            ) : null}
            <Button type="primary" loading={editor.pending} onClick={() => void editor.submit(handleOk, form)}>关闭</Button>
          </Space>
        ) : (
          <Space wrap>
            <Button disabled={editor.pending} onClick={() => void editor.close()}>取消</Button>
            <Button type="primary" loading={editor.pending} onClick={() => void editor.submit(handleOk, form)}>保存</Button>
          </Space>
        )
      }
    >
      {editor.error && <Alert type="error" showIcon message={editor.error} />}
      {mode === 'revise' ? (
        <Alert
          type="info"
          showIcon
          style={{ marginBottom: 16 }}
          message="已发布模板不可原地修改"
          description="将基于当前内容创建同编码的更高版本草稿；保存后仍需手动发布，发布后规则会引用最新已发布版。"
        />
      ) : null}
      {mode === 'view' && template?.status === 'PUBLISHED' ? (
        <Alert
          type="warning"
          showIcon
          style={{ marginBottom: 16 }}
          message="已发布模板只读"
          description="如需变更正文或配置，请基于此版本新建下一版草稿后再发布。"
        />
      ) : null}

      <Form<MessageTemplateFormValues> scrollToFirstError={{ focus: true }}
        form={form}
        layout="vertical"
        preserve={false}
        disabled={(readOnly) || editor.pending}
        onValuesChange={(_, values) => {
          editor.markDirty();
          syncTemplateVariablesToSchema(
            values.subjectTemplate,
            values.bodyTemplate,
            values.emailSignatureContentTemplate
          );
        }}
      >
        <Row gutter={[24, 24]}>
          <Col xs={24}>
        {mode === 'create' ? (
          <Form.Item label="快速预设" name="presetKey">
            <Select
              allowClear
              placeholder="选择已知场景预设（可选）"
              options={knownTriggerPresets.map((preset) => ({
                label: preset.label,
                value: preset.key
              }))}
              onChange={(value) => applyPreset(value)}
            />
          </Form.Item>
        ) : null}

        {!readOnly ? (
          <>
            <NotificationCatalogNotice label="触发定义" progress={triggerCatalog} />
            <Form.Item
              label="触发定义"
              name="templateTriggerSelection"
              extra={
                triggerCatalog?.loading || triggerCatalog?.retry ? null : triggerDefinitions.length === 0
                  ? '触发目录为空时仍可手动维护变量 Schema'
                  : '选择触发定义后，可直接生成变量 Schema 并插入模板变量'
              }
            >
              <Select
                showSearch
                allowClear
                loading={triggerCatalog?.loading}
                placeholder="从触发目录选择变量来源（可选）"
                optionFilterProp="label"
                options={triggerOptions}
                onChange={(value) => onTriggerSelect(value)}
              />
            </Form.Item>
            {selectedTrigger ? (
              <Alert
                type="info"
                showIcon
                style={{ marginBottom: 16 }}
                message="可用变量"
                description={
                  <Space direction="vertical" size={8} style={{ width: '100%' }}>
                    <Typography.Text>
                      {selectedTrigger.displayName} · {selectedTrigger.sourceModule}
                    </Typography.Text>
                    {selectedTriggerVariables.length > 0 ? (
                      <>
                        <Checkbox.Group
                          value={selectedVariableNames}
                          onChange={(value) => setSelectedVariableNames(value.map(String))}
                        >
                          <Space direction="vertical" size={4}>
                            {selectedTriggerVariables.map((field) => (
                              <Checkbox key={field.fieldName} value={field.fieldName}>
                                <Space size={8} wrap>
                                  <Typography.Text code>{field.fieldName}</Typography.Text>
                                  <Typography.Text type="secondary">
                                    {field.description || field.fieldType}
                                  </Typography.Text>
                                  {field.required ? <Typography.Text type="secondary">必填</Typography.Text> : null}
                                </Space>
                              </Checkbox>
                            ))}
                          </Space>
                        </Checkbox.Group>
                        <Space size={8} wrap>
                          <Button
                            size="small"
                            onClick={applySelectedTriggerVariables}
                            disabled={(selectedVariableNames.length === 0) || editor.pending}
                          >
                            应用变量 Schema
                          </Button>
                        </Space>
                      </>
                    ) : (
                      <Typography.Text type="secondary">该触发暂无可用于模板的变量</Typography.Text>
                    )}
                  </Space>
                }
              />
            ) : null}
          </>
        ) : null}

        <Row gutter={12}>
          <Col span={12}>
            <Form.Item
              label="模板编码"
              name="templateCode"
              extra={
                lockTemplateCode
                  ? (mode === 'revise' ? '沿用原编码，通过版本号区分' : '编码创建后不可修改')
                  : '留空则按名称自动生成'
              }
            >
              <Input disabled={(lockTemplateCode) || editor.pending} placeholder="例如 verification_sms_code" />
            </Form.Item>
          </Col>
          <Col span={12}>
            <Form.Item label="作用域" name="ownerScope" rules={[{ required: true }]}>
              <Select disabled={mode !== 'create'} options={[{ label: '当前应用', value: 'APP' }, { label: '当前租户', value: 'TENANT' }]} />
            </Form.Item>
            <Form.Item label="模板名称" name="templateName" rules={[{ required: true, whitespace: true }]}>
              <Input placeholder="展示名称" />
            </Form.Item>
          </Col>
        </Row>

        <Row gutter={12}>
          <Col span={8}>
            <Form.Item label="渠道" name="channels" rules={[{ required: true, message: '请选择渠道' }]}>
              <Select
                mode="multiple"
                options={channelOptions}
                placeholder="选择渠道"
                onChange={(value: MessageChannel[]) => handleChannelsChange(value)}
              />
            </Form.Item>
          </Col>
          <Col span={8}>
            <Form.Item label="消息类型" name="messageType" rules={[{ required: true }]}>
              <Select options={messageTypeOptions} />
            </Form.Item>
          </Col>
          <Col span={8}>
            <Form.Item
              label="正文格式"
              name="contentFormat"
              rules={[{ required: true, message: '请选择正文格式' }]}
            >
              <Select options={contentFormatOptions} placeholder="选择正文格式" />
            </Form.Item>
          </Col>
        </Row>

        <Row gutter={12}>
          <Col span={12}>
            <Form.Item label="语言" name="languageTag" rules={[{ required: true }]}>
              <Select options={languageTagOptions} />
            </Form.Item>
          </Col>
          <Col span={12}>
            <Form.Item
              label="版本号"
              name="version"
              extra={mode === 'revise' ? '默认原版本 + 1，可按需调整' : undefined}
            >
              <InputNumber disabled={mode === 'edit' || readOnly || editor.pending} min={1} style={{ width: '100%' }} />
            </Form.Item>
          </Col>
        </Row>

        <Form.Item
          label="标题模板"
          name="subjectTemplate"
          extra={renderVariableInsertButtons('subjectTemplate')}
        >
          <Input placeholder="邮件/站内信标题，支持 {{variable}}" />
        </Form.Item>
        <Form.Item
          label="正文模板"
          name="bodyTemplate"
          rules={[{ required: true, whitespace: true }]}
          extra={renderVariableInsertButtons('bodyTemplate')}
        >
          <Input.TextArea rows={4} placeholder="正文内容，支持 {{variable}}" />
        </Form.Item>

        {includesSms ? (
          <Alert
            type="info"
            showIcon
            style={{ marginBottom: 16 }}
            message="短信渠道"
            description={
              isHongKong
                ? '香港模板强制直发正文（DIRECT_CONTENT），勿与大陆模板共用；规则请单独绑定。国际通道按 +852 自动路由，默认不写 providerRoute。'
                : '大陆默认使用供应商模板码模式：填写 providerTemplateId，并在配置中声明 providerParameterKeys。签名在扩展配置写入 signName（按模板配置，必填于当前阿里云封装通道）。'
            }
          />
        ) : null}

        {includesSms ? (
          <>
            <Row gutter={12}>
              <Col span={12}>
                <Form.Item label="短信区域" name="smsRegion" rules={[{ required: true }]}>
                  <Select
                    options={smsRegionOptions}
                    onChange={(value: SmsRegion) => applySmsRegion(value)}
                  />
                </Form.Item>
              </Col>
              <Col span={12}>
                <Form.Item label="短信发送模式" name="providerSendMode" rules={[{ required: true }]}>
                  <Select options={smsProviderSendModeOptions} disabled={(isHongKong) || editor.pending} />
                </Form.Item>
              </Col>
            </Row>
            {isHongKong ? (
              <Row gutter={12}>
                <Col span={12}>
                  <Form.Item
                    label="国际短信类型"
                    name="providerSmsType"
                    rules={[{ required: true, message: '请选择国际短信类型' }]}
                  >
                    <Select options={providerSmsTypeOptions} />
                  </Form.Item>
                </Col>
                <Col span={12}>
                  <Form.Item
                    label="国际发件人 From"
                    name="globalFrom"
                    extra="可选；留空则使用服务端 globalFrom 默认值"
                  >
                    <Input placeholder="例如 SaaSForge" allowClear />
                  </Form.Item>
                </Col>
              </Row>
            ) : (
              <Row gutter={12}>
                <Col span={12}>
                  <Form.Item
                    label="供应商模板 ID"
                    name="providerTemplateId"
                    rules={
                      !readOnly && providerSendMode === 'TEMPLATE_CODE'
                        ? [{ required: true, whitespace: true, message: '请填写供应商模板 ID' }]
                        : undefined
                    }
                    extra="对应阿里云/封装平台 templateCode"
                  >
                    <Input placeholder="例如 SMS_123456" />
                  </Form.Item>
                </Col>
                <Col span={12}>
                  <Form.Item
                    label="短信签名 signName"
                    name="signName"
                    rules={
                      !readOnly
                        ? [{ required: true, whitespace: true, message: '请填写短信签名' }]
                        : undefined
                    }
                    extra="写入 configPayload.signName"
                  >
                    <Input placeholder="例如 SaaSForge" />
                  </Form.Item>
                </Col>
              </Row>
            )}
          </>
        ) : null}

        {includesEmail ? (
          <>
            <Alert
              type="info"
              showIcon
              style={{ marginBottom: 16 }}
              message="邮件渠道"
              description="邮件配置会写入 configPayload.email；附件发送前会由服务端按文件绑定、类型、大小和 sha256 再校验一次。"
            />
            <Row gutter={12}>
              <Col span={12}>
                <Form.Item label="签名模式" name="emailSignatureMode" rules={[{ required: true }]}>
                  <Select options={emailSignatureModeOptions} />
                </Form.Item>
              </Col>
            </Row>
            {emailSignatureMode === 'TEMPLATE_CUSTOM' ? (
              <>
                <Form.Item
                  label="自定义签名模板"
                  name="emailSignatureContentTemplate"
                  rules={[
                    {
                      required: true,
                      whitespace: true,
                      message: '请填写自定义签名模板'
                    }
                  ]}
                  extra={renderVariableInsertButtons('emailSignatureContentTemplate')}
                >
                  <Input.TextArea rows={3} placeholder="支持 {{variable}}，HTML 模式会进行服务端安全清洗" />
                </Form.Item>
                {contentFormat !== 'PLAIN_TEXT' ? (
                  <Form.Item
                    label="签名图片"
                    extra='HTML 签名中用 <img src="cid:signature-logo"> 引用；最多 5 张'
                  >
                    <Form.List name="emailSignatureInlineImages">
                      {(fields, { add, remove }) => (
                        <Space direction="vertical" size={12} style={{ width: '100%' }}>
                          {fields.length === 0 ? (
                            <Typography.Text type="secondary">暂无签名图片</Typography.Text>
                          ) : null}
                          {fields.map((field, index) => (
                            <div
                              key={field.key}
                              style={{
                                border: '1px solid #f0f0f0',
                                borderRadius: 8,
                                padding: 12
                              }}
                            >
                              <Row gutter={12} align="top">
                                <Col span={21}>
                                  <Typography.Text strong>签名图片 {index + 1}</Typography.Text>
                                  <Form.Item noStyle shouldUpdate>
                                    {() => (
                                      <NotificationFileCodePicker
                                        value={form.getFieldValue(['emailSignatureInlineImages', field.name])}
                                        bizType="message_template"
                                        bizId={templateFileBizId}
                                        bizRole="email_signature_image"
                                        filePurpose="notification_email_attachment"
                                        accept="image/png,image/jpeg,image/gif,image/webp"
                                        uploadLabel="上传签名图片"
                                        selectLabel="选择已有图片"
                                        manualLabel={`签名图片 ${index + 1} 文件编码`}
                                        uploadDisabledReason="新建模板保存后才能选择已有图片"
                                        disabled={(readOnly) || editor.pending}
                                        previewImage
                                        onChange={(selection) => handleTemplateInlineImageSelection(field.name, selection)}
                                      />
                                    )}
                                  </Form.Item>
                                  <Space style={{ marginTop: 8 }} wrap>
                                    <Button
                                      size="small"
                                      type="dashed"
                                      icon={<PlusOutlined />}
                                      disabled={(readOnly) || editor.pending}
                                      aria-label={`插入签名图片 ${index + 1} 到自定义签名`}
                                      onClick={() => insertTemplateInlineImage(field.name)}
                                    >
                                      插入到自定义签名
                                    </Button>
                                    <details>
                                      <summary>高级 CID</summary>
                                      <Form.Item
                                        label="CID（自动生成，可调整）"
                                        name={[field.name, 'cid']}
                                        rules={[
                                          { required: true, whitespace: true, message: '请填写 CID' },
                                          {
                                            pattern: emailInlineImageCidPattern,
                                            message: 'CID 只能包含字母、数字、点、下划线和短横线，最多 80 位'
                                          }
                                        ]}
                                        style={{ marginTop: 8, marginBottom: 0 }}
                                      >
                                        <Input
                                          aria-label={`签名图片 ${index + 1} CID`}
                                          placeholder="signature-logo"
                                        />
                                      </Form.Item>
                                    </details>
                                  </Space>
                                </Col>
                                <Col span={3}>
                                  <Button
                                    danger
                                    icon={<DeleteOutlined />}
                                    aria-label={`删除签名图片 ${index + 1}`}
                                    onClick={() => remove(field.name)}
                                  />
                                </Col>
                              </Row>
                            </div>
                          ))}
                          {!readOnly ? (
                            <Button
                              icon={<PlusOutlined />}
                              disabled={(fields.length >= 5) || editor.pending}
                              onClick={() => add()}
                            >
                              新增签名图片
                            </Button>
                          ) : null}
                        </Space>
                      )}
                    </Form.List>
                  </Form.Item>
                ) : null}
              </>
            ) : null}
            <Form.Item
              label="邮件附件"
              extra="固定附件用于服务说明等模板文件；上下文附件从事件变量读取 fileCode/fileId，并按业务绑定校验。"
            >
              <Form.List name="emailAttachments">
                {(fields, { add, remove }) => (
                  <Space direction="vertical" size={12} style={{ width: '100%' }}>
                    {fields.length === 0 ? (
                      <Typography.Text type="secondary">暂无邮件附件</Typography.Text>
                    ) : null}
                    {fields.map((field, index) => {
                      const attachmentSource = emailAttachments[field.name]?.source ?? 'STATIC_FILE';
                      return (
                        <div
                          key={field.key}
                          style={{
                            border: '1px solid #f0f0f0',
                            borderRadius: 8,
                            padding: 12
                          }}
                        >
                          <Row gutter={12} align="top">
                            <Col span={8}>
                              <Form.Item
                                label="附件来源"
                                name={[field.name, 'source']}
                                rules={[{ required: true, message: '请选择附件来源' }]}
                              >
                                <Select
                                  aria-label={`邮件附件 ${index + 1} 来源`}
                                  options={emailAttachmentSourceOptions}
                                />
                              </Form.Item>
                            </Col>
                            <Col span={8}>
                              <Form.Item
                                label="显示文件名"
                                name={[field.name, 'displayName']}
                                extra="可选；留空使用文件原名"
                              >
                                <Input
                                  aria-label={`邮件附件 ${index + 1} 显示文件名`}
                                  placeholder="例如 审核报告.pdf"
                                />
                              </Form.Item>
                            </Col>
                            <Col span={5}>
                              <Form.Item
                                label="必填附件"
                                name={[field.name, 'required']}
                                valuePropName="checked"
                              >
                                <Checkbox>必填</Checkbox>
                              </Form.Item>
                            </Col>
                            <Col span={3}>
                              <Button
                                danger
                                icon={<DeleteOutlined />}
                                aria-label={`删除邮件附件 ${index + 1}`}
                                onClick={() => remove(field.name)}
                              />
                            </Col>
                          </Row>
                          {attachmentSource === 'CONTEXT_FILE' ? (
                            <>
                              <Row gutter={12}>
                                <Col span={12}>
                                  <Form.Item
                                    label="文件变量名"
                                    name={[field.name, 'variableName']}
                                    rules={[
                                      {
                                        required: true,
                                        whitespace: true,
                                        message: '请填写文件变量名'
                                      }
                                    ]}
                                  >
                                    <AutoComplete
                                      aria-label={`邮件附件 ${index + 1} 文件变量名`}
                                      options={templateVariableOptions}
                                      filterOption={filterAutoCompleteOption}
                                      placeholder="例如 reportFileCode"
                                    />
                                  </Form.Item>
                                </Col>
                                <Col span={12}>
                                  <Form.Item
                                    label="业务角色 bizRole"
                                    name={[field.name, 'bizRole']}
                                    rules={[
                                      {
                                        required: true,
                                        whitespace: true,
                                        message: '请填写业务角色'
                                      }
                                    ]}
                                  >
                                    <Input
                                      aria-label={`邮件附件 ${index + 1} 业务角色`}
                                      placeholder="例如 document_report"
                                    />
                                  </Form.Item>
                                </Col>
                              </Row>
                              <Row gutter={12}>
                                <Col span={12}>
                                  <Form.Item
                                    label="业务类型字段"
                                    name={[field.name, 'bizTypeField']}
                                    rules={[
                                      {
                                        required: true,
                                        whitespace: true,
                                        message: '请填写业务类型字段'
                                      }
                                    ]}
                                  >
                                    <AutoComplete
                                      aria-label={`邮件附件 ${index + 1} 业务类型字段`}
                                      options={templateVariableOptions}
                                      filterOption={filterAutoCompleteOption}
                                      placeholder="例如 bizType"
                                    />
                                  </Form.Item>
                                </Col>
                                <Col span={12}>
                                  <Form.Item
                                    label="业务 ID 字段"
                                    name={[field.name, 'bizIdField']}
                                    rules={[
                                      {
                                        required: true,
                                        whitespace: true,
                                        message: '请填写业务 ID 字段'
                                      }
                                    ]}
                                  >
                                    <AutoComplete
                                      aria-label={`邮件附件 ${index + 1} 业务 ID 字段`}
                                      options={templateVariableOptions}
                                      filterOption={filterAutoCompleteOption}
                                      placeholder="例如 bizId"
                                    />
                                  </Form.Item>
                                </Col>
                              </Row>
                            </>
                          ) : (
                            <Form.Item label="固定附件文件" required>
                              <Form.Item noStyle shouldUpdate>
                                {() => (
                                  <NotificationFileCodePicker
                                    value={form.getFieldValue(['emailAttachments', field.name])}
                                    bizType="message_template"
                                    bizId={templateFileBizId}
                                    bizRole="email_attachment"
                                    filePurpose="notification_email_attachment"
                                    uploadLabel="上传附件"
                                    selectLabel="选择已有附件"
                                    manualLabel={`邮件附件 ${index + 1} 文件编码`}
                                    uploadDisabledReason="新建模板保存后才能选择已有附件"
                                    disabled={(readOnly) || editor.pending}
                                    onChange={(selection) => handleTemplateAttachmentSelection(field.name, selection)}
                                  />
                                )}
                              </Form.Item>
                            </Form.Item>
                          )}
                        </div>
                      );
                    })}
                    {!readOnly ? (
                      <Button
                        icon={<PlusOutlined />}
                        onClick={() => add({ source: 'STATIC_FILE', required: true })}
                      >
                        新增邮件附件
                      </Button>
                    ) : null}
                  </Space>
                )}
              </Form.List>
            </Form.Item>
          </>
        ) : null}

        <Form.Item
          label="变量 Schema"
          required={!readOnly}
          extra='例如 {"code":{"type":"string","required":true}}；仅 type / required 生效，其它字段忽略'
        >
          {readOnly ? (
            <Input.TextArea
              rows={6}
              readOnly
              value={JSON.stringify(variablesSchema, null, 2)}
            />
          ) : (
            <JsonObjectEditor
                onEdit={editor.markDirty}
              key={`variables-${variablesEditorKey}`}
              ref={variablesSchemaRef}
              value={variablesSchema}
              onChange={setVariablesSchema}
              addButtonLabel="新增变量"
              emptyText="暂无变量定义"
              ariaLabelPrefix="变量 Schema"
            />
          )}
        </Form.Item>

        <Form.Item
          label="配置 Payload"
          required={!readOnly}
          extra={
            isHongKong
              ? '香港示例：{"providerSendMode":"DIRECT_CONTENT","providerSmsType":"OTP"}'
              : '短信模板码模式示例：{"providerSendMode":"TEMPLATE_CODE","providerParameterKeys":["code"]}'
          }
        >
          {readOnly ? (
            <Input.TextArea
              rows={6}
              readOnly
              value={JSON.stringify(configPayload, null, 2)}
            />
          ) : (
            <JsonObjectEditor
                onEdit={editor.markDirty}
              key={`config-${configEditorKey}`}
              ref={configPayloadRef}
              value={configPayload}
              onChange={setConfigPayload}
              addButtonLabel="新增配置项"
              emptyText="暂无配置"
              ariaLabelPrefix="配置 Payload"
            />
          )}
        </Form.Item>
          </Col>
          <Col xs={24}>
            <div style={{ position: 'sticky', top: 16 }}>
              <Typography.Title level={3} className="console-section-heading">实时预览</Typography.Title>
              {previewItems.length > 0 ? (
                <ConsoleTabs tabListLabel="消息模板实时预览" items={previewItems} />
              ) : (
                <Alert type="info" showIcon message="选择渠道后显示预览" />
              )}
            </div>
          </Col>
        </Row>
      </Form>
    </Drawer>
    </>
  );
}

function optionalText(value?: string) {
  const normalized = value?.trim();
  return normalized || undefined;
}

function parseJsonObject(value?: string): Record<string, unknown> {
  if (!value || !value.trim()) {
    return {};
  }
  try {
    const parsed = JSON.parse(value) as unknown;
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
      return parsed as Record<string, unknown>;
    }
  } catch {
    // fall through
  }
  return {};
}

function parseEmailConfig(config: Record<string, unknown>): {
  signatureMode: EmailSignatureMode;
  signatureContentTemplate?: string;
  signatureInlineImages: EmailInlineImageFormItem[];
  attachments: EmailAttachmentFormItem[];
} {
  const email = toRecord(config.email);
  if (!email) {
    return {
      signatureMode: 'NONE',
      signatureContentTemplate: undefined,
      signatureInlineImages: [],
      attachments: []
    };
  }
  const signature = toRecord(email.signature);
  return {
    signatureMode: parseEmailSignatureMode(signature?.mode),
    signatureContentTemplate: typeof signature?.contentTemplate === 'string'
      ? signature.contentTemplate
      : undefined,
    signatureInlineImages: Array.isArray(signature?.inlineImages)
      ? signature.inlineImages.flatMap(parseEmailInlineImage)
      : [],
    attachments: Array.isArray(email.attachments)
      ? email.attachments.flatMap(parseEmailAttachment)
      : []
  };
}

function parseEmailInlineImage(value: unknown): EmailInlineImageFormItem[] {
  const raw = toRecord(value);
  if (!raw) {
    return [];
  }
  const cid = typeof raw.cid === 'string' ? raw.cid : undefined;
  const fileCode = typeof raw.fileCode === 'string' ? raw.fileCode : undefined;
  return cid && fileCode ? [{ cid, fileCode }] : [];
}

function parseEmailAttachment(value: unknown): EmailAttachmentFormItem[] {
  const raw = toRecord(value);
  if (!raw) {
    return [];
  }
  const source = parseEmailAttachmentSource(raw.source);
  const binding = toRecord(raw.binding);
  return [{
    source,
    fileCode: typeof raw.fileCode === 'string' ? raw.fileCode : undefined,
    variableName: typeof raw.variableName === 'string' ? raw.variableName : undefined,
    displayName: typeof raw.displayName === 'string' ? raw.displayName : undefined,
    required: typeof raw.required === 'boolean' ? raw.required : true,
    bizTypeField: typeof binding?.bizTypeField === 'string' ? binding.bizTypeField : undefined,
    bizIdField: typeof binding?.bizIdField === 'string' ? binding.bizIdField : undefined,
    bizRole: typeof binding?.bizRole === 'string' ? binding.bizRole : undefined
  }];
}

function buildEmailConfig(values: MessageTemplateFormValues) {
  const signatureMode = values.emailSignatureMode ?? 'NONE';
  const signature: Record<string, unknown> = { mode: signatureMode };
  if (signatureMode === 'TEMPLATE_CUSTOM') {
    signature.contentTemplate = optionalText(values.emailSignatureContentTemplate);
    const inlineImages = values.contentFormat !== 'PLAIN_TEXT'
      ? normalizeEmailInlineImages(values.emailSignatureInlineImages)
      : [];
    if (inlineImages.length > 0) {
      signature.inlineImages = inlineImages;
    }
  }
  const attachments = normalizeEmailAttachments(values.emailAttachments);
  return {
    signature,
    ...(attachments.length > 0 ? { attachments } : {})
  };
}

function collectPendingEmailFiles(values: MessageTemplateFormValues): PendingEmailTemplateFileUpload[] {
  const signatureFiles = values.emailSignatureMode === 'TEMPLATE_CUSTOM'
      && values.contentFormat !== 'PLAIN_TEXT'
    ? (values.emailSignatureInlineImages ?? []).flatMap<PendingEmailTemplateFileUpload>((item, index) => {
      const cid = normalizeCid(item.cid);
      return item.pendingFile && cid
        ? [{
          kind: 'SIGNATURE_IMAGE',
          index,
          cid,
          file: item.pendingFile
        }]
        : [];
    })
    : [];
  const attachmentFiles = (values.emailAttachments ?? []).flatMap<PendingEmailTemplateFileUpload>((item, index) => {
    const source = item.source ?? 'STATIC_FILE';
    if (source !== 'STATIC_FILE' || !item.pendingFile) {
      return [];
    }
    return [{
      kind: 'STATIC_ATTACHMENT',
      index,
      file: item.pendingFile,
      displayName: optionalText(item.displayName),
      required: item.required !== false
    }];
  });
  return [...signatureFiles, ...attachmentFiles];
}

function normalizeEmailInlineImages(items?: EmailInlineImageFormItem[]): Array<Record<string, string>> {
  return (items ?? []).flatMap<Record<string, string>>((item) => {
    const cid = optionalText(item.cid);
    const fileCode = optionalText(item.fileCode);
    return cid && fileCode ? [{ cid, fileCode }] : [];
  });
}

function normalizeEmailAttachments(items?: EmailAttachmentFormItem[]): Array<Record<string, unknown>> {
  return (items ?? []).flatMap<Record<string, unknown>>((item) => {
    const source = item.source ?? 'STATIC_FILE';
    const displayName = optionalText(item.displayName);
    const required = item.required !== false;
    if (source === 'CONTEXT_FILE') {
      const variableName = optionalText(item.variableName);
      const bizTypeField = optionalText(item.bizTypeField);
      const bizIdField = optionalText(item.bizIdField);
      const bizRole = optionalText(item.bizRole);
      if (!variableName || !bizTypeField || !bizIdField || !bizRole) {
        return [];
      }
      return [{
        source,
        variableName,
        ...(displayName ? { displayName } : {}),
        required,
        binding: {
          bizTypeField,
          bizIdField,
          bizRole
        }
      }];
    }
    const fileCode = optionalText(item.fileCode);
    if (!fileCode) {
      return [];
    }
    return [{
      source: 'STATIC_FILE' as const,
      fileCode,
      ...(displayName ? { displayName } : {}),
      required
    }];
  });
}

function parseEmailSignatureMode(value: unknown): EmailSignatureMode {
  if (value === 'ACCOUNT_DEFAULT' || value === 'TEMPLATE_CUSTOM' || value === 'NONE') {
    return value;
  }
  return 'NONE';
}

function parseEmailAttachmentSource(value: unknown): EmailAttachmentSource {
  return value === 'CONTEXT_FILE' ? 'CONTEXT_FILE' : 'STATIC_FILE';
}

function toRecord(value: unknown): Record<string, unknown> | undefined {
  if (value && typeof value === 'object' && !Array.isArray(value)) {
    return value as Record<string, unknown>;
  }
  return undefined;
}

function configSignName(config: Record<string, unknown>) {
  if (typeof config.signName === 'string') {
    return config.signName;
  }
  if (typeof config.providerSignName === 'string') {
    return config.providerSignName;
  }
  return undefined;
}

export function contentFormatLabel(format: MessageContentFormat) {
  return {
    PLAIN_TEXT: '纯文本',
    MARKDOWN: 'Markdown',
    HTML: 'HTML'
  }[format];
}

function triggerSelectionValue(trigger: TriggerDefinition) {
  return `${trigger.kind}::${trigger.code}::${trigger.schemaVersion}::${trigger.outcome ?? ''}`;
}

function triggerTemplateVariables(triggerDefinition: TriggerDefinition): TriggerVariableDefinition[] {
  return mergeTemplateVariableDefinitions([
    ...eventPayloadVariables(triggerDefinition),
    ...(Array.isArray(triggerDefinition.resolvedTemplateVariables)
      ? triggerDefinition.resolvedTemplateVariables
      : []),
    ...(Array.isArray(triggerDefinition.templateVariables)
      ? triggerDefinition.templateVariables
      : [])
  ]);
}

function eventPayloadVariables(triggerDefinition: TriggerDefinition): TriggerVariableDefinition[] {
  if (Array.isArray(triggerDefinition.eventPayloadVariables)
    && triggerDefinition.eventPayloadVariables.length > 0) {
    return triggerDefinition.eventPayloadVariables;
  }
  return triggerDefinition.fields
    .filter((field) => field.templateAllowed || field.conditionAllowed)
    .map((field) => ({
      fieldName: field.fieldName,
      fieldType: field.fieldType,
      required: field.required,
      description: field.description
    }));
}

function defaultSelectedTemplateVariableNames(fields: TriggerVariableDefinition[]) {
  return fields
    .filter((field) => field.required)
    .map((field) => field.fieldName);
}

function schemaTemplateVariables(schema: Record<string, unknown>): TriggerVariableDefinition[] {
  return Object.entries(schema).flatMap(([fieldName, value]) => {
    if (!isTemplateVariableName(fieldName)) {
      return [];
    }
    const rawValue = value && typeof value === 'object' && !Array.isArray(value)
      ? value as Record<string, unknown>
      : {};
    return [{
      fieldName,
      fieldType: typeof rawValue.type === 'string' && rawValue.type.trim()
        ? rawValue.type.trim().toUpperCase()
        : 'STRING',
      required: typeof rawValue.required === 'boolean' ? rawValue.required : true,
      description: typeof rawValue.description === 'string' ? rawValue.description : undefined
    }];
  });
}

function mergeTemplateVariableDefinitions(fields: TriggerVariableDefinition[]) {
  const names = new Set<string>();
  return fields.filter((field) => {
    if (names.has(field.fieldName)) {
      return false;
    }
    names.add(field.fieldName);
    return true;
  });
}

function schemaWithTemplateVariables(
  current: Record<string, unknown>,
  templateValues: Array<string | undefined>,
  triggerVariables: TriggerVariableDefinition[]
) {
  const variableNames = extractTemplateVariableNames(templateValues);
  if (variableNames.length === 0) {
    return { schema: current, changed: false };
  }
  let changed = false;
  const nextSchema = { ...current };
  variableNames.forEach((fieldName) => {
    if (Object.prototype.hasOwnProperty.call(nextSchema, fieldName)) {
      return;
    }
    const triggerVariable = triggerVariables.find((field) => field.fieldName === fieldName);
    nextSchema[fieldName] = triggerVariable
      ? triggerVariableSchemaEntry(triggerVariable)
      : defaultTemplateVariableSchemaEntry();
    changed = true;
  });
  return { schema: changed ? nextSchema : current, changed };
}

function extractTemplateVariableNames(templateValues: Array<string | undefined>) {
  const names = new Set<string>();
  templateValues.forEach((value) => {
    const matches = (value ?? '').matchAll(/\{\{\s*([A-Za-z_][A-Za-z0-9_]*)\s*\}\}/g);
    Array.from(matches).forEach((match) => {
      names.add(match[1]);
    });
  });
  return [...names];
}

function isTemplateVariableName(value: string) {
  return /^[A-Za-z_][A-Za-z0-9_]*$/.test(value);
}

function triggerVariableSchemaEntry(field: TriggerVariableDefinition) {
  return {
    type: field.fieldType.toLowerCase(),
    required: field.required,
    ...(field.description ? { description: field.description } : {})
  };
}

function defaultTemplateVariableSchemaEntry() {
  return {
    type: 'string',
    required: true
  };
}

function filterAutoCompleteOption(inputValue: string, option?: { value?: string; label?: unknown }) {
  const keyword = inputValue.trim().toLowerCase();
  if (!keyword) {
    return true;
  }
  const label = typeof option?.label === 'string' ? option.label : '';
  return `${option?.value ?? ''} ${label}`.toLowerCase().includes(keyword);
}
