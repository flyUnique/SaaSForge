import { Form } from 'antd';
import { useEffect, useMemo, useState } from 'react';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { usePaginationState } from '../../shared/hooks/usePaginationState';
import type {
  MessageTemplateFilters,
  MessageTemplateModalMode,
  MessageTemplateSubmitOptions
} from './messageManagementTypes';
import {
  notificationOwnerScope,
  createMessageTemplate,
  deleteMessageTemplate,
  listMessageTemplateVersions,
  listMessageTemplates,
  publishMessageTemplate,
  testMessageTemplate,
  updateMessageTemplate
} from '../../shared/api/notificationApi';
import type {
  NotificationMetadataOwnerScope,
  MessageTemplate,
  MessageTemplatePayload,
  MessageTemplateTestPayload,
  MessageTemplateTestResult
} from '../../shared/api/notificationApi';
import { usePageRequest } from '../../shared/hooks/usePageRequest';
import { withUploadedPendingEmailFiles } from './messageTemplateFiles';

/** Owns Templates queries, editor state and explicit user mutations. */
export function useMessageTemplates(
  active: boolean,
  metadataOwnerScope: NotificationMetadataOwnerScope
) {
  const requests = useRequestEpoch();
  const { message, feedbackError, clearError } = usePageFeedback();
  useEffect(clearError, [active, metadataOwnerScope, clearError]);
  const handlePublishTemplateLock = useSubmissionLock();
  const handleDeleteTemplateLock = useSubmissionLock();
  const [templateForm] = Form.useForm<MessageTemplateFilters>();
  const [templateFilters, setTemplateFilters] =
    useState<MessageTemplateFilters>({});
  const [saving, setSaving] = useState(false);
  const [publishingId, setPublishingId] = useState<string | null>(null);
  const [deletingTemplateId, setDeletingTemplateId] = useState<string | null>(
    null
  );
  const [templateModalOpen, setTemplateModalOpen] = useState(false);
  const [templateModalMode, setTemplateModalMode] =
    useState<MessageTemplateModalMode>('create');
  const [activeTemplate, setActiveTemplate] = useState<MessageTemplate | null>(
    null
  );
  const [templateTestOpen, setTemplateTestOpen] = useState(false);
  const [templateTestSaving, setTemplateTestSaving] = useState(false);
  const [templateTestTemplate, setTemplateTestTemplate] =
    useState<MessageTemplate | null>(null);
  const [templateTestResult, setTemplateTestResult] =
    useState<MessageTemplateTestResult | null>(null);
  const [historyOpen, setHistoryOpen] = useState(false);
  const [historyCode, setHistoryCode] = useState<string | null>(null);
  const [historyVersions, setHistoryVersions] = useState<MessageTemplate[]>([]);
  const [loadingHistory, setLoadingHistory] = useState(false);
  const templatePagination = usePaginationState();

  const query = useMemo(() => ({
    ownerScope: metadataOwnerScope, ...templatePagination.pageQuery, ...templateFilters
  }), [metadataOwnerScope, templatePagination.pageQuery, templateFilters]);
  const {
    page: templatePage, loading: loadingTemplates, error: templateListError, reload: loadTemplates
  } = usePageRequest(active, listMessageTemplates, query, '消息模板加载失败', templatePagination.setPage);

  function handleTemplateSearch(values: MessageTemplateFilters) {
    setTemplateFilters(normalizeTemplateFilters(values));
    templatePagination.setPage(1);
  }

  function handleTemplateReset() {
    templateForm.resetFields();
    setTemplateFilters({});
    templatePagination.setPage(1);
  }

  function openCreateTemplateModal() {
    setTemplateModalMode('create');
    setActiveTemplate(null);
    setTemplateModalOpen(true);
  }

  function openEditTemplateModal(template: MessageTemplate) {
    setTemplateModalMode('edit');
    setActiveTemplate(template);
    setTemplateModalOpen(true);
  }

  function openViewTemplateModal(template: MessageTemplate) {
    setTemplateModalMode('view');
    setActiveTemplate(template);
    setTemplateModalOpen(true);
  }

  function openReviseTemplateModal(template: MessageTemplate) {
    const latestVersion =
      template.latestVersion ??
      Math.max(
        template.version,
        template.livePublishedVersion ?? template.version
      );
    setTemplateModalMode('revise');
    setActiveTemplate({
      ...template,
      latestVersion
    });
    setTemplateModalOpen(true);
  }

  function closeTemplateModal() {
    setTemplateModalOpen(false);
    setActiveTemplate(null);
    setTemplateModalMode('create');
  }

  async function openHistoryDrawer(template: MessageTemplate) {
    const isCurrent = requests.begin('openHistoryDrawer');
    setHistoryCode(template.templateCode);
    setHistoryOpen(true);
    setLoadingHistory(true);
    try {
      const versions = await listMessageTemplateVersions(
        template.templateCode,
        notificationOwnerScope(template)
      );
      if (!isCurrent()) return;
      setHistoryVersions(versions);
    } catch {
      if (!isCurrent()) return;
      message.error('加载历史版本失败');
      setHistoryVersions([]);
    } finally {
      if (isCurrent()) {
        setLoadingHistory(false);
      }
    }
  }

  function closeHistoryDrawer() {
    requests.invalidate('openHistoryDrawer');
    setHistoryOpen(false);
    setHistoryCode(null);
    setHistoryVersions([]);
  }

  function openTemplateTestModal(template: MessageTemplate) {
    setTemplateTestTemplate(template);
    setTemplateTestResult(null);
    setTemplateTestOpen(true);
  }

  function closeTemplateTestModal() {
    setTemplateTestOpen(false);
    setTemplateTestTemplate(null);
    setTemplateTestResult(null);
  }

  async function handleTemplateTestSubmit(payload: MessageTemplateTestPayload) {
    if (!templateTestTemplate) {
      return;
    }
    setTemplateTestResult(null);
    setTemplateTestSaving(true);
    try {
      const next = await testMessageTemplate(
        templateTestTemplate.id,
        notificationOwnerScope(templateTestTemplate),
        payload
      );
      setTemplateTestResult(next);
      if (next.success) {
        message.success(next.dryRun ? '服务端预览完成' : '模板试发已创建');
      } else {
        message.warning(next.message || '模板预览/试发未成功');
      }
    } catch {
      throw new Error('模板预览/试发失败，请检查输入后重试。');
    } finally {
      setTemplateTestSaving(false);
    }
  }

  async function handleTemplateSubmit(
    payload: MessageTemplatePayload,
    options?: MessageTemplateSubmitOptions
  ) {
    setSaving(true);
    try {
      let savedTemplate: MessageTemplate;
      let savedPayload = payload;
      if (templateModalMode === 'edit' && activeTemplate) {
        savedPayload = {
          ...payload,
          templateCode: activeTemplate.templateCode,
          languageTag: payload.languageTag ?? activeTemplate.languageTag,
          version: payload.version ?? activeTemplate.version
        };
        savedTemplate = await updateMessageTemplate(
          activeTemplate.id,
          savedPayload
        );
        message.success('消息模板已更新');
      } else if (templateModalMode === 'revise' && activeTemplate) {
        const nextVersion =
          (activeTemplate.latestVersion ??
            Math.max(
              activeTemplate.version,
              activeTemplate.livePublishedVersion ?? activeTemplate.version
            )) + 1;
        savedPayload = {
          ...payload,
          templateCode: activeTemplate.templateCode,
          version: payload.version ?? nextVersion
        };
        savedTemplate = await createMessageTemplate(savedPayload);
        message.success('已创建下一版草稿，发布后生效');
      } else {
        savedTemplate = await createMessageTemplate(payload);
        message.success('消息模板已新增');
      }
      if (options?.pendingEmailFiles?.length) {
        const patchedPayload = await withUploadedPendingEmailFiles(
          savedTemplate.id,
          savedPayload,
          options.pendingEmailFiles
        );
        await updateMessageTemplate(savedTemplate.id, patchedPayload);
      }
      closeTemplateModal();
      await loadTemplates();
    } catch {
      message.error('消息模板保存失败');
      throw new Error('template-save-failed');
    } finally {
      setSaving(false);
    }
  }

  async function handlePublishTemplate(template: MessageTemplate) {
    return handlePublishTemplateLock.run(async () => {
      setPublishingId(template.id);
      try {
        await publishMessageTemplate(
          template.id,
          notificationOwnerScope(template)
        );
        message.success('消息模板已发布');
        await loadTemplates();
      } catch {
        message.error('消息模板发布失败');
      } finally {
        setPublishingId(null);
      }
    });
  }

  async function handleDeleteTemplate(template: MessageTemplate) {
    return handleDeleteTemplateLock.run(async () => {
      setDeletingTemplateId(template.id);
      try {
        await deleteMessageTemplate(
          template.id,
          notificationOwnerScope(template)
        );
        message.success('消息模板已删除');
        await loadTemplates();
      } catch {
        message.error('消息模板删除失败');
      } finally {
        setDeletingTemplateId(null);
      }
    });
  }

  return {
    feedbackError,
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
    clearTemplateTestResult: () => setTemplateTestResult(null),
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
  };
}

function normalizeTemplateFilters(
  values: MessageTemplateFilters
): MessageTemplateFilters {
  const filters: MessageTemplateFilters = {};
  const keyword = values.keyword?.trim();
  if (keyword) {
    filters.keyword = keyword;
  }
  if (values.channel) {
    filters.channel = values.channel;
  }
  if (values.status) {
    filters.status = values.status;
  }
  return filters;
}
