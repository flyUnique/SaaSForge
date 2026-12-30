import { Alert, AutoComplete, Button, Col, Form, Input, Row, Select, Space, Switch, Typography } from 'antd';
import { MinusCircleOutlined, PlusOutlined } from '@ant-design/icons';
import { useEffect, useState } from 'react';
import type {
  MessageChannel,
  RecipientStrategyEstimateResult,
  RecipientLookupDefinition,
  TriggerDefinition
} from '../../shared/api/notificationApi';
import { normalizeTriggerFieldRecipientConfig } from './triggerDefinitionFields';
import type { TriggerFieldRecipientType, TriggerFieldRecipientConfigValue } from './triggerDefinitionFields';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import type {
  IamAudienceConfigValue,
  FixedRecipientType,
  FixedRecipientConfigItem,
  BizReferenceRecipientConfigItem,
  BizReferenceRecipientConfigValue
} from './notificationRecipientModel';
import {
  fixedRecipientTypeOptions,
  triggerFieldRecipientTypeOptions,
  fieldNameFilterOption,
  defaultBizReferenceRecipientConfig,
  normalizeBizReferenceRecipientConfig,
  bizReferenceRecipientConfigPayload,
  applicableBizReferenceLookups,
  findBizReferenceLookup,
  findBizReferenceField,
  firstUnusedBizReferenceField,
  bizReferenceFieldOptions,
  bizReferenceFieldChannelOptions,
  bizReferenceFieldInfoText,
  triggerFieldRecipientConfigPayload,
  triggerRecipientFieldIssue,
  isTriggerAddressRecipientType,
  triggerRecipientFieldOptions,
  triggerRecipientIdFieldInfo,
  normalizeIamAudienceConfig,
  iamAudienceConfigPayload,
  normalizeFixedRecipientsConfig,
  fixedRecipientsConfigPayload,
  fixedRecipientUsesSelect,
  fixedRecipientDefaultChannels,
  fixedRecipientChannelOptions
} from './notificationRecipientModel';
import type { IamAudienceOptionsState } from './useNotificationAudience';
import { NotificationHttpTargetSelect, NotificationDingTalkGroupSelect } from './NotificationHttpTargetSelect';

function RecipientChannels({ id, value, options, onChange }: {
  id: string;
  value: MessageChannel[];
  options: { label: string; value: MessageChannel }[];
  onChange: (channels: MessageChannel[]) => void;
}) {
  const empty = value.length === 0;
  return (
    <Form.Item
      label="收件人渠道"
      htmlFor={id}
      validateStatus={empty ? 'error' : undefined}
      help={empty ? '请至少选择一个收件人渠道' : undefined}
    >
      <Select id={id} mode="multiple" aria-invalid={empty || undefined} value={value} options={options} onChange={onChange} />
    </Form.Item>
  );
}

export function BizReferenceRecipientConfigEditor({
  disabled,
  idPrefix,
  value,
  recipientLookups,
  triggerDefinition,
  bizType,
  onChange
}: {
  disabled: boolean;
  idPrefix: string;
  value: Record<string, unknown>;
  recipientLookups: RecipientLookupDefinition[];
  triggerDefinition?: TriggerDefinition;
  bizType?: string;
  onChange: (value: Record<string, unknown>) => void;
}) {
  const applicableLookups = applicableBizReferenceLookups(recipientLookups, triggerDefinition, bizType);
  const config = normalizeBizReferenceRecipientConfig(value, applicableLookups);
  const selectedLookup = findBizReferenceLookup(applicableLookups, config.lookupKey);
  const lookupId = `${idPrefix}-lookup`;

  function emit(nextConfig: BizReferenceRecipientConfigValue) {
    onChange(bizReferenceRecipientConfigPayload(nextConfig, recipientLookups, triggerDefinition, bizType, false));
  }

  function updateLookup(lookupKey: string) {
    emit(defaultBizReferenceRecipientConfig(applicableLookups, lookupKey));
  }

  function updateRecipient(index: number, patch: Partial<BizReferenceRecipientConfigItem>) {
    emit({
      ...config,
      recipients: config.recipients.map((recipient, currentIndex) =>
        currentIndex === index ? { ...recipient, ...patch } : recipient
      )
    });
  }

  function updateRecipientField(index: number, fieldKey: string) {
    const field = findBizReferenceField(selectedLookup, fieldKey);
    updateRecipient(index, {
      fieldKey,
      channels: field?.supportedChannels ?? [],
      required: field?.required ?? false
    });
  }

  function addRecipient() {
    const field = firstUnusedBizReferenceField(selectedLookup, config.recipients);
    if (!field) {
      return;
    }
    emit({
      ...config,
      recipients: [
        ...config.recipients,
        {
          fieldKey: field.fieldKey,
          channels: field.supportedChannels,
          required: field.required
        }
      ]
    });
  }

  function removeRecipient(index: number) {
    emit({
      ...config,
      recipients: config.recipients.filter((_, currentIndex) => currentIndex !== index)
    });
  }

  return (
    <Space direction="vertical" size={12} style={{ width: '100%' }}>
      <Typography.Text type="secondary">业务引用收件人配置</Typography.Text>
      {applicableLookups.length === 0 ? (
        <Alert
          type="warning"
          showIcon
          message="当前业务类型没有可用的收件人查询对象"
          description="请先确认后端已注册对应业务对象的 BIZ_REFERENCE_RECIPIENT lookup。"
        />
      ) : (
        <>
          <Row gutter={12}>
            <Col xs={24} sm={12}>
              <Form.Item label="查询对象" htmlFor={lookupId}>
                <Select
                  id={lookupId}
                  showSearch
                  optionFilterProp="label"
                  value={config.lookupKey || undefined}
                  options={applicableLookups.map((lookup) => ({
                    label: `${lookup.displayName} (${lookup.lookupKey})`,
                    value: lookup.lookupKey
                  }))}
                  onChange={updateLookup}
                />
              </Form.Item>
            </Col>
            <Col xs={24} sm={12}>
              {selectedLookup?.description ? (
                <Form.Item label="说明">
                  <Typography.Text>{selectedLookup.description}</Typography.Text>
                </Form.Item>
              ) : null}
            </Col>
          </Row>
          {config.recipients.map((recipient, index) => {
            const field = findBizReferenceField(selectedLookup, recipient.fieldKey);
            const fieldId = `${idPrefix}-${index}-field`;
            const channelsId = `${idPrefix}-${index}-channels`;
            const requiredId = `${idPrefix}-${index}-required`;
            return (
              <div
                key={`${recipient.fieldKey}-${index}`}
                style={{
                  border: '1px solid #f0f0f0',
                  borderRadius: 6,
                  padding: 12
                }}
              >
                <Row gutter={12}>
                  <Col xs={24} sm={9}>
                    <Form.Item
                      label="收件人字段"
                      htmlFor={fieldId}
                      extra={field ? bizReferenceFieldInfoText(field) : '请选择业务对象暴露的收件人字段'}
                    >
                      <Select
                        id={fieldId}
                        showSearch
                        optionFilterProp="label"
                        value={recipient.fieldKey || undefined}
                        options={bizReferenceFieldOptions(selectedLookup)}
                        onChange={(fieldKey) => updateRecipientField(index, fieldKey)}
                      />
                    </Form.Item>
                  </Col>
                  <Col xs={24} sm={7}>
                    <RecipientChannels
                      id={channelsId}
                      value={recipient.channels}
                      options={bizReferenceFieldChannelOptions(field)}
                      onChange={(channels) => updateRecipient(index, { channels })}
                    />
                  </Col>
                  <Col xs={24} sm={4}>
                    <Form.Item label="必填" htmlFor={requiredId}>
                      <Switch
                        id={requiredId}
                        checked={recipient.required}
                        onChange={(required) => updateRecipient(index, { required })}
                      />
                    </Form.Item>
                  </Col>
                  <Col xs={24} sm={4}>
                    <Form.Item label=" ">
                      <Button
                        aria-label={`删除业务引用收件人字段 ${index + 1}`}
                        danger
                        icon={<MinusCircleOutlined />}
                        disabled={disabled || config.recipients.length <= 1}
                        onClick={() => removeRecipient(index)}
                      />
                    </Form.Item>
                  </Col>
                </Row>
              </div>
            );
          })}
          <Button
            type="dashed"
            icon={<PlusOutlined aria-hidden />}
            disabled={disabled || !firstUnusedBizReferenceField(selectedLookup, config.recipients)}
            onClick={addRecipient}
          >
            新增收件人字段
          </Button>
        </>
      )}
    </Space>
  );
}

export function TriggerFieldRecipientConfigEditor({
  disabled,
  idPrefix,
  value,
  triggerDefinition,
  onChange
}: {
  disabled: boolean;
  idPrefix: string;
  value: Record<string, unknown>;
  triggerDefinition?: TriggerDefinition;
  onChange: (value: Record<string, unknown>) => void;
}) {
  const config = normalizeTriggerFieldRecipientConfig(value);
  const recipientTypeId = `${idPrefix}-recipient-type`;
  const recipientIdFieldId = `${idPrefix}-recipient-id-field`;
  const directAddressAllowedId = `${idPrefix}-direct-address-allowed`;
  const isAddressRecipient = isTriggerAddressRecipientType(config.recipientType);
  const recipientIdFieldInfo = triggerRecipientIdFieldInfo(triggerDefinition, config.recipientIdField);
  const fieldIssue = triggerRecipientFieldIssue(config.recipientIdField);

  function emit(nextConfig: TriggerFieldRecipientConfigValue) {
    onChange(triggerFieldRecipientConfigPayload(nextConfig, false));
  }

  function updateRecipientType(recipientType: TriggerFieldRecipientType) {
    emit({
      recipientType,
      recipientIdField: config.recipientIdField,
      directAddressAllowed: false
    });
  }

  return (
    <Space direction="vertical" size={12} style={{ width: '100%' }}>
      <Typography.Text type="secondary">触发字段收件人配置</Typography.Text>
      <Row gutter={12}>
        <Col xs={24} sm={8}>
          <Form.Item label="收件人类型" htmlFor={recipientTypeId}>
            <Select
              id={recipientTypeId}
              value={config.recipientType}
              options={triggerFieldRecipientTypeOptions}
              onChange={updateRecipientType}
            />
          </Form.Item>
        </Col>
        <Col xs={24} sm={10}>
          <Form.Item
            label="收件人 ID 变量名"
            htmlFor={recipientIdFieldId}
            extra={recipientIdFieldInfo}
            validateStatus={fieldIssue ? 'error' : undefined}
            help={fieldIssue}
          >
            <AutoComplete
              id={recipientIdFieldId}
              aria-invalid={Boolean(fieldIssue) || undefined}
              placeholder="选择或输入事件 payload 变量名"
              value={config.recipientIdField || undefined}
              options={triggerRecipientFieldOptions(triggerDefinition)}
              filterOption={fieldNameFilterOption}
              onChange={(recipientIdField) => emit({ ...config, recipientIdField: recipientIdField ?? '' })}
            />
          </Form.Item>
        </Col>
        <Col xs={24} sm={6}>
          <Form.Item label="字段为明文地址" htmlFor={directAddressAllowedId}>
            <Switch
              id={directAddressAllowedId}
              checked={config.directAddressAllowed}
              disabled={disabled || !isAddressRecipient}
              onChange={(directAddressAllowed) => emit({ ...config, directAddressAllowed })}
            />
          </Form.Item>
        </Col>
      </Row>
      {isAddressRecipient && !config.directAddressAllowed ? (
        <Alert type="info" showIcon message="短信/邮箱将使用该 ID 字段和事件内置校验信息解析真实地址" />
      ) : null}
    </Space>
  );
}

export function FixedRecipientsConfigEditor({
  idPrefix,
  value,
  onChange
}: {
  idPrefix: string;
  value: Record<string, unknown>;
  onChange: (value: Record<string, unknown>) => void;
}) {
  const config = normalizeFixedRecipientsConfig(value);

  function emit(recipients: FixedRecipientConfigItem[]) {
    onChange(fixedRecipientsConfigPayload({ recipients }, false));
  }

  function updateRecipient(index: number, patch: Partial<FixedRecipientConfigItem>) {
    emit(
      config.recipients.map((recipient, currentIndex) =>
        currentIndex === index ? { ...recipient, ...patch } : recipient
      )
    );
  }

  function updateRecipientType(index: number, recipientType: FixedRecipientType) {
    updateRecipient(index, {
      recipientType,
      recipientId: '',
      channels: fixedRecipientDefaultChannels(recipientType)
    });
  }

  function addRecipient() {
    emit([
      ...config.recipients,
      {
        recipientType: 'CUSTOMER',
        recipientId: '',
        channels: fixedRecipientDefaultChannels('CUSTOMER')
      }
    ]);
  }

  function removeRecipient(index: number) {
    emit(config.recipients.filter((_, currentIndex) => currentIndex !== index));
  }

  return (
    <Space direction="vertical" size={12} style={{ width: '100%' }}>
      <Typography.Text type="secondary">固定收件人配置</Typography.Text>
      <Alert
        type="info"
        showIcon
        message="固定收件人适合少量明确收件人；指定角色、组织或全部启用用户请使用内部人群策略。"
      />
      {config.recipients.length === 0 ? <Typography.Text type="secondary">暂无固定收件人</Typography.Text> : null}
      {config.recipients.map((recipient, index) => {
        const selectableRecipient = fixedRecipientUsesSelect(recipient.recipientType);
        const recipientTypeId = `${idPrefix}-${index}-recipient-type`;
        const recipientId = `${idPrefix}-${index}-recipient-id`;
        const channelsId = `${idPrefix}-${index}-channels`;
        return (
          <div
            key={`${recipient.recipientType}-${index}`}
            style={{
              border: '1px solid #f0f0f0',
              borderRadius: 6,
              padding: 12
            }}
          >
            <Row gutter={12}>
              <Col xs={24} sm={6}>
                <Form.Item label="收件人类型" htmlFor={recipientTypeId}>
                  <Select
                    id={recipientTypeId}
                    value={recipient.recipientType}
                    options={fixedRecipientTypeOptions}
                    onChange={(recipientType) => updateRecipientType(index, recipientType)}
                  />
                </Form.Item>
              </Col>
              <Col xs={24} sm={8}>
                <Form.Item label={selectableRecipient ? '收件人' : '收件人 ID'} htmlFor={recipientId}>
                  {recipient.recipientType === 'HTTP_CALLBACK_TARGET' ? (
                    <NotificationHttpTargetSelect
                      id={recipientId}
                      value={recipient.recipientId || undefined}
                      onChange={(value) => updateRecipient(index, { recipientId: value ?? '' })}
                    />
                  ) : selectableRecipient ? (
                    <NotificationDingTalkGroupSelect
                      id={recipientId}
                      value={recipient.recipientId || undefined}
                      onChange={(value) => updateRecipient(index, { recipientId: value ?? '' })}
                    />
                  ) : (
                    <Input
                      id={recipientId}
                      placeholder="例如 1001"
                      value={recipient.recipientId}
                      onChange={(event) => updateRecipient(index, { recipientId: event.target.value })}
                    />
                  )}
                </Form.Item>
              </Col>
              <Col xs={24} sm={8}>
                <RecipientChannels
                  id={channelsId}
                  value={recipient.channels}
                  options={fixedRecipientChannelOptions(recipient.recipientType)}
                  onChange={(channels) => updateRecipient(index, { channels })}
                />
              </Col>
              <Col xs={24} sm={2}>
                <Form.Item label=" ">
                  <Button
                    aria-label={`删除固定收件人 ${index + 1}`}
                    danger
                    icon={<MinusCircleOutlined />}
                    onClick={() => removeRecipient(index)}
                  />
                </Form.Item>
              </Col>
            </Row>
          </div>
        );
      })}
      <Button type="dashed" icon={<PlusOutlined aria-hidden />} onClick={addRecipient}>
        新增固定收件人
      </Button>
    </Space>
  );
}

export function IamAudienceConfigEditor({
  disabled,
  idPrefix,
  value,
  options,
  onEstimate,
  onChange
}: {
  disabled: boolean;
  idPrefix: string;
  value: Record<string, unknown>;
  options: IamAudienceOptionsState;
  onEstimate?: (
    configPayload: Record<string, unknown>
  ) => Promise<RecipientStrategyEstimateResult> | RecipientStrategyEstimateResult;
  onChange: (value: Record<string, unknown>) => void;
}) {
  const requests = useRequestEpoch();
  const [estimating, setEstimating] = useState(false);
  const [estimateResult, setEstimateResult] = useState<RecipientStrategyEstimateResult | null>(null);
  const [estimateError, setEstimateError] = useState<string | null>(null);
  const config = normalizeIamAudienceConfig(value);
  const selectedMode = config.audienceMode === 'SELECTED';
  const audienceModeId = `${idPrefix}-mode`;
  const includeChildOrgsId = `${idPrefix}-include-child-orgs`;
  const onlyActiveUsersId = `${idPrefix}-only-active-users`;
  const userIdsId = `${idPrefix}-user-ids`;
  const roleIdsId = `${idPrefix}-role-ids`;
  const orgIdsId = `${idPrefix}-org-ids`;

  const canEstimate = Boolean(onEstimate);
  useEffect(() => {
    if (canEstimate) return;
    requests.invalidate('estimate');
    setEstimating(false);
    setEstimateResult(null);
    setEstimateError(null);
  }, [canEstimate, requests]);

  function emit(nextConfig: IamAudienceConfigValue) {
    requests.invalidate('estimate');
    setEstimating(false);
    setEstimateResult(null);
    setEstimateError(null);
    onChange(iamAudienceConfigPayload(nextConfig, false));
  }

  async function estimateAudience() {
    if (!onEstimate || estimating || disabled) return;
    const current = requests.begin('estimate');
    setEstimating(true);
    setEstimateError(null);
    setEstimateResult(null);
    try {
      const result = await onEstimate(iamAudienceConfigPayload(config, false));
      if (current()) setEstimateResult(result);
    } catch {
      if (current()) setEstimateError('受众人数预估失败，请重试。');
    } finally {
      if (current()) setEstimating(false);
    }
  }

  return (
    <Space direction="vertical" size={12} style={{ width: '100%' }}>
      <Space size={8} wrap>
        <Typography.Text type="secondary">内部人群配置</Typography.Text>
        {onEstimate ? (
          <Button size="small" disabled={disabled} loading={estimating} onClick={() => void estimateAudience()}>
            预估人数
          </Button>
        ) : null}
      </Space>
      {options.error && (
        <Alert
          type={options.allowed ? 'error' : 'warning'}
          showIcon
          message={options.error}
          action={options.allowed && <Button onClick={options.retry}>重试加载受众</Button>}
        />
      )}
      {canEstimate && estimateError ? <Alert type="error" showIcon message={estimateError} /> : null}
      {canEstimate && estimateResult ? (
        <Alert
          type="info"
          showIcon
          message={`预计 ${estimateResult.totalCount} 人`}
          description={renderAudienceEstimateDescription(estimateResult)}
        />
      ) : null}
      <Row gutter={12}>
        <Col xs={24} sm={8}>
          <Form.Item label="受众范围" htmlFor={audienceModeId}>
            <Select
              id={audienceModeId}
              disabled={disabled || !options.allowed}
              value={config.audienceMode}
              options={[
                { label: '指定用户/角色/组织', value: 'SELECTED' },
                { label: '全部启用用户', value: 'ALL_ACTIVE_USERS' }
              ]}
              onChange={(audienceMode) =>
                emit({
                  ...config,
                  audienceMode,
                  userIds: audienceMode === 'ALL_ACTIVE_USERS' ? [] : config.userIds,
                  roleIds: audienceMode === 'ALL_ACTIVE_USERS' ? [] : config.roleIds,
                  orgIds: audienceMode === 'ALL_ACTIVE_USERS' ? [] : config.orgIds
                })
              }
            />
          </Form.Item>
        </Col>
        <Col xs={24} sm={8}>
          <Form.Item label="包含下级组织" htmlFor={includeChildOrgsId}>
            <Switch
              id={includeChildOrgsId}
              checked={config.includeChildOrgs}
              disabled={disabled || !options.allowed || !selectedMode}
              onChange={(includeChildOrgs) => emit({ ...config, includeChildOrgs })}
            />
          </Form.Item>
        </Col>
        <Col xs={24} sm={8}>
          <Form.Item label="仅启用用户" htmlFor={onlyActiveUsersId}>
            <Switch id={onlyActiveUsersId} checked disabled />
          </Form.Item>
        </Col>
      </Row>
      {selectedMode ? (
        <Row gutter={12}>
          <Col xs={24} sm={8}>
            <Form.Item
              label="指定用户"
              htmlFor={userIdsId}
              extra={
                options.users.hasNext &&
                !options.users.failed && (
                  <Button type="link" size="small" loading={options.users.loading} onClick={options.users.loadNext}>
                    加载更多用户
                  </Button>
                )
              }
            >
              <Select
                id={userIdsId}
                mode="multiple"
                allowClear
                showSearch
                disabled={disabled || !options.allowed}
                loading={options.users.loading}
                optionFilterProp="label"
                placeholder="选择用户"
                value={config.userIds}
                options={options.users.options}
                onChange={(userIds) => emit({ ...config, userIds })}
              />
            </Form.Item>
          </Col>
          <Col xs={24} sm={8}>
            <Form.Item label="指定角色" htmlFor={roleIdsId}>
              <Select
                id={roleIdsId}
                mode="multiple"
                allowClear
                showSearch
                disabled={disabled || !options.allowed}
                loading={options.roles.loading}
                optionFilterProp="label"
                placeholder="选择角色"
                value={config.roleIds}
                options={options.roles.options}
                onChange={(roleIds) => emit({ ...config, roleIds })}
              />
            </Form.Item>
          </Col>
          <Col xs={24} sm={8}>
            <Form.Item label="指定组织" htmlFor={orgIdsId}>
              <Select
                id={orgIdsId}
                mode="multiple"
                allowClear
                showSearch
                disabled={disabled || !options.allowed}
                loading={options.orgs.loading}
                optionFilterProp="label"
                placeholder="选择组织"
                value={config.orgIds}
                options={options.orgs.options}
                onChange={(orgIds) => emit({ ...config, orgIds })}
              />
            </Form.Item>
          </Col>
        </Row>
      ) : (
        <Alert type="warning" showIcon message="全部启用用户会发送给当前租户所有启用内部用户" />
      )}
    </Space>
  );
}

function renderAudienceEstimateDescription(result: RecipientStrategyEstimateResult) {
  if (result.samples.length === 0) {
    return result.truncated ? '结果较多，未返回样例' : '暂无样例';
  }
  return (
    <Space direction="vertical" size={4}>
      {result.samples.map((sample, index) => (
        <Typography.Text key={`${sample.displayNameMasked ?? 'user'}-${index}`}>
          {sample.displayNameMasked || '用户'}
          {sample.primaryOrgName ? ` · ${sample.primaryOrgName}` : ''}
        </Typography.Text>
      ))}
      {result.truncated ? (
        <Typography.Text type="secondary">仅展示前 {result.samples.length} 条样例</Typography.Text>
      ) : null}
    </Space>
  );
}
