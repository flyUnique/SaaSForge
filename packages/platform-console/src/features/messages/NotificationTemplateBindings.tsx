import { Alert, AutoComplete, Button, Card, Col, Form, Input, Row, Select, Space, Switch, Typography } from 'antd';
import { MinusCircleOutlined, PlusOutlined } from '@ant-design/icons';
import type { MessageChannel } from '../../shared/api/notificationApi';
import { channelOptions } from './messageCatalog';
import type { MessageEventRuleTemplateBindingFormItem } from './notificationTemplateModel';
import {
  templateRouteFallbackPolicyOptions,
  filterTemplateOption,
  templateRouteStrategyOptionsForChannel,
  defaultTemplateRouteStrategyType,
  defaultTemplateRouteFallbackPolicy,
  isTemplateRouteStrategySupportedForChannel,
  defaultRegionTemplateRoutes
} from './notificationTemplateModel';
import { optionalText } from './messageObjectValues';

export function NotificationTemplateBindings({
  publishedTemplateOptions,
  editingDisabled,
  onEdit
}: {
  publishedTemplateOptions: Array<{ label: string; value: string; channels: MessageChannel[] }>;
  editingDisabled: boolean;
  onEdit: () => void;
}) {
  const form = Form.useFormInstance<{ templateBindings: MessageEventRuleTemplateBindingFormItem[] }>();
  const watchedTemplateBindings = Form.useWatch('templateBindings', form) ?? [];

  function setTemplateRouteEnabled(index: number, enabled: boolean) {
    onEdit();
    if (!enabled) {
      clearTemplateRoute(index);
      return;
    }
    const channel = form.getFieldValue(['templateBindings', index, 'channel']) as MessageChannel | undefined;
    const strategyType = defaultTemplateRouteStrategyType(channel);
    if (!strategyType) {
      return;
    }
    setTemplateRouteStrategy(index, strategyType, true);
  }

  function clearTemplateRoute(index: number) {
    form.setFieldValue(['templateBindings', index, 'routeStrategy'], undefined);
    form.setFieldValue(['templateBindings', index, 'templateRoutes'], undefined);
    form.setFieldValue(['templateBindings', index, 'fallbackPolicy'], undefined);
  }

  function setTemplateRouteStrategy(index: number, strategyType: string, resetFallbackPolicy = false) {
    const currentTemplateCode = optionalText(form.getFieldValue(['templateBindings', index, 'templateCode']));
    const currentRoutes = form.getFieldValue(['templateBindings', index, 'templateRoutes']);
    form.setFieldValue(['templateBindings', index, 'routeStrategy'], {
      strategyType,
      required: true,
      configPayload: {}
    });
    form.setFieldValue(
      ['templateBindings', index, 'templateRoutes'],
      defaultRegionTemplateRoutes(currentRoutes, currentTemplateCode)
    );
    const fallbackPolicy = form.getFieldValue(['templateBindings', index, 'fallbackPolicy']);
    if (resetFallbackPolicy || (fallbackPolicy !== 'FAIL' && fallbackPolicy !== 'DEFAULT_TEMPLATE')) {
      form.setFieldValue(
        ['templateBindings', index, 'fallbackPolicy'],
        defaultTemplateRouteFallbackPolicy(strategyType)
      );
    }
  }

  return (
    <>
      <Typography.Title level={5}>模板绑定</Typography.Title>
      <Alert
        type="info"
        showIcon
        style={{ marginBottom: 12 }}
        message="默认按单一模板发送；配置模板路由策略后，可在同一规则内按号码或联系人地区选择大陆或香港模板。"
      />
      <Form.List name="templateBindings">
        {(fields, { add, remove }) => (
          <Space direction="vertical" style={{ width: '100%' }} size={12}>
            {fields.map((field) => {
              const currentBinding = watchedTemplateBindings[field.name];
              const bindingChannel = currentBinding?.channel;
              const routeStrategyType = currentBinding?.routeStrategy?.strategyType;
              const templateRouteEnabled = Boolean(routeStrategyType);
              const routeStrategyOptions = templateRouteStrategyOptionsForChannel(bindingChannel, routeStrategyType);
              const templateOptions = publishedTemplateOptions
                .filter((item) => !bindingChannel || item.channels.includes(bindingChannel))
                .map((item) => ({
                  label: item.label,
                  value: item.value
                }));
              return (
                <Card
                  key={field.key}
                  size="small"
                  title={`绑定 #${field.name + 1}`}
                  extra={
                    fields.length > 1 ? (
                      <Button type="link" danger icon={<MinusCircleOutlined />} onClick={() => remove(field.name)}>
                        删除
                      </Button>
                    ) : null
                  }
                >
                  <Row gutter={12}>
                    <Col xs={24} sm={8}>
                      <Form.Item {...field} name={[field.name, 'channel']} label="渠道" rules={[{ required: true }]}>
                        <Select
                          options={channelOptions}
                          onChange={(channel) => {
                            const templateCode = form.getFieldValue([
                              'templateBindings',
                              field.name,
                              'templateCode'
                            ]) as string | undefined;
                            const selectedTemplate = publishedTemplateOptions.find(
                              (item) => item.value === templateCode
                            );
                            if (selectedTemplate && !selectedTemplate.channels.includes(channel)) {
                              form.setFieldValue(['templateBindings', field.name, 'templateCode'], undefined);
                            }
                            const currentStrategyType = form.getFieldValue([
                              'templateBindings',
                              field.name,
                              'routeStrategy',
                              'strategyType'
                            ]) as string | undefined;
                            if (
                              currentStrategyType &&
                              !isTemplateRouteStrategySupportedForChannel(currentStrategyType, channel)
                            ) {
                              clearTemplateRoute(field.name);
                            }
                          }}
                        />
                      </Form.Item>
                    </Col>
                    <Col xs={24} sm={12}>
                      <Form.Item
                        {...field}
                        name={[field.name, 'templateCode']}
                        label="模板编码"
                        rules={[{ required: true, whitespace: true }]}
                        extra="可从已发布模板选择，也可直接输入编码"
                      >
                        <AutoComplete
                          allowClear
                          placeholder="选择或输入模板编码"
                          options={templateOptions}
                          filterOption={filterTemplateOption}
                        />
                      </Form.Item>
                    </Col>
                    <Col xs={24} sm={4}>
                      <Form.Item {...field} name={[field.name, 'required']} label="必填" valuePropName="checked">
                        <Switch />
                      </Form.Item>
                    </Col>
                  </Row>
                  <Row gutter={12} align="middle">
                    <Col xs={24} sm={8}>
                      <Form.Item label="模板路由" style={{ marginBottom: templateRouteEnabled ? 12 : 0 }}>
                        <Switch
                          aria-label="启用模板路由"
                          checked={templateRouteEnabled}
                          checkedChildren="启用"
                          disabled={(routeStrategyOptions.length === 0 && !templateRouteEnabled) || editingDisabled}
                          unCheckedChildren="关闭"
                          onChange={(checked) => setTemplateRouteEnabled(field.name, checked)}
                        />
                      </Form.Item>
                    </Col>
                    {templateRouteEnabled ? (
                      <>
                        <Col xs={24} sm={8}>
                          <Form.Item
                            label="路由策略"
                            name={[field.name, 'routeStrategy', 'strategyType']}
                            rules={[{ required: true }]}
                          >
                            <Select
                              options={routeStrategyOptions}
                              onChange={(strategyType) => setTemplateRouteStrategy(field.name, strategyType, true)}
                            />
                          </Form.Item>
                        </Col>
                        <Col xs={24} sm={8}>
                          <Form.Item
                            label="未匹配处理"
                            name={[field.name, 'fallbackPolicy']}
                            rules={[{ required: true }]}
                          >
                            <Select options={templateRouteFallbackPolicyOptions} />
                          </Form.Item>
                        </Col>
                      </>
                    ) : null}
                  </Row>
                  {templateRouteEnabled ? (
                    <Row gutter={12}>
                      <Col xs={24} sm={12}>
                        <Form.Item hidden name={[field.name, 'templateRoutes', 0, 'routeKey']}>
                          <Input />
                        </Form.Item>
                        <Form.Item
                          label="大陆模板"
                          name={[field.name, 'templateRoutes', 0, 'templateCode']}
                          rules={[{ required: true, whitespace: true }]}
                          extra="MAINLAND_CN 命中时使用"
                        >
                          <AutoComplete
                            allowClear
                            options={templateOptions}
                            placeholder="选择或输入大陆模板编码"
                            filterOption={filterTemplateOption}
                          />
                        </Form.Item>
                      </Col>
                      <Col xs={24} sm={12}>
                        <Form.Item hidden name={[field.name, 'templateRoutes', 1, 'routeKey']}>
                          <Input />
                        </Form.Item>
                        <Form.Item
                          label="香港模板"
                          name={[field.name, 'templateRoutes', 1, 'templateCode']}
                          rules={[{ required: true, whitespace: true }]}
                          extra="HONG_KONG 命中时使用"
                        >
                          <AutoComplete
                            allowClear
                            options={templateOptions}
                            placeholder="选择或输入香港模板编码"
                            filterOption={filterTemplateOption}
                          />
                        </Form.Item>
                      </Col>
                    </Row>
                  ) : null}
                </Card>
              );
            })}
            <Button
              type="dashed"
              block
              icon={<PlusOutlined />}
              onClick={() =>
                add({
                  channel: 'SMS',
                  templateCode: '',
                  required: true
                })
              }
            >
              新增模板绑定
            </Button>
          </Space>
        )}
      </Form.List>
    </>
  );
}
