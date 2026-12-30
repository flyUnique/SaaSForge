import { useFormListFocus } from '../../shared/hooks/useFormListFocus';
import { Alert, Button, Card, Col, ConfigProvider, Form, Row, Select, Space, Switch, Typography } from 'antd';
import { MinusCircleOutlined, PlusOutlined } from '@ant-design/icons';
import { useMemo, type MutableRefObject } from 'react';
import type {
  RecipientStrategyEstimatePayload,
  RecipientStrategyEstimateResult,
  RecipientLookupDefinition,
  RecipientStrategyDefinition,
  TriggerDefinition
} from '../../shared/api/notificationApi';
import type { JsonObjectEditorHandle } from '../../shared/ui/JsonEditor/JsonObjectEditor';
import { JsonObjectEditor } from '../../shared/ui/JsonEditor/JsonObjectEditor';
import { channelOptions } from './messageCatalog';
import {
  isIamAudienceDefinition,
  isFixedRecipientsDefinition,
  isBizReferenceRecipientDefinition,
  isTriggerFieldRecipientDefinition,
  defaultRecipientStrategyConfig,
  defaultRecipientStrategyChannels,
  fixedRecipientChannels,
  recipientChannelIssue,
  filterRecipientStrategiesForTrigger
} from './notificationRecipientModel';
import type { MessageEventRuleFormValues } from './notificationCompositionModel';
import type { IamAudienceOptionsState } from './useNotificationAudience';
import { useNotificationAudience } from './useNotificationAudience';
import {
  BizReferenceRecipientConfigEditor,
  TriggerFieldRecipientConfigEditor,
  FixedRecipientsConfigEditor,
  IamAudienceConfigEditor
} from './NotificationRecipientEditors';

type StrategiesProps = {
  editingDisabled: boolean;
  availableRecipientStrategies: RecipientStrategyDefinition[];
  recipientLookups: RecipientLookupDefinition[];
  selectedTrigger?: TriggerDefinition;
  watchedBizType?: string;
  onEstimateRecipientStrategy?: (
    payload: RecipientStrategyEstimatePayload
  ) => Promise<RecipientStrategyEstimateResult> | RecipientStrategyEstimateResult;
  onEdit: () => void;
  strategyEditorRefs: MutableRefObject<Record<number, JsonObjectEditorHandle | null>>;
};

export function NotificationRecipientStrategies({
  editingDisabled,
  availableRecipientStrategies,
  recipientLookups,
  selectedTrigger,
  watchedBizType,
  onEstimateRecipientStrategy,
  onEdit,
  strategyEditorRefs
}: StrategiesProps) {
  const form = Form.useFormInstance<MessageEventRuleFormValues>();
  const listFocus = useFormListFocus();
  const strategies = Form.useWatch('recipientStrategies', form) ?? [];
  const needsAudience = strategies.some((row) =>
    isIamAudienceDefinition(availableRecipientStrategies.find((item) => item.strategyType === row?.strategyType))
  );
  const audience = useNotificationAudience(needsAudience);
  const selectableRecipientStrategies = useMemo(
    () => filterRecipientStrategiesForTrigger(availableRecipientStrategies, selectedTrigger),
    [availableRecipientStrategies, selectedTrigger]
  );
  const recipientStrategyOptions = useMemo(
    () =>
      selectableRecipientStrategies.map((item) => ({
        label: `${item.displayName} (${item.strategyType})`,
        value: item.strategyType
      })),
    [selectableRecipientStrategies]
  );

  function applyRecipientStrategyDefinition(index: number, strategyType: string) {
    const definition = availableRecipientStrategies.find((item) => item.strategyType === strategyType);
    const config = defaultRecipientStrategyConfig(definition, selectedTrigger, recipientLookups, watchedBizType);
    const channels = defaultRecipientStrategyChannels(
      definition,
      config,
      recipientLookups,
      selectedTrigger,
      watchedBizType
    );
    form.setFieldValue(['recipientStrategies', index, 'channels'], channels);
    form.setFieldValue(['recipientStrategies', index, 'configPayload'], config);
  }

  return (
    <ConfigProvider componentDisabled={editingDisabled}>
      <Typography.Title level={5} style={{ marginTop: 24 }}>
        收件人策略
      </Typography.Title>
      <Form.List name="recipientStrategies">
        {(fields, { add, remove }) => (
          <Space direction="vertical" style={{ width: '100%' }} size={12}>
            {fields.map((field) => {
              const strategyType = form.getFieldValue(['recipientStrategies', field.name, 'strategyType']) as
                | string
                | undefined;
              const definition = availableRecipientStrategies.find((item) => item.strategyType === strategyType);
              return (
                <Card
                  key={field.key}
                  size="small"
                  title={`策略 #${field.name + 1}`}
                  extra={
                    fields.length > 1 ? (
                      <Button type="link" danger icon={<MinusCircleOutlined aria-hidden />} onClick={() => {
                        listFocus.removing(field.name, fields.length);
                        remove(field.name);
                      }}>
                        删除
                      </Button>
                    ) : null
                  }
                >
                  <Row gutter={12}>
                    <Col xs={24} sm={12} ref={listFocus.bind(field.name)}>
                      <Form.Item
                        {...field}
                        name={[field.name, 'strategyType']}
                        label="策略类型"
                        rules={[
                          { required: true, message: '请选择策略' },
                          {
                            validator: (_, value) => {
                              const known = availableRecipientStrategies.some((item) => item.strategyType === value);
                              if (known && !selectableRecipientStrategies.some((item) => item.strategyType === value)) {
                                return Promise.reject(new Error('该策略与当前触发定义不匹配，请重新选择。'));
                              }
                              return Promise.resolve();
                            }
                          }
                        ]}
                      >
                        <Select
                          showSearch
                          optionFilterProp="label"
                          options={recipientStrategyOptions}
                          placeholder="从策略目录选择"
                          onChange={(value) => applyRecipientStrategyDefinition(field.name, value)}
                        />
                      </Form.Item>
                    </Col>
                    <Col xs={24} sm={8}>
                      <Form.Item
                        {...field}
                        name={[field.name, 'channels']}
                        label="渠道"
                        rules={[
                          { required: true, message: '请选择渠道' },
                          { validator: async (_, value) => {
                            const config = form.getFieldValue(['recipientStrategies', field.name, 'configPayload']);
                            const issue = recipientChannelIssue(definition, config, value);
                            if (issue) throw new Error(issue);
                          } }
                        ]}
                      >
                        <Select
                          mode="multiple"
                          options={
                            definition
                              ? channelOptions.filter((option) => definition.supportedChannels.includes(option.value))
                              : channelOptions
                          }
                        />
                      </Form.Item>
                    </Col>
                    <Col xs={24} sm={4}>
                      <Form.Item {...field} name={[field.name, 'required']} label="必填" valuePropName="checked">
                        <Switch />
                      </Form.Item>
                    </Col>
                  </Row>
                  {definition?.description ? (
                    <Alert
                      type="info"
                      showIcon
                      style={{ marginBottom: 12 }}
                      message={definition.displayName}
                      description={definition.description}
                    />
                  ) : null}
                  {definition && !selectableRecipientStrategies.includes(definition) && (
                    <Alert
                      type="warning"
                      showIcon
                      message="该策略不适用于当前触发定义，原配置已保留，请重新选择策略或切回原触发定义。"
                    />
                  )}
                  <Form.Item name={[field.name, 'configPayload']} noStyle>
                    <RecipientConfiguration
                      key={strategyType || 'none'}
                      index={field.name}
                      definition={definition}
                      disabled={editingDisabled}
                      recipientLookups={recipientLookups}
                      selectedTrigger={selectedTrigger}
                      bizType={watchedBizType}
                      onEstimate={onEstimateRecipientStrategy}
                      onEdit={onEdit}
                      options={audience}
                      register={(handle) => {
                        strategyEditorRefs.current[field.name] = handle;
                      }}
                    />
                  </Form.Item>
                </Card>
              );
            })}
            <Button
              type="dashed"
              block
              icon={<PlusOutlined aria-hidden />}
              ref={listFocus.bind('add')}
              onClick={() => {
                listFocus.adding(fields.length);
                add({
                  strategyType: '',
                  configPayload: {},
                  channels: ['SMS'],
                  required: true
                });
              }}
            >
              新增收件人策略
            </Button>
          </Space>
        )}
      </Form.List>
    </ConfigProvider>
  );
}

// Form.List moves configPayload with its strategy. An unfinished JSON row belongs to
// its keyed editor until explicitly validated, even if the row index changes.
function RecipientConfiguration({
  index,
  definition,
  disabled,
  value,
  onChange,
  recipientLookups,
  selectedTrigger,
  bizType,
  options,
  onEstimate,
  onEdit,
  register
}: {
  index: number;
  definition?: RecipientStrategyDefinition;
  disabled: boolean;
  value?: Record<string, unknown>;
  onChange?: (value: Record<string, unknown>) => void;
  recipientLookups: RecipientLookupDefinition[];
  selectedTrigger?: TriggerDefinition;
  bizType?: string;
  options: IamAudienceOptionsState;
  onEstimate?: StrategiesProps['onEstimateRecipientStrategy'];
  onEdit: () => void;
  register: (handle: JsonObjectEditorHandle | null) => void;
}) {
  const form = Form.useFormInstance<MessageEventRuleFormValues>();
  const idPrefix = 'strategy-' + index;
  const config = value ?? definition?.defaultConfigPayload ?? emptyConfig;
  const update = (next: Record<string, unknown>) => {
    onChange?.(next);
    const channels = isFixedRecipientsDefinition(definition)
      ? fixedRecipientChannels(next)
      : defaultRecipientStrategyChannels(definition, next, recipientLookups, selectedTrigger, bizType);
    form.setFieldValue(['recipientStrategies', index, 'channels'], channels);
  };

  const schema = definition?.configUiSchema;
  if (schema?.hidden === true || schema?.editor === 'NONE') {
    return <Typography.Text type="secondary">{typeof schema.emptyText === 'string' ? schema.emptyText : '该策略无需配置'}</Typography.Text>;
  }
  if (isIamAudienceDefinition(definition))
    return (
      <IamAudienceConfigEditor
        disabled={disabled}
        idPrefix={idPrefix + '-iam-audience'}
        value={config}
        options={options}
        onChange={(next) => onChange?.(next)}
        onEstimate={
          onEstimate && definition
            ? (configPayload) => onEstimate({ strategyType: definition.strategyType, configPayload })
            : undefined
        }
      />
    );
  if (isFixedRecipientsDefinition(definition))
    return <FixedRecipientsConfigEditor idPrefix={idPrefix + '-fixed-recipients'} value={config} onChange={update} />;
  if (isBizReferenceRecipientDefinition(definition))
    return (
      <BizReferenceRecipientConfigEditor
        disabled={disabled}
        idPrefix={idPrefix + '-biz-reference-recipient'}
        value={config}
        recipientLookups={recipientLookups}
        triggerDefinition={selectedTrigger}
        bizType={bizType}
        onChange={update}
      />
    );
  if (isTriggerFieldRecipientDefinition(definition))
    return (
      <TriggerFieldRecipientConfigEditor
        disabled={disabled}
        idPrefix={idPrefix + '-trigger-recipient'}
        value={config}
        triggerDefinition={selectedTrigger}
        onChange={update}
      />
    );
  return (
    <>
      <Typography.Text type="secondary">策略配置 Payload</Typography.Text>
      <div style={{ marginTop: 8 }}>
        <JsonObjectEditor
          ref={register}
          disabled={disabled}
          value={config}
          onEdit={onEdit}
          addButtonLabel="新增配置项"
          ariaLabelPrefix={`策略${index + 1}配置`}
          emptyText={definition && Object.keys(definition.configSchema).length === 0 ? '该策略无需配置' : '暂无配置'}
        />
      </div>
    </>
  );
}

const emptyConfig = {};
