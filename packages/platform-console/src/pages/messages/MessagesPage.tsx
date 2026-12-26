import { ResponsiveTable } from '../../shared/ui/DataTableShell/ResponsiveTable';
import { formatDateTime } from '../../shared/utils/dateTime';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { FilterPanel } from '../../shared/design/FilterPanel';
import { NotificationHttpDeliveryDetail } from './NotificationHttpDeliveryDetail';
import { ManualNotificationModal } from '../../features/messages/ManualNotificationModal';
import { usePermission } from '../../features/permissions/usePermission';
import { withLatestVersionMeta } from '../../features/messages/messageTemplateVersions';
import type {
  MessagePageTabKey,
  EmailSignatureTemplateField
} from '../../features/messages/messageManagementTypes';
export type { MessagePageTabKey } from '../../features/messages/messageManagementTypes';
import { toRecord } from '../../features/messages/messageObjectValues';
import { useMessageManagementPermission } from '../../features/messages/useMessageManagementPermission';
import { useDeliveryRetry } from '../../features/messages/useDeliveryRetry';
import { canRetryDelivery, useMessageDeliveries } from '../../features/messages/useMessageDeliveries';
import { useNotificationCatalogs } from '../../features/messages/useNotificationCatalogs';
import { useMessageRules } from '../../features/messages/useMessageRules';
import { useMessageTemplates } from '../../features/messages/useMessageTemplates';
import { useMessageChannelAccounts } from '../../features/messages/useMessageChannelAccounts';
import { SmtpCredentialSettings } from '../../features/messages/SmtpCredentialSettings';
import {
  emailSignatureVariableNames,
  useMessageEmailSettings,
  validateEmailSignatureVariables
} from '../../features/messages/useMessageEmailSettings';
import { cidPattern, selectInlineImage } from '../../features/messages/emailInlineImageHelpers';
import type { EmailInlineImageFormItem, NotificationFileSelection } from '../../features/messages/messageManagementTypes';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';

import { MetadataVersionsAction } from '../../features/metadata-change/MetadataVersionsAction';
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons';
import {
  Alert,
  Button,
  Col,
  Collapse,
  Descriptions,
  Form,
  Input,
  Row,
  Select,
  Space,
  Tag,
  Typography
} from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { ActionPopconfirm } from '../../shared/design/ActionPopconfirm';
import { useOverlayFocusRestore } from '../../shared/hooks/useOverlayFocusRestore';
import { useConsoleTab } from '../../shared/hooks/useConsoleTab';
import { useMemo, useState } from 'react';
import type { ReactNode } from 'react';

import type {
  MessageChannel,
  NotificationMetadataOwnerScope,
  MessageChannelAccount,
  MessageChannelAccountStatus,
  MessageDelivery,
  MessageDeliveryStatus,
  MessageEventRule,
  MessageEventRuleStatus,
  MessageTemplate,
  MessageTemplateStatus,
  MessageType
} from '../../shared/api/notificationApi';
import { DataTableShell } from '../../shared/ui/DataTableShell/DataTableShell';
import { StatusTag } from '../../shared/ui/StatusTag/StatusTag';
import { MessageChannelAccountModal } from './MessageChannelAccountModal';
import { MessageEventRuleDebugModal } from './MessageEventRuleDebugModal';
import { MessageEventRuleModal } from './MessageEventRuleModal';
import { MessageTemplateTestModal } from './MessageTemplateTestModal';
import { MessageTemplateModal, contentFormatLabel } from './MessageTemplateModal';
import { NotificationTemplatePreview } from './NotificationTemplatePreview';
import { NotificationFileCodePicker } from './NotificationFileCodePicker';
import {
  channelLabel,
  channelAccountStatusLabel,
  channelAccountStatusOptions,
  channelAccountStatusTone,
  channelOptions,
  deliveryStatusLabel,
  deliveryStatusOptions,
  deliveryStatusTone,
  eventRuleStatusLabel,
  eventRuleStatusOptions,
  eventRuleStatusTone,
  externalChannelOptions,
  messageTypeLabel,
  messageTypeOptions,
  recipientTypeLabel,
  statusLabel,
  statusOptions,
  statusTone
} from './messageCatalog';

type MessagesPageProps = {
  allowedTabs?: MessagePageTabKey[];
};

const allMessagePageTabs: MessagePageTabKey[] = [
  'send-records',
  'templates',
  'rules',
  'channel-accounts',
  'email-settings'
];

const messageRecordTabs: MessagePageTabKey[] = ['send-records'];

export function MessagesPage({
  allowedTabs = allMessagePageTabs
}: MessagesPageProps = {}) {
  const canManage = useMessageManagementPermission();
  const canReconcileHttp = usePermission(['notification:message:reconcile']);
  const [manualOpen, setManualOpen] = useState(false);
  const visibleTabKeys = useMemo(() => new Set(allowedTabs), [allowedTabs]);
  const firstVisibleTab = allowedTabs[0] ?? 'send-records';
  const [activeTab, setActiveTab] = useConsoleTab<MessagePageTabKey>(allowedTabs, firstVisibleTab);
  const [metadataOwnerScope, setMetadataOwnerScope] = useState<NotificationMetadataOwnerScope>('TENANT');
  const {
    deliveryListError,
    deliveryDetailError,
    candidates,
    batchDisabledReason,
    hasAppliedFilters,
    markFiltersChanged,
    deliveryFilters,
    deliveryForm,
    deliveryPage,
    loadingDeliveries,
    deliveryDetailOpen,
    deliveryDetailLoading,
    activeDelivery,
    deliveryPagination,
    loadDeliveries,
    handleDeliverySearch,
    handleDeliveryReset,
    openDeliveryDetail,
    closeDeliveryDetail
  } = useMessageDeliveries(activeTab === 'send-records');
  const deliveryRetry = useDeliveryRetry({
    candidates,
    batchDisabledReason,
    activeDelivery,
    detailReady: !deliveryDetailLoading && !deliveryDetailError,
    loadDeliveries,
    openDeliveryDetail,
    active: activeTab === 'send-records'
  });
  const canSendManual = deliveryRetry.allowed;
  const {
    feedbackError: ruleFeedback,
    ruleFilters,
    ruleListError,
    ruleForm,
    rulePage,
    loadingRules,
    saving: savingRule,
    disablingRuleId,
    enablingRuleId,
    ruleModalOpen,
    editingRule,
    debugRule,
    debugModalOpen,
    debugSaving,
    debugResult,
    clearDebugResult,
    rulePagination,
    templateChoiceOwnerScope,
    setRuleEditorOwnerScope,
    validateMessageEventRule,
    estimateRecipientStrategy,
    loadRules,
    handleRuleSearch,
    handleRuleReset,
    openCreateRuleModal,
    openEditRuleModal,
    closeRuleModal,
    openDebugRuleModal,
    closeDebugRuleModal,
    handleDebugRuleSubmit,
    handleRuleSubmit,
    handleDisableRule,
    handleEnableRule
  } = useMessageRules(activeTab === 'rules', metadataOwnerScope);
  const {
    feedbackError: templateFeedback,
    templateFilters,
    templateListError,
    templateForm,
    templatePage,
    loadingTemplates,
    saving,
    publishingId,
    deletingTemplateId,
    templateModalOpen,
    templateModalMode,
    activeTemplate,
    templateTestOpen,
    templateTestSaving,
    templateTestTemplate,
    templateTestResult,
    clearTemplateTestResult,
    historyOpen,
    historyCode,
    historyVersions,
    loadingHistory,
    templatePagination,
    loadTemplates,
    handleTemplateSearch,
    handleTemplateReset,
    openCreateTemplateModal,
    openEditTemplateModal,
    openViewTemplateModal,
    openReviseTemplateModal,
    closeTemplateModal,
    openHistoryDrawer,
    closeHistoryDrawer,
    openTemplateTestModal,
    closeTemplateTestModal,
    handleTemplateTestSubmit,
    handleTemplateSubmit,
    handlePublishTemplate,
    handleDeleteTemplate
  } = useMessageTemplates(activeTab === 'templates', metadataOwnerScope);

  const ruleVisible = ruleModalOpen && visibleTabKeys.has('rules');
  const editingTemplate = templateModalOpen && templateModalMode !== 'view' && visibleTabKeys.has('templates');
  const {
    triggerDefinitions, triggerCatalog, compositionCatalog,
    recipientLookups, recipientStrategies, publishedTemplateOptions
  } = useNotificationCatalogs({
    triggers: ruleVisible || (canManage && (editingTemplate || (debugModalOpen && visibleTabKeys.has('rules')))),
    scope: manualOpen && canSendManual ? 'TENANT' : ruleVisible ? templateChoiceOwnerScope : undefined
  });

  const {
    feedbackError: channelAccountFeedback,
    channelAccountFilters,
    channelAccountListError,
    loadChannelAccounts,
    channelAccountForm,
    channelAccountPage,
    loadingChannelAccounts,
    savingChannelAccount,
    togglingChannelAccountId,
    channelAccountModalOpen,
    editingChannelAccount,
    channelAccountPagination,
    handleChannelAccountSearch,
    handleChannelAccountReset,
    openCreateChannelAccountModal,
    openEditChannelAccountModal,
    closeChannelAccountModal,
    handleChannelAccountSubmit,
    handleDisableChannelAccount,
    handleEnableChannelAccount
  } = useMessageChannelAccounts(activeTab === 'channel-accounts');
  // Successful state changes can remove the initiating action or its entire filtered row.
  useOverlayFocusRestore(Boolean(publishingId));
  useOverlayFocusRestore(Boolean(enablingRuleId));
  useOverlayFocusRestore(Boolean(togglingChannelAccountId));
  const {
    feedbackError: emailSettingsFeedback,
    emailSettingsForm,
    loadingEmailSettings,
    savingEmailSettings,
    emailSettings,
    loadEmailSettings,
    handleEmailSettingsSubmit,
    insertEmailSettingsVariable,
    revealEmailSettingsErrors,
    insertEmailSettingsInlineImage
  } = useMessageEmailSettings(activeTab === 'email-settings');

  const deliveryColumns: ColumnsType<MessageDelivery> = [
    {
      title: '创建时间',
      dataIndex: 'createdAt',
      width: 190, render: formatDateTime
    },
    {
      title: '渠道',
      dataIndex: 'channel',
      width: 90,
      render: (channel: MessageChannel) => <Tag>{channelLabel(channel)}</Tag>
    },
    {
      title: '消息类型',
      dataIndex: 'messageType',
      width: 120,
      render: (messageType: MessageType) => <Tag>{messageTypeLabel(messageType)}</Tag>
    },
    {
      title: '正文格式',
      dataIndex: 'contentFormat',
      width: 120,
      render: (contentFormat: MessageTemplate['contentFormat']) => (
        <Tag>{contentFormatLabel(contentFormat)}</Tag>
      )
    },
    {
      title: '模板编码',
      dataIndex: 'templateCode',
      width: 200,
      render: (templateCode: string, delivery) => `${templateCode} / v${delivery.templateVersion}`
    },
    {
      title: '收件人',
      key: 'recipient',
      width: 220,
      render: (_, delivery) => (
        <Space direction="vertical" size={0}>
          <span>{recipientTypeLabel(delivery.recipientType)}</span>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {delivery.recipientAddressMask || delivery.recipientId || '—'}
          </Typography.Text>
        </Space>
      )
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 110,
      render: (status: MessageDeliveryStatus) => (
        <StatusTag tone={deliveryStatusTone[status]}>{deliveryStatusLabel(status)}</StatusTag>
      )
    },
    {
      title: '供应商',
      key: 'provider',
      width: 160,
      render: (_, delivery) => delivery.providerCode || '—'
    },
    {
      title: '发送时间',
      dataIndex: 'sentAt',
      width: 190,
      render: formatDateTime
    },
    {
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 90,
      render: (_, delivery) => (
        <Button type="link" size="small" onClick={() => void openDeliveryDetail(delivery)}>
          详情
        </Button>
      )
    }
  ];

  const templateColumns: ColumnsType<MessageTemplate> = [
    {
      title: '模板编码',
      dataIndex: 'templateCode',
      width: 220
    },
    {
      title: '模板名称',
      dataIndex: 'templateName',
      width: 180
    },
    {
      title: '渠道',
      dataIndex: 'channels',
      width: 180,
      render: (channels: MessageChannel[]) => (
        <Space size={4} wrap>
          {channels.map((channel) => (
            <Tag key={channel}>{channelLabel(channel)}</Tag>
          ))}
        </Space>
      )
    },
    {
      title: '消息类型',
      dataIndex: 'messageType',
      width: 140,
      render: (messageType: MessageTemplate['messageType']) => <Tag>{messageTypeLabel(messageType)}</Tag>
    },
    {
      title: '正文格式',
      dataIndex: 'contentFormat',
      width: 120,
      render: (contentFormat: MessageTemplate['contentFormat']) => (
        <Tag>{contentFormatLabel(contentFormat)}</Tag>
      )
    },
    {
      title: '供应商模板',
      dataIndex: 'providerTemplateId',
      width: 160,
      render: (value?: string) => value || '—'
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 110,
      render: (status: MessageTemplateStatus) => (
        <StatusTag tone={statusTone[status]}>{statusLabel(status)}</StatusTag>
      )
    },
    {
      title: '版本',
      dataIndex: 'version',
      width: 140,
      render: (version: number, template) => (
        <Space direction="vertical" size={0}>
          <span>v{version}</span>
          {template.livePublishedVersion != null && template.livePublishedVersion !== version ? (
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              线上 v{template.livePublishedVersion}
            </Typography.Text>
          ) : null}
        </Space>
      )
    },
    {
      title: '更新时间',
      dataIndex: 'updatedAt',
      width: 210, render: formatDateTime
    },
    {
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 400,
      render: (_, template) => (
        <Space size={4} wrap>
          {canManage && <Button type="link" size="small" onClick={() => openTemplateTestModal(template)}>
            预览/试发
          </Button>}
          {canManage && template.status === 'DRAFT' ? (
            <>
              <Button type="link" size="small" onClick={() => openEditTemplateModal(template)}>
                编辑
              </Button>
              <Button
                type="link"
                size="small"
                loading={publishingId === template.id}
                onClick={() => void handlePublishTemplate(template)}
              >
                发布
              </Button>
            </>
          ) : (
            <>
              <Button type="link" size="small" onClick={() => openViewTemplateModal(template)}>
                详情
              </Button>
              {canManage && template.status !== 'ARCHIVED' ? (
                <Button type="link" size="small" onClick={() => openReviseTemplateModal(template)}>
                  新建下一版
                </Button>
              ) : null}
            </>
          )}
          <MetadataVersionsAction identity={{ scope: template.tenantId === null ? 'APP' : 'TENANT', resourceType: 'MESSAGE_TEMPLATE', resourceKey: template.templateCode }} onPublished={() => void loadTemplates()} />
          {(template.versionCount ?? 1) > 1 ? (
            <Button type="link" size="small" onClick={() => void openHistoryDrawer(template)}>
              版本操作
            </Button>
          ) : null}
          {canManage && <ActionPopconfirm
            title="确认删除该模板？"
            okText="确定删除"
            cancelText="取消"
            disabled={template.status === 'ARCHIVED'}
            onConfirm={() => handleDeleteTemplate(template)}
          >
            <Button
              type="link"
              size="small"
              danger
              disabled={template.status === 'ARCHIVED'}
              loading={deletingTemplateId === template.id}
            >
              删除
            </Button>
          </ActionPopconfirm>}
        </Space>
      )
    }
  ];

  const ruleColumns: ColumnsType<MessageEventRule> = [
    { title: '规则编码', dataIndex: 'ruleCode', width: 220 },
    { title: '规则名称', dataIndex: 'ruleName', width: 180 },
    {
      title: '触发',
      key: 'trigger',
      width: 280,
      render: (_, rule) => `${rule.triggerKind} / ${rule.triggerCode} / v${rule.triggerSchemaVersion}`
    },
    {
      title: '运行状态',
      dataIndex: 'status',
      width: 110,
      render: (status: MessageEventRuleStatus, rule) => (
        <Space wrap size={4}>
          <StatusTag tone={eventRuleStatusTone[status]}>{eventRuleStatusLabel(status)}</StatusTag>
          {rule.draftRevisionId !== null && status !== 'DRAFT' ? <Tag color="orange">有未发布草稿</Tag> : null}
        </Space>
      )
    },
    { title: '优先级', dataIndex: 'priority', width: 90 },
    {
      title: '模板路由',
      key: 'templateRouteStrategies',
      width: 180,
      render: (_, rule) => {
        const strategyTypes = parseTemplateRouteStrategyTypes(rule.templateBindings);
        if (strategyTypes.length === 0) {
          return '无';
        }
        return (
          <Space size={4} wrap>
            {strategyTypes.map((strategyType) => (
              <Tag key={strategyType} color={templateRouteStrategyTagColor(strategyType)}>
                {strategyType}
              </Tag>
            ))}
          </Space>
        );
      }
    },
    { title: '更新时间', dataIndex: 'updatedAt', width: 210, render: formatDateTime },
    {
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 280,
      render: (_, rule) => (
        <Space size={4}>
          <Button type="link" size="small" onClick={() => openEditRuleModal(rule)}>
            {canManage ? '编辑' : '查看'}
          </Button>
          {canManage && <Button type="link" size="small" onClick={() => openDebugRuleModal(rule)}>
            链路调试
          </Button>}
          <MetadataVersionsAction label={canManage ? '版本与发布' : '版本历史'} identity={{ scope: rule.tenantId === null ? 'APP' : 'TENANT', resourceType: 'MESSAGE_EVENT_RULE', resourceKey: rule.id }} onPublished={() => { void loadRules(); }} />
          {!canManage || rule.status === 'DRAFT' || rule.status === 'WITHDRAWN' ? null : rule.status === 'DISABLED' ? (
            <Button
              type="link"
              size="small"
              loading={enablingRuleId === rule.id}
              onClick={() => void handleEnableRule(rule)}
            >
              启用
            </Button>
          ) : (
            <ActionPopconfirm
              title="确认停用该规则？"
              okText="确定停用"
              cancelText="取消"
              onConfirm={() => handleDisableRule(rule)}
            >
              <Button type="link" size="small" danger loading={disablingRuleId === rule.id}>
                停用
              </Button>
            </ActionPopconfirm>
          )}
        </Space>
      )
    }
  ];

  const channelAccountColumns: ColumnsType<MessageChannelAccount> = [
    {
      title: '通道',
      dataIndex: 'channel',
      width: 100,
      render: (channel: MessageChannel) => channelLabel(channel)
    },
    { title: '供应商编码', dataIndex: 'providerCode', width: 180 },
    { title: '账号名称', dataIndex: 'accountName', width: 180 },
    {
      title: '发送方',
      dataIndex: 'senderAddress',
      width: 190,
      render: (_, account) => account.senderAddress || account.senderName || '—'
    },
    {
      title: '机器人',
      dataIndex: 'robotName',
      width: 160,
      render: (_, account) => account.channel === 'DINGTALK' ? account.robotName || '—' : '—'
    },
    {
      title: '@所有人',
      dataIndex: 'atAll',
      width: 100,
      render: (_, account) => account.channel === 'DINGTALK' && account.atAll ? '是' : '否'
    },
    { title: '优先级', dataIndex: 'priority', width: 90 },
    {
      title: '凭证',
      dataIndex: 'credentialConfigured',
      width: 110,
      render: (configured: boolean, account) => account.channel === 'HTTP_CALLBACK' ? '由 HTTP Profile 管理' : (
        <StatusTag tone={configured ? 'success' : 'default'}>
          {configured ? '已配置' : '未配置'}
        </StatusTag>
      )
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 110,
      render: (status: MessageChannelAccountStatus) => (
        <StatusTag tone={channelAccountStatusTone[status]}>
          {channelAccountStatusLabel(status)}
        </StatusTag>
      )
    },
    { title: '更新时间', dataIndex: 'updatedAt', width: 210, render: formatDateTime },
    {
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 190,
      render: (_, account) => (
        <Space size={4}>
          <Button type="link" size="small" onClick={() => openEditChannelAccountModal(account)}>
            编辑
          </Button>
          {account.status === 'DISABLED' ? (
            <Button
              type="link"
              size="small"
              loading={togglingChannelAccountId === account.id}
              onClick={() => void handleEnableChannelAccount(account)}
            >
              启用
            </Button>
          ) : (
            <ActionPopconfirm
              title="确认停用该通道账号？"
              okText="确定停用"
              cancelText="取消"
              onConfirm={() => handleDisableChannelAccount(account)}
            >
              <Button
                type="link"
                size="small"
                danger
                loading={togglingChannelAccountId === account.id}
              >
                停用
              </Button>
            </ActionPopconfirm>
          )}
        </Space>
      )
    }
  ];

  function renderEmailSignatureVariableButtons(fieldName: EmailSignatureTemplateField, targetLabel: string) {
    return (
      <Space size={6} wrap style={{ marginTop: 8 }}>
        <Typography.Text type="secondary">可用变量</Typography.Text>
        {emailSignatureVariableNames.map((variableName) => (
          <Button
            key={`${fieldName}-${variableName}`}
            size="small"
            type="dashed"
            icon={<PlusOutlined />}
            aria-label={`插入 ${variableName} 到${targetLabel}`}
            onClick={() => insertEmailSettingsVariable(fieldName, variableName)}
          >
            {variableName}
          </Button>
        ))}
      </Space>
    );
  }

  const deliveryQueryToolbar = (
    <FilterPanel applied={{
      关键词: deliveryFilters.keyword ? true : undefined,
      渠道: deliveryFilters.channel && channelLabel(deliveryFilters.channel),
      消息类型: deliveryFilters.messageType && messageTypeLabel(deliveryFilters.messageType),
      状态: deliveryFilters.status && deliveryStatusLabel(deliveryFilters.status)
    }} onClear={handleDeliveryReset} disabled={deliveryRetry.pending}><Form name="notification-delivery-filters" scrollToFirstError={{ focus: true }} form={deliveryForm} onValuesChange={markFiltersChanged} layout="inline" onFinish={handleDeliverySearch}>
      <Form.Item name="keyword">
        <Input aria-label="模板编码 / 收件人 / 供应商消息 ID" placeholder="模板编码 / 收件人 / 供应商消息 ID" allowClear style={{ width: 260 }} />
      </Form.Item>
      <Form.Item name="channel">
        <Select aria-label="渠道" placeholder="渠道" allowClear style={{ width: 120 }} options={channelOptions} />
      </Form.Item>
      <Form.Item name="messageType">
        <Select
          aria-label="消息类型"
          placeholder="消息类型"
          allowClear
          style={{ width: 140 }}
          options={messageTypeOptions}
        />
      </Form.Item>
      <Form.Item name="status">
        <Select aria-label="状态" placeholder="状态" allowClear style={{ width: 120 }} options={deliveryStatusOptions} />
      </Form.Item>
      <Form.Item>
        <Space>
          <Button type="primary" htmlType="submit">
            查询
          </Button>
          <Button onClick={handleDeliveryReset}>重置</Button>
          {deliveryRetry.allowed && (
            <Button disabled={Boolean(batchDisabledReason)} loading={deliveryRetry.pending} onClick={() => deliveryRetry.retry(false)}>
              批量重发
            </Button>
          )}
        </Space>
      </Form.Item>
    </Form></FilterPanel>
  );

  const templateQueryToolbar = (
    <FilterPanel applied={{
      关键词: templateFilters.keyword,
      渠道: templateFilters.channel && channelLabel(templateFilters.channel),
      状态: templateFilters.status && statusLabel(templateFilters.status)
    }} onClear={handleTemplateReset}><Form name="notification-template-filters" scrollToFirstError={{ focus: true }} form={templateForm} layout="inline" onFinish={handleTemplateSearch}>
      <Form.Item name="keyword">
        <Input aria-label="模板编码 / 名称" placeholder="模板编码 / 名称" allowClear />
      </Form.Item>
      <Form.Item name="channel">
        <Select aria-label="渠道" placeholder="渠道" allowClear style={{ width: 120 }} options={channelOptions} />
      </Form.Item>
      <Form.Item name="status">
        <Select aria-label="状态" placeholder="状态" allowClear style={{ width: 120 }} options={statusOptions} />
      </Form.Item>
      <Form.Item>
        <Space>
          <Button type="primary" htmlType="submit">
            查询
          </Button>
          <Button onClick={handleTemplateReset}>重置</Button>
        </Space>
      </Form.Item>
    </Form></FilterPanel>
  );

  const ruleQueryToolbar = (
    <FilterPanel applied={{
      关键词: ruleFilters.keyword,
      状态: ruleFilters.status && eventRuleStatusLabel(ruleFilters.status)
    }} onClear={handleRuleReset}><Form name="notification-rule-filters" scrollToFirstError={{ focus: true }} form={ruleForm} layout="inline" onFinish={handleRuleSearch}>
      <Form.Item name="keyword">
        <Input aria-label="规则编码 / 名称 / 触发编码" placeholder="规则编码 / 名称 / 触发编码" allowClear />
      </Form.Item>
      <Form.Item name="status">
        <Select aria-label="状态" placeholder="状态" allowClear style={{ width: 120 }} options={eventRuleStatusOptions} />
      </Form.Item>
      <Form.Item>
        <Space>
          <Button type="primary" htmlType="submit">
            查询
          </Button>
          <Button onClick={handleRuleReset}>重置</Button>
        </Space>
      </Form.Item>
    </Form></FilterPanel>
  );

  const channelAccountQueryToolbar = (
    <FilterPanel applied={{
      关键词: channelAccountFilters.keyword,
      渠道: channelAccountFilters.channel && channelLabel(channelAccountFilters.channel),
      状态: channelAccountFilters.status && channelAccountStatusLabel(channelAccountFilters.status)
    }} onClear={handleChannelAccountReset}><Form name="notification-channelAccount-filters" scrollToFirstError={{ focus: true }} form={channelAccountForm} layout="inline" onFinish={handleChannelAccountSearch}>
      <Form.Item name="channel">
        <Select aria-label="通道" placeholder="通道" allowClear style={{ width: 120 }} options={externalChannelOptions} />
      </Form.Item>
      <Form.Item name="keyword">
        <Input aria-label="编码 / 名称 / 发送方 / 配置" placeholder="编码 / 名称 / 发送方 / 配置" allowClear />
      </Form.Item>
      <Form.Item name="status">
        <Select aria-label="状态"
          placeholder="状态"
          allowClear
          style={{ width: 120 }}
          options={channelAccountStatusOptions}
        />
      </Form.Item>
      <Form.Item>
        <Space>
          <Button type="primary" htmlType="submit">
            查询
          </Button>
          <Button onClick={handleChannelAccountReset}>重置</Button>
        </Space>
      </Form.Item>
    </Form></FilterPanel>
  );

  const emailSettingsContent = (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      {emailSettingsFeedback}
      <Typography.Text type="secondary">模板签名模式选择账号默认签名时，会使用这里配置的文本或 HTML 签名。</Typography.Text>
      <Descriptions bordered size="small" column={2}>
        <Descriptions.Item label="通道账号 ID">{emailSettings?.accountId ?? '—'}</Descriptions.Item>
        <Descriptions.Item label="供应商">{emailSettings?.providerCode ?? '—'}</Descriptions.Item>
        <Descriptions.Item label="发件名称">{emailSettings?.senderName ?? '—'}</Descriptions.Item>
        <Descriptions.Item label="发件地址">{emailSettings?.senderAddress ?? '—'}</Descriptions.Item>
      </Descriptions>
      {activeTab === 'email-settings' && <SmtpCredentialSettings />}
      <Form
        scrollToFirstError={{ focus: true }} form={emailSettingsForm}
        layout="vertical"
        onFinish={canManage ? handleEmailSettingsSubmit : undefined}
        onFinishFailed={revealEmailSettingsErrors}
        disabled={!canManage || loadingEmailSettings || savingEmailSettings}
      >
        <Form.Item
          label="文本签名模板"
          name="textTemplate"
          rules={[{ validator: validateEmailSignatureVariables }]}
          extra={renderEmailSignatureVariableButtons('textTemplate', '文本签名')}
        >
          <Input.TextArea rows={4} placeholder="Regards, {{senderName}}" allowClear />
        </Form.Item>
        <Form.Item
          label="HTML 签名模板"
          name="htmlTemplate"
          rules={[{ validator: validateEmailSignatureVariables }]}
          extra={renderEmailSignatureVariableButtons('htmlTemplate', 'HTML 签名')}
        >
          <Input.TextArea rows={5} placeholder="<p>{{senderName}}</p>" allowClear />
        </Form.Item>
        <Form.Item
          label="签名图片"
          extra='HTML 签名中用 <img src="cid:signature-logo"> 引用；最多 5 张'
        >
          <Form.List name="inlineImages">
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
                        <Form.Item
                          name={[field.name]}
                          getValueFromEvent={(selection: NotificationFileSelection) =>
                            selectInlineImage(emailSettingsForm.getFieldValue('inlineImages'), field.name, selection)}
                          rules={[{
                            validator: async (_, value?: EmailInlineImageFormItem) => {
                              if (!value?.fileCode?.trim()) throw new Error('请选择签名图片或输入文件编码');
                            }
                          }]}
                          style={{ marginBottom: 0 }}
                        >
                          <NotificationFileCodePicker
                            disabled={!canManage || loadingEmailSettings || savingEmailSettings}
                            bizType="message_channel_account"
                            bizId={emailSettings?.accountId}
                            bizRole="email_signature_image"
                            filePurpose="notification_email_attachment"
                            accept="image/png,image/jpeg,image/gif,image/webp"
                            uploadLabel="上传签名图片"
                            selectLabel="选择已有图片"
                            manualLabel={`签名图片 ${index + 1} 文件编码`}
                            uploadDisabledReason="邮件通道账号加载完成后才能选择已有图片"
                            previewImage
                          />
                        </Form.Item>
                        <Space style={{ marginTop: 8 }} wrap>
                          <Button
                            size="small"
                            type="dashed"
                            icon={<PlusOutlined />}
                            aria-label={`插入签名图片 ${index + 1} 到 HTML 签名`}
                            onClick={() => insertEmailSettingsInlineImage(field.name)}
                          >
                            插入到 HTML 签名
                          </Button>
                          <details>
                            <summary>高级 CID</summary>
                            <Form.Item
                              label="CID（自动生成，可调整）"
                              name={[field.name, 'cid']}
                              dependencies={[
                                ['inlineImages', field.name],
                                ...fields.slice(0, index).map(previous => ['inlineImages', previous.name, 'cid'])
                              ]}
                              rules={[
                                { required: true, whitespace: true, message: '请填写 CID' },
                                {
                                  pattern: cidPattern,
                                  message: 'CID 只能包含字母、数字、点、下划线和短横线，最多 80 位'
                                },
                                {
                                  validator: async (_, value?: string) => {
                                    const images: EmailInlineImageFormItem[] = emailSettingsForm.getFieldValue('inlineImages') ?? [];
                                    if (value && images.slice(0, index).some(item => item?.cid === value)) {
                                      throw new Error('签名图片 CID 不能重复');
                                    }
                                  }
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
                <Button
                  icon={<PlusOutlined />}
                  disabled={!canManage || loadingEmailSettings || savingEmailSettings || fields.length >= 5}
                  onClick={() => add({})}
                >
                  新增签名图片
                </Button>
              </Space>
            )}
          </Form.List>
        </Form.Item>
        <Form.Item>
          <Space>
            {canManage && <Button type="primary" htmlType="submit" loading={savingEmailSettings}>
              保存邮件设置
            </Button>}
            <Button onClick={() => void loadEmailSettings()} disabled={savingEmailSettings}>
              重新加载
            </Button>
          </Space>
        </Form.Item>
      </Form>
    </Space>
  );

  const tabActions: Partial<Record<MessagePageTabKey, ReactNode>> = {
    'send-records': canSendManual && <Button aria-label="手动发送" type="primary" icon={<PlusOutlined />} onClick={() => setManualOpen(true)}>手动发送</Button>,
    templates: canManage && <Button type="primary" onClick={openCreateTemplateModal}>新增模板</Button>,
    rules: canManage && <Button type="primary" onClick={openCreateRuleModal}>新增规则</Button>,
    'channel-accounts': canManage && <Button type="primary" onClick={openCreateChannelAccountModal}>新增通道账号</Button>
  };
  const tabAction = visibleTabKeys.has(activeTab) ? tabActions[activeTab] : undefined;
  const showScope = activeTab === 'templates' || activeTab === 'rules';
  const scopeSelector = showScope && <Space wrap>
    <Typography.Text>作用域</Typography.Text>
    <Select aria-label="消息元数据作用域" value={metadataOwnerScope} onChange={scope => {
      setMetadataOwnerScope(scope);
      templatePagination.setPage(1);
      rulePagination.setPage(1);
    }} style={{ width: 150 }}
      options={[{ label: '当前应用', value: 'APP' }, { label: '当前租户', value: 'TENANT' }]} />
  </Space>;
  const tabItems = [
    {
      key: 'send-records',
      label: '发送消息记录',
      children: (
        <Space direction="vertical" size={16} style={{ width: '100%' }}>
          <Typography.Text type="secondary">按渠道投递维度展示发送结果，可按模板编码、脱敏收件人或供应商消息 ID 检索。</Typography.Text>
          {deliveryQueryToolbar}
          {deliveryRetry.allowed && !deliveryListError && batchDisabledReason && <Typography.Text type="secondary">{batchDisabledReason}</Typography.Text>}
          {deliveryRetry.listFeedback}
          <DataTableShell<MessageDelivery>
            recordLayout={{
              title: 'channel', status: 'status', fields: ['templateCode', 'recipient', 'createdAt'],
              groups: [
                ['createdAt', 'sentAt'],
                ['channel', 'provider'],
                ['messageType', 'contentFormat']
              ]
            }}
            error={deliveryListError}
            onRetry={() => void loadDeliveries()}
            hasActiveFilters={hasAppliedFilters}
            onClearFilters={handleDeliveryReset}
            ariaLabel="发送消息记录"
            columns={deliveryColumns}
            dataSource={deliveryPage.items}
            loading={loadingDeliveries}
            pagination={{
              pageNo: deliveryPage.pageNo,
              pageSize: deliveryPage.pageSize,
              total: deliveryPage.total,
              onChange: deliveryPagination.onTablePageChange
            }}
          />
        </Space>
      )
    },
    {
      key: 'templates',
      label: '消息模板',
      children: (
        <Space direction="vertical" size={16} style={{ width: '100%' }}>
          {scopeSelector}
          {templateFeedback}
          {templateQueryToolbar}
          <DataTableShell<MessageTemplate>
            recordLayout={{
              title: 'templateName', status: 'status', fields: ['templateCode', 'channels', 'version'],
              groups: [
                ['templateName', 'templateCode'],
                ['messageType', 'contentFormat'],
                ['status', 'version']
              ]
            }}
            ariaLabel="消息模板"
            columns={templateColumns}
            dataSource={templatePage.items}
            loading={loadingTemplates}
            error={templateListError}
            onRetry={() => void loadTemplates()}
            hasActiveFilters={Object.values(templateFilters).some(Boolean)}
            pagination={{
              pageNo: templatePage.pageNo,
              pageSize: templatePage.pageSize,
              total: templatePage.total,
              onChange: templatePagination.onTablePageChange
            }}
          />
        </Space>
      )
    },
    {
      key: 'rules',
      label: '事件规则',
      children: (
        <Space direction="vertical" size={16} style={{ width: '100%' }}>
          {scopeSelector}
          <Typography.Text type="secondary">创建或启用前请先发布对应消息模板。停用后规则不再参与触发路由。</Typography.Text>
          {ruleFeedback}
          {ruleQueryToolbar}
          <DataTableShell<MessageEventRule>
            recordLayout={{ title: 'ruleName', status: 'status', fields: ['trigger', 'priority'] }}
            ariaLabel="事件规则"
            columns={ruleColumns}
            dataSource={rulePage.items}
            loading={loadingRules}
            error={ruleListError}
            onRetry={() => void loadRules()}
            hasActiveFilters={Object.values(ruleFilters).some(Boolean)}
            pagination={{
              pageNo: rulePage.pageNo,
              pageSize: rulePage.pageSize,
              total: rulePage.total,
              onChange: rulePagination.onTablePageChange
            }}
          />
        </Space>
      )
    },
    {
      key: 'channel-accounts',
      label: '通道账号',
      children: (
        <Space direction="vertical" size={16} style={{ width: '100%' }}>
          {channelAccountFeedback}
          {channelAccountQueryToolbar}
          <DataTableShell<MessageChannelAccount>
            recordLayout={{
              title: 'accountName', status: 'status', fields: ['channel', 'providerCode', 'credentialConfigured'],
              groups: [
                ['channel', 'providerCode'],
                ['accountName', 'senderAddress'],
                ['robotName', 'atAll'],
                ['status', 'credentialConfigured']
              ]
            }}
            ariaLabel="消息通道账号"
            columns={canManage ? channelAccountColumns : channelAccountColumns.filter(column => column.key !== 'actions')}
            dataSource={channelAccountPage.items}
            loading={loadingChannelAccounts}
            error={channelAccountListError}
            onRetry={() => void loadChannelAccounts()}
            hasActiveFilters={Object.values(channelAccountFilters).some(Boolean)}
            pagination={{
              pageNo: channelAccountPage.pageNo,
              pageSize: channelAccountPage.pageSize,
              total: channelAccountPage.total,
              onChange: channelAccountPagination.onTablePageChange
            }}
            scrollX={1400}
          />
        </Space>
      )
    },
    {
      key: 'email-settings',
      label: '邮件设置',
      children: emailSettingsContent
    }
  ].filter((item) => visibleTabKeys.has(item.key as MessagePageTabKey));

  return (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <ConsolePageHeader title={allowedTabs.length === 1 && firstVisibleTab === 'send-records' ? '通知投递记录' : '通知管理'} primaryAction={tabAction} />
      <ConsoleTabs tabListLabel="通知管理"
        activeKey={activeTab}
        onChange={(key) => setActiveTab(key as MessagePageTabKey)}
        destroyOnHidden
        items={tabItems}
      />

      <MessageTemplateModal
        ownerScope={metadataOwnerScope}
        open={templateModalOpen && (canManage || templateModalMode === 'view')}
        saving={saving}
        mode={templateModalMode}
        template={activeTemplate}
        triggerCatalog={triggerCatalog}
        triggerDefinitions={triggerDefinitions}
        onCancel={closeTemplateModal}
        onSubmit={handleTemplateSubmit}
        onCreateNextVersion={
          canManage && activeTemplate
            ? () => openReviseTemplateModal(activeTemplate)
          : undefined
        }
      />
      <MessageTemplateTestModal
        open={canManage && templateTestOpen}
        saving={templateTestSaving}
        template={templateTestTemplate}
        result={templateTestResult}
        onClearResult={clearTemplateTestResult}
        onCancel={closeTemplateTestModal}
        onSubmit={handleTemplateTestSubmit}
      />
      <MessageChannelAccountModal
        open={canManage && channelAccountModalOpen}
        saving={savingChannelAccount}
        account={editingChannelAccount}
        onCancel={closeChannelAccountModal}
        onSubmit={handleChannelAccountSubmit}
      />
      <ManualNotificationModal catalog={compositionCatalog} open={manualOpen} recipientStrategies={recipientStrategies} recipientLookups={recipientLookups}
        publishedTemplateOptions={publishedTemplateOptions} onCancel={() => setManualOpen(false)} onAccepted={() => { void loadDeliveries(); }} />
      <MessageEventRuleModal
        catalog={compositionCatalog}
        ownerScope={metadataOwnerScope}
        open={ruleModalOpen}
        saving={savingRule}
        editingRule={editingRule}
        triggerDefinitions={triggerDefinitions}
        recipientStrategies={recipientStrategies}
        recipientLookups={recipientLookups}
        publishedTemplateOptions={publishedTemplateOptions}
        onOwnerScopeChange={setRuleEditorOwnerScope}
        onCancel={closeRuleModal}
        onSubmit={handleRuleSubmit}
        onValidate={validateMessageEventRule}
        onEstimateRecipientStrategy={estimateRecipientStrategy}
      />
      <MessageEventRuleDebugModal
        open={canManage && debugModalOpen}
        saving={debugSaving}
        rule={debugRule}
        triggerCatalog={triggerCatalog}
        triggerDefinitions={triggerDefinitions}
        result={debugResult}
        onClearResult={clearDebugResult}
        onCancel={closeDebugRuleModal}
        onSubmit={handleDebugRuleSubmit}
      />
      <Drawer
        title={activeDelivery ? `投递详情 · ${activeDelivery.id}` : '投递详情'}
        open={deliveryDetailOpen}
        width={720}
        closable={!deliveryRetry.pending}
        onClose={() => { if (!deliveryRetry.pending) closeDeliveryDetail(); }}
        destroyOnHidden
        extra={
          deliveryRetry.allowed && activeDelivery && canRetryDelivery(activeDelivery) ? (
            <Button
              type="primary"
              loading={deliveryRetry.pending}
              disabled={deliveryDetailLoading || Boolean(deliveryDetailError)}
              onClick={() => deliveryRetry.retry(true)}
            >
              重发
            </Button>
          ) : null
        }
      >
        {activeDelivery ? (
          <Space direction="vertical" size={12} style={{ width: '100%' }}>
            {deliveryRetry.detailFeedback}
            {deliveryDetailError && <Alert message={deliveryDetailError} type="error" showIcon
              action={<Button onClick={() => void openDeliveryDetail(activeDelivery)}>重新加载</Button>} />}
            {activeDelivery.channel === 'HTTP_CALLBACK' && activeDelivery.asyncJobId ? <NotificationHttpDeliveryDetail key={activeDelivery.id} deliveryId={activeDelivery.id}
              status={activeDelivery.status} canReconcile={canReconcileHttp} onChanged={() => { void openDeliveryDetail(activeDelivery); void loadDeliveries(); }} /> : activeDelivery.channel === 'HTTP_CALLBACK'
                ? <Alert type="info" showIcon message="尚未受理 HTTP 投递，未创建发送任务" /> : null}
            {deliveryDetailLoading ? <Alert message="投递详情加载中" type="info" showIcon /> : null}
            <Descriptions column={{ xs: 1, sm: 2 }} size="small" bordered>
              <Descriptions.Item label="渠道">
                {channelLabel(activeDelivery.channel)}
              </Descriptions.Item>
              <Descriptions.Item label="消息类型">
                {messageTypeLabel(activeDelivery.messageType)}
              </Descriptions.Item>
              <Descriptions.Item label="模板">
                {activeDelivery.templateCode} / v{activeDelivery.templateVersion}
              </Descriptions.Item>
              <Descriptions.Item label="收件人类型">
                {recipientTypeLabel(activeDelivery.recipientType)}
              </Descriptions.Item>
              <Descriptions.Item label="收件人">
                {activeDelivery.recipientAddressMask || activeDelivery.recipientId || '—'}
              </Descriptions.Item>
              <Descriptions.Item label="状态">
                <StatusTag tone={deliveryStatusTone[activeDelivery.status]}>
                  {deliveryStatusLabel(activeDelivery.status)}
                </StatusTag>
              </Descriptions.Item>
              <Descriptions.Item label="尝试次数">
                {activeDelivery.attempts} / {activeDelivery.maxAttempts}
              </Descriptions.Item>
              <Descriptions.Item label="创建时间">{formatDateTime(activeDelivery.createdAt)}</Descriptions.Item>
              <Descriptions.Item label="标题">
                {activeDelivery.subjectSnapshot || '—'}
              </Descriptions.Item>
            </Descriptions>
            {activeDelivery.providerErrorMessage || activeDelivery.providerErrorCode ? (
              <Alert
                type="error"
                showIcon
                message={activeDelivery.providerErrorCode || '投递错误'}
                description={activeDelivery.providerErrorMessage}
              />
            ) : null}
            <div>
              <Typography.Text strong>正文预览</Typography.Text>
              <div style={{ marginTop: 8 }}>
                <NotificationTemplatePreview
                  channel={activeDelivery.channel}
                  contentFormat={activeDelivery.contentFormat}
                  subject={activeDelivery.subjectSnapshot}
                  body={activeDelivery.bodySnapshot}
                />
              </div>
            </div>
            <Collapse
              size="small"
              items={[
                {
                  key: 'delivery-metadata',
                  label: '供应商与投递时间',
                  children: (
                    <Descriptions column={{ xs: 1, sm: 2 }} size="small" bordered>
                      <Descriptions.Item label="请求 ID">{activeDelivery.requestId}</Descriptions.Item>
                      <Descriptions.Item label="供应商">{activeDelivery.providerCode || '—'}</Descriptions.Item>
                      <Descriptions.Item label="供应商消息 ID">{activeDelivery.providerMessageId || '—'}</Descriptions.Item>
                      <Descriptions.Item label="供应商状态">{activeDelivery.providerStatus || '—'}</Descriptions.Item>
                      <Descriptions.Item label="发送时间">{formatDateTime(activeDelivery.sentAt)}</Descriptions.Item>
                      <Descriptions.Item label="送达时间">{activeDelivery.deliveredAt || '—'}</Descriptions.Item>
                      <Descriptions.Item label="失败时间">{activeDelivery.failedAt || '—'}</Descriptions.Item>
                    </Descriptions>
                  )
                },
                {
                  key: 'body-snapshot',
                  label: '原始正文快照',
                  children: (
                    <Typography.Paragraph style={{ margin: 0, whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>
                      {activeDelivery.bodySnapshot}
                    </Typography.Paragraph>
                  )
                }
              ]}
            />
          </Space>
        ) : null}
      </Drawer>
      <Drawer
        title={historyCode ? `版本操作 · ${historyCode}` : '版本操作'}
        open={historyOpen}
        width={720}
        onClose={closeHistoryDrawer}
        destroyOnHidden
      >
        <ResponsiveTable<MessageTemplate>
          recordLayout={{ title: 'templateName', status: 'status' }}
          rowKey="id"
          size="small"
          loading={loadingHistory}
          pagination={false}
          dataSource={historyVersions}
          columns={[
            {
              title: '版本',
              dataIndex: 'version',
              width: 80,
              render: (version: number) => `v${version}`
            },
            {
              title: '状态',
              dataIndex: 'status',
              width: 110,
              render: (status: MessageTemplateStatus) => (
                <StatusTag tone={statusTone[status]}>{statusLabel(status)}</StatusTag>
              )
            },
            {
              title: '名称',
              dataIndex: 'templateName',
              ellipsis: true
            },
            {
              title: '更新时间',
              dataIndex: 'updatedAt',
              width: 190, render: formatDateTime
            },
            {
              title: '操作',
              key: 'actions',
              width: 250,
              render: (_, version) => (
                <Space size={4}>
                  {canManage && <Button
                    type="link"
                    size="small"
                    onClick={() => {
                      closeHistoryDrawer();
                      openTemplateTestModal(withLatestVersionMeta(version, historyVersions));
                    }}
                  >
                    预览/试发
                  </Button>}
                  <Button
                    type="link"
                    size="small"
                    onClick={() => {
                      closeHistoryDrawer();
                      openViewTemplateModal(withLatestVersionMeta(version, historyVersions));
                    }}
                  >
                    详情
                  </Button>
                  {canManage && version.status !== 'ARCHIVED' ? (
                    <Button
                      type="link"
                      size="small"
                      onClick={() => {
                        closeHistoryDrawer();
                        openReviseTemplateModal(withLatestVersionMeta(version, historyVersions));
                      }}
                    >
                      新建下一版
                    </Button>
                  ) : null}
                </Space>
              )
            }
          ]}
        />
      </Drawer>
    </Space>
  );
}

export function MessageRecordsPage() {
  return <MessagesPage allowedTabs={messageRecordTabs} />;
}











function parseTemplateRouteStrategyTypes(templateBindings: string): string[] {
  try {
    const parsed = JSON.parse(templateBindings) as unknown;
    if (!Array.isArray(parsed)) {
      return [];
    }
    const strategyTypes = parsed.flatMap((item) => {
      const binding = toRecord(item);
      const routeStrategy = toRecord(binding?.routeStrategy);
      const strategyType = routeStrategy?.strategyType;
      return typeof strategyType === 'string' && strategyType.trim() ? [strategyType.trim()] : [];
    });
    return Array.from(new Set(strategyTypes));
  } catch {
    return [];
  }
}

function templateRouteStrategyTagColor(strategyType: string) {
  if (strategyType === 'CONTACT_REGION') {
    return 'green';
  }
  if (strategyType === 'SMS_REGION') {
    return 'blue';
  }
  return 'default';
}
