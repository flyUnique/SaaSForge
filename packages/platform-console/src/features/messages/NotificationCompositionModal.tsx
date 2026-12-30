import { IntegerFormItem } from '../../shared/design/IntegerFormItem';
import { NotificationCatalogNotice } from './NotificationCatalogNotice';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { NotificationMqTargetSelect } from './NotificationMqTargetSelect';
import type { NotificationMqTargetSelectHandle } from './NotificationMqTargetSelect';
import { ApiError } from '../../shared/api/httpClient';
import { useMessageManagementPermission } from './useMessageManagementPermission';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { Alert, Button, Col, Form, Input, Row, Select, Space, Typography } from 'antd';
import { useEffect, useMemo, useRef, useState } from 'react';
import type {
  CreateMessageEventRulePayload,
  SendManualNotificationPayload,
  MessageChannel,
  NotificationMetadataOwnerScope,
  MessageEventRule,
  MessageEventRuleValidationResult,
  MessageTriggerKind,
  RecipientStrategyEstimatePayload,
  RecipientStrategyEstimateResult,
  RecipientLookupDefinition,
  RecipientStrategyDefinition,
  TriggerDefinition,
  UpdateMessageEventRulePayload
} from '../../shared/api/notificationApi';
import type { JsonObjectEditorHandle } from '../../shared/ui/JsonEditor/JsonObjectEditor';
import { jsonObjectField, JsonObjectEditor } from '../../shared/ui/JsonEditor/JsonObjectEditor';
import { knownTriggerPresets, messageTypeOptions } from './messageCatalog';
import { useAuth } from '../auth/AuthProvider';
import { toTemplateBindingFormItem, normalizeTemplateBinding } from './notificationTemplateModel';
import { NotificationTemplateBindings } from './NotificationTemplateBindings';
import type { RecipientStrategyFormItem } from './notificationRecipientModel';
import {
  defaultRecipientStrategyConfig,
  defaultRecipientStrategyChannels,
  triggerRecommendedStrategyTypes,
  filterRecipientStrategiesForTrigger,
  recipientStrategyPayload
} from './notificationRecipientModel';
import type { MessageEventRuleFormValues, NotificationCatalogState } from './notificationCompositionModel';
import {
  notificationCatalogLabels,
  initialCompositionValues,
  rulePayload,
  defaultContextEnrichments,
  triggerSelectionValue,
  ruleSection
} from './notificationCompositionModel';
import { optionalText } from './messageObjectValues';
import { NotificationRecipientStrategies } from './NotificationRecipientStrategies';
import { NotificationTriggerFields } from './NotificationTriggerFields';

export type NotificationCompositionModalProps = {
  catalog?: NotificationCatalogState;
  manual?: {
    locked: boolean;
    terminalMessage?: string;
    onRetry?: () => Promise<void>;
    onSubmit: (payload: Omit<SendManualNotificationPayload, 'idempotencyKey'>) => Promise<void>;
  };
  ownerScope: NotificationMetadataOwnerScope;
  open: boolean;
  saving: boolean;
  editingRule: MessageEventRule | null;
  triggerDefinitions: TriggerDefinition[];
  recipientStrategies: RecipientStrategyDefinition[];
  recipientLookups?: RecipientLookupDefinition[];
  publishedTemplateOptions: Array<{ label: string; value: string; channels: MessageChannel[] }>;
  onOwnerScopeChange?: (scope: NotificationMetadataOwnerScope) => void;
  onCancel: () => void;
  onSubmit?: (payload: CreateMessageEventRulePayload | UpdateMessageEventRulePayload) => Promise<void> | void;
  onValidate?: (
    payload: CreateMessageEventRulePayload | UpdateMessageEventRulePayload
  ) => Promise<MessageEventRuleValidationResult> | MessageEventRuleValidationResult;
  onEstimateRecipientStrategy?: (
    payload: RecipientStrategyEstimatePayload
  ) => Promise<RecipientStrategyEstimateResult> | RecipientStrategyEstimateResult;
};

export function NotificationCompositionModal(props: NotificationCompositionModalProps) {
  const { sessionVersion } = useAuth();
  if (!props.open) return null;
  const subject = props.manual ? 'manual' : (props.editingRule?.id ?? 'new-rule');
  return <CompositionEditor key={JSON.stringify([sessionVersion, subject])} {...props} />;
}

function CompositionEditor({
  catalog,
  manual,
  ownerScope,
  open,
  saving,
  editingRule,
  triggerDefinitions,
  recipientStrategies,
  recipientLookups = [],
  publishedTemplateOptions,
  onOwnerScopeChange,
  onCancel,
  onSubmit,
  onValidate,
  onEstimateRecipientStrategy
}: NotificationCompositionModalProps) {
  const isManual = Boolean(manual);
  const failedCatalogs = catalog?.errors.filter((key) => !isManual || key !== 'triggers') ?? [];
  const strategiesUnavailable = Boolean(catalog?.loading) || failedCatalogs.includes('strategies');
  const [form] = Form.useForm<MessageEventRuleFormValues>();
  const mqTarget = useRef<NotificationMqTargetSelectHandle>(null);
  const variablesEditor = useRef<JsonObjectEditorHandle>(null);
  const [activeSection, setActiveSection] = useState('basic');
  const [initialValues] = useState(() => initialCompositionValues(editingRule, ownerScope, isManual));
  const editor = useEditorInteraction({ open, busy: saving, onClose: onCancel });
  const canManage = useMessageManagementPermission();
  const initialPublication = useRef(editingRule?.publicationVersion);
  const changed = initialPublication.current !== editingRule?.publicationVersion;
  const writable = canManage && !changed;
  const allowed = useRef(writable);
  allowed.current = writable;
  const editingDisabled = !writable || editor.pending || Boolean(manual?.locked);
  const navigation = useDraftNavigationGuard(editor.dirty, undefined, { pending: editor.pending });
  const recipientSection = useRef<HTMLDivElement>(null);
  const [fieldFocus, setFieldFocus] = useState<{ name: (string | number)[] }>();
  useEffect(() => {
    if (!fieldFocus || !open || editingDisabled) return;
    const frame = window.requestAnimationFrame(() => {
      setFieldFocus(undefined);
      const [section, index, field] = fieldFocus.name;
      // Nested recipient controls belong to configPayload and have no individual Form field.
      if (section === 'recipientStrategies' && (field === 'channels' || field === 'configPayload')) {
        const invalid = recipientSection.current?.querySelector<HTMLInputElement>(
          `input[id^="strategy-${index}-"][aria-invalid="true"]:not(:disabled)`
        );
        if (invalid) {
          invalid.focus();
          return;
        }
      }
      const name = section === 'recipientStrategies' && field === 'configPayload'
        ? [section, index, 'strategyType']
        : fieldFocus.name;
      form.scrollToField(name, { focus: true, block: 'center' });
    });
    return () => window.cancelAnimationFrame(frame);
  }, [activeSection, fieldFocus, form, open, editingDisabled]);
  function revealField(name: (string | number)[]) {
    setActiveSection(manual && ruleSection(String(name[0])) === 'trigger' ? 'basic' : ruleSection(String(name[0])));
    setFieldFocus({ name });
  }
  const [validationResult, setValidationResult] = useState<MessageEventRuleValidationResult | null>(null);
  const strategyEditorRefs = useRef<Record<number, JsonObjectEditorHandle | null>>({});
  const triggerKind = Form.useWatch('triggerKind', form);
  const triggerCode = Form.useWatch('triggerCode', form);
  const triggerSchemaVersion = Form.useWatch('triggerSchemaVersion', form);
  const triggerOutcome = Form.useWatch('triggerOutcome', form);
  const watchedBizType = Form.useWatch('bizType', form);
  const triggerOptions = useMemo(
    () =>
      triggerDefinitions
        .filter((item) => !triggerKind || item.kind === triggerKind)
        .map((item) => ({
          label: `${item.displayName} (${item.code} · v${item.schemaVersion})`,
          value: triggerSelectionValue(item)
        })),
    [triggerDefinitions, triggerKind]
  );

  const selectedTrigger = useMemo(
    () =>
      triggerDefinitions.find(
        (item) =>
          item.kind === triggerKind &&
          item.code === triggerCode &&
          item.schemaVersion === triggerSchemaVersion &&
          (item.outcome ?? '') === (triggerOutcome ?? '')
      ),
    [triggerCode, triggerDefinitions, triggerKind, triggerOutcome, triggerSchemaVersion]
  );

  const availableRecipientStrategies = recipientStrategies;

  function markDirty() {
    editor.markDirty();
    editor.setError(undefined);
    setValidationResult(null);
  }

  function applyPreset(presetKey?: string) {
    const preset = knownTriggerPresets.find((item) => item.key === presetKey);
    if (!preset) {
      return;
    }
    const rulePreset = preset.rulePreset;
    form.setFieldsValue({
      presetKey,
      ruleCode: editingRule ? editingRule.ruleCode : (rulePreset?.ruleCode ?? preset.ruleCode),
      ruleName: rulePreset?.ruleName ?? preset.ruleName,
      triggerSelection: triggerSelectionValue({
        kind: preset.triggerKind,
        code: preset.triggerCode,
        schemaVersion: preset.triggerSchemaVersion,
        outcome: undefined
      }),
      triggerKind: preset.triggerKind,
      triggerCode: preset.triggerCode,
      triggerSchemaVersion: preset.triggerSchemaVersion,
      triggerOutcome: undefined,
      bizType: rulePreset?.bizType,
      bizId: rulePreset?.bizId,
      priority: rulePreset?.priority ?? 100,
      rateLimitSeconds: preset.rateLimitSeconds,
      templateBindings: rulePreset?.templateBindings?.map(toTemplateBindingFormItem) ?? [
        {
          channel: 'SMS',
          templateCode: preset.templateCode,
          required: true
        }
      ],
      recipientStrategies: [
        {
          strategyType: preset.recipientStrategyType,
          configPayload: {},
          channels: ['SMS'],
          required: true
        }
      ],
      contextEnrichments: []
    });
  }

  function onTriggerSelect(optionValue?: string) {
    if (!optionValue) {
      form.setFieldsValue({
        triggerSelection: undefined,
        triggerCode: '',
        triggerSchemaVersion: 1,
        triggerOutcome: undefined,
        contextEnrichments: []
      });
      return;
    }
    const [kind, code, schemaVersion, outcome] = optionValue.split('::');
    const nextSchemaVersion = Number(schemaVersion) || 1;
    const nextOutcome = outcome || undefined;
    const triggerDefinition = triggerDefinitions.find(
      (item) =>
        item.kind === kind &&
        item.code === code &&
        item.schemaVersion === nextSchemaVersion &&
        (item.outcome ?? '') === (nextOutcome ?? '')
    );
    const nextValues: Partial<
      Pick<
        MessageEventRuleFormValues,
        'triggerSelection' | 'triggerKind' | 'triggerCode' | 'triggerSchemaVersion' | 'triggerOutcome' | 'bizType'
      >
    > = {
      triggerSelection: optionValue,
      triggerKind: kind as MessageTriggerKind,
      triggerCode: code,
      triggerSchemaVersion: nextSchemaVersion,
      triggerOutcome: nextOutcome
    };
    if (!editingRule && triggerDefinition?.defaultBizType && !optionalText(form.getFieldValue('bizType'))) {
      nextValues.bizType = triggerDefinition.defaultBizType;
    }
    form.setFieldsValue(nextValues);
    applyTriggerRecommendations(triggerDefinition, nextValues.bizType ?? form.getFieldValue('bizType'));
  }

  function applyTriggerRecommendations(triggerDefinition?: TriggerDefinition, bizType?: string) {
    if (editingRule || !triggerDefinition) {
      return;
    }
    const triggerRecipientStrategies = filterRecipientStrategiesForTrigger(
      availableRecipientStrategies,
      triggerDefinition
    );
    const recommendedDefinitions = triggerRecommendedStrategyTypes(triggerDefinition)
      .map((strategyType) => triggerRecipientStrategies.find((item) => item.strategyType === strategyType))
      .filter((item): item is RecipientStrategyDefinition => Boolean(item));
    const currentStrategies = form.getFieldValue('recipientStrategies') as
      | MessageEventRuleFormValues['recipientStrategies']
      | undefined;
    form.setFieldValue('contextEnrichments', defaultContextEnrichments(triggerDefinition));
    if (!currentStrategies?.some((item) => item.strategyType) && recommendedDefinitions.length > 0) {
      const definition = recommendedDefinitions[0];
      const configPayload = defaultRecipientStrategyConfig(definition, triggerDefinition, recipientLookups, bizType);
      // setFieldValue on the list alone retains errors on previously validated child fields.
      form.setFieldsValue({
        recipientStrategies: [
          {
            strategyType: definition.strategyType,
            channels: defaultRecipientStrategyChannels(
              definition,
              configPayload,
              recipientLookups,
              triggerDefinition,
              bizType
            ),
            required: true
          }
        ]
      });
      form.setFieldValue(['recipientStrategies', 0, 'configPayload'], configPayload);
    }
  }

  async function submitManual(send: () => Promise<void>, isCurrent: () => boolean) {
    try {
      await send();
      if (isCurrent()) editor.markClean();
    } catch (error) {
      if (!isCurrent()) return;
      if (!manual?.locked && error instanceof ApiError && (error.status === 400 || error.status === 422)) {
        editor.setError(error.message + '。请求未受理，请修改后再发送。');
        return;
      }
      const reason = error instanceof Error ? error.message : '请稍后重试。';
      editor.setError(`发送受理暂未确认，输入已保留。${reason} 重试会沿用本次发送内容。`);
    }
  }

  async function handleOk(ownsEditor: () => boolean) {
    const isCurrent = () => ownsEditor() && allowed.current;
    if (!isCurrent() || manual?.terminalMessage || (strategiesUnavailable && !manual?.locked)) return;
    if (manual?.locked && manual.onRetry) {
      await submitManual(manual.onRetry, isCurrent);
      return;
    }
    let values: MessageEventRuleFormValues;
    try {
      values = await form.validateFields();
    } catch (failure) {
      const first = (failure as { errorFields?: { name: (string | number)[] }[] }).errorFields?.[0];
      if (first && isCurrent()) revealField(first.name);
      return;
    }
    if (!isCurrent()) return;
    try {
      mqTarget.current?.validate();
    } catch (failure) {
      revealField(['mqBindingCode']);
      editor.setError(failure instanceof Error ? failure.message : '请先核对 MQ 发送目标。');
      return;
    }

    const recipientStrategiesPayload: RecipientStrategyFormItem[] = [];
    for (const [index, item] of values.recipientStrategies.entries()) {
      const definition = availableRecipientStrategies.find((strategy) => strategy.strategyType === item.strategyType);
      try {
        recipientStrategiesPayload.push(
          recipientStrategyPayload(item, definition, recipientLookups, selectedTrigger, values.bizType, () =>
            strategyEditorRefs.current[index]?.validate()
          )
        );
      } catch {
        revealField(['recipientStrategies', index, 'configPayload']);
        editor.setError(`收件人策略 #${index + 1} 配置有误，请检查当前分区。`);
        return;
      }
    }

    if (manual) {
      let variables: Record<string, unknown>;
      try {
        variables = variablesEditor.current?.validate() ?? {};
        if (Object.values(variables).some((value) => typeof value !== 'string'))
          throw new Error('通知变量必须全部为字符串。');
      } catch (failure) {
        revealField(['variables']);
        editor.setError(failure instanceof Error ? failure.message : '请检查通知变量。');
        return;
      }
      await submitManual(
        () =>
          manual.onSubmit({
            messageType: values.messageType ?? 'TRANSACTIONAL',
            variables: variables as Record<string, string>,
            bizType: values.bizType?.trim() ?? '',
            bizId: values.bizId?.trim() ?? '',
            rateLimitSeconds: values.rateLimitSeconds ?? 0,
            templateBindings: values.templateBindings.map(normalizeTemplateBinding),
            recipientStrategies: recipientStrategiesPayload,
            mqBindingCode: values.mqBindingCode ?? null
          }),
        isCurrent
      );
      return;
    }

    const payload = rulePayload(values, Boolean(editingRule), recipientStrategiesPayload);
    setValidationResult(null);
    if (onValidate) {
      try {
        const nextValidationResult = await onValidate(payload);
        if (!isCurrent()) return;
        setValidationResult(nextValidationResult);
        if (!nextValidationResult.valid) {
          const field = nextValidationResult.issues[0]?.field;
          if (field)
            revealField(
              field
                .replace(/\[(\d+)\]/g, '.$1')
                .split('.')
                .map((part) => (/^\d+$/.test(part) ? Number(part) : part))
            );
          return;
        }
      } catch {
        if (!isCurrent()) return;
        setValidationResult({
          valid: false,
          issues: [
            {
              field: 'rule',
              errorCode: 'NOTIFICATION_RULE_VALIDATE_FAILED',
              message: '规则配置体检失败，请稍后重试'
            }
          ],
          warnings: []
        });
        return;
      }
    }
    if (!isCurrent()) return;
    if (!onSubmit) throw new Error('规则保存入口不可用。');
    await onSubmit(payload);
    if (isCurrent()) editor.markClean();
  }

  return (
    <>
      {navigation.hasRouter && <DraftRouteGuard blocked={editor.dirty} pending={editor.pending} />}
      <Drawer
        maskClosable={!editor.pending}
        keyboard={!editor.pending}
        closable={!editor.pending}
        title={manual ? '手动发送' : !canManage ? '查看事件规则' : editingRule ? '编辑事件规则' : '新增事件规则'}
        open={open}
        width={736}
        destroyOnHidden
        onClose={() => void editor.close()}
        footer={
          <Space wrap>
            <Button disabled={editor.pending} onClick={() => void editor.close()}>
              {!writable || manual?.terminalMessage ? '关闭' : '取消'}
            </Button>
            {writable && (
              <Button
                type="primary"
                loading={editor.pending}
                disabled={Boolean(manual?.terminalMessage) || (strategiesUnavailable && !manual?.locked)}
                onClick={() => void editor.submit(handleOk, form)}
              >
                {manual ? '发送通知' : '保存草稿'}
              </Button>
            )}
          </Space>
        }
      >
        {!canManage && <Alert type="info" showIcon message="当前仅可查看，管理通知需要相应权限和全部数据范围。" />}
        {changed && (
          <Alert type="warning" showIcon message="该规则已有新版本，输入已保留。请先复制修改，再重新打开最新版本。" />
        )}
        {catalog && failedCatalogs.length > 0 && !manual?.locked && (
          <Alert
            type="warning"
            showIcon
            message={
              failedCatalogs.map((key) => notificationCatalogLabels[key]).join('、') + '目录加载失败，已保留输入。'
            }
            action={
              <Button loading={catalog.loading} onClick={() => void catalog.retry()}>
                重试加载目录
              </Button>
            }
          />
        )}
        {manual?.terminalMessage && <Alert type="error" showIcon message={manual.terminalMessage} />}
        {editor.error && <Alert type="error" showIcon message={editor.error} />}
        <Form<MessageEventRuleFormValues>
          disabled={editingDisabled}
          scrollToFirstError={{ focus: true }}
          onValuesChange={markDirty}
          form={form}
          initialValues={initialValues}
          layout="vertical"
          preserve={false}
        >
          {validationResult && (!validationResult.valid || validationResult.warnings.length > 0) ? (
            <Alert
              type={validationResult.valid ? 'warning' : 'error'}
              showIcon
              style={{ marginBottom: 16 }}
              message={validationResult.valid ? '配置体检有提醒' : '配置体检未通过'}
              description={renderValidationResultDescription(validationResult)}
            />
          ) : null}
          <ConsoleTabs tabListLabel={manual ? '手动发送设置' : '事件规则设置'}
            activeKey={activeSection}
            onChange={setActiveSection}
            items={[
              {
                key: 'basic',
                label: manual ? '发送内容' : '基础规则',
                forceRender: true,
                children: (
                  <>
                    {!manual && !editingRule ? (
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

                    {manual ? (
                      <>
                        <Form.Item label="消息类型" name="messageType" rules={[{ required: true }]}>
                          <Select options={messageTypeOptions} />
                        </Form.Item>
                        <Row gutter={12}>
                          <Col xs={24} sm={12}>
                            <Form.Item
                              label="业务类型 bizType"
                              name="bizType"
                              rules={[{ required: true, whitespace: true, message: '请输入业务类型' }]}
                            >
                              <Input />
                            </Form.Item>
                          </Col>
                          <Col xs={24} sm={12}>
                            <Form.Item
                              label="业务 ID bizId"
                              name="bizId"
                              rules={[{ required: true, whitespace: true, message: '请输入业务 ID' }]}
                            >
                              <Input />
                            </Form.Item>
                          </Col>
                        </Row>
                        <Form.Item {...jsonObjectField('通知变量')} name="variables">
                          <JsonObjectEditor
                            ref={variablesEditor}
                            disabled={editingDisabled}
                            onEdit={markDirty}
                            ariaLabelPrefix="通知变量"
                            addButtonLabel="新增变量"
                          />
                        </Form.Item>
                        <IntegerFormItem label="限流秒数" name="rateLimitSeconds" min={0} required={false} />
                      </>
                    ) : (
                      <>
                        <Row gutter={12}>
                          <Col xs={24} sm={8}>
                            <Form.Item
                              label="规则编码"
                              name="ruleCode"
                              rules={[{ required: true, whitespace: true }]}
                              extra={editingRule ? '编码创建后不可修改' : undefined}
                            >
                              <Input
                                disabled={Boolean(editingRule) || editingDisabled}
                                placeholder="例如 verification_sms_code_requested"
                              />
                            </Form.Item>
                          </Col>
                          <Col xs={24} sm={10}>
                            <Form.Item label="作用域" name="ownerScope" rules={[{ required: true }]}>
                              <Select
                                disabled={Boolean(editingRule) || editingDisabled}
                                onChange={onOwnerScopeChange}
                                options={[
                                  { label: '当前应用', value: 'APP' },
                                  { label: '当前租户', value: 'TENANT' }
                                ]}
                              />
                            </Form.Item>
                            <Form.Item label="规则名称" name="ruleName" rules={[{ required: true, whitespace: true }]}>
                              <Input placeholder="展示名称" />
                            </Form.Item>
                          </Col>
                          <Col xs={24} sm={6}>
                            <IntegerFormItem
                              label="规则优先级"
                              name="priority"
                              min={0}
                              inputProps={{ style: { width: '100%' }, placeholder: '100' }}
                            />
                          </Col>
                        </Row>
                      </>
                    )}
                    <Form.Item label="MQ 发送目标" name="mqBindingCode">
                      <NotificationMqTargetSelect
                        ref={mqTarget}
                        active={open}
                        identity={manual ? 'manual' : (editingRule?.id ?? 'new-rule')}
                        disabled={editingDisabled}
                      />
                    </Form.Item>
                  </>
                )
              },
              {
                key: 'trigger',
                label: '触发与上下文',
                forceRender: true,
                children: (
                  <NotificationTriggerFields
                    catalogEmpty={!triggerDefinitions.length}
                    selectedTrigger={selectedTrigger}
                    triggerOptions={triggerOptions}
                    availableRecipientStrategies={availableRecipientStrategies}
                    onTriggerSelect={onTriggerSelect}
                  />
                )
              },
              {
                key: 'templates',
                label: '模板绑定',
                forceRender: true,
                children: (
                  <>
                    {!manual?.locked && <NotificationCatalogNotice label="已发布模板" progress={catalog?.templates} />}
                    <NotificationTemplateBindings
                      editingDisabled={editingDisabled}
                      publishedTemplateOptions={publishedTemplateOptions}
                      onEdit={markDirty}
                    />
                  </>
                )
              },
              {
                key: 'recipients',
                label: '收件人策略',
                forceRender: true,
                children: (
                  <div ref={recipientSection}>
                    <NotificationRecipientStrategies
                      editingDisabled={editingDisabled || strategiesUnavailable}
                      availableRecipientStrategies={availableRecipientStrategies}
                      recipientLookups={recipientLookups}
                      selectedTrigger={selectedTrigger}
                      watchedBizType={watchedBizType}
                      onEstimateRecipientStrategy={writable ? onEstimateRecipientStrategy : undefined}
                      strategyEditorRefs={strategyEditorRefs}
                      onEdit={markDirty}
                    />
                  </div>
                )
              }
            ].filter((item) => !manual || item.key !== 'trigger')}
          />
        </Form>
      </Drawer>
    </>
  );
}

function renderValidationResultDescription(result: MessageEventRuleValidationResult) {
  const rows = [...result.issues, ...result.warnings];
  if (rows.length === 0) {
    return undefined;
  }
  return (
    <Space direction="vertical" size={4}>
      {rows.map((item, index) => (
        <Typography.Text key={`${item.errorCode}-${index}`}>
          {item.field ? `${item.field} · ` : ''}
          {item.errorCode}: {item.message}
        </Typography.Text>
      ))}
    </Space>
  );
}
