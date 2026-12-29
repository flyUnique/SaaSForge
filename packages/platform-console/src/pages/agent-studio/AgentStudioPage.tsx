import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { ConsoleTabs } from '../../shared/design/ConsoleTabs';
import { AgentStudioSchedules, AgentStudioVersions } from '../../features/agent-studio/AgentStudioManagement';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { useSubmissionLock } from '../../shared/hooks/useSubmissionLock';
import { useRequestEpoch } from '../../shared/hooks/useRequestEpoch';
import { useEditorInteraction } from '../../shared/hooks/useEditorInteraction';
import { useConfirmAction } from '../../shared/design/useFeedback';
import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { DetailDrawer as Drawer } from '../../shared/design/DetailDrawer';
import { MetadataVersionsAction } from '../../features/metadata-change/MetadataVersionsAction';
import {
  ArrowLeftOutlined,
  ClockCircleOutlined,
  CloudSyncOutlined,
  ExperimentOutlined,
  HistoryOutlined,
  LoadingOutlined,
  CalendarOutlined,
  SendOutlined
} from '@ant-design/icons';
import { Alert, Button, Checkbox, Divider, Empty, Input, InputNumber, Modal, Select, Space, Spin, Tooltip, Typography } from 'antd';
import { useEffect, useId, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { focusDrawerResult } from '../../shared/utils/overlayFocus';
import { useNavigate, useParams } from 'react-router-dom';

import { AgentSkillsPanel, AgentToolsPanel, loadStudioResources } from '../../features/agent-studio/AgentResourcePanels';
import { agentAliasError } from '../../entities/agent/alias';
import type { AgentDefinitionDetail, AgentModelProfile } from '../../entities/agent/types';
import type { AgentStudioDraftContent, AgentStudioResourceCatalog, AgentStudioSchedule, AgentStudioVersionHistory } from '../../entities/agent-studio/types';
import { normalizeTextBudget } from '../../entities/agent/budget';
import { useDraftInputFocus } from '../../features/agent-studio/useDraftInputFocus';
import { draftCounts, draftInputErrors, studioTemperature, validateAgentStudioDraft, type DraftInputErrors } from '../../entities/agent-studio/validation';
import { AgentRunDetailDrawer } from '../../features/agent-console/AgentRunDetailDrawer';
import { useAgentRunDrawer } from '../../features/agent-console/useAgentRunDrawer';
import { AgentConversationDrawer } from '../../features/agent-console/AgentConversationDrawer';
import { AgentConversationTimeline } from '../../features/agent-console/AgentConversationTimeline';
import { useAgentConversationCancellation } from '../../features/agent-console/useAgentConversationCancellation';
import { createIdempotencyKey } from '../../features/agent-console/createIdempotencyKey';
import { isAgentRunActive } from '../../features/agent-console/useAgentRunPolling';
import { useAgentConversationMessages } from '../../features/agent-console/useAgentConversationMessages';
import { agentContinuationBlocked } from '../../features/agent-console/agentSendConfirmation';
import { useAgentSendConfirmation } from '../../features/agent-console/useAgentSendConfirmation';
import { AgentReceiptActions } from '../../features/agent-console/AgentReceiptActions';
import { AgentDraftDeleteButton, AgentDraftSummary } from '../../features/agent-studio/AgentDraftDeletion';
import { agentRuntimeAccess, canReadAgentResource } from '../../features/permissions/agentResourceAccess';
import { AgentPromptOptimizationDrawer, useAgentPromptOptimization } from '../../features/agent-studio/AgentPromptOptimizationDrawer';
import { useAgentDraft } from '../../features/agent-studio/useAgentDraft';
import { usePermission } from '../../features/permissions/usePermission';
import { useAuth } from '../../features/auth/AuthProvider';
import { getAuthSessionVersion } from '../../shared/api/authSessionStorage';
import { ApiError } from '../../shared/api/httpClient';
import { loadSessionRecovery, removeSessionRecovery, saveSessionRecovery } from '../../shared/api/sessionRecoveryStorage';
import { SessionRecoveryWarning } from '../../shared/design/SessionRecoveryWarning';
import { parseJsonForSubmission } from '../../shared/utils/jsonSource';
import { parseStudioInput } from '../../entities/agent-studio/studioJson';
import { cronError, parseScheduleCron } from '../../shared/utils/scheduleCron';
import { isComposingKey } from '../../shared/utils/keyboard';
import {
  getAgentDefinition,
  copyAgentDefinition,
  createAgentStudioSchedule,
  listAgentStudioSchedules,
  listAgentStudioVersions,
  previewAgentStudioDraft,
  getAgentStudioPreviewReceipt,
  publishAgentStudioDraft,
  resetAgentStudioDraft,
  rollbackAgentStudioAlias,
  setAgentStudioScheduleEnabled,
  validateAgentStudioDraftOnServer
} from '../../shared/api/agentApi';
import './agent-studio.css';

const saveLabels = {
  idle: '已同步', dirty: '待保存', saving: '保存中', saved: '已保存', failed: '保存失败', conflict: '版本冲突'
} as const;
const previewSelectionPrefix = 'saasforge.agent.preview-selection';
type PreviewSelection = { threadId: string; draftVersion: string };

function parsePreviewSelection(value: unknown): PreviewSelection | undefined {
  if (!value || typeof value !== 'object' || !('threadId' in value) || !('draftVersion' in value)) return;
  if (typeof value.threadId === 'string' && typeof value.draftVersion === 'string') {
    return { threadId: value.threadId, draftVersion: value.draftVersion };
  }
}

export function AgentStudioPage() {
  const { definitionId } = useParams<{ definitionId: string }>();
  const auth = useAuth();
  const canManage = usePermission(['agent:definition:manage']);
  const [loadAttempt, setLoadAttempt] = useState(0);
  if (!definitionId || !canReadAgentResource(auth, 'agent:definition')) {
    return <ConsolePageHeader
      title="Agent Studio"
      status={<Alert type="warning" showIcon message="当前身份无法读取 Agent 定义" />}
    />;
  }
  const key = JSON.stringify([definitionId, auth.sessionVersion, auth.me?.app.appId, auth.me?.tenant.tenantId, auth.me?.principal.principalId, loadAttempt]);
  const Session = canManage ? AgentStudioSession : AgentDraftSummary;
  return <Session key={key} definitionId={definitionId} onReload={() => setLoadAttempt(value => value + 1)} />;
}

function AgentStudioSession({ definitionId, onReload }: { definitionId?: string; onReload: () => void }) {
  const requests = useRequestEpoch();
  const confirmVersion = useConfirmAction();
  const draftSubmission = useSubmissionLock();
  const draftRevision = useRef(0);
  const publishLock = useSubmissionLock();
  const restoreDraftLock = useSubmissionLock();
  const rollbackReleaseLock = useSubmissionLock();
  const toggleScheduleLock = useSubmissionLock();
  const createScheduleLock = useSubmissionLock();
  const navigate = useNavigate();
  const { message, feedbackError } = usePageFeedback();
  const studio = useAgentDraft(definitionId);
  const [definition, setDefinition] = useState<AgentDefinitionDetail>();
  const [resources, setResources] = useState<AgentStudioResourceCatalog>();
  const pinnedIds = useRef<string[]>([]);
  const draftReady = Boolean(studio.content);
  pinnedIds.current = studio.content?.skillBindings.map(binding => binding.skillReleaseId) ?? [];
  const [resourceError, setResourceError] = useState<string>();
  const [resourceAttempt, setResourceAttempt] = useState(0);
  const [resourceLoading, setResourceLoading] = useState(true);
  const inputFocus = useDraftInputFocus();
  const [outputSchemaError, setOutputSchemaError] = useState<string>();
  const inputErrors = useMemo(() => studio.content ? draftInputErrors(studio.content) : {}, [studio.content]);
  const inputError = outputSchemaError ?? Object.values(inputErrors).find(Boolean);
  const inputErrorRef = useRef(inputError);
  inputErrorRef.current = inputError;
  const [validation, setValidation] = useState<{ valid: boolean; messages: string[]; error?: string }>();
  const validateButton = useRef<HTMLButtonElement>(null);
  const validationRequested = useRef(false);
  const [previewInput, setPreviewInput] = useState('请介绍一下你能提供的帮助');
  const [previewing, setPreviewing] = useState(false);
  const [previewRejected, setPreviewRejected] = useState(false);
  const [previewSelection, setPreviewSelection] = useState<PreviewSelection>();
  const [previewReceiptSequence, setPreviewReceiptSequence] = useState<string>();
  const previewHistoryId = useId();
  const previewHistoryRegion = useRef<HTMLElement>(null);
  const runDrawer = useAgentRunDrawer();
  const [conversation, setConversation] = useState<{ threadId: string; runId?: string }>();
  const [publishing, setPublishing] = useState(false);
  const [aliasInput, setAliasCode] = useState('prod');
  const aliasCode = aliasInput.trim();
  const aliasError = agentAliasError(aliasCode);
  const aliasErrorId = useId();
  const aliasInitialized = useRef(false);
  const [versions, setVersions] = useState<AgentStudioVersionHistory>();
  const [versionsOpen, setVersionsOpen] = useState(false);
  const [versionsLoading, setVersionsLoading] = useState(false);
  const [versionsError, setVersionsError] = useState<string>();
  const [toolsOpen, setToolsOpen] = useState(false);
  const optimization = useAgentPromptOptimization(definitionId, studio.content?.systemInstruction);
  const [scheduleChange, setScheduleChange] = useState<{ bindingId: string; error?: string }>();
  const [schedules, setSchedules] = useState<AgentStudioSchedule[]>([]);
  const [schedulesLoading, setSchedulesLoading] = useState(false);
  const [schedulesError, setSchedulesError] = useState<string>();
  const [scheduleAlias, setScheduleAlias] = useState('');
  const [scheduleEnabled, setScheduleEnabled] = useState(true);
  const [scheduleName, setScheduleName] = useState('每日 Agent 运行');
  const [scheduleCron, setScheduleCron] = useState('0 0 9 * * ?');
  const [scheduleInput, setScheduleInput] = useState('{"text":"请执行例行任务"}');
  const [scheduleOpen, setScheduleOpen] = useState(false);
  const [scheduleDirty, setScheduleDirty] = useState(false);
  const scheduleProblemId = useId();
  const scheduleProblem = useRef<HTMLDivElement>(null);
  const [scheduleError, setScheduleError] = useState<{
    field?: 'alias' | 'cron' | 'input'; message: string; trigger: HTMLElement
  }>();
  useLayoutEffect(() => {
    const notice = scheduleProblem.current;
    if (!scheduleOpen || !scheduleError || !notice || createScheduleLock.pending) return;
    const invalid = notice.closest('[role="dialog"]')?.querySelector<HTMLElement>('[aria-invalid="true"]');
    focusDrawerResult(invalid ?? notice, scheduleError.trigger);
  }, [scheduleError, scheduleOpen, createScheduleLock.pending]);
  const scheduleEditor = useEditorInteraction({ open: scheduleOpen, busy: createScheduleLock.pending, isDirty: () => scheduleDirty, onClose: () => { setScheduleOpen(false); setScheduleDirty(false); } });
  function openScheduleForm() {
    setScheduleName('每日 Agent 运行');
    setScheduleCron('0 0 9 * * ?');
    setScheduleInput('{"text":"请执行例行任务"}');
    setScheduleAlias(aliasCode);
    setScheduleEnabled(true);
    setScheduleError(undefined);
    setScheduleDirty(false);
    scheduleEditor.markClean();
    setScheduleOpen(true);
  }
  function changeSchedule(change: () => void) {
    setScheduleError(undefined);
    setScheduleDirty(true);
    scheduleEditor.markDirty();
    change();
  }
  const [copyOpen, setCopyOpen] = useState(false);
  const [copying, setCopying] = useState(false);
  const [copyCode, setCopyCode] = useState('');
  const [copyName, setCopyName] = useState('');
  const [copyReleaseId, setCopyReleaseId] = useState<string>();
  const copyAttempt = useRef<{ fingerprint: string; request: Parameters<typeof copyAgentDefinition>[1]; unknown: boolean }>();
  const [copyUnconfirmed, setCopyUnconfirmed] = useState(false);
  const copyEditor = useEditorInteraction({ open: copyOpen, identity: copyReleaseId, busy: copying, onClose: () => {
    if (!copyAttempt.current?.unknown) copyAttempt.current = undefined;
    setCopyOpen(false);
  } });
  const auth = useAuth();
  const { canRun, canReadRun, canCancel, canReadApproval, canDecide } = agentRuntimeAccess(auth);
  const canInspect = canReadAgentResource(auth, 'ai:invocation');
  const canPreview = studio.shell?.permissions.canPreview === true;
  const previewHistory = useAgentConversationMessages(canPreview && canReadRun, previewSelection?.threadId);
  const previewCancellation = useAgentConversationCancellation(canPreview && canReadRun ? previewSelection?.threadId : undefined,
    previewHistory.refresh);
  const previewDraftChanged = previewSelection !== undefined && previewSelection.draftVersion !== studio.draft?.versionNo;
  const awaitingPreviewSnapshot = previewReceiptSequence !== undefined &&
    (!previewHistory.head || BigInt(previewHistory.head.lastMessageSequence) < BigInt(previewReceiptSequence));
  const latestPreviewRun = previewHistory.head?.latestRun;
  const previewActive = !!previewSelection && !previewDraftChanged && canReadRun &&
    (!previewHistory.head || awaitingPreviewSnapshot || (latestPreviewRun !== undefined && isAgentRunActive(latestPreviewRun.status)));
  const previewBlocked = !previewDraftChanged && (previewRejected || !!previewHistory.head?.continuationBlockCode);

  useEffect(() => {
    if (!definitionId || !canPreview || !getAuthSessionVersion()) return;
    try {
      const saved = loadSessionRecovery(previewSelectionPrefix, definitionId, parsePreviewSelection);
      if (saved) setPreviewSelection(saved);
    } catch {
      // An unreadable selection should not prevent starting a preview.
    }
  }, [canPreview, definitionId]);

  const previewAvailable = canPreview && studio.shell?.previewAvailable === true;
  const canRetryPreview = previewAvailable && !previewBlocked &&
    (!previewActive || (!previewHistory.loading && !previewHistory.head));
  const sendingPreview = useAgentSendConfirmation({
    target: definitionId && canPreview ? `preview:${definitionId}` : undefined,
    canRetry: canRetryPreview,
    preparing: draftSubmission.pending,
    focusResult: () => previewHistoryRegion.current?.focus(),
    readReceipt: ({ key, threadId }) => getAgentStudioPreviewReceipt(definitionId!, key, threadId),
    post: ({ key, text, threadId, draftVersion }) => previewAgentStudioDraft(definitionId!, {
      expectedDraftVersionNo: draftVersion!, threadId, idempotencyKey: key, content: { text }
    }),
    onAccepted: (result, intent) => {
      const selected = { threadId: result.threadId, draftVersion: intent.draftVersion! };
      setPreviewSelection(selected);
      setPreviewReceiptSequence(result.messageSequence);
      setPreviewInput('');
      setPreviewRejected(false);
      if (selected.threadId === previewSelection?.threadId) void previewHistory.refresh();
      if (definitionId && getAuthSessionVersion()) {
        try {
          saveSessionRecovery(previewSelectionPrefix, definitionId, selected);
        } catch {
          // The accepted conversation remains selected for the current view.
        }
      }
    },
    onRejected: (caught, intent) => {
      setPreviewInput(intent.text);
      setPreviewRejected(agentContinuationBlocked(caught.code));
      if (caught.code === 'AGENT_THREAD_BUSY') void previewHistory.refresh();
    }
  });
  const [deletingDraft, setDeletingDraft] = useState(false);
  const draftPending = draftSubmission.pending || deletingDraft;
  useLayoutEffect(() => {
    if (!draftPending && validationRequested.current) {
      validationRequested.current = false;
      focusDrawerResult(validateButton.current);
    }
  }, [draftPending, validation]);
  const [copyDestination, setCopyDestination] = useState<string>();
  const leavingPending = draftPending || studio.saveState === 'saving' || createScheduleLock.pending
    || rollbackReleaseLock.pending || copyEditor.pending || optimization.pending || toggleScheduleLock.pending;
  const unsaved = optimization.dirty || scheduleDirty || (copyOpen && copyEditor.dirty) || Boolean(inputError)
    || studio.saveState === 'dirty' || studio.saveState === 'failed' || studio.saveState === 'conflict';
  const guard = useDraftNavigationGuard(unsaved, () => navigate('/platform/agents'), { pending: leavingPending });
  useEffect(() => {
    if (!copyDestination || leavingPending) return;
    setCopyDestination(undefined);
    navigate(copyDestination);
  }, [copyDestination, leavingPending, navigate]);

  useEffect(() => {
    if (!definitionId || !draftReady) return;
    let active = true;
    const controller = new AbortController();
    setResources(undefined);
    setResourceError(undefined);
    setResourceLoading(true);
    void Promise.all([getAgentDefinition(definitionId), loadStudioResources(definitionId, pinnedIds.current, controller.signal)]).then(([detail, resources]) => {
      if (!active) return;
      setDefinition(detail);
      setResources(resources);
      const production = detail.aliases.find((item) => item.aliasCode === 'prod') ?? detail.aliases[0];
      if (!aliasInitialized.current && production) {
        aliasInitialized.current = true;
        draftRevision.current += 1;
        setAliasCode(production.aliasCode);
      }
    }).catch((caught) => {
      if (active) setResourceError(errorText(caught));
    }).finally(() => { if (active) setResourceLoading(false); });
    return () => { active = false; controller.abort(); };
  }, [definitionId, draftReady, resourceAttempt]);

  const alias = definition?.aliases.find((item) => item.aliasCode === aliasCode);
  if (!definitionId || studio.loading || studio.loadError || !studio.content || !studio.draft) {
    return (
      <Space direction="vertical" style={{ width: '100%' }}>
        <ConsolePageHeader title="Agent Studio" />
        {!definitionId ? (
          <Alert type="error" showIcon message="缺少 Agent Definition ID" />
        ) : studio.loading ? (
          <div className="agent-studio-loading" role="status"><Spin size="large" /><span>正在加载 Agent Studio</span></div>
        ) : (
          <Alert type="error" showIcon message="Agent Studio 无法加载" description={studio.loadError ?? '草稿不可用'}
            action={<Button onClick={onReload}>重新加载 Agent Studio</Button>} />
        )}
        {(!definitionId || !studio.loading) && <Button onClick={() => navigate('/platform/agents')}>返回 Agent 管理</Button>}
      </Space>
    );
  }

  const content = studio.content;
  const changeDraftInput = (change: () => void) => { draftRevision.current += 1; change(); };
  const update = (patch: Partial<AgentStudioDraftContent>) => {
    if (draftSubmission.isLocked()) return;
    setValidation(undefined);
    changeDraftInput(() => studio.updateContent((previous) => ({ ...previous, ...patch })));
  };
  function reportSchemaError(error?: string) {
    inputErrorRef.current = error;
    setValidation(undefined);
    changeDraftInput(() => setOutputSchemaError(error));
  }
  function snapshotIsCurrent(revision: number, isCurrent: () => boolean) {
    if (!isCurrent()) return false;
    if (revision !== draftRevision.current || inputErrorRef.current) {
      message.error('草稿输入已变化，请检查当前内容后重新操作。');
      return false;
    }
    return true;
  }

  async function retrySave() {
    return draftSubmission.run(async () => {
      if (inputErrorRef.current) return;
      await studio.retrySave();
    });
  }

  async function validate() {
    if (inputError) {
      inputFocus.showFirstError(inputErrors, outputSchemaError);
      return;
    }
    validationRequested.current = true;
    const revision = draftRevision.current;
    return draftSubmission.run(async () => {
      await validateSnapshot(requests.begin('validate'), revision);
    });
  }

  async function validateSnapshot(isCurrent: () => boolean, revision: number) {
    if (!snapshotIsCurrent(revision, isCurrent)) return false;
    setValidation(undefined);
    const local = validateAgentStudioDraft(content);
    if (local.length) {
      setValidation({ valid: false, messages: local.map(item => item.message) });
      return false;
    }
    try {
      const result = await validateAgentStudioDraftOnServer(definitionId!, content);
      if (!snapshotIsCurrent(revision, isCurrent)) return false;
      setValidation({ valid: result.valid, messages: result.issues.map(item => item.message) });
      return result.valid;
    } catch (caught) {
      if (snapshotIsCurrent(revision, isCurrent)) setValidation({ valid: false, messages: [], error: errorText(caught) });
      return false;
    }
  }

  async function preview(action: 'send' | 'check' | 'retry', trigger?: HTMLElement) {
    if (!canPreview || sendingPreview.issue || sendingPreview.busy || previewCancellation.isBusy()) return;
    if (action === 'send' ? !!sendingPreview.pending || previewBlocked || previewActive : !sendingPreview.pending) return;
    if (action === 'check') return sendingPreview.confirm();
    if (action === 'retry' && !canRetryPreview) return;
    if (trigger) sendingPreview.rememberFocus(trigger);
    const revision = draftRevision.current;
    return draftSubmission.run(async () => {
      const isCurrent = requests.begin('preview');
      if (!isCurrent() || !studio.shell?.permissions.canPreview) return;
      if (action === 'retry') return sendingPreview.retry();
      if (!snapshotIsCurrent(revision, isCurrent)) return;
      if (!studio.shell.previewAvailable) {
        void message.warning('当前环境未开启真实预览');
        return;
      }
      const text = previewInput.trim();
      if (!text) return;
      setPreviewing(true);
      try {
        await studio.saveNow();
        if (!snapshotIsCurrent(revision, isCurrent)) return;
        const draftVersion = studio.currentVersion();
        await sendingPreview.send({
          draftVersion,
          threadId: previewSelection?.draftVersion === draftVersion ? previewSelection.threadId : undefined,
          text
        });
      } catch (caught) {
        if (isCurrent()) void message.error(errorText(caught));
      } finally {
        if (isCurrent()) setPreviewing(false);
      }
    });
  }

  function startPreviewConversation() {
    if (!definitionId || !canPreview || draftSubmission.isLocked() || sendingPreview.busy || sendingPreview.pending || sendingPreview.issue) return;
    setPreviewSelection(undefined);
    setPreviewReceiptSequence(undefined);
    setPreviewRejected(false);
    if (previewAvailable) sendingPreview.inputRef.current?.focus();
    else previewHistoryRegion.current?.focus();
    if (getAuthSessionVersion()) {
      try {
        removeSessionRecovery(previewSelectionPrefix, definitionId);
      } catch {
        // The conversation is cleared from the current view even when storage is unavailable.
      }
    }
  }

  const agentName = definition?.definition.name ?? definitionId;
  const activeRelease = alias
    ? versions?.releases.find(item => item.releaseId === alias.releaseId) ?? definition?.releases?.find(item => item.releaseId === alias.releaseId)
    : undefined;
  const activeVersion = activeRelease ? '版本 ' + activeRelease.releaseNo : alias ? '版本 ID ' + alias.releaseId : '尚未绑定';
  const pausedNotice = alias?.status === 'DISABLED'
    ? '该别名已停用，改绑后仍保持停用。如需恢复使用，请在“资源与版本”中单独启用。'
    : '';
  const confirmOptions = {
    danger: true,
    cancelText: '取消操作',
    canRetry: () => false,
    getErrorMessage: errorText
  };

  async function publish() {
    if (aliasError) return;
    const revision = draftRevision.current;
    return draftSubmission.run(() => publishLock.run(async () => {
      const isCurrent = requests.begin('publish');
      if (!snapshotIsCurrent(revision, isCurrent) || !studio.shell?.permissions.canPublish) return;
      setPublishing(true);
      try {
        if (!await validateSnapshot(isCurrent, revision) || !snapshotIsCurrent(revision, isCurrent)) return;
        await studio.saveNow();
        if (!snapshotIsCurrent(revision, isCurrent)) return;
        const expectedDraftVersionNo = studio.currentVersion();
        const published = await confirmVersion({
          ...confirmOptions,
          title: '确认发布 Agent？',
          content: agentName + ' 的草稿 v' + expectedDraftVersionNo + ' 将发布为新版本。运行别名 ' + aliasCode
            + '（当前' + activeVersion + '）将指向新版本。' + pausedNotice,
          okText: '确认发布',
          onConfirm: async () => {
            if (!snapshotIsCurrent(revision, isCurrent)) return;
            const result = await publishAgentStudioDraft(definitionId!, {
              expectedDraftVersionNo, aliasCode, expectedAliasVersionNo: alias?.versionNo ?? '0',
              operationKey: createIdempotencyKey('agent-studio-publish')
            });
            if (isCurrent()) void message.success(`版本 ${result.releaseNo} 已发布到 ${result.aliasCode}` + (pausedNotice ? '，别名仍停用' : ''));
          }
        });
        if (published && isCurrent()) await refreshPublishedRelease();
      } catch (caught) {
        if (isCurrent()) void message.error(errorText(caught));
      } finally {
        if (isCurrent()) setPublishing(false);
      }
    }));
  }

  async function refreshPublishedRelease() {
    const isCurrent = requests.begin('nativePublication');
    try {
      const latest = await getAgentDefinition(definitionId!);
      if (!isCurrent()) return;
      setDefinition(latest);
      if (versionsOpen) await openVersions();
    } catch (caught) { if (isCurrent()) void message.error(errorText(caught)); }
  }

  async function openVersions() {
    const isCurrent = requests.begin('versions');
    setVersionsOpen(true);
    setVersions(undefined); setVersionsError(undefined); setVersionsLoading(true);
    try {
      const result = await listAgentStudioVersions(definitionId!);
      if (isCurrent()) setVersions(result);
    } catch (caught) {
      if (isCurrent()) setVersionsError(errorText(caught));
    } finally { if (isCurrent()) setVersionsLoading(false); }
  }

  async function restoreDraft(releaseId: string, releaseNo: number) {
    const revision = draftRevision.current;
    return draftSubmission.run(() => restoreDraftLock.run(async () => {
      const isCurrent = requests.begin('restoreDraft');
      const restored = await confirmVersion({
        ...confirmOptions,
        title: '确认恢复为草稿？',
        content: agentName + ' 的版本 ' + releaseNo + ' 将替换当前草稿 v' + studio.currentVersion()
          + ' 及本次编辑。运行别名保持不变。',
        okText: '确认恢复',
        onConfirm: async () => {
          if (!snapshotIsCurrent(revision, isCurrent)) return;
          await studio.saveNow();
          if (!snapshotIsCurrent(revision, isCurrent)) return;
          const next = await resetAgentStudioDraft(definitionId!, {
            expectedVersionNo: studio.currentVersion(), releaseId,
            mutationId: createIdempotencyKey('agent-studio-reset')
          });
          if (!isCurrent()) return;
          setValidation(undefined);
          studio.replaceDraft(next);
          setResourceAttempt(value => value + 1);
          void message.success('已从该版本恢复为可编辑草稿');
        }
      });
      if (restored && isCurrent()) await openVersions();
    }));
  }

  async function rollbackRelease(releaseId: string, releaseNo: number) {
    if (aliasError) return;
    return rollbackReleaseLock.run(async () => {
      const isCurrent = requests.begin('rollbackRelease');
      const rolledBack = await confirmVersion({
        ...confirmOptions,
        title: '确认回滚运行别名？',
        content: agentName + ' 的运行别名 ' + aliasCode + '（当前' + activeVersion
          + '）将指向版本 ' + releaseNo + '。' + (pausedNotice || '之后使用此别名的运行将受影响。'),
        okText: '确认回滚',
        onConfirm: async () => {
          if (!isCurrent()) return;
          await rollbackAgentStudioAlias(definitionId!, {
            releaseId, aliasCode, expectedAliasVersionNo: alias?.versionNo ?? '0',
            operationKey: createIdempotencyKey('agent-studio-rollback')
          });
          if (isCurrent()) void message.success(`已将 ${aliasCode} 回滚到版本 ${releaseNo}` + (pausedNotice ? '，别名仍停用' : ''));
        }
      });
      if (rolledBack && isCurrent()) await refreshPublishedRelease();
    });
  }

  function openCopy(releaseId?: string) {
    if (copyAttempt.current?.unknown) {
      const request = copyAttempt.current.request;
      setCopyCode(request.code);
      setCopyName(request.name);
      setCopyReleaseId(request.sourceReleaseId);
      setCopyUnconfirmed(true);
      setCopyOpen(true);
      return;
    }
    copyAttempt.current = undefined;
    setCopyUnconfirmed(false);
    setCopyCode(`${definition?.definition.code ?? 'agent'}-copy`);
    setCopyName(`${definition?.definition.name ?? 'Agent'} 副本`);
    setCopyReleaseId(releaseId);
    setCopyOpen(true);
  }

  async function copyDraft() {
    const revision = draftRevision.current;
    return draftSubmission.run(async () => {
    const isCurrent = requests.begin('copy');
    if (!copyReleaseId && !copyAttempt.current?.unknown && !snapshotIsCurrent(revision, isCurrent)) return;
    if (!copyCode.trim() || !copyName.trim()) return;
    setCopying(true);
    let submittedCopy = false;
    try {
      if (!copyReleaseId && !copyAttempt.current?.unknown) await studio.saveNow();
      if (!isCurrent()) return;
      if (!copyReleaseId && !copyAttempt.current?.unknown && !snapshotIsCurrent(revision, isCurrent)) return;
      const command = {
        sourceType: copyReleaseId ? 'RELEASE' : 'DRAFT',
        sourceReleaseId: copyReleaseId,
        code: copyCode.trim(),
        name: copyName.trim()
      } as const;
      const fingerprint = JSON.stringify([definitionId, command]);
      if (copyAttempt.current?.unknown && copyAttempt.current.fingerprint !== fingerprint) {
        throw new Error('请先确认原复制请求的结果');
      }
      const attempt = copyAttempt.current?.fingerprint === fingerprint ? copyAttempt.current : {
        fingerprint, request: { ...command, mutationId: createIdempotencyKey('agent-studio-copy') }, unknown: false
      };
      copyAttempt.current = attempt;
      submittedCopy = true;
      const result = await copyAgentDefinition(definitionId!, attempt.request);
      if (!isCurrent()) return;
      copyAttempt.current = undefined;
      setCopyUnconfirmed(false);
      setCopyOpen(false);
      setCopyDestination(`/platform/agents/${result.definitionId}/studio`);
      void message.success('Agent 副本已创建');
    } catch (caught) {
      if (!isCurrent()) return;
      if (submittedCopy && copyAttempt.current) {
        copyAttempt.current.unknown = copyAttempt.current.unknown
          || !(caught instanceof ApiError && caught.status !== undefined && caught.status >= 400 && caught.status < 500);
        setCopyUnconfirmed(copyAttempt.current.unknown);
      }
      copyEditor.setError(errorText(caught));
    } finally {
      if (isCurrent()) setCopying(false);
    }
    });
  }

  function toggleSchedule(item: AgentStudioSchedule, enabled: boolean) {
    return toggleScheduleLock.run(async () => {
      const isCurrent = requests.begin('toggleSchedule');
      setScheduleChange({ bindingId: item.bindingId });
      try {
        const updated = await setAgentStudioScheduleEnabled(definitionId!, item.bindingId, enabled);
        if (!isCurrent()) return;
        setSchedules(rows => rows.map(row => row.bindingId === updated.bindingId ? updated : row));
        setScheduleChange(undefined);
        void message.success(enabled ? '定时运行已启用' : '定时运行已停用');
      } catch (caught) {
        if (isCurrent()) setScheduleChange({ bindingId: item.bindingId, error: errorText(caught) });
      }
    });
  }

  async function openTools() {
    const isCurrent = requests.begin('schedules');
    setScheduleChange(undefined);
    setToolsOpen(true);
    setSchedules([]); setSchedulesError(undefined); setSchedulesLoading(true);
    try {
      const result = await listAgentStudioSchedules(definitionId!);
      if (isCurrent()) setSchedules(result);
    } catch (caught) {
      if (isCurrent()) setSchedulesError(errorText(caught));
    } finally { if (isCurrent()) setSchedulesLoading(false); }
  }

  const canCreateSchedule = Boolean(studio.shell?.permissions.canManage && scheduleAlias.trim()
    && scheduleName.trim() && scheduleCron.trim() && scheduleInput.trim());
  function scheduleField(field: 'alias' | 'cron' | 'input') {
    const invalid = scheduleError?.field === field;
    return { 'aria-invalid': invalid, 'aria-describedby': invalid ? scheduleProblemId : undefined,
      status: invalid ? 'error' as const : undefined };
  }
  async function createSchedule(trigger: HTMLElement) {
    if (!canCreateSchedule || createScheduleLock.isLocked()) return;
    if (!parseScheduleCron(scheduleCron)) {
      setScheduleError({ field: 'cron', message: cronError, trigger });
      return;
    }
    const parsed = parseStudioInput(scheduleInput, '请检查定时输入的 JSON 格式，确保引号、括号和逗号正确。');
    if ('error' in parsed) {
      setScheduleError({ field: 'input', trigger, message: parsed.error });
      return;
    }
    return createScheduleLock.run(async () => {
      const isCurrent = requests.begin('createSchedule');
      setScheduleError(undefined);
      try {
        const created = await createAgentStudioSchedule(definitionId!, {
          name: scheduleName.trim(),
          aliasName: scheduleAlias.trim(),
          cronExpression: scheduleCron.trim(),
          timezone: 'Asia/Shanghai',
          input: parsed.value,
          enabled: scheduleEnabled
        });
        if (!isCurrent()) return;
        setSchedules(items => [created, ...items]);
        setScheduleDirty(false);
        scheduleEditor.markClean();
        setScheduleOpen(false);
        void message.success(scheduleEnabled ? '定时运行已创建并启用' : '计划已保存，启用后才会运行');
      } catch (caught) {
        if (isCurrent()) setScheduleError({
          field: scheduleAliasUnavailable(caught) ? 'alias' : undefined, message: errorText(caught), trigger
        });
      }
    });
  }

  return <>{feedbackError}{(
    <section className="agent-studio-page">
      <header className="agent-studio-topbar">
        <div className="agent-studio-title-group">
          <Button type="text" icon={<ArrowLeftOutlined />} aria-label="返回 Agent 管理" disabled={leavingPending} onClick={() => void guard.onBack()} />
          <div className="agent-studio-avatar">{(definition?.definition.name ?? 'A').slice(0, 1).toUpperCase()}</div>
          <div>
            <Typography.Title level={1}>{definition?.definition.name ?? 'Agent Studio'}</Typography.Title>
            <Typography.Text type="secondary">{definition?.definition.code ?? definitionId}</Typography.Text>
          </div>
        </div>
        <Space size={8} wrap>
          {definition && <MetadataVersionsAction identity={{ scope: definition.definition.metadataScope, resourceType: 'AGENT_RELEASE', resourceKey: definition.definition.definitionId }} onPublished={() => void refreshPublishedRelease()} />}
          <SaveIndicator state={inputError ? 'dirty' : studio.saveState} error={inputError ?? studio.saveError}
            disabled={draftPending} onRetry={() => void retrySave()} />
          {studio.shell?.definition && studio.shell.definition.definitionId === definitionId
            && studio.draft && studio.draft.definitionId === definitionId
            && studio.draft.metadataScope === studio.shell.definition.metadataScope &&
            <AgentDraftDeleteButton definition={studio.shell.definition} draft={studio.draft} published={!!studio.shell.published}
              disabled={unsaved || draftSubmission.pending || studio.saveState === 'saving' || previewing || sendingPreview.busy}
              onOpenChange={setDeletingDraft} onReload={onReload} />}
          <Button size="small" disabled={draftPending} onClick={() => openCopy()}>复制</Button>
          <Button size="small" icon={<HistoryOutlined aria-hidden="true" />} onClick={() => void openVersions()}>发布与别名</Button>
          <Button size="small" icon={<ExperimentOutlined aria-hidden="true" />} onClick={optimization.show}>优化指令</Button>
          <Button size="small" icon={<CalendarOutlined aria-hidden="true" />} onClick={() => void openTools()}>运行计划</Button>
          <Button ref={validateButton} size="small" disabled={draftPending} onClick={() => void validate()}>校验</Button>
          <Input size="small" aria-label="发布别名" disabled={draftPending} value={aliasInput}
            aria-invalid={Boolean(aliasError)} aria-describedby={aliasError ? aliasErrorId : undefined}
            status={aliasError ? 'error' : undefined} onBlur={() => setAliasCode(aliasCode)}
            onChange={(event) => changeDraftInput(() => { aliasInitialized.current = true; setAliasCode(event.target.value); })} className="agent-studio-alias" />
          {aliasError && <Typography.Text role="alert" type="danger" id={aliasErrorId}>{aliasError}</Typography.Text>}
          <Button type="primary" size="small" loading={publishing} disabled={draftPending || !studio.shell?.permissions.canPublish || Boolean(inputError || aliasError)}
            onClick={() => void publish()}>发布</Button>
        </Space>
      </header>

      {(resourceLoading || resourceError || validation || studio.saveState === 'conflict') ? (
        <div className="agent-studio-notices">
          {resourceLoading && <span role="status">正在加载 Agent 资源</span>}
          {resourceError ? <Alert type="warning" showIcon message="部分资源加载失败" description={resourceError}
            action={<Button size="small" onClick={() => setResourceAttempt(value => value + 1)}>重新加载资源</Button>} /> : null}
          {studio.saveState === 'conflict' ? <Alert type="error" showIcon message="草稿已被其他窗口更新" description="本地内容已保留。请复制必要内容后刷新页面，再继续编辑。" /> : null}
          {validation && <Alert type={validation.valid ? 'success' : 'warning'} showIcon
            role={validation.valid ? 'status' : 'alert'}
            message={validation.error ? '草稿校验失败' : validation.valid ? '草稿校验通过' : validation.messages.length
              ? `发现 ${validation.messages.length} 个配置问题` : '草稿未通过校验'}
            description={validation.error ?? validation.messages.join('；')} />}
        </div>
      ) : null}

      <div className="agent-studio-grid" ref={inputFocus.editor} aria-busy={draftPending}>
        <aside className="agent-studio-pane agent-studio-persona">
          <PaneTitle title="人设与回复逻辑" subtitle="定义 Agent 的身份、边界与输出方式" />
          <label className="agent-studio-field agent-studio-field-grow">
            <span>系统指令</span>
            <Input.TextArea
              aria-label="人设与回复逻辑"
              disabled={draftPending}
              aria-invalid={Boolean(inputErrors.instruction)}
              value={content.systemInstruction}
              onChange={(event) => update({ systemInstruction: event.target.value })}
              autoSize={{ minRows: 16 }}
              placeholder="说明角色、任务、处理步骤、限制和回复格式…"
            />
            {inputErrors.instruction && <Typography.Text role="alert" type="danger">{inputErrors.instruction}</Typography.Text>}
          </label>
          <Divider />
          <label className="agent-studio-field">
            <span>开场白</span>
            <Input.TextArea aria-label="开场白" disabled={draftPending} aria-invalid={Boolean(inputErrors.prologue)} value={content.conversationExperience.prologue} autoSize={{ minRows: 3 }}
              onChange={(event) => update({ conversationExperience: { ...content.conversationExperience, prologue: event.target.value } })}
              placeholder="用户进入会话时看到的第一句话" />
            {inputErrors.prologue && <Typography.Text role="alert" type="danger">{inputErrors.prologue}</Typography.Text>}
          </label>
          <label className="agent-studio-field">
            <span>预设问题 <Typography.Text type="secondary">每行一个</Typography.Text></span>
            <SuggestedQuestions disabled={draftPending} value={content.conversationExperience.suggestedQuestions}
              error={inputErrors.questions} onChange={suggestedQuestions => update({
                conversationExperience: { ...content.conversationExperience, suggestedQuestions }
              })} />
          </label>
        </aside>

        <section aria-label="编排" className="agent-studio-pane agent-studio-orchestration">
          <PaneTitle title="编排" subtitle="模型、能力和运行边界" />
          <ConsoleTabs tabListLabel="智能体配置" size="small" activeKey={inputFocus.activeKey} onChange={inputFocus.setActiveKey} items={[
            {
              key: 'model', label: '模型', children: <ModelPanel content={content} models={resources?.models ?? []} update={update}
                disabled={draftPending} errors={inputErrors} onSchemaError={reportSchemaError} />
            },
            {
              key: 'tools', label: `工具 ${content.capabilityBindings.length || ''}`, children: (
                resources && <AgentToolsPanel disabled={draftPending} definitionId={definitionId} resources={resources}
                  bindings={content.capabilityBindings} onChange={capabilityBindings => update({ capabilityBindings })} />
              )
            },
            {
              key: 'skills', label: `技能 ${content.skillBindings.length || ''}`, children: (
                resources && <AgentSkillsPanel disabled={draftPending} definitionId={definitionId} resources={resources}
                  bindings={content.skillBindings} onChange={skillBindings => update({ skillBindings })} />
              )
            },
            {
              key: 'limits', label: '策略', children: <LimitsPanel errors={inputErrors} disabled={draftPending} content={content} update={update} />
            }
          ]} />
        </section>

        <aside className="agent-studio-pane agent-studio-preview">
          <PaneTitle title="预览与调试" subtitle="同一草稿版本可继续对话" />
          {!studio.shell?.previewAvailable ? (
            <Alert type="warning" showIcon message="当前环境未开启真实预览"
              description="草稿编辑和发布不受影响；开启 Agent Studio Preview 后可提交真实模型运行。" />
          ) : !studio.shell.permissions.canPreview ? (
            <Alert type="warning" showIcon message="当前账号没有预览权限" />
          ) : null}
          {canPreview && (previewSelection || previewBlocked) ? <Space wrap size={6}>
            {previewSelection ? <Typography.Text type="secondary">预览会话 · 草稿 v{previewSelection.draftVersion}</Typography.Text> : null}
            <Button size="small" onClick={startPreviewConversation}
              disabled={draftPending || sendingPreview.busy || !!sendingPreview.pending || !!sendingPreview.issue}>新建预览会话</Button>
            {previewSelection && canReadRun ? <Button size="small" onClick={() => {
              void previewHistory.refresh();
              void sendingPreview.confirm();
            }}
              disabled={previewHistory.loading}>刷新预览对话</Button> : null}
            {canCancel && !awaitingPreviewSnapshot && latestPreviewRun && isAgentRunActive(latestPreviewRun.status)
              ? <Button size="small" loading={previewCancellation.busy}
                disabled={sendingPreview.busy || latestPreviewRun.status === 'CANCEL_REQUESTED'}
                onClick={() => void previewCancellation.cancel(latestPreviewRun.runId)}>取消运行</Button> : null}
            {canReadRun && previewHistory.messages.length ? <Button size="small" aria-controls={previewHistoryId} onClick={() => {
              const region = previewHistoryRegion.current;
              if (!region) return;
              region.focus({ preventScroll: true });
              region.scrollTop = region.scrollHeight;
            }}>跳到最新消息</Button> : null}
          </Space> : null}
          {canPreview && previewDraftChanged ? <Alert type="info" showIcon message="草稿版本已更新"
            description="下一次发送将用当前草稿创建新预览会话。" /> : null}
          <section id={previewHistoryId} ref={previewHistoryRegion} className="agent-studio-chat" aria-label="预览对话记录" tabIndex={0}>
            <div className="agent-studio-bot-message">
              {content.conversationExperience.prologue || '你好，我已准备好进行调试。'}
            </div>
            {canPreview && previewSelection ? <>
              {previewReceiptSequence && (!canReadRun || awaitingPreviewSnapshot)
                ? <Typography.Text type="secondary" role="status">{canReadRun ? '预览已提交，正在同步会话…' : '预览已提交'}</Typography.Text>
                : null}
              {canReadRun ? <AgentConversationTimeline key={previewSelection.threadId} history={previewHistory}
                canReadApproval={canReadApproval} canDecide={canDecide} onTrace={runDrawer.open} />
                : <Alert type="info" message="当前账号没有读取预览会话的权限" />}
            </> : <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="发送消息后可查看模型、工具和审批轨迹" />}
          </section>
          {canPreview && previewBlocked ? <Alert type="warning" message="此预览会话已无法继续"
            description="新建预览会话后可继续调试。" /> : null}
          {sendingPreview.error ? <Alert type="error" message={sendingPreview.error} /> : null}
          {sendingPreview.issue ? <SessionRecoveryWarning cause={sendingPreview.issue.cause} onRetry={sendingPreview.reload} /> : null}
          {previewCancellation.error ? <Alert type="error" message={previewCancellation.error} /> : null}
          {sendingPreview.pending ?
            <Typography.Text type="secondary" role="status">{sendingPreview.notice ?? '提交结果尚未确认。'}</Typography.Text> : null}
          <div className="agent-studio-composer">
            <Input.TextArea ref={sendingPreview.inputRef} aria-label="预览消息"
              disabled={!previewAvailable || draftPending || sendingPreview.busy || !!sendingPreview.pending || !!sendingPreview.issue}
              value={sendingPreview.pending?.text ?? previewInput}
              placeholder={previewActive ? '当前运行结束后可继续对话' : '输入预览消息'}
              onChange={(event) => changeDraftInput(() => setPreviewInput(event.target.value))}
              autoSize={{ minRows: 3, maxRows: 7 }} onPressEnter={(event) => {
                if (isComposingKey(event.nativeEvent) || event.repeat || event.shiftKey) return;
                event.preventDefault();
                void preview('send', event.currentTarget);
              }} />
            <div className="agent-studio-composer-footer">
              {sendingPreview.pending ? <AgentReceiptActions actionsRef={sendingPreview.actionsRef}
                checkLabel="核对预览结果" activity={sendingPreview.activity}
                disabled={draftPending || previewCancellation.busy || !canPreview} onCheck={() => void preview('check')}
                onRetry={canRetryPreview ? () => void preview('retry') : undefined} /> : <>
                <Typography.Text type="secondary">{previewAvailable && !sendingPreview.issue
                  ? 'Enter 发送 · Shift + Enter 换行' : ''}</Typography.Text>
                <Tooltip title={previewAvailable ? '提交真实预览运行' : '当前环境或权限未开启预览'}>
                  <Button type="primary" shape="circle" aria-label="发送消息" icon={<SendOutlined />} loading={sendingPreview.busy || previewing}
                    disabled={draftPending || previewCancellation.busy || !previewAvailable || !!sendingPreview.issue ||
                      previewBlocked || previewActive || !previewInput.trim() || Boolean(inputError)}
                    onClick={event => void preview('send', event.currentTarget)} />
                </Tooltip>
              </>}
            </div>
          </div>
        </aside>
      </div>

      <Drawer title="版本与发布记录" width={736} open={versionsOpen}
        closable={!restoreDraftLock.pending && !rollbackReleaseLock.pending}
        maskClosable={!restoreDraftLock.pending && !rollbackReleaseLock.pending}
        onClose={() => { if (restoreDraftLock.isLocked() || rollbackReleaseLock.isLocked()) return; requests.invalidate('versions'); setVersionsOpen(false); }}>
        <AgentStudioVersions releases={versions?.releases ?? []} loading={versionsLoading} error={versionsError} onRetry={() => void openVersions()} actions={release => <>
          <Button size="small" disabled={draftPending || Boolean(inputError) || rollbackReleaseLock.pending} loading={restoreDraftLock.pending} onClick={() => void restoreDraft(release.releaseId, release.releaseNo)}>恢复为草稿</Button>
          <Button size="small" disabled={draftPending || restoreDraftLock.pending || Boolean(aliasError) || release.status !== 'ACTIVE' || alias?.releaseId === release.releaseId} loading={rollbackReleaseLock.pending} onClick={() => void rollbackRelease(release.releaseId, release.releaseNo)}>{aliasError ? '回滚' : '回滚 ' + aliasCode}</Button>
          <Button size="small" disabled={draftPending} onClick={() => openCopy(release.releaseId)}>复制此版本</Button>
        </>} />
      </Drawer>
      <Modal title="复制 Agent" open={copyOpen} confirmLoading={copying} okText="创建副本"
        onOk={() => void copyEditor.submit(copyDraft)} onCancel={() => void copyEditor.close()}
        maskClosable={!copyEditor.pending} keyboard={!copyEditor.pending} closable={!copyEditor.pending} cancelButtonProps={{ disabled: copyEditor.pending }}>
        <Space direction="vertical" className="agent-studio-full-width">
          {copyEditor.error && <Alert type="error" message={copyEditor.error} />}
          {copyUnconfirmed && <Alert type="warning" message="复制结果尚未确认。再次提交将沿用原请求；如提示编码冲突，请先在 Agent 列表核对原编码，确认前请保留原名称和编码。" />}
          <Typography.Paragraph type="secondary">
            {copyReleaseId ? `复制发布版本 ${copyReleaseId}` : '复制当前已保存草稿'}。运行、计划和发布别名不会复制。
          </Typography.Paragraph>
          <label className="agent-studio-field"><span>名称</span><Input value={copyName} disabled={copyEditor.pending || draftPending || copyUnconfirmed}
            onChange={(event) => { copyEditor.markDirty(); changeDraftInput(() => setCopyName(event.target.value)); }} /></label>
          <label className="agent-studio-field"><span>编码</span><Input value={copyCode} disabled={copyEditor.pending || draftPending || copyUnconfirmed}
            onChange={(event) => { copyEditor.markDirty(); changeDraftInput(() => setCopyCode(event.target.value)); }} /></label>
        </Space>
      </Modal>
      <Drawer title="运行计划" width={736} open={toolsOpen}
        closable={!createScheduleLock.pending && !toggleScheduleLock.pending}
        maskClosable={!createScheduleLock.pending && !toggleScheduleLock.pending}
        onClose={() => {
          if (createScheduleLock.isLocked() || toggleScheduleLock.isLocked()) return;
          requests.invalidate('schedules'); setToolsOpen(false);
        }}>
        <Typography.Title level={5}>定时运行</Typography.Title>
        <Typography.Paragraph type="secondary">复用平台调度中心；每次触发时解析别名，并提交标准 Agent 异步运行。</Typography.Paragraph>
        <Typography.Paragraph type="secondary">
          执行前会重新校验创建人的登录会话、账号状态和最新权限；会话失效或权限被收回时，本次运行会失败并进入调度重试记录。
        </Typography.Paragraph>
        <Button size="small" onClick={() => navigate('/platform/scheduled-tasks')}>前往调度中心查看配置与执行记录</Button>
        <AgentStudioSchedules schedules={schedules} change={scheduleChange} loading={schedulesLoading} error={schedulesError} onRetry={() => void openTools()} onCreate={openScheduleForm}
          canManage={Boolean(studio.shell?.permissions.canManage)} pending={schedulesLoading || createScheduleLock.pending || toggleScheduleLock.pending} onToggle={(row, enabled) => void toggleSchedule(row, enabled)} />
      </Drawer>
      {guard.hasRouter && <DraftRouteGuard blocked={unsaved} pending={leavingPending} />}
      <Modal title="新建运行计划" open={scheduleOpen} width="min(600px, calc(100vw - 24px))" okText={scheduleEnabled ? '创建并启用' : '保存为停用'} confirmLoading={createScheduleLock.pending}
        onOk={event => void createSchedule(event.currentTarget)} onCancel={() => void scheduleEditor.close()} closable={!createScheduleLock.pending} keyboard={!createScheduleLock.pending} maskClosable={false}
        cancelButtonProps={{ disabled: createScheduleLock.pending, 'aria-label': '取消计划编辑' }} okButtonProps={{ disabled: !canCreateSchedule }}>
        <Space direction="vertical" className="agent-studio-full-width">
          {scheduleError && <div ref={scheduleProblem} id={scheduleProblemId} tabIndex={-1}>
            <Alert type="error" showIcon message={scheduleError.message} />
          </div>}
          <label className="agent-studio-field"><span>运行别名</span><Input {...scheduleField('alias')} aria-label="运行别名" value={scheduleAlias} disabled={createScheduleLock.pending} onChange={event => changeSchedule(() => setScheduleAlias(event.target.value))} /></label>
          <Typography.Text type="secondary">按 Asia/Shanghai 时区运行。此处修改别名仅影响本计划。</Typography.Text>
          <label className="agent-studio-field"><span>计划名称</span><Input aria-label="计划名称" value={scheduleName} disabled={createScheduleLock.pending} onChange={event => changeSchedule(() => setScheduleName(event.target.value))} /></label>
          <label className="agent-studio-field"><span>Cron 表达式</span><Input {...scheduleField('cron')} aria-label="Cron 表达式" value={scheduleCron} disabled={createScheduleLock.pending} onChange={event => changeSchedule(() => setScheduleCron(event.target.value))} /></label>
          <label className="agent-studio-field"><span>定时输入 JSON</span><Input.TextArea {...scheduleField('input')} aria-label="定时输入 JSON" value={scheduleInput} disabled={createScheduleLock.pending} onChange={event => changeSchedule(() => setScheduleInput(event.target.value))} autoSize={{ minRows: 3 }} /></label>
          <Checkbox disabled={createScheduleLock.pending} checked={scheduleEnabled}
            onChange={event => changeSchedule(() => setScheduleEnabled(event.target.checked))}>创建后立即启用</Checkbox>
        </Space>
      </Modal>
      <AgentPromptOptimizationDrawer state={optimization} draftPending={draftPending}
        onInspect={canInspect ? invocationId => navigate(`/platform/ai/invocations?invocationId=${encodeURIComponent(invocationId)}`) : undefined}
        onApply={text => {
          update({ systemInstruction: text });
          void message.success('建议已应用到草稿');
        }} />
      <AgentRunDetailDrawer
        {...runDrawer.drawer}
        onConversation={(threadId, selectedRunId) => { runDrawer.closeForConversation(); setConversation({ threadId, runId: selectedRunId }); }}
      />
      <AgentConversationDrawer
        open={Boolean(conversation)}
        threadId={conversation?.threadId}
        initialRunId={conversation?.runId}
        canRead={canReadRun}
        canRun={canRun}
        readOnlyReason="预览会话仅供查看，请在预览输入框发送新消息。"
        canCancel={canCancel}
        canReadApproval={canReadApproval}
        canDecide={canDecide}
        onTrace={runDrawer.open}
        onClose={() => setConversation(undefined)}
      />
    </section>
  )}</>;
}

function questionLines(raw: string) {
  return raw.split('\n').map(line => line.trim()).filter(Boolean);
}

function SuggestedQuestions({ value, error, disabled, onChange }: {
  value: string[]; error?: string; disabled: boolean; onChange: (lines: string[]) => void;
}) {
  const [text, setText] = useState(() => value.join('\n'));
  const composing = useRef(false);
  const normalized = value.join('\n');
  useEffect(() => {
    if (!composing.current) setText(raw => questionLines(raw).join('\n') === normalized ? raw : normalized);
  }, [normalized]);
  return <>
    <Input.TextArea aria-label="预设问题" aria-invalid={Boolean(error)} disabled={disabled} value={text}
      autoSize={{ minRows: 3 }} onCompositionStart={() => { composing.current = true; }}
      onCompositionEnd={event => { composing.current = false; onChange(questionLines(event.currentTarget.value)); }}
      onChange={event => {
        setText(event.target.value);
        if (!composing.current) onChange(questionLines(event.target.value));
      }} />
    {error && <Typography.Text role="alert" type="danger">{error}</Typography.Text>}
  </>;
}

function PaneTitle({ title, subtitle }: { title: string; subtitle: string }) {
  return <div className="agent-studio-pane-title"><div>{title}</div><span>{subtitle}</span></div>;
}

function SaveIndicator({ state, error, onRetry, disabled }: { state: keyof typeof saveLabels; error?: string; onRetry: () => void; disabled?: boolean }) {
  const icon = state === 'saving' ? <LoadingOutlined aria-hidden="true" /> : state === 'dirty' ? <ClockCircleOutlined aria-hidden="true" /> : <CloudSyncOutlined aria-hidden="true" />;
  const invalid = state === 'dirty' && Boolean(error);
  const requested = useRef(false);
  const retry = useRef<HTMLButtonElement>(null);
  const status = useRef<HTMLSpanElement>(null);
  useLayoutEffect(() => {
    if (!requested.current || disabled || state === 'saving') return;
    requested.current = false;
    focusDrawerResult(retry.current ?? status.current);
  }, [state, disabled]);
  if (!invalid && (state === 'failed' || state === 'dirty')) {
    return <Tooltip title={error}><Button ref={retry} size="small" disabled={disabled} danger={state === 'failed'}
      icon={icon} onClick={() => { requested.current = true; onRetry(); }}>{state === 'failed' ? '保存失败，重试' : '立即保存'}</Button></Tooltip>;
  }
  return <Tooltip title={error}><Typography.Text ref={status} tabIndex={-1} role="status" type={invalid || state === 'conflict' ? 'danger' : 'secondary'}>
    {icon} {invalid ? '配置未保存' : saveLabels[state]}
  </Typography.Text></Tooltip>;
}

function ModelPanel({ content, models, update, onSchemaError, disabled, errors }: PanelProps & {
  models: AgentModelProfile[]; errors: DraftInputErrors; onSchemaError: (error?: string) => void
}) {
  const budgetHint = useId();
  const temperatureHint = useId();
  const budgetError = errors.maxOutputTokens;
  return <div className="agent-studio-form-grid">
    <label className="agent-studio-field agent-studio-field-wide"><span>模型</span>
      <Select aria-label="模型" disabled={disabled} value={content.modelProfileCode} placeholder="选择 Model Profile" showSearch
        options={models.map((item) => ({ value: item.code, label: `${item.code} · ${item.maxInputTokens}/${item.maxOutputTokens}` }))}
        onChange={(modelProfileCode) => update({ modelProfileCode })} />
    </label>
    <label className="agent-studio-field"><span>Temperature</span>
      <InputNumber aria-label="Temperature" inputMode="decimal" disabled={disabled} step={0.1}
        aria-valuemin={0} aria-valuemax={2} value={studioTemperature(content)}
        aria-invalid={Boolean(errors.temperature)} aria-describedby={errors.temperature ? temperatureHint : undefined}
        status={errors.temperature ? 'error' : undefined}
        onChange={value => update({ modelParameterOverrides: { ...content.modelParameterOverrides, temperature: value ?? '' } })} />
      {errors.temperature && <Typography.Text id={temperatureHint} role="alert" type="danger">{errors.temperature}</Typography.Text>}
    </label>
    <label className="agent-studio-field"><span>最大输出 Token</span>
      <Input aria-label="最大输出 Token" inputMode="numeric" disabled={disabled} value={content.maxOutputTokens}
        aria-invalid={Boolean(budgetError)} aria-describedby={budgetError ? budgetHint : undefined}
        status={budgetError ? 'error' : undefined}
        onChange={event => update({ maxOutputTokens: normalizeTextBudget(event.target.value) })} />
      {budgetError && <Typography.Text id={budgetHint} role="alert" type="danger">{budgetError}</Typography.Text>}
    </label>
    <OutputSchemaEditor disabled={disabled} value={content.outputSchema} onChange={(outputSchema) => update({ outputSchema })} onError={onSchemaError} />
  </div>;
}

function OutputSchemaEditor({ value, onChange, onError, disabled }: {
  value: Record<string, unknown>; onChange: (value: Record<string, unknown>) => void; onError: (error?: string) => void; disabled?: boolean;
}) {
  const serialized = JSON.stringify(value, null, 2);
  const [text, setText] = useState(serialized);
  const [error, setError] = useState<string>();
  const errorId = useId();
  useEffect(() => setText(previous => {
    try { if (JSON.stringify(parseJsonForSubmission(previous), null, 2) === serialized) return previous; } catch { /* External replacement owns its text. */ }
    return serialized;
  }), [serialized]);
  function edit(next: string) {
    setText(next);
    const hint = 'JSON Schema 必须是有效的 JSON 对象，输入已保留，修正后才能保存、预览或发布。';
    const result = parseStudioInput(next, hint);
    if ('error' in result || !result.value || typeof result.value !== 'object' || Array.isArray(result.value)) {
      const message = 'error' in result ? result.error : hint;
      setError(message);
      onError(message);
      return;
    }
    setError(undefined);
    onError(undefined);
    onChange(result.value as Record<string, unknown>);
  }
  return <label className="agent-studio-field agent-studio-field-wide"><span>输出 JSON Schema</span>
    <Input.TextArea aria-label="输出 JSON Schema" disabled={disabled} value={text} aria-invalid={Boolean(error)} aria-describedby={error ? errorId : undefined}
      onChange={(event) => edit(event.target.value)} autoSize={{ minRows: 8 }} />
    {error && <span id={errorId} role="alert">{error}</span>}
  </label>;
}

function LimitsPanel({ content, update, disabled, errors }: PanelProps & { errors: DraftInputErrors }) {
  const hint = useId();
  return <div className="agent-studio-form-grid">
    {draftCounts.map(([field, label]) => (
      <label key={field} className="agent-studio-field"><span>{label}</span>
        <InputNumber aria-label={label} disabled={disabled} value={content[field]}
          aria-invalid={Boolean(errors[field])} aria-describedby={errors[field] ? hint + field : undefined}
          status={errors[field] ? 'error' : undefined}
          onChange={count => update({ [field]: count ?? 0 })} />
        {errors[field] && <Typography.Text id={hint + field} role="alert" type="danger">{errors[field]}</Typography.Text>}
      </label>
    ))}
    <label className="agent-studio-field"><span>最长运行（毫秒）</span>
      <Input aria-label="最长运行（毫秒）" inputMode="numeric" disabled={disabled} value={content.maxWallClockMillis}
        aria-invalid={Boolean(errors.maxWallClockMillis)} aria-describedby={errors.maxWallClockMillis ? hint : undefined}
        status={errors.maxWallClockMillis ? 'error' : undefined}
        onChange={event => update({ maxWallClockMillis: normalizeTextBudget(event.target.value) })} />
      {errors.maxWallClockMillis && <Typography.Text id={hint} role="alert" type="danger">{errors.maxWallClockMillis}</Typography.Text>}
    </label>
    <label className="agent-studio-field agent-studio-field-wide"><span>最低审批</span><Select aria-label="最低审批" disabled={disabled} value={content.minimumApprovalMode}
      options={['NONE', 'SINGLE', 'DUAL'].map((value) => ({ value }))} onChange={(minimumApprovalMode) => update({ minimumApprovalMode })} /></label>
  </div>;
}

type PanelProps = {
  content: AgentStudioDraftContent;
  update: (patch: Partial<AgentStudioDraftContent>) => void;
  disabled?: boolean;
};

function scheduleAliasUnavailable(caught: unknown) {
  return caught instanceof ApiError && caught.code === 'AGENT_SCHEDULE_ALIAS_UNAVAILABLE';
}

function errorText(caught: unknown) {
  if (scheduleAliasUnavailable(caught)) {
    return '别名或依赖不可用，请核对启用状态和目标版本后重试。';
  }
  return caught instanceof Error ? caught.message : '操作失败';
}
