import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import type {
  WorkflowGraphEdge,
  WorkflowTemplateDetail,
  WorkflowTemplateScope,
  WorkflowTemplateValidationResult
} from '../../entities/workflow/types';
import { useAuth } from '../auth/AuthProvider';
import { usePageFeedback } from '../../shared/design/usePageFeedback';
import { useConfirmAction } from '../../shared/design/useFeedback';
import {
  createWorkflowTemplateDraft,
  getWorkflowTemplate,
  publishWorkflowTemplate,
  updateWorkflowTemplateDraft,
  validateWorkflowTemplateDraft,
  workflowTemplateWriteDigests
} from '../../shared/api/workflowTemplateApi';
import { analyzeWorkflowDesigner } from '../../shared/api/workflowDesignerAnalysisApi';
import { newWorkflowEditorId, readWorkflowSnapshots, removeWorkflowSnapshot, type WorkflowDraftSnapshot } from './workflowDraftRecovery';
import { synchronizeWorkflowNodePorts } from './workflowNodeRegistry';
import { useWorkflowDesignerAnalysis } from './useWorkflowDesignerAnalysis';
import { workflowDesignerReason } from './workflowDesignerReason';
import type { WorkflowFieldDraft } from './WorkflowParameterEditor';
import type {
  WorkflowDesignerDiagnostic,
  WorkflowDesignerDocument,
  WorkflowDesignerNode,
  WorkflowDesignerSelection
} from './workflowDesignerModel';
import { fromTemplateDetail, toTemplateDraft } from './workflowGraphMapper';
import { removeNodePort } from './workflowGraphDocument';
import { validateDesignerDocument } from './workflowDesignerValidation';
import { toDraftCopyInput } from './workflowTemplateImportExport';

export type WorkflowAuthoringTarget = {
  flowCode: string;
  version: number;
  metadataScope: WorkflowTemplateScope;
};
type AuthoringOptions = {
  target?: WorkflowAuthoringTarget;
  canEdit: boolean;
  onLoaded: (
    document: WorkflowDesignerDocument,
    template: WorkflowTemplateDetail
  ) => void;
  onShowIssues: (field?: WorkflowDesignerDiagnostic) => void;
  onSelectionChange: (selection: WorkflowDesignerSelection) => void;
  onCreated: (template: WorkflowTemplateDetail) => void;
};

/** Owns one trusted author session: draft recovery, editing, CAS writes and publication confirmation. */
export function useWorkflowTemplateAuthoring(options: AuthoringOptions) {
  const { target: routeParams, canEdit } = options;
  const callbacks = useRef(options);
  callbacks.current = options;
  const showIssues = (field?: WorkflowDesignerDiagnostic) => callbacks.current.onShowIssues(field);
  const { message, modal, feedbackError, clearError } = usePageFeedback();
  const confirmAction = useConfirmAction();
  const { me, sessionVersion, isInitializing, isSwitchingTenant } = useAuth();
  const currentSession = useRef(sessionVersion);
  currentSession.current = sessionVersion;
  const [loadGeneration, setLoadGeneration] = useState(0);
  const [template, setTemplate] = useState<WorkflowTemplateDetail>();
  const [document, setDocument] = useState<WorkflowDesignerDocument>();
  const [fieldDrafts, setFieldDrafts] = useState<
    Record<string, Record<string, WorkflowFieldDraft>>
  >({});
  const documentRef = useRef(document);
  documentRef.current = document;
  const [backendValidation, setBackendValidation] =
    useState<WorkflowTemplateValidationResult>();
  const [validationFailed, setValidationFailed] = useState(false);
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [validating, setValidating] = useState(false);
  const [publishing, setPublishing] = useState(false);
  const [confirmingPublish, setConfirmingPublish] = useState(false);
  const [publishCandidate, setPublishCandidate] =
    useState<WorkflowTemplateDetail>();
  const [copying, setCopying] = useState(false);
  const publishCandidateRef = useRef<{
    template: WorkflowTemplateDetail;
    serial: number;
  }>();
  const confirmingPublishRef = useRef(false);
  const [loadError, setLoadError] = useState(false);
  const [dirty, setDirty] = useState(false);
  const [operationError, setOperationError] = useState<string>();
  const [snapshots, setSnapshots] = useState<WorkflowDraftSnapshot[]>([]);
  const [storageWarning, setStorageWarning] = useState<string>();
  const [recoveryKey, setRecoveryKey] = useState<string>();
  const recovery = snapshots.find(item => item.storageKey === recoveryKey) ?? snapshots[0];
  const [editorId, setEditorId] = useState(newWorkflowEditorId);
  const persistedRevision = useRef(0);
  const importedBackup = useRef<WorkflowDraftSnapshot>();
  const operationRef = useRef(false);
  const loadSerialRef = useRef(0);
  const loadedDraftKeyRef = useRef<string>();
  const draftScope =
    me?.principal.principalId &&
    me.tenant.tenantId &&
    me.app?.appId &&
    routeParams
      ? `saasforge.workflow-draft:${[me.app.appId, me.tenant.tenantId, me.principal.principalId, routeParams.metadataScope, routeParams.flowCode, routeParams.version].map(encodeURIComponent).join(':')}`
      : undefined;
  const draftKey = draftScope ? draftScope + ':editor:' + editorId : undefined;
  useEffect(() => {
    if (
      !dirty ||
      !document ||
      !draftKey ||
      loadedDraftKeyRef.current !== draftScope
    )
      return;
    try {
      window.localStorage.setItem(
        draftKey,
        JSON.stringify({
          document,
          fieldDrafts,
          revision: persistedRevision.current + 1,
          savedAt: Date.now(),
          authoringDigest: template?.authoringDigest,
          revisionDigest: template?.revisionDigest
        })
      );
      persistedRevision.current += 1;
      setStorageWarning(undefined);
      const source = importedBackup.current;
      if (source?.originalPayload && source.storageKey === draftScope) {
        importedBackup.current = undefined;
        try {
          removeWorkflowSnapshot(window.localStorage, source.storageKey, source.revision, source.originalPayload);
        } catch {
          setStorageWarning('本地备份已恢复，原副本清理失败。');
        }
      }
    } catch {
      setStorageWarning('本地备份失败，修改仅保留在当前页面。离开前请先保存草稿。');
    }
  }, [
    dirty,
    document,
    fieldDrafts,
    draftScope,
    draftKey,
    template?.authoringDigest,
    template?.revisionDigest
  ]);

  const loadTemplate = useCallback(async () => {
    if (!routeParams || isInitializing || isSwitchingTenant) {
      return;
    }
    const loadSerial = ++loadSerialRef.current;
    const loadSession = sessionVersion;
    setLoadGeneration(loadSerial);
    operationRef.current = false;
    setValidating(false);
    setSaving(false);
    setPublishing(false);
    setCopying(false);
    setConfirmingPublish(false);
    setPublishCandidate(undefined);
    publishCandidateRef.current = undefined;
    confirmingPublishRef.current = false;
    setLoading(true);
    setLoadError(false);
    clearError();
    try {
      const detail = await getWorkflowTemplate(
        routeParams.flowCode,
        routeParams.version,
        routeParams.metadataScope
      );
      if (
        loadSerial !== loadSerialRef.current ||
        loadSession !== currentSession.current
      )
        return;
      loadedDraftKeyRef.current = draftScope;
      importedBackup.current = undefined;
      setEditorId(newWorkflowEditorId());
      setRecoveryKey(undefined);
      persistedRevision.current = 0;
      const nextDocument = fromTemplateDetail(detail);
      setSnapshots([]);
      setOperationError(undefined);
      setStorageWarning(undefined);
      if (draftScope && detail.status === 'DRAFT' && canEdit) {
        try {
          setSnapshots(readWorkflowSnapshots(window.localStorage, draftScope, nextDocument));
        } catch {
          setStorageWarning('无法读取本地备份，当前显示服务器版本。');
        }
      }
      setTemplate(detail);
      setDocument(nextDocument);
      setFieldDrafts({});
      setBackendValidation(undefined);
      setValidationFailed(false);
      callbacks.current.onLoaded(nextDocument, detail);
      setDirty(false);
    } catch {
      if (
        loadSerial !== loadSerialRef.current ||
        loadSession !== currentSession.current
      )
        return;
      setLoadError(true);
      if (documentRef.current) message.error('工作流模板加载失败');
    } finally {
      if (
        loadSerial === loadSerialRef.current &&
        loadSession === currentSession.current
      )
        setLoading(false);
    }
  }, [
    draftScope,
    canEdit,
    clearError,
    message,
    routeParams,
    sessionVersion,
    isInitializing,
    isSwitchingTenant
  ]);

  useEffect(() => {
    void loadTemplate();
    return () => {
      loadSerialRef.current += 1;
    };
  }, [loadTemplate]);

  const currentDocument = document!;
  const currentTemplate = template!;
  const currentRouteParams = routeParams!;
  const isDraft = template?.status === 'DRAFT';
  const readOnly = !isDraft || !canEdit;
  const editable = isDraft && canEdit && !loading && !saving && !publishing;
  const dataAnalysis = useWorkflowDesignerAnalysis(
    document,
    draftKey ? `${draftKey}:${sessionVersion}` : undefined,
    canEdit && !isInitializing && !isSwitchingTenant
  );
  const fieldDiagnostics = useMemo<WorkflowDesignerDiagnostic[]>(
    () =>
      Object.entries(fieldDrafts).flatMap<WorkflowDesignerDiagnostic>(
        ([nodeKey, fields]) =>
          document?.nodes.some((node) => node.nodeKey === nodeKey)
            ? Object.entries(fields).map(([field, draft]) => ({
                code: 'WORKFLOW_FIELD_DRAFT_INVALID',
                message: draft.error,
                severity: 'error',
                nodeKey,
                field
              }))
            : nodeKey.startsWith('@edge/') &&
                document?.edges.some(
                  (edge) => `@edge/${edge.edgeKey}` === nodeKey
                )
              ? Object.entries(fields).map(([field, draft]) => ({
                  code: 'WORKFLOW_FIELD_DRAFT_INVALID',
                  message: draft.error,
                  severity: 'error',
                  edgeKey: nodeKey.slice(6),
                  field
                }))
              : []
      ),
    [fieldDrafts, document]
  );
  const localDiagnostics = useMemo(
    () => [
      ...(document ? validateDesignerDocument(document) : []),
      ...fieldDiagnostics
    ],
    [document, fieldDiagnostics]
  );
  const localErrorCount = localDiagnostics.filter(
    (diagnostic) => diagnostic.severity === 'error'
  ).length;

  function updateDocument(next: WorkflowDesignerDocument) {
    if (!editable || operationRef.current) return;
    setDocument(next);
    setFieldDrafts((current) =>
      Object.fromEntries(
        Object.entries(current).filter(([key]) =>
          key.startsWith('@edge/')
            ? next.edges.some((edge) => `@edge/${edge.edgeKey}` === key)
            : next.nodes.some((node) => node.nodeKey === key)
        )
      )
    );
    setBackendValidation(undefined);
    setValidationFailed(false);
    setDirty(true);
  }

  function updateFieldDraft(
    ownerKey: string,
    field: string,
    draft?: WorkflowFieldDraft
  ) {
    if (!editable || operationRef.current) return;
    setFieldDrafts((current) => {
      const fields = { ...current[ownerKey] };
      if (draft) fields[field] = draft;
      else delete fields[field];
      return { ...current, [ownerKey]: fields };
    });
    if (draft) setDirty(true);
  }

  function discardFieldDrafts() {
    setFieldDrafts({});
  }

  function updateFlowName(flowName: string) {
    updateDocument({
      ...currentDocument,
      flowName
    });
  }

  function updateNode(nodeKey: string, patch: Partial<WorkflowDesignerNode>) {
    const previous = currentDocument.nodes.find(
      (node) => node.nodeKey === nodeKey
    );
    if (!previous) return;
    const next = synchronizeWorkflowNodePorts({ ...previous, ...patch });
    const removed = new Set(
      previous.ports
        .filter(
          (port) =>
            port.direction === 'output' &&
            !next.ports.some(
              (candidate) =>
                candidate.direction === 'output' &&
                candidate.portKey === port.portKey
            )
        )
        .map((port) => port.portKey)
    );
    const affected = currentDocument.edges.filter(
      (edge) => edge.sourceNodeKey === nodeKey && removed.has(edge.sourcePort)
    );
    const apply = () =>
      updateDocument({
        ...currentDocument,
        nodes: currentDocument.nodes.map((node) =>
          node.nodeKey === nodeKey ? next : node
        ),
        edges: currentDocument.edges.filter((edge) => !affected.includes(edge))
      });
    if (!affected.length) {
      apply();
      return;
    }
    modal.confirm({
      title: '更新配置并移除不再使用的连线？',
      content: `此配置将移除 ${affected.length} 条关联连线。取消可保留当前配置。`,
      okText: '更新配置',
      cancelText: '取消',
      onOk: apply
    });
  }

  function updateEdge(edgeKey: string, patch: Partial<WorkflowGraphEdge>) {
    updateDocument({
      ...currentDocument,
      edges: currentDocument.edges.map((edge) =>
        edge.edgeKey === edgeKey ? { ...edge, ...patch } : edge
      )
    });
  }

  function handleRemoveNodePort(nodeKey: string, portKey: string) {
    const mutation = removeNodePort(currentDocument, nodeKey, portKey);
    const applyMutation = () => {
      updateDocument(mutation.document);
      callbacks.current.onSelectionChange(mutation.selection);
    };
    if (mutation.removedEdgeKeys.length === 0) {
      applyMutation();
      return;
    }
    modal.confirm({
      title: '删除端口及关联连线？',
      content: `该端口连接了 ${mutation.removedEdgeKeys.length} 条边，删除后这些连线也会移除。`,
      okText: '确认删除',
      cancelText: '取消',
      okButtonProps: { danger: true },
      onOk: applyMutation
    });
  }

  async function validateDocument(
    candidate: WorkflowDesignerDocument
  ): Promise<WorkflowTemplateValidationResult> {
    const draft = toTemplateDraft(candidate);
    const [validation, analysis] = await Promise.all([
      validateWorkflowTemplateDraft(draft),
      analyzeWorkflowDesigner({
        flowCode: candidate.flowCode,
        version: candidate.version,
        draft
      })
    ]);
    const errors = [
      ...new Map(
        [...validation.errors, ...(analysis?.diagnostics ?? [])].map(
          (error) => [JSON.stringify(error), error]
        )
      ).values()
    ];
    return {
      valid: validation.valid && errors.length === 0,
      errors: errors.map((error) => ({
        ...error,
        message:
          workflowDesignerReason(error.code) !== error.code
            ? workflowDesignerReason(error.code)!
            : error.message
      }))
    };
  }

  async function runBackendValidation(): Promise<
    WorkflowTemplateValidationResult | undefined
  > {
    if (localErrorCount > 0) {
      showIssues();
      message.error('本地校验未通过，请先修正设计器错误');
      return undefined;
    }
    const validationSerial = loadSerialRef.current;
    const requestDocument = currentDocument;
    setValidating(true);
    try {
      const result = await validateDocument(requestDocument);
      if (
        validationSerial !== loadSerialRef.current ||
        documentRef.current !== requestDocument
      )
        return undefined;
      setBackendValidation(result);
      setValidationFailed(false);
      if (result.valid) {
        message.success('后端校验通过');
      } else {
        showIssues();
        message.error('后端校验未通过');
      }
      return result;
    } catch {
      if (validationSerial !== loadSerialRef.current || documentRef.current !== requestDocument) return undefined;
      setBackendValidation(undefined);
      setValidationFailed(true);
      showIssues();
      return undefined;
    } finally {
      if (validationSerial === loadSerialRef.current) setValidating(false);
    }
  }

  function acceptSaved(updated: WorkflowTemplateDetail, savedRevision: number) {
    setTemplate(updated);
    setDocument(fromTemplateDetail(updated));
    setFieldDrafts({});
    setBackendValidation(undefined);
    setValidationFailed(false);
    setDirty(false);
    setSnapshots([]);
    setStorageWarning(undefined);
    if (draftKey) {
      try {
        if (!removeWorkflowSnapshot(window.localStorage, draftKey, savedRevision)) {
          setStorageWarning('本地副本已更新，已保留较新的修改。');
        }
      } catch {
        setStorageWarning('服务器保存成功，本地副本清理失败。');
      }
    }
  }

  async function saveCurrentDraft() {
    return updateWorkflowTemplateDraft(
      currentRouteParams.flowCode,
      currentRouteParams.version,
      {
        ...toTemplateDraft(currentDocument),
        ...workflowTemplateWriteDigests(currentTemplate)
      }
    );
  }

  async function handleSaveDraft() {
    if (
      localDiagnostics.some(
        (issue) => issue.code === 'WORKFLOW_SUB_WORKFLOW_UNSUPPORTED'
      )
    ) {
      showIssues();
      message.error('请移除尚未启用的节点，再保存草稿');
      return;
    }
    if (fieldDiagnostics.length) {
      showIssues(fieldDiagnostics[0]);
      return;
    }
    if (!editable || operationRef.current) return;
    operationRef.current = true;
    const operationSerial = loadSerialRef.current;
    setSaving(true);
    setOperationError(undefined);
    try {
      const savedRevision = persistedRevision.current;
      const saved = await saveCurrentDraft();
      if (operationSerial !== loadSerialRef.current) return;
      acceptSaved(saved, savedRevision);
      message.success('工作流草稿已保存');
    } catch {
      if (operationSerial !== loadSerialRef.current) return;
      setOperationError(
        '保存失败或版本已被修改，本地修改已保留。请重试；发生版本冲突时先保留本地草稿，再重新加载服务器版本。'
      );
    } finally {
      if (operationSerial === loadSerialRef.current) {
        operationRef.current = false;
        setSaving(false);
      }
    }
  }

  async function handlePublish() {
    if (!isDraft || operationRef.current) return;
    if (localErrorCount > 0) {
      showIssues(fieldDiagnostics[0]);
      if (!fieldDiagnostics.length) message.error('请先修正问题列表中的错误，再发布版本');
      return;
    }
    if (dirty && !canEdit) {
      setOperationError(
        '发布未保存的修改需要草稿编辑权限，请联系有权限的人员保存。'
      );
      return;
    }
    operationRef.current = true;
    const operationSerial = loadSerialRef.current;
    setPublishing(true);
    setOperationError(undefined);
    let readyForConfirmation = false;
    try {
      // Validate the exact saved revision, then compare both semantic and editor revision on publish.
      const savedRevision = persistedRevision.current;
      const saved = dirty ? await saveCurrentDraft() : currentTemplate;
      if (operationSerial !== loadSerialRef.current) return;
      workflowTemplateWriteDigests(saved);
      if (dirty) acceptSaved(saved, savedRevision);
      const result = await validateDocument(fromTemplateDetail(saved));
      if (operationSerial !== loadSerialRef.current) return;
      setBackendValidation(result);
      setValidationFailed(false);
      if (!result.valid) {
        showIssues();
        message.error('后端校验未通过');
        return;
      }
      publishCandidateRef.current = {
        template: saved,
        serial: operationSerial
      };
      setPublishCandidate(saved);
      readyForConfirmation = true;
    } catch {
      if (operationSerial !== loadSerialRef.current) return;
      setOperationError(
        '保存或发布检查失败，本地修改已保留。请重试；版本冲突时请重新加载服务器版本后合并修改。'
      );
    } finally {
      if (operationSerial === loadSerialRef.current && !readyForConfirmation) {
        operationRef.current = false;
        setPublishing(false);
      }
    }
  }

  function cancelPublish() {
    if (confirmingPublishRef.current) return;
    publishCandidateRef.current = undefined;
    setPublishCandidate(undefined);
    setPublishing(false);
    operationRef.current = false;
  }

  async function confirmPublish() {
    const candidate = publishCandidateRef.current;
    if (
      !candidate ||
      confirmingPublishRef.current ||
      candidate.serial !== loadSerialRef.current
    )
      return;
    confirmingPublishRef.current = true;
    setConfirmingPublish(true);
    const saved = candidate.template;
    try {
      const published = await publishWorkflowTemplate(
        saved.flowCode,
        saved.version,
        saved.metadataScope,
        workflowTemplateWriteDigests(saved)
      );
      if (candidate.serial !== loadSerialRef.current) return;
      acceptSaved(published, persistedRevision.current);
      message.success('工作流版本已发布');
    } catch {
      if (candidate.serial !== loadSerialRef.current) return;
      setDirty(true);
      setOperationError(
        '保存或发布失败，本地修改已保留。请重试；版本冲突时请重新加载服务器版本后合并修改。'
      );
    } finally {
      if (candidate.serial === loadSerialRef.current) {
        confirmingPublishRef.current = false;
        setConfirmingPublish(false);
        cancelPublish();
      }
    }
  }

  async function handleCreateVersion() {
    if (isDraft || !canEdit || operationRef.current) return;
    operationRef.current = true;
    const operationSerial = loadSerialRef.current;
    setCopying(true);
    setOperationError(undefined);
    try {
      const draft = await createWorkflowTemplateDraft(
        currentTemplate.flowCode,
        toDraftCopyInput(currentTemplate)
      );
      if (operationSerial !== loadSerialRef.current) return;
      callbacks.current.onCreated(draft);
      message.success('已创建新版本草稿');
    } catch {
      if (operationSerial !== loadSerialRef.current) return;
      setOperationError('创建新版本失败，请重试。');
    } finally {
      if (operationSerial === loadSerialRef.current) {
        operationRef.current = false;
        setCopying(false);
      }
    }
  }

  async function restoreDraft() {
    if (!recovery || !document || !template || !editable || operationRef.current) return;
    const serial = loadSerialRef.current;
    if (dirty && !await confirmAction({
      title: '恢复本地草稿？',
      content: '将用“' + recovery.document.flowName + '”替换当前编辑的“' + document.flowName + '”。保存前仍可切回本次编辑。',
      okText: '确认恢复',
      cancelText: '继续编辑'
    })) return;
    if (serial !== loadSerialRef.current || operationRef.current || documentRef.current !== document) return;
    const remaining = snapshots.filter(item => item !== recovery);
    if (dirty && draftKey) remaining.unshift({
      document, fieldDrafts, savedAt: Date.now(), storageKey: draftKey, revision: persistedRevision.current,
      authoringDigest: template.authoringDigest, revisionDigest: template.revisionDigest
    });
    setSnapshots(remaining);
    setRecoveryKey(undefined);
    importedBackup.current = recovery.originalPayload ? recovery : undefined;
    // Fork the recovered document. A different tab can still own the original revision.
    setEditorId(newWorkflowEditorId());
    persistedRevision.current = 0;
    setDocument(recovery.document);
    setFieldDrafts(recovery.fieldDrafts);
    setTemplate({
      ...template,
      authoringDigest: recovery.authoringDigest,
      revisionDigest: recovery.revisionDigest
    });
    setBackendValidation(undefined);
    setValidationFailed(false);
    setDirty(true);
  }

  function ignoreDraft() {
    if (!draftKey || !recovery || !editable || operationRef.current) return;
    try {
      if (!removeWorkflowSnapshot(window.localStorage, recovery.storageKey, recovery.revision, recovery.originalPayload)) {
        setStorageWarning('该副本已在其他窗口更新，未移除。请重新加载后核对。');
        return;
      }
      setSnapshots(current => current.filter(item => item !== recovery));
      setRecoveryKey(undefined);
    } catch {
      setStorageWarning('无法移除本地备份，请检查浏览器存储设置。');
    }
  }
  async function reloadServerVersion() {
    if (
      !dirty ||
      (await confirmAction({
        title: '重新加载服务器版本？',
        content: storageWarning ? '本地备份不可用，重新加载会丢失当前修改。' : '当前编辑内容会被服务器版本替换，可从本地备份恢复。',
        okText: '重新加载',
        cancelText: '继续编辑'
      }))
    )
      void loadTemplate();
  }

  return {
    feedbackError,
    template,
    document,
    fieldDrafts,
    updateFieldDraft,
    discardFieldDrafts,
    backendValidation,
    validationFailed,
    loading,
    saving,
    validating,
    publishing,
    confirmingPublish,
    publishCandidate,
    copying,
    loadError,
    dirty,
    operationError,
    recoverableDraft: recovery?.document,
    recoverySavedAt: recovery?.savedAt,
    recoveryKey: recovery?.storageKey,
    snapshots,
    setRecoveryKey,
    storageWarning,
    loadGeneration,
    draftKey,
    sessionVersion,
    dataAnalysis,
    fieldDiagnostics,
    localDiagnostics,
    localErrorCount,
    editable,
    readOnly,
    isDraft,
    loadTemplate,
    updateDocument,
    updateFlowName,
    updateNode,
    updateEdge,
    handleRemoveNodePort,
    runBackendValidation,
    handleSaveDraft,
    handlePublish,
    cancelPublish,
    confirmPublish,
    handleCreateVersion,
    restoreDraft,
    ignoreDraft,
    reloadServerVersion
  };
}
