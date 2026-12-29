import { Form } from 'antd';
import { ApiError } from '../../shared/api/httpClient';
import { useEffect, useMemo, useRef, useState } from 'react';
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
import { type UploadedEmailFiles, withUploadedPendingEmailFiles } from './messageTemplateFiles';

const templateDefinitionErrors = new Map([
  ['NOTIFICATION_TEMPLATE_SCHEMA_INVALID', '模板变量定义无效，请检查每个变量的 type 和 required。'],
  ['NOTIFICATION_TEMPLATE_VARIABLE_INVALID', '标题或正文引用了未声明的变量，请核对占位符和变量名。'],
  ['EMAIL_TEMPLATE_CONFIG_INVALID', '邮件配置无效，请检查签名、图片、附件和关联的变量定义。']
]);

const templateTestErrors = new Map([
  ...templateDefinitionErrors,
  ['NOTIFICATION_TEMPLATE_TEST_ARCHIVED', '模板已归档，仅支持预览。'],
  ['NOTIFICATION_TEMPLATE_TEST_CHANNEL_REQUIRED', '请选择测试通道。'],
  ['NOTIFICATION_TEMPLATE_TEST_CHANNEL_NOT_SUPPORTED', '模板不支持所选测试通道，请刷新模板后重试。'],
  ['NOTIFICATION_TEMPLATE_VARIABLE_MISSING', '请补齐必填模板变量后重试。'],
  ['NOTIFICATION_TEMPLATE_TEST_VARIABLE_UNKNOWN', '存在未声明的模板变量，请核对变量定义。'],
  ['NOTIFICATION_TEMPLATE_TEST_VARIABLE_TYPE_INVALID', '模板变量格式不正确，请按声明的类型填写。'],
  ['EMAIL_ATTACHMENT_REQUIRED', '请补齐必填附件的文件变量和业务引用后重试。'],
  ['EMAIL_ATTACHMENT_FORBIDDEN', '无法解析必填邮件附件，请检查文件编码和业务绑定。'],
  ['EMAIL_ATTACHMENT_LIMIT_EXCEEDED', '邮件附件总大小不能超过 15 MB，请移除部分附件后重试。'],
  ['EMAIL_SIGNATURE_REQUIRED', '请启用邮箱账号并在邮件设置中补齐当前正文格式的默认签名。'],
  ['EMAIL_INLINE_IMAGE_FORBIDDEN', '无法解析邮件图片，请检查图片格式和文件绑定。']
]);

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
  const [incompleteDraft, setIncompleteDraft] = useState<MessageTemplate | null>(null);
  const uploadedFiles = useRef<UploadedEmailFiles>(new WeakMap());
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
    uploadedFiles.current = new WeakMap();
    setIncompleteDraft(null);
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
    } catch (error) {
      const hint = error instanceof ApiError && error.code ? templateTestErrors.get(error.code) : undefined;
      throw new Error(hint ?? '模板预览/试发失败，请检查输入后重试。');
    } finally {
      setTemplateTestSaving(false);
    }
  }

  async function handleTemplateSubmit(
    payload: MessageTemplatePayload,
    options?: MessageTemplateSubmitOptions
  ) {
    setSaving(true);
    const existing = incompleteDraft ?? (templateModalMode === 'edit' ? activeTemplate : null);
    let target = existing;
    try {
      let values = payload;
      if (target) {
        values = {
          ...payload,
          ownerScope: notificationOwnerScope(target),
          templateCode: target.templateCode,
          version: target.version,
          languageTag: payload.languageTag ?? target.languageTag
        };
      } else {
        if (templateModalMode === 'revise' && activeTemplate) {
          const latest = activeTemplate.latestVersion ?? Math.max(
            activeTemplate.version, activeTemplate.livePublishedVersion ?? activeTemplate.version
          );
          values = { ...payload, templateCode: activeTemplate.templateCode, version: payload.version ?? latest + 1 };
        }
        target = await createMessageTemplate(values);
      }

      // Local files must be bound to a saved template ID before their codes can be written to the draft.
      if (options?.pendingEmailFiles?.length) {
        values = await withUploadedPendingEmailFiles(
          target.id,
          { ...values, templateCode: target.templateCode },
          options.pendingEmailFiles,
          uploadedFiles.current
        );
      }
      if (existing || options?.pendingEmailFiles?.length) await updateMessageTemplate(target.id, values);

      message.success(templateModalMode === 'revise'
        ? '已创建下一版草稿，发布后生效'
        : templateModalMode === 'edit' ? '消息模板已更新' : '消息模板已新增');
      closeTemplateModal();
      await loadTemplates();
    } catch {
      if (!existing && target) {
        setIncompleteDraft(target);
        await loadTemplates();
      } else if (!incompleteDraft) {
        message.error('消息模板保存失败');
      }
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
      } catch (error) {
        const hint = error instanceof ApiError && error.code ? templateDefinitionErrors.get(error.code) : undefined;
        message.error(hint ?? '消息模板发布失败');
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
    incompleteDraft,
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
