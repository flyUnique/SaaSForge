import { useFormListFocus } from '../../shared/hooks/useFormListFocus';
import { Alert, AutoComplete, Button, Card, Col, Form, Input, InputNumber, Row, Select, Space, Typography } from 'antd';
import { MinusCircleOutlined, PlusOutlined } from '@ant-design/icons';
import type { RecipientStrategyDefinition, TriggerDefinition } from '../../shared/api/notificationApi';
import { triggerKindOptions } from './messageCatalog';
import { triggerConditionFieldNames } from './triggerDefinitionFields';
import type { SelectOption } from './notificationRecipientModel';
import { fieldNameFilterOption, recommendedStrategyLabels } from './notificationRecipientModel';
import { IntegerFormItem } from '../../shared/design/IntegerFormItem';
import type { MessageEventRuleFormValues } from './notificationCompositionModel';
import {
  defaultContextEnrichment,
  defaultContextEnrichmentIdField,
  defaultContextEnrichmentVariables,
  contextEnrichmentOptions,
  contextEnrichmentIdFieldOptions,
  contextEnrichmentVariableOptions,
  triggerTemplateVariableNames
} from './notificationCompositionModel';

export function NotificationTriggerFields({
  selectedTrigger,
  triggerOptions,
  catalogEmpty,
  availableRecipientStrategies,
  onTriggerSelect
}: {
  catalogEmpty: boolean;
  selectedTrigger?: TriggerDefinition;
  triggerOptions: SelectOption[];
  availableRecipientStrategies: RecipientStrategyDefinition[];
  onTriggerSelect: (value?: string) => void;
}) {
  const form = Form.useFormInstance<MessageEventRuleFormValues>();
  const listFocus = useFormListFocus();
  return (
    <>
      <Row gutter={12}>
        <Col xs={24} sm={8}>
          <Form.Item label="触发类型" name="triggerKind" rules={[{ required: true }]}>
            <Select
              options={triggerKindOptions}
              onChange={() => {
                form.setFieldsValue({
                  triggerSelection: undefined,
                  triggerCode: '',
                  triggerSchemaVersion: 1,
                  triggerOutcome: undefined,
                  contextEnrichments: []
                });
              }}
            />
          </Form.Item>
        </Col>
        <Col xs={24} sm={16}>
          <Form.Item
            label="触发定义"
            name="triggerSelection"
            rules={[{ required: true, message: '请从触发目录选择' }]}
            extra={
              catalogEmpty ? '触发目录为空，请确认后端已注册 notification 可触发事件' : '只能从目录选择，不支持手填编码'
            }
          >
            <Select
              showSearch
              allowClear
              placeholder={triggerOptions.length === 0 ? '当前类型下暂无可选触发' : '从已注册触发目录选择'}
              optionFilterProp="label"
              options={triggerOptions}
              onChange={(value) => onTriggerSelect(value)}
            />
          </Form.Item>
        </Col>
      </Row>

      <Row gutter={12}>
        <Col xs={24} sm={12}>
          <Form.Item label="触发编码" name="triggerCode" rules={[{ required: true, whitespace: true }]}>
            <Input disabled placeholder="由触发定义自动填充" />
          </Form.Item>
        </Col>
        <Col xs={24} sm={6}>
          <Form.Item label="Schema 版本" name="triggerSchemaVersion" rules={[{ required: true }]}>
            <InputNumber disabled min={1} style={{ width: '100%' }} />
          </Form.Item>
        </Col>
        <Col xs={24} sm={6}>
          <Form.Item label="动作 Outcome" name="triggerOutcome">
            <Input disabled placeholder="仅 ACTION 自动填充" />
          </Form.Item>
        </Col>
      </Row>

      {selectedTrigger ? (
        <Alert
          type="info"
          showIcon
          style={{ marginBottom: 16 }}
          message={`${selectedTrigger.displayName} · ${selectedTrigger.sourceModule}`}
          description={
            <Space direction="vertical" size={2}>
              {selectedTrigger.description ? <Typography.Text>{selectedTrigger.description}</Typography.Text> : null}
              <Typography.Text>
                模板变量：{triggerTemplateVariableNames(selectedTrigger).join(', ') || '无'}
              </Typography.Text>
              <Typography.Text>
                条件字段：{triggerConditionFieldNames(selectedTrigger).join(', ') || '无'}
              </Typography.Text>
              <Typography.Text>
                推荐策略：{recommendedStrategyLabels(selectedTrigger, availableRecipientStrategies).join(', ') || '无'}
              </Typography.Text>
            </Space>
          }
        />
      ) : null}

      {selectedTrigger && (selectedTrigger.availableContextEnrichers?.length ?? 0) > 0 ? (
        <>
          <Typography.Title level={5}>上下文增强</Typography.Title>
          <Alert type="info" showIcon style={{ marginBottom: 12 }} message="按事件字段关联查询额外模板变量" />
          <Form.List name="contextEnrichments">
            {(fields, { add, remove }) => (
              <Space direction="vertical" style={{ width: '100%' }} size={12}>
                {fields.map((field) => (
                  <Card
                    key={field.key}
                    size="small"
                    title={`增强 #${field.name + 1}`}
                    extra={
                      <Button type="link" danger icon={<MinusCircleOutlined aria-hidden />} onClick={() => {
                        listFocus.removing(field.name, fields.length);
                        remove(field.name);
                      }}>
                        删除
                      </Button>
                    }
                  >
                    <Form.Item noStyle shouldUpdate>
                      {() => {
                        const enricherType = form.getFieldValue(['contextEnrichments', field.name, 'enricherType']) as
                          | string
                          | undefined;
                        const definition =
                          selectedTrigger.availableContextEnrichers?.find(
                            (item) => item.enricherType === enricherType
                          ) ?? selectedTrigger.availableContextEnrichers?.[0];
                        return (
                          <Row gutter={12}>
                            <Col xs={24} sm={8} ref={listFocus.bind(field.name)}>
                              <Form.Item
                                {...field}
                                name={[field.name, 'enricherType']}
                                label="增强器"
                                rules={[{ required: true, message: '请选择增强器' }]}
                              >
                                <Select
                                  options={contextEnrichmentOptions(selectedTrigger)}
                                  onChange={(nextEnricherType) => {
                                    const nextDefinition = selectedTrigger.availableContextEnrichers?.find(
                                      (item) => item.enricherType === nextEnricherType
                                    );
                                    form.setFields([
                                      {
                                        name: ['contextEnrichments', field.name, 'idField'],
                                        value: defaultContextEnrichmentIdField(nextDefinition, selectedTrigger)
                                      },
                                      {
                                        name: ['contextEnrichments', field.name, 'variables'],
                                        value: defaultContextEnrichmentVariables(nextDefinition)
                                      }
                                    ]);
                                  }}
                                />
                              </Form.Item>
                            </Col>
                            <Col xs={24} sm={8}>
                              <Form.Item
                                {...field}
                                name={[field.name, 'idField']}
                                label="关联 ID 字段"
                                rules={[{ required: true, message: '请选择关联 ID 字段' }]}
                              >
                                <AutoComplete
                                  placeholder="选择或输入事件 payload 字段"
                                  options={contextEnrichmentIdFieldOptions(definition, selectedTrigger)}
                                  filterOption={fieldNameFilterOption}
                                />
                              </Form.Item>
                            </Col>
                            <Col xs={24} sm={8}>
                              <Form.Item
                                {...field}
                                name={[field.name, 'variables']}
                                label="写入变量"
                                rules={[{ required: true, message: '请选择写入变量' }]}
                              >
                                <Select
                                  mode="multiple"
                                  allowClear
                                  optionFilterProp="label"
                                  options={contextEnrichmentVariableOptions(definition)}
                                />
                              </Form.Item>
                            </Col>
                          </Row>
                        );
                      }}
                    </Form.Item>
                  </Card>
                ))}
                <Button
                  type="dashed"
                  block
                  icon={<PlusOutlined aria-hidden />}
                  ref={listFocus.bind('add')}
                  onClick={() => {
                    listFocus.adding(fields.length);
                    const definition = selectedTrigger.availableContextEnrichers?.[0];
                    add(defaultContextEnrichment(definition, selectedTrigger));
                  }}
                >
                  新增上下文增强
                </Button>
              </Space>
            )}
          </Form.List>
        </>
      ) : null}

      <Row gutter={12}>
        <Col xs={24} sm={8}>
          <Form.Item label="业务类型 bizType" name="bizType">
            <Input placeholder="可选过滤" />
          </Form.Item>
        </Col>
        <Col xs={24} sm={8}>
          <Form.Item label="业务 ID bizId" name="bizId">
            <Input placeholder="可选过滤" />
          </Form.Item>
        </Col>
        <Col xs={24} sm={8}>
          <IntegerFormItem
            label="限流秒数"
            name="rateLimitSeconds"
            min={0}
            inputProps={{ style: { width: '100%' } }}
          />
        </Col>
      </Row>
    </>
  );
}
