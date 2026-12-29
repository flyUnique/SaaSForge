import { Form } from 'antd';
import { useEffect, useMemo, useState } from 'react';
import { ApiError } from '../../shared/api/httpClient';
import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { usePaginationState } from '../../shared/hooks/usePaginationState';
import type { MessageEventRuleFilters } from './messageManagementTypes';
import {
  notificationOwnerScope,
  createMessageEventRule,
  disableMessageEventRule,
  enableMessageEventRule,
  listMessageEventRules,
  estimateRecipientStrategy,
  testMessageEventRule,
  updateMessageEventRule,
  validateMessageEventRule
} from '../../shared/api/notificationApi';
import type {
  CreateMessageEventRulePayload,
  NotificationMetadataOwnerScope,
  MessageEventRule,
  MessageEventRuleTestPayload,
  MessageEventRuleTestResult,
  UpdateMessageEventRulePayload
} from '../../shared/api/notificationApi';
import { usePageRequest } from '../../shared/hooks/usePageRequest';

const ruleTestErrors = new Map([
  ['NOTIFICATION_RULE_DISABLED', '规则已停用，仅支持干跑校验。'],
  ['NOTIFICATION_RULE_TEST_CHANNEL_REQUIRED', '请选择测试通道。'],
  ['NOTIFICATION_RULE_TEST_CHANNEL_NOT_BOUND', '所选通道需要且只能绑定一个模板，请检查规则配置。']
]);

/** Owns Rules queries, editor state and explicit user mutations. */
export function useMessageRules(
  active: boolean,
  metadataOwnerScope: NotificationMetadataOwnerScope
) {
  const { message, feedbackError, clearError } = usePageFeedback();
  useEffect(clearError, [active, metadataOwnerScope, clearError]);
  const [ruleForm] = Form.useForm<MessageEventRuleFilters>();
  const [ruleFilters, setRuleFilters] = useState<MessageEventRuleFilters>({});
  const [saving, setSaving] = useState(false);
  const [disablingRuleId, setDisablingRuleId] = useState<string | null>(null);
  const [enablingRuleId, setEnablingRuleId] = useState<string | null>(null);
  const [ruleModalOpen, setRuleModalOpen] = useState(false);
  const [ruleEditorOwnerScope, setRuleEditorOwnerScope] =
    useState<NotificationMetadataOwnerScope>('TENANT');
  const [editingRule, setEditingRule] = useState<MessageEventRule | null>(null);
  const [debugRule, setDebugRule] = useState<MessageEventRule | null>(null);
  const [debugModalOpen, setDebugModalOpen] = useState(false);
  const [debugSaving, setDebugSaving] = useState(false);
  const [debugResult, setDebugResult] =
    useState<MessageEventRuleTestResult | null>(null);
  const rulePagination = usePaginationState();
  const templateChoiceOwnerScope = ruleModalOpen
    ? ruleEditorOwnerScope
    : metadataOwnerScope;

  const query = useMemo(() => ({
    ownerScope: metadataOwnerScope, ...rulePagination.pageQuery, ...ruleFilters
  }), [metadataOwnerScope, rulePagination.pageQuery, ruleFilters]);
  const {
    page: rulePage, loading: loadingRules, error: ruleListError, reload: loadRules
  } = usePageRequest(active, listMessageEventRules, query, '事件规则加载失败', rulePagination.setPage);

  function handleRuleSearch(values: MessageEventRuleFilters) {
    setRuleFilters(normalizeRuleFilters(values));
    rulePagination.setPage(1);
  }

  function handleRuleReset() {
    ruleForm.resetFields();
    setRuleFilters({});
    rulePagination.setPage(1);
  }

  function openCreateRuleModal() {
    setRuleEditorOwnerScope(metadataOwnerScope);
    setEditingRule(null);
    setRuleModalOpen(true);
  }

  function openEditRuleModal(rule: MessageEventRule) {
    setRuleEditorOwnerScope(notificationOwnerScope(rule));
    setEditingRule(rule);
    setRuleModalOpen(true);
  }

  function closeRuleModal() {
    setRuleModalOpen(false);
    setEditingRule(null);
  }

  function openDebugRuleModal(rule: MessageEventRule) {
    setDebugRule(rule);
    setDebugResult(null);
    setDebugModalOpen(true);
  }

  function closeDebugRuleModal() {
    setDebugModalOpen(false);
    setDebugRule(null);
    setDebugResult(null);
  }

  async function handleDebugRuleSubmit(payload: MessageEventRuleTestPayload) {
    if (!debugRule) {
      return;
    }
    setDebugResult(null);
    setDebugSaving(true);
    try {
      const next = await testMessageEventRule(
        debugRule.id,
        notificationOwnerScope(debugRule),
        payload
      );
      setDebugResult(next);
      if (next.status === 'NO_MATCH') return;
      if (next.success) {
        message.success(next.dryRun ? '干跑校验通过' : '测试发送已创建');
      } else {
        message.warning(next.message || '调试未通过');
      }
    } catch (error) {
      const hint = error instanceof ApiError && error.code ? ruleTestErrors.get(error.code) : undefined;
      throw new Error(hint ?? '规则调试失败，请检查输入后重试。');
    } finally {
      setDebugSaving(false);
    }
  }

  async function handleRuleSubmit(
    payload: CreateMessageEventRulePayload | UpdateMessageEventRulePayload
  ) {
    setSaving(true);
    try {
      if (editingRule) {
        await updateMessageEventRule(
          editingRule.id,
          payload,
          editingRule.publicationVersion
        );
        message.success('事件规则草稿已保存，发布后生效');
      } else {
        await createMessageEventRule(payload as CreateMessageEventRulePayload);
        message.success('事件规则草稿已创建，发布后生效');
      }
      closeRuleModal();
      await loadRules();
    } catch {
      message.error(editingRule ? '事件规则更新失败' : '事件规则创建失败');
      throw new Error('rule-save-failed');
    } finally {
      setSaving(false);
    }
  }

  async function handleDisableRule(rule: MessageEventRule) {
    setDisablingRuleId(rule.id);
    try {
      await disableMessageEventRule(rule.id, notificationOwnerScope(rule));
      message.success('事件规则已停用');
      await loadRules();
    } catch {
      message.error('事件规则停用失败');
    } finally {
      setDisablingRuleId(null);
    }
  }

  async function handleEnableRule(rule: MessageEventRule) {
    setEnablingRuleId(rule.id);
    try {
      await enableMessageEventRule(rule.id, notificationOwnerScope(rule));
      message.success('事件规则已启用');
      await loadRules();
    } catch (error) {
      message.error(error instanceof ApiError && error.code === 'NOTIFICATION_TEMPLATE_UNAVAILABLE'
        ? `事件规则启用失败，请先为“${rule.ruleName}”绑定的通道发布对应模板。`
        : '事件规则启用失败');
    } finally {
      setEnablingRuleId(null);
    }
  }

  return {
    feedbackError,
    ruleFilters,
    ruleListError,
    ruleForm,
    rulePage,
    loadingRules,
    saving,
    disablingRuleId,
    enablingRuleId,
    ruleModalOpen,
    editingRule,
    debugRule,
    debugModalOpen,
    debugSaving,
    debugResult,
    clearDebugResult: () => setDebugResult(null),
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
  };
}

function normalizeRuleFilters(
  values: MessageEventRuleFilters
): MessageEventRuleFilters {
  const filters: MessageEventRuleFilters = {};
  const keyword = values.keyword?.trim();
  if (keyword) {
    filters.keyword = keyword;
  }
  if (values.status) {
    filters.status = values.status;
  }
  return filters;
}
