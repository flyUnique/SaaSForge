import { capacityLabel } from '../../../entities/contract/labels';
import { selectableSigningIdentities } from '../signing-identity/selectableSigningIdentities';
import { useSelectableSigningIdentities } from '../signing-identity/useSelectableSigningIdentities';
import { draftInput, readDraftFields, readDraftJson } from './contractDraftJson';
import {
  esignSignerName, isFailedSigningAttempt, isSignedButArchivePending, providerSmsNoticeText, statusLabels, statusTag, templateStatusTag
} from '../contractPresentation';
import { formatDateTime } from '../../../shared/utils/dateTime';
import { ConsoleTabs } from '../../../shared/design/ConsoleTabs';
import { ResponsiveTable } from '../../../shared/ui/DataTableShell/ResponsiveTable';
import { useDrawerFocusReturn } from '../../../shared/hooks/useDrawerFocusReturn';
import { restoreOverlayFocus } from '../../../shared/utils/overlayFocus';
import { DetailDrawer as Drawer } from '../../../shared/design/DetailDrawer';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';
import { DEFAULT_PAGE_QUERY, MAX_PAGE_SIZE, type PageQuery, type PageResult } from '../../../shared/api/pageTypes';
import { usePaginationState } from '../../../shared/hooks/usePaginationState';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { usePageFeedback } from '../../../shared/design/usePageFeedback';
import { ManagementWorkspace } from '../../../shared/design/ManagementWorkspace';
import { DataTableShell } from '../../../shared/ui/DataTableShell/DataTableShell';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../../shared/hooks/useDraftNavigationGuard';
import { usePermission } from '../../permissions/usePermission';
import { useConfirmAction } from '../../../shared/design/useFeedback';
import { MetadataVersionsAction } from '../../metadata-change/MetadataVersionsAction';
import { FileSearchOutlined, PlayCircleOutlined, PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import { Alert, Button, Card, Checkbox, Descriptions, Form, Input, InputNumber, Modal, Radio, Select, Space, Spin, Tag, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useRef, useState } from 'react';

import type {
  ContractBusinessSignerPayload,
  ContractCreateResult,
  ContractDocumentOptionCatalog,
  EsignFlow,
  ContractInstance,
  ContractInstanceStatus,
  ContractSignFieldDefinition,
  ContractSignMode,
  ContractSignerDefinition,
  ContractSignerType,
  ContractSigningIdentityCatalog,
  ContractTemplate,
  ContractTemplateSigningOptions,
  ContractTemplateVersion,
  CreateContractInstancePayload,
  SaveContractTemplateVersionPayload,
  JsonObject
} from '../../../entities/contract/types';
import {
  createContractInstance,
  createContractTemplate,
  createContractTemplateVersion,
  deleteContractTemplate,
  deleteContractTemplateDraftVersion,
  disableContractTemplate,
  enableContractTemplate,
  getContractInstance,
  getLatestEsignFlowByBusinessRef,
  listContractDocumentOptions,
  listContractTemplateVersions,
  listContractTemplates,
  listSigningIdentities,
  publishContractTemplateVersion,
  restoreContractTemplateVersion,
  saveContractTemplateVersion,
  updateContractTemplate,
  validateContractTemplateVersion
} from '../../../shared/api/contractApi';
import { createFileAccessUrl } from '../../../shared/api/fileApi';
import { ApiError } from '../../../shared/api/httpClient';
import { PermissionGate } from '../../permissions/PermissionGate';
import {
  ContractSampleDataEditor,
  ContractSignerSchemaEditor,
  ContractVariableSchemaEditor
} from './ContractTemplateStructuredEditors';
import {
  buildInitialContractDraftConfiguration,
  matchesSavedContractDraft,
  readVariableDefinitions,
  reconcileSampleData,
  reconcileSignFields,
  reconcileSigningOptions,
  signFieldKeyErrors,
  validateContractTemplateDraftStructure
} from './contractTemplateEditorModel';
import { ContractDocumentRevisionSelect } from './ContractDocumentRevisionSelect';
import { ContractTemplatePdfWorkbench } from './pdf/ContractTemplatePdfWorkbench';
import {
  contractTemplatePreviewFingerprint,
  previewErrorCodeMessage,
  previewJobErrorMessage
} from './pdf/contractTemplatePreviewModel';
import { useContractTemplatePreview } from './pdf/useContractTemplatePreview';
import type { ContractPdfDocumentHandle } from './pdf/pdfJsAdapter';

type TemplateForm = { templateCode: string; templateName: string; bizScene: string; description?: string };
type DebugSigningRun = {
  open: boolean;
  creating: boolean;
  refreshing: boolean;
  template?: ContractTemplate;
  version?: ContractTemplateVersion;
  preparedPayload?: CreateContractInstancePayload;
  businessSigners?: DebugBusinessSignerDraft[];
  createResult?: ContractCreateResult;
  instance?: ContractInstance;
  esignFlow?: EsignFlow;
  error?: string;
};
type DebugBusinessSignerDraft = {
  signerKey: string;
  signerRole: string;
  signerType: ContractSignerType;
  name: string;
  mobile?: string;
  email?: string;
  organizationName?: string;
  refType?: string;
  refId?: string;
};
type DraftForm = {
  versionName: string;
  documentTemplateId: string;
  documentRevisionId: string;
  documentMappingId: string;
  variableSchema: string;
  signerSchema: string;
  signFieldSchema: string;
  sampleData: string;
  signMode: ContractSignMode;
  signDeadlineDays: number;
  allowRuntimeSelection: boolean;
  entityIds: string[];
  defaultEntityId?: string;
  authorizationIds: string[];
  defaultAuthorizationByEntity: Record<string, string>;
  sealIds: string[];
  defaultSealByEntity: Record<string, string>;
  changeSummary?: string;
};

const emptyIdentities: ContractSigningIdentityCatalog = {
  entities: [], signers: [], authorizations: [], seals: []
};

export function ContractTemplatePanel() {
  const canManage = usePermission(['contract:template:manage']);
  const saveTemplateLock = useSubmissionLock();
  const saveDraftLock = useSubmissionLock();
  const submitDebugSigningLock = useSubmissionLock();
  const requests = useRequestEpoch();
  const { message, feedbackError } = usePageFeedback();
  const confirmAction = useConfirmAction();
  const [templateForm] = Form.useForm<TemplateForm>();
  const [draftForm] = Form.useForm<DraftForm>();
  const selectedDocumentId = Form.useWatch('documentTemplateId', draftForm);
  const selectedDocumentRevisionId = Form.useWatch('documentRevisionId', draftForm);
  const selectedDocumentMappingId = Form.useWatch('documentMappingId', draftForm);
  const selectedEntityIds = Form.useWatch('entityIds', draftForm) ?? [];
  const selectedAuthorizationIds = Form.useWatch('authorizationIds', draftForm) ?? [];
  const selectedSealIds = Form.useWatch('sealIds', draftForm) ?? [];
  const variableSchemaText = Form.useWatch('variableSchema', draftForm) ?? '{}';
  const signerSchemaText = Form.useWatch('signerSchema', draftForm) ?? '[]';
  const signFieldSchemaText = Form.useWatch('signFieldSchema', draftForm) ?? '[]';
  const sampleDataText = Form.useWatch('sampleData', draftForm) ?? '{}';
  const { pageQuery, setPage, onTablePageChange } = usePaginationState();
  const [templatePage, setTemplatePage] = useState<PageResult<ContractTemplate>>();
  const templates = templatePage?.items ?? [];
  const [selectedTemplate, setSelectedTemplate] = useState<ContractTemplate>();
  const [versions, setVersions] = useState<ContractTemplateVersion[]>([]);
  const [versionPage, setVersionPage] = useState({ ...DEFAULT_PAGE_QUERY, total: 0 });
  const [selectedVersion, setSelectedVersion] = useState<ContractTemplateVersion>();
  const [versionWorkspace, setVersionWorkspace] = useState(false);
  const managerButtons = useRef<Record<string, HTMLElement | null>>({});
  const managerOrigin = useRef('');
  const managerFocus = useDrawerFocusReturn(Boolean(selectedTemplate), () => managerButtons.current[managerOrigin.current]);
  const versionEntries = useRef<Record<string, HTMLElement | null>>({});
  const versionOrigin = useRef('new');
  const [draftSection, setDraftSection] = useState('basic');
  const [fieldKeyFocus, setFieldKeyFocus] = useState<{ index: number }>();
  const [draftFieldFocus, setDraftFieldFocus] = useState<{ name: (string | number)[] }>();
  function revealDraftField(name: (string | number)[]) {
    setDraftSection(['variableSchema', 'signerSchema', 'signFieldSchema', 'sampleData'].includes(String(name[0])) ? 'content' : 'basic');
    setDraftFieldFocus({ name });
  }
  useEffect(() => {
    if (!versionWorkspace || !draftFieldFocus) return;
    const frame = window.requestAnimationFrame(() => {
      draftForm.scrollToField(draftFieldFocus.name, { focus: true });
      const field = draftForm.getFieldInstance(draftFieldFocus.name);
      if (field instanceof HTMLElement) field.querySelector<HTMLInputElement>('input:not(:disabled)')?.focus();
    });
    return () => window.cancelAnimationFrame(frame);
  }, [draftSection, draftFieldFocus, draftForm, versionWorkspace]);
  const [unconfirmedDraft, setUnconfirmedDraft] = useState<SaveContractTemplateVersionPayload>();
  const [versionError, setVersionError] = useState<string>();
  const [versionListError, setVersionListError] = useState<string>();
  const draftSnapshot = useRef('');
  const watchedDraft = Form.useWatch((values) => values, { form: draftForm, preserve: true });
  const [documents, setDocuments] = useState<ContractDocumentOptionCatalog>({ documents: [] });
  const [directory, setDirectory] = useState(emptyIdentities);
  const identities = useSelectableSigningIdentities(directory);
  const [createVisible, setCreateVisible] = useState(false);
  const [editingTemplate, setEditingTemplate] = useState<ContractTemplate>();
  const [loading, setLoading] = useState(true);
  const [drawerLoading, setDrawerLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [pdfDocument, setPdfDocument] = useState<ContractPdfDocumentHandle>();
  const [pdfFailure, setPdfFailure] = useState(false);
  const [error, setError] = useState<string>();
  const [advancedJsonMode, setAdvancedJsonMode] = useState(false);
  const identifierFields = useRef<HTMLDivElement>(null);
  const [conflicts, setConflicts] = useState<Record<string, string>>({});
  const hasConflict = Object.keys(conflicts).length > 0;
  const edits = {
    conflicts,
    setConflict(id: string, text?: string) {
      setConflicts(current => {
        const next = { ...current };
        if (text === undefined) delete next[id];
        else next[id] = text;
        return next;
      });
    }
  };
  function revealIdentifierConflict() {
    setDraftSection('content');
    window.requestAnimationFrame(() => {
      identifierFields.current?.querySelector<HTMLInputElement>('input[data-contract-key][aria-invalid="true"]')?.focus();
    });
  }
  const [debugRun, setDebugRun] = useState<DebugSigningRun>({
    open: false, creating: false, refreshing: false
  });
  const versionRequestRef = useRef(0);
  const debugRequestRef = useRef(0);
  const preview = useContractTemplatePreview({
    templateId: selectedTemplate?.id,
    versionId: selectedVersion?.id
  });
  const debugInstance = debugRun.instance;
  const draftDirty = Boolean(versionWorkspace && selectedVersion?.status === 'DRAFT' &&
    (hasConflict || JSON.stringify(watchedDraft ?? draftForm.getFieldsValue(true)) !== draftSnapshot.current));
  const versionEditor = useEditorInteraction({ open: versionWorkspace, identity: selectedVersion?.id, busy: saving, isDirty: () => draftDirty, onClose: closeVersionManager });
  const navigationGuard = useDraftNavigationGuard(draftDirty || saving, undefined, { pending: saving });
  function closeVersionManager() {
    versionRequestRef.current += 1; setDrawerLoading(false); preview.reset(); setPdfDocument(undefined);
    setSelectedTemplate(undefined); setSelectedVersion(undefined); setVersionWorkspace(false);
    setUnconfirmedDraft(undefined);
    setDirectory(emptyIdentities);
  }
  function returnToVersions() { void versionEditor.discard(() => { versionEditor.markClean(); setVersionWorkspace(false); window.requestAnimationFrame(() => restoreOverlayFocus(() => versionEntries.current[versionOrigin.current])); }); }


  const load = useCallback(async () => {
    const isCurrent = requests.begin('load');
    setLoading(true);
    setError(undefined);
    try {
      const page = await listContractTemplates(pageQuery);
      if (!isCurrent()) return;
      if (page.pageNo > 1 && !page.items.length) {
        setPage(Math.max(1, page.totalPages));
        return;
      }
      setTemplatePage(page);
    } catch (reason) {
      if (!isCurrent()) return;
      setError(errorText(reason, '合同模板加载失败'));
    } finally {
      if (isCurrent()) setLoading(false);
    }
  }, [pageQuery, requests, setPage]);

  useEffect(() => { void load(); }, [load]);

  const loadLatestDebugEsignFlow = useCallback(async (instance?: ContractInstance) => {
    const isCurrent = requests.begin('loadLatestDebugEsignFlow');
    if (!instance?.latestSigningAttempt) {
      return undefined;
    }
    try {
      return await getLatestEsignFlowByBusinessRef('CONTRACT_INSTANCE', instance.id);
    } catch (reason) {
      if (!isCurrent()) return;
      if (reason instanceof ApiError && reason.status === 404) {
        return undefined;
      }
      throw reason;
    }
  }, [requests, ]);

  const refreshDebugInstance = useCallback(async (instanceId: string, silent = false) => {
    const requestId = debugRequestRef.current;
    setDebugRun((current) => ({ ...current, refreshing: silent ? current.refreshing : true, error: undefined }));
    try {
      const instance = await getContractInstance(instanceId);
      const esignFlow = await loadLatestDebugEsignFlow(instance);
      if (debugRequestRef.current !== requestId) {
        return;
      }
      setDebugRun((current) => ({
        ...current,
        refreshing: false,
        instance,
        esignFlow,
        error: undefined
      }));
    } catch (reason) {
      if (debugRequestRef.current !== requestId) {
        return;
      }
      const text = errorText(reason, '调试合同状态刷新失败');
      setDebugRun((current) => ({ ...current, refreshing: false, error: text }));
      if (!silent) {
        message.error(text);
      }
    }
  }, [message, loadLatestDebugEsignFlow]);

  useEffect(() => {
    const instanceId = debugRun.createResult?.contractInstanceId;
    if (!debugRun.open || !instanceId || shouldStopDebugSigningPolling(debugInstance)) {
      return undefined;
    }
    const timer = window.setInterval(() => {
      void refreshDebugInstance(instanceId, true);
    }, 3000);
    return () => window.clearInterval(timer);
  }, [
    debugRun.createResult?.contractInstanceId,
    debugInstance,
    debugRun.open,
    refreshDebugInstance
  ]);

  useEffect(() => {
    const accessUrl = preview.state.accessUrl;
    setPdfDocument(undefined);
    setPdfFailure(false);
    if (preview.state.status !== 'succeeded' || !accessUrl) return;

    const controller = new AbortController();
    void import('./pdf/pdfJsAdapter')
      .then(({ loadPdfPreviewDocument }) => loadPdfPreviewDocument(accessUrl, controller.signal))
      .then(document => {
        if (controller.signal.aborted) void document.destroy();
        else setPdfDocument(document);
      })
      .catch(reason => {
        if (!controller.signal.aborted) {
          setPdfFailure(true);
          message.error(errorText(reason, 'PDF 预览加载失败'));
        }
      });
    return () => controller.abort();
  }, [message, preview.state.accessUrl, preview.state.status]);

  const pdfPreviewState = preview.state.status === 'succeeded' && preview.state.accessUrl && !pdfDocument
    ? pdfFailure ? 'failed' : 'loading'
    : workbenchPreviewState(preview.state.status);

  useEffect(() => () => {
    void pdfDocument?.destroy();
  }, [pdfDocument]);

  useEffect(() => {
    if (preview.state.status !== 'succeeded' || !preview.state.job) {
      return;
    }
    if (advancedJsonMode) return;
    const { value: current } = draftInput(() => readDraftFields(draftForm.getFieldValue('signFieldSchema') ?? '[]', false), []);
    let changed = false;
    const next = current.map((field) => {
      if (field.positionType !== 'KEYWORD' || field.keywordOccurrence) {
        return field;
      }
      const matches = preview.state.job?.keywordMatches.filter((match) => match.fieldKey === field.fieldKey) ?? [];
      if (matches.length !== 1) {
        return field;
      }
      changed = true;
      return {
        ...field,
        keywordOccurrence: 1
      };
    });
    if (changed) {
      draftForm.setFieldValue('signFieldSchema', pretty(next));
    }
  }, [advancedJsonMode, draftForm, preview.state.job, preview.state.status]);

  async function openVersions(template: ContractTemplate, query: PageQuery = DEFAULT_PAGE_QUERY, paging = false) {
    const requestId = ++versionRequestRef.current;
    setSelectedTemplate(template);
    setVersionWorkspace(false);
    setUnconfirmedDraft(undefined);
    if (!paging) setVersions([]);
    setVersionListError(undefined);
    setDrawerLoading(true);
    setSelectedVersion(undefined);
    try {
      const [page, documentCatalog, identityCatalog] = await Promise.all([
        listContractTemplateVersions(template.id, query),
        paging ? documents : listContractDocumentOptions(),
        paging ? directory : listSigningIdentities()
      ]);
      if (versionRequestRef.current !== requestId) return;
      if (!page.items.length && query.pageNo > 1 && page.totalPages < query.pageNo) {
        await openVersions(template, { pageNo: Math.max(1, page.totalPages), pageSize: query.pageSize }, paging);
        return;
      }
      setVersionPage({ pageNo: page.pageNo, pageSize: page.pageSize, total: page.total });
      setVersions(page.items);
      setDocuments(documentCatalog);
      setDirectory(identityCatalog);
    } catch {
      if (versionRequestRef.current !== requestId) return;
      setVersionPage({ pageNo: query.pageNo, pageSize: query.pageSize, total: 0 });
      setVersionListError('模板版本加载失败，请重新加载版本列表');
    } finally {
      if (versionRequestRef.current === requestId) setDrawerLoading(false);
    }
  }

  function selectVersion(
    row?: ContractTemplateVersion,
    identityCatalog: ContractSigningIdentityCatalog = identities
  ) {
    const version = row && canManage ? initializeEmptyDraft(row, documents, identityCatalog) : row;
    preview.reset();
    setPdfDocument(undefined);
    setSelectedVersion(version);
    setConflicts({});
    setUnconfirmedDraft(undefined);
    setFieldKeyFocus(undefined);
    setVersionError(undefined);
    if (!version) return;
    setAdvancedJsonMode(false); setDraftSection('basic'); setDraftFieldFocus(undefined);
    draftForm.setFieldsValue({
      versionName: version.versionName,
      documentTemplateId: version.documentTemplateId,
      documentRevisionId: version.documentRevisionId,
      documentMappingId: version.documentMappingId,
      variableSchema: pretty(version.variableSchema),
      signerSchema: pretty(version.signerSchema),
      signFieldSchema: pretty(version.signFieldSchema),
      sampleData: pretty(version.sampleData),
      signMode: version.signingPolicy?.signMode ?? 'SEQUENTIAL',
      signDeadlineDays: version.signingPolicy?.signDeadlineDays ?? 7,
      allowRuntimeSelection: version.signingPolicy?.allowRuntimeSelection ?? false,
      entityIds: version.signingOptions.entities.map((item) => item.signingEntityId),
      defaultEntityId: version.signingOptions.entities.find((item) => item.defaultOption)?.signingEntityId,
      authorizationIds: version.signingOptions.signers.map((item) => item.signingAuthorizationId),
      defaultAuthorizationByEntity: defaultAuthorizationMap(version, identityCatalog),
      sealIds: version.signingOptions.seals.map((item) => item.sealProfileId),
      defaultSealByEntity: defaultSealMap(version, identityCatalog),
      changeSummary: version.changeSummary
    });
    draftSnapshot.current = JSON.stringify(draftForm.getFieldsValue(true));
    versionEditor.markClean();
  }

  function openTemplateForm(template?: ContractTemplate) {
    setEditingTemplate(template);
    templateForm.resetFields();
    if (template) {
      templateForm.setFieldsValue({
        templateCode: template.templateCode,
        templateName: template.templateName,
        bizScene: template.bizScene,
        description: template.description
      });
    }
    setCreateVisible(true);
  }

  async function saveTemplate(values: TemplateForm, isCurrent: () => boolean) {
    return saveTemplateLock.run(async () => {
    setSaving(true);
    try {
      if (editingTemplate) {
        const next = await updateContractTemplate(editingTemplate.id, {
          templateName: values.templateName,
          bizScene: values.bizScene,
          description: values.description,
          versionNo: editingTemplate.versionNo
        });
        replaceTemplate(next);
        message.success('合同模板已更新');
      } else {
        await createContractTemplate(values);
        message.success('合同模板已创建');
        if (pageQuery.pageNo === 1) await load();
        else setPage(1);
      }
      setCreateVisible(false);
      setEditingTemplate(undefined);
      templateForm.resetFields();
    } catch (reason) {
      if (isCurrent()) modalEditor1.setError(errorText(reason, editingTemplate ? '合同模板更新失败' : '合同模板创建失败'));
    } finally {
      setSaving(false);
    }

    });
  }

  function confirmToggleTemplate(template: ContractTemplate) {
    const disabling = template.status !== 'DISABLED';
    confirmAction({
      title: disabling ? '确认停用合同模板？' : '确认启用合同模板？',
      content: disabling
        ? '停用后业务发起时不会再选择该模板，历史实例不受影响。'
        : '启用后符合条件的业务可以继续选择该模板。',
      okText: disabling ? '停用' : '启用',
      cancelText: '取消',
      danger: disabling,
      onConfirm: async () => {
        setSaving(true);
        try {
          const next = disabling
            ? await disableContractTemplate(template.id, template.versionNo, '停用合同模板')
            : await enableContractTemplate(template.id, template.versionNo, '启用合同模板');
          replaceTemplate(next);
          message.success(disabling ? '合同模板已停用' : '合同模板已启用');
        } catch (reason) {
          message.error(errorText(reason, disabling ? '合同模板停用失败' : '合同模板启用失败'));

          throw reason;
        } finally {
          setSaving(false);
        }
      }
    });
  }

  function confirmDeleteTemplate(template: ContractTemplate) {
    if (template.status !== 'DISABLED') {
      return;
    }
    confirmAction({
      title: '确认删除停用合同模板？',
      content: '仅没有业务合同实例引用的停用模板可以删除；删除后模板、版本和签署配置不可恢复。',
      getErrorMessage: (reason) => errorText(reason, '合同模板删除失败'),
      okText: '删除模板',
      cancelText: '取消',
      danger: true,
      onConfirm: async () => {
        setSaving(true);
        try {
          await deleteContractTemplate(template.id, template.versionNo, '删除停用合同模板');
          if (pageQuery.pageNo > 1 && templates.length === 1) setPage(pageQuery.pageNo - 1);
          else await load();
          if (selectedTemplate?.id === template.id) {
            versionRequestRef.current += 1;
            preview.reset();
            setPdfDocument(undefined);
            setSelectedTemplate(undefined);
            setVersions([]);
            setSelectedVersion(undefined);
          }
          message.success('合同模板已删除');
        } finally {
          setSaving(false);
        }
      }
    });
  }

  async function createDraft() {
    if (!selectedTemplate || saving || drawerLoading) return;
    let submitted = false;
    setSaving(true);
    try {
      const { pageNo, pageSize, total } = versionPage;
      const newest = pageNo === 1 ? { items: versions, total }
        : await listContractTemplateVersions(selectedTemplate.id, { pageNo: 1, pageSize });
      const versionName = nextDraftVersionName(newest.items);
      const shouldClonePrevious = newest.total > 0 || Boolean(selectedTemplate.currentPublishedVersionId);
      let version: ContractTemplateVersion;
      if (shouldClonePrevious) {
        submitted = true;
        version = await createContractTemplateVersion(selectedTemplate.id, {
          versionName,
          changeSummary: '从上一版本创建草稿'
        });
      } else {
        const firstDocument = documents.documents[0];
        const firstMapping = firstDocument?.mappings[0];
        if (!firstDocument || !firstMapping) {
          message.error('请先在 Document 模块发布模板和字段映射');
          return;
        }
        submitted = true;
        version = await createContractTemplateVersion(selectedTemplate.id, {
          versionName,
          documentTemplateId: firstDocument.documentTemplateId,
          documentRevisionId: firstDocument.documentRevisionId,
          documentMappingId: firstMapping.documentMappingId,
          changeSummary: '新建草稿'
        });
      }
      setVersions([version, ...newest.items].slice(0, pageSize));
      setVersionPage({ pageNo: 1, pageSize, total: newest.total + 1 });
      selectVersion(version, identities);
      setVersionWorkspace(true);
    } catch (reason) {
      if (submitted && uncertainVersionResponse(reason)) {
        await openVersions(selectedTemplate, { pageNo: 1, pageSize: versionPage.pageSize }, true);
        message.info('创建响应中断，请在版本列表核对新草稿');
      } else {
        message.error(errorText(reason, '草稿创建失败'));
      }
    } finally {
      setSaving(false);
    }
  }

  async function checkDraftReceipt(request: SaveContractTemplateVersionPayload) {
    if (!selectedTemplate || !selectedVersion) return;
    setSaving(true);
    try {
      const page = await listContractTemplateVersions(selectedTemplate.id, versionPage);
      const saved = page.items.find(item => item.id === selectedVersion.id && item.templateId === selectedTemplate.id);
      if (saved?.rowVersionNo === request.versionNo) {
        setUnconfirmedDraft(undefined);
        setVersionError('暂未查到保存结果，已保留输入，请核对后再保存');
      } else if (saved && matchesSavedContractDraft(saved, request)) {
        replaceVersion(saved);
        message.success('已核对模板草稿，保存成功');
      } else {
        setUnconfirmedDraft(request);
        setVersionError('未找到与本次提交一致的版本，已保留输入。请核对后返回版本列表查看最新草稿');
      }
    } catch {
      setUnconfirmedDraft(request);
      setVersionError('暂时无法确认保存结果，请重新核对，无需重复提交');
    } finally {
      setSaving(false);
    }
  }

  async function saveDraft(values: DraftForm) {
    if (hasConflict) return revealIdentifierConflict();
    return saveDraftLock.run(async () => {
    if (!selectedTemplate || !selectedVersion || versionListError || unconfirmedDraft) return;
    let request: SaveContractTemplateVersionPayload | undefined;
    setVersionError(undefined);
    setSaving(true);
    try {
      const parsed = parseDraftValues(values);
      if (!parsed) return;
      const structureErrors = validateContractTemplateDraftStructure(parsed);
      if (structureErrors.length) {
        const index = signFieldKeyErrors(parsed.signFieldSchema).keys().next().value;
        if (index !== undefined && !advancedJsonMode) {
          setDraftSection('layout');
          setFieldKeyFocus({ index });
        } else {
          setVersionError(structureErrors.join('；'));
          if (index !== undefined) revealDraftField(['signFieldSchema']);
        }
        return;
      }
      let proof = previewProofFor(values, parsed.signFieldSchema, parsed.sampleData);
      const needsPreview = !selectedVersion.previewInputHash || previewProofRequiredFor(values, parsed.signFieldSchema, parsed.sampleData);
      if (needsPreview && !proof.previewId) {
        const refreshed = await refreshPreviewFor(values, parsed.signFieldSchema, parsed.sampleData);
        proof = previewProofFromJob(refreshed);
        if (!proof.previewId) {
          setVersionError(refreshed ? previewJobErrorMessage(refreshed) ?? autoPreviewFailedText : autoPreviewFailedText);
          return;
        }
      }
      // A preview can outlive the authorization that was selected when the user pressed Save.
      const grants = selectableSigningIdentities(directory).authorizations;
      if (values.authorizationIds.some(id => !grants.some(grant => grant.id === id && values.entityIds.includes(grant.signingEntityId)))) {
        revealDraftField(['authorizationIds']);
        draftForm.setFields([{ name: 'authorizationIds', errors: ['签署人授权已失效，请重新选择'] }]);
        return;
      }
      request = {
        versionName: values.versionName,
        versionNo: selectedVersion.rowVersionNo,
        documentTemplateId: values.documentTemplateId,
        documentRevisionId: values.documentRevisionId,
        documentMappingId: values.documentMappingId,
        variableSchema: parsed.variableSchema,
        signerSchema: parsed.signerSchema,
        signFieldSchema: parsed.signFieldSchema,
        sampleData: parsed.sampleData,
        signMode: values.signMode,
        signDeadlineDays: values.signDeadlineDays,
        allowRuntimeSelection: values.allowRuntimeSelection,
        entityOptions: values.entityIds.map((id) => ({
          signingEntityId: id, defaultOption: id === values.defaultEntityId
        })),
        signerOptions: values.authorizationIds.map((id) => ({
          signingAuthorizationId: id,
          defaultOption: id === values.defaultAuthorizationByEntity[
            identities.authorizations.find((item) => item.id === id)?.signingEntityId ?? ''
          ]
        })),
        sealOptions: values.sealIds.map((id) => ({
          sealProfileId: id,
          defaultOption: id === values.defaultSealByEntity[
            identities.seals.find((item) => item.id === id)?.signingEntityId ?? ''
          ]
        })),
        changeSummary: values.changeSummary,
        ...proof
      };
      const next = await saveContractTemplateVersion(selectedTemplate.id, selectedVersion.id, request);
      replaceVersion(next);
      message.success('模板草稿已保存');
    } catch (reason) {
      if (request && uncertainVersionResponse(reason)) await checkDraftReceipt(request);
      else setVersionError(errorText(reason, '模板草稿保存失败'));
    } finally {
      setSaving(false);
    }

    });
  }

  async function validateVersion() {
    if (!selectedTemplate || !selectedVersion || saving || versionListError || unconfirmedDraft) return;
    if (draftDirty) { setVersionError('请先保存草稿，再校验已保存版本'); return; }
    setVersionError(undefined);
    setSaving(true);
    try {
      const result = await validateContractTemplateVersion(
        selectedTemplate.id, selectedVersion.id, selectedVersion.rowVersionNo
      );
      message[result.valid ? 'success' : 'error'](result.valid ? '模板校验通过' : result.errors.join('；'));
      try {
        await reloadVersions();
      } catch {
        setVersionListError('校验已完成，版本列表刷新失败');
      }
    } catch (reason) {
      if (!await recoverVersionAction(reason, '校验')) setVersionError(errorText(reason, '模板校验失败'));
    } finally {
      setSaving(false);
    }
  }

  function markPublished(next: ContractTemplateVersion) {
    setSelectedTemplate(current => current && { ...current, status: 'ACTIVE', currentPublishedVersionId: next.id });
  }

  async function recoverVersionAction(reason: unknown, action: '校验' | '发布' | '切换') {
    if (!selectedVersion || !uncertainVersionResponse(reason)) return false;
    // Only refresh the selected row. A lost receipt is not permission to replay a write.
    try {
      const current = await reloadVersions();
      if (current.rowVersionNo === selectedVersion.rowVersionNo) {
        setVersionError(`暂未查到${action}结果，请核对当前版本后重试`);
      } else {
        if (current.status === 'PUBLISHED') markPublished(current);
        message.info(`${action}响应中断，已读取最新版本，请核对当前状态`);
      }
    } catch {
      setVersionListError(`${action}响应中断，请重新加载版本列表核对结果`);
    }
    if (action !== '校验') await load();
    return true;
  }

  async function applyPublishedVersion(next: ContractTemplateVersion) {
    replaceVersion(next);
    markPublished(next);
    // A successful switch also retires the previous version and changes its row version.
    // A failed follow-up read must not re-submit the completed transition.
    try {
      await reloadVersions();
    } catch {
      setVersionListError('当前版本已切换，版本列表刷新失败');
    }
    await load();
  }

  async function publishVersion() {
    if (!selectedTemplate || !selectedVersion || saving || versionListError) return;
    setVersionError(undefined);
    setSaving(true);
    try {
      const next = await publishContractTemplateVersion(
        selectedTemplate.id, selectedVersion.id, selectedVersion.rowVersionNo
      );
      await applyPublishedVersion(next);
      message.success('模板版本已发布');
    } catch (reason) {
      if (!await recoverVersionAction(reason, '发布')) setVersionError(errorText(reason, '模板发布失败'));
    } finally {
      setSaving(false);
    }
  }

  function confirmRestoreHistoricalVersion(version: ContractTemplateVersion) {
    if (!selectedTemplate || version.status !== 'RETIRED' || saving || versionListError) {
      return;
    }
    confirmAction({
      title: '确认切换为当前版本？',
      content: `切换后版本 ${version.versionName} 会成为当前发布版本，原当前发布版本会转为历史版本；后续业务发起会使用该版本。`,
      okText: '切换',
      cancelText: '取消',
      onConfirm: async () => {
        setSaving(true);
        try {
          const next = await restoreContractTemplateVersion(
            selectedTemplate.id,
            version.id,
            version.rowVersionNo,
            '切换为当前版本'
          );
          await applyPublishedVersion(next);
          message.success('历史版本已切换为当前版本');
        } catch (reason) {
          if (await recoverVersionAction(reason, '切换')) return;
          message.error(errorText(reason, '历史版本切换失败'));

          throw reason;
        } finally {
          setSaving(false);
        }
      }
    });
  }

  async function refreshPreview() {
    if (!selectedTemplate || !selectedVersion) return;
    try {
      const values = draftForm.getFieldsValue(true) as DraftForm;
      const parsed = parseDraftValues(values);
      if (!parsed) return;
      if (!values.documentTemplateId || !values.documentRevisionId || !values.documentMappingId) {
        message.warning('请先在基础配置中选择文档模板、版本和映射。');
        return;
      }
      await refreshPreviewFor(values, parsed.signFieldSchema, parsed.sampleData);
    } catch (reason) {
      message.error(errorText(reason, '模板样例预览失败'));
    }
  }

  async function refreshPreviewFor(
    values: DraftForm,
    signFields: ContractSignFieldDefinition[],
    sampleData: JsonObject
  ) {
    const fingerprint = previewFingerprintFor(values, signFields, sampleData);
    if (!fingerprint || !selectedVersion) {
      return undefined;
    }
    return preview.refresh({
      rowVersionNo: selectedVersion.rowVersionNo,
      documentTemplateId: values.documentTemplateId,
      documentRevisionId: values.documentRevisionId,
      documentMappingId: values.documentMappingId,
      sampleData,
      signFields
    }, fingerprint);
  }

  async function reloadVersions() {
    if (!selectedTemplate || !selectedVersion) throw new Error('未选择合同版本');
    const page = await listContractTemplateVersions(selectedTemplate.id, versionPage);
    const current = page.items.find((item) => item.id === selectedVersion.id);
    if (!current) throw new Error('未找到当前合同版本');
    setVersionPage({ pageNo: page.pageNo, pageSize: page.pageSize, total: page.total });
    setVersions(page.items);
    selectVersion(current);
    return current;
  }

  function replaceVersion(next: ContractTemplateVersion) {
    setVersions((items) => items.map((item) => item.id === next.id ? next : item));
    selectVersion(next);
  }

  function replaceTemplate(next: ContractTemplate) {
    setTemplatePage((page) => page && {
      ...page, items: page.items.map((item) => item.id === next.id ? next : item)
    });
    setSelectedTemplate((current) => current?.id === next.id ? next : current);
  }

  function confirmDeleteDraftVersion(version: ContractTemplateVersion) {
    if (!selectedTemplate || version.status !== 'DRAFT') {
      return;
    }
    confirmAction({
      title: '确认删除草稿版本？',
      content: `版本 ${version.versionName} 删除后不可恢复；已发布版本不会被删除。`,
      okText: '删除草稿',
      cancelText: '取消',
      danger: true,
      onConfirm: async () => {
        setSaving(true);
        try {
          await deleteContractTemplateDraftVersion(
            selectedTemplate.id,
            version.id,
            version.rowVersionNo,
            '删除草稿版本'
          );
          const { pageNo, pageSize } = versionPage;
          await openVersions(selectedTemplate, { pageNo: versions.length === 1 ? Math.max(1, pageNo - 1) : pageNo, pageSize }, true);
          message.success('草稿版本已删除');
        } catch (reason) {
          if (uncertainVersionResponse(reason)) {
            await openVersions(selectedTemplate, versionPage, true);
            message.info('删除响应中断，请在版本列表核对草稿状态');
            return;
          }
          message.error(errorText(reason, '草稿版本删除失败'));
          throw reason;
        } finally {
          setSaving(false);
        }
      }
    });
  }

  async function startDebugSigning(template: ContractTemplate) {
    const requestId = ++debugRequestRef.current;
    setDebugRun({
      open: true,
      creating: true,
      refreshing: false,
      template,
      error: undefined
    });
    try {
      if (template.status !== 'ACTIVE' || !template.currentPublishedVersionId) {
        throw new Error('只有已启用且存在发布版本的合同模板可以调试签署');
      }
      const [publishedVersion, identityCatalog] = await Promise.all([
        findPublishedVersion(template, () => debugRequestRef.current === requestId),
        listSigningIdentities().then(selectableSigningIdentities)
      ]);
      if (debugRequestRef.current !== requestId) {
        return;
      }
      if (!publishedVersion) {
        throw new Error('未找到当前发布版本，请刷新模板列表后重试');
      }
      const preparedPayload = buildDebugContractInstancePayload(template, publishedVersion, identityCatalog);
      if (debugRequestRef.current !== requestId) {
        return;
      }
      setDebugRun({
        open: true,
        creating: false,
        refreshing: false,
        template,
        version: publishedVersion,
        preparedPayload,
        businessSigners: debugBusinessSignerDrafts(publishedVersion, preparedPayload.businessSigners ?? []),
        error: undefined
      });
    } catch (reason) {
      if (debugRequestRef.current !== requestId) {
        return;
      }
      const text = errorText(reason, '调试签署启动失败');
      setDebugRun((current) => ({
        ...current,
        open: true,
        creating: false,
        refreshing: false,
        error: text
      }));
      message.error(text);
    }
  }

  async function submitDebugSigning() {
    return submitDebugSigningLock.run(async () => {
    const requestId = ++debugRequestRef.current;
    const preparedPayload = debugRun.preparedPayload;
    if (!preparedPayload) {
      return;
    }
    try {
      const businessSigners = (debugRun.businessSigners ?? []).map(debugBusinessSignerPayload);
      const validationError = validateDebugBusinessSigners(businessSigners);
      if (validationError) {
        setDebugRun((current) => ({ ...current, error: validationError }));
        message.error(validationError);
        return;
      }
      setDebugRun((current) => ({ ...current, creating: true, error: undefined }));
      const createResult = await createContractInstance({ ...preparedPayload, businessSigners });
      const instance = await getContractInstance(createResult.contractInstanceId).catch(() => undefined);
      const esignFlow = await loadLatestDebugEsignFlow(instance);
      if (debugRequestRef.current !== requestId) {
        return;
      }
      setDebugRun((current) => ({
        ...current,
        open: true,
        creating: false,
        refreshing: false,
        createResult,
        instance,
        esignFlow,
        error: undefined
      }));
      message.success('调试合同已创建，正在生成并发起签署');
    } catch (reason) {
      if (debugRequestRef.current !== requestId) {
        return;
      }
      const text = errorText(reason, '调试签署启动失败');
      setDebugRun((current) => ({
        ...current,
        open: true,
        creating: false,
        refreshing: false,
        error: text
      }));
      message.error(text);
    }

    });
  }

  function updateDebugBusinessSigner(index: number, patch: Partial<DebugBusinessSignerDraft>) {
    setDebugRun((current) => ({
      ...current,
      businessSigners: (current.businessSigners ?? []).map((item, itemIndex) => (
        itemIndex === index ? { ...item, ...patch } : item
      )),
      error: undefined
    }));
  }

  function closeDebugSigning() {
    debugRequestRef.current += 1;
    setDebugRun({ open: false, creating: false, refreshing: false });
  }

  async function openDebugContractFile(instance: ContractInstance, fileCode: string) {
    const fileWindow = window.open('about:blank', '_blank');
    try {
      const access = await createFileAccessUrl(fileCode, {
        action: 'PREVIEW', bizType: 'CONTRACT_INSTANCE', bizId: instance.id
      });
      if (fileWindow) {
        fileWindow.location.href = access.url;
      } else {
        window.open(access.url, '_blank');
      }
    } catch (reason) {
      fileWindow?.close();
      message.error(errorText(reason, '合同文件预览失败'));
    }
  }

  const columns: ColumnsType<ContractTemplate> = [
    { title: '模板编码', dataIndex: 'templateCode', width: 180 },
    { title: '模板名称', dataIndex: 'templateName' },
    { title: '业务场景', dataIndex: 'bizScene' },
    { title: '状态', dataIndex: 'status', render: templateStatusTag },
    { title: '说明', dataIndex: 'description', render: (value?: string) => value || '-' },
    {
      title: '操作', key: 'actions', width: 340,
      render: (_, template) => (
        <Space wrap>
          <MetadataVersionsAction identity={{ scope: 'APP', resourceType: 'CONTRACT_TEMPLATE', resourceKey: template.id }} onPublished={() => { void load(); }} />
          <Button
            ref={element => { managerButtons.current[template.id] = element; }}
            aria-label={`管理版本 ${template.templateName}`}
            onClick={event => {
              managerOrigin.current = template.id;
              managerFocus.captureOpener(event.currentTarget);
              void openVersions(template);
            }}
          >管理版本</Button>
          {template.status === 'ACTIVE' && template.currentPublishedVersionId ? (
            <PermissionGate permissions={['contract:instance:create']}>
              <Button
                icon={<PlayCircleOutlined />}
                aria-label={`调试签署 ${template.templateName}`}
                loading={debugRun.creating && debugRun.template?.id === template.id}
                onClick={() => void startDebugSigning(template)}
              >
                调试签署
              </Button>
            </PermissionGate>
          ) : null}
          <PermissionGate permissions={['contract:template:manage']}>
            <Button aria-label={`编辑模板 ${template.templateName}`} onClick={() => openTemplateForm(template)}>编辑</Button>
          </PermissionGate>
          <PermissionGate permissions={['contract:template:manage']}>
            <Button
              danger={template.status !== 'DISABLED'}
              aria-label={`${template.status === 'DISABLED' ? '启用' : '停用'}模板 ${template.templateName}`}
              onClick={() => confirmToggleTemplate(template)}
            >
              {template.status === 'DISABLED' ? '启用' : '停用'}
            </Button>
          </PermissionGate>
          {template.status === 'DISABLED' ? (
            <PermissionGate permissions={['contract:template:manage']}>
              <Button
                danger
                aria-label={`删除模板 ${template.templateName}`}
                onClick={() => confirmDeleteTemplate(template)}
              >
                删除
              </Button>
            </PermissionGate>
          ) : null}
        </Space>
      )
    }
  ];

    const modalEditor1 = useEditorInteraction({ open: Boolean(createVisible), busy: saving, onClose: () => {
          setCreateVisible(false);
          setEditingTemplate(undefined);
          templateForm.resetFields();
        } });

  return <>{navigationGuard.hasRouter && <DraftRouteGuard blocked={draftDirty || saving} pending={saving} />}{feedbackError}{(
    <>
      <Card
        className="console-responsive-card"
        title="合同业务模板"
        loading={loading && !templates.length}
        extra={<Space wrap>
          <Button icon={<ReloadOutlined />} onClick={() => void load()}>刷新</Button>
          <PermissionGate permissions={['contract:template:manage']}>
            <Button type="primary" icon={<PlusOutlined />} onClick={() => openTemplateForm()}>新增模板</Button>
          </PermissionGate>
        </Space>}
      >
        <Alert
          type="info" showIcon style={{ marginBottom: 16 }}
          message="文件模板与字段映射由 Document 模块维护；这里仅维护合同业务角色、签署策略和可选我方身份。"
        />
        {error ? <Alert type="error" showIcon message={error}
          action={<Button onClick={() => void load()}>重试加载合同模板</Button>} />
          : <ResponsiveTable recordLayout={{ title: 'templateName', status: 'status', fields: ['templateCode', 'bizScene'] }} size="small" scroll={{ x: 'max-content' }} rowKey="id" dataSource={templates} columns={columns}
            loading={loading} pagination={templatePage && templatePage.total > 10 ? {
              current: templatePage.pageNo, pageSize: templatePage.pageSize, total: templatePage.total,
              showSizeChanger: true, pageSizeOptions: [10, 20, 50, 100], responsive: true,
              showTotal: total => `共 ${total} 条`, onChange: onTablePageChange
            } : false} />}
      </Card>

      <Modal maskClosable={!modalEditor1.pending} keyboard={!modalEditor1.pending} closable={!modalEditor1.pending} cancelButtonProps={{ ...({}), disabled: modalEditor1.pending }}
        open={createVisible} title={editingTemplate ? '编辑合同模板' : '新增合同模板'}
        onCancel={() => void modalEditor1.close()}
        onOk={() => void templateForm.submit()} okText="确定" cancelText="取消" confirmLoading={modalEditor1.pending}
      >
      {modalEditor1.error && <Alert type="error" showIcon message={modalEditor1.error} />}
        <Form disabled={modalEditor1.pending} scrollToFirstError={{ focus: true }} onValuesChange={modalEditor1.markDirty} form={templateForm} layout="vertical" onFinish={(values) => modalEditor1.submit(async (isCurrent) => { await saveTemplate(values, isCurrent); }, templateForm)}>
          <Form.Item name="templateCode" label="模板编码" rules={editingTemplate ? [] : [{ required: true }]}>
            <Input disabled={(Boolean(editingTemplate)) || modalEditor1.pending} />
          </Form.Item>
          <Form.Item name="templateName" label="模板名称" rules={[{ required: true }]}><Input /></Form.Item>
          <Form.Item name="bizScene" label="业务场景" rules={[{ required: true }]}><Input /></Form.Item>
          <Form.Item name="description" label="说明"><Input.TextArea /></Form.Item>
        </Form>
      </Modal>

      <Drawer
        open={Boolean(selectedTemplate)} title={selectedTemplate ? `${selectedTemplate.templateName} · ${versionWorkspace ? '版本工作区' : '版本管理'}` : '版本管理'}
        returnFocusTo={managerFocus.returnFocusTo}
        onClose={() => void versionEditor.close()} width="min(1280px, calc(100vw - 24px))"
        closable={!saving} keyboard={!saving} maskClosable={!saving}
        footer={<Space wrap>
          <Button aria-label="关闭版本工作区" disabled={saving} onClick={() => void versionEditor.close()}>关闭</Button>
          {versionWorkspace && selectedVersion && canManage && <>
            {selectedVersion.status === 'DRAFT' && <>
              {unconfirmedDraft && <Button type="primary" loading={saving} onClick={() => void checkDraftReceipt(unconfirmedDraft)}>重新核对保存结果</Button>}
              <Button type="primary" loading={saving && !unconfirmedDraft} disabled={Boolean(versionListError || unconfirmedDraft)} onClick={() => draftForm.submit()}>保存草稿</Button>
              <Button disabled={saving || Boolean(versionListError || unconfirmedDraft) || draftDirty || !selectedVersion.previewInputHash} onClick={() => void validateVersion()}>后端校验</Button>
            </>}
            {selectedVersion.status === 'VALIDATED' && <Button type="primary" loading={saving} disabled={Boolean(versionListError)} onClick={() => void publishVersion()}>发布版本</Button>}
          </>}
        </Space>}
      >
        {versionListError && selectedTemplate && <Alert type="error" showIcon message={versionListError}
          action={<Button disabled={saving} onClick={() => void openVersions(selectedTemplate, versionPage)}>重新加载版本列表</Button>} />}
        {versionWorkspace && selectedVersion ? <ManagementWorkspace title={`版本 ${selectedVersion.versionNo} · ${selectedVersion.versionName}`} onBack={returnToVersions} backLabel="返回版本列表" backDisabled={saving}>
          {versionError && <Alert type="error" showIcon message={versionError} style={{ marginBottom: 16 }} />}
          {['DRAFT', 'VALIDATED'].includes(selectedVersion.status) ? draftEditor(selectedVersion) : publishedDetail(selectedVersion)}
        </ManagementWorkspace> : !versionListError && <DataTableShell recordLayout={{ title: 'versionName', status: 'status' }} title="版本列表" ariaLabel="合同版本列表" loading={drawerLoading}
          toolbar={canManage && !drawerLoading && <Button ref={element => { versionEntries.current.new = element; }} icon={<PlusOutlined />} disabled={saving} onClick={() => { versionOrigin.current = 'new'; void createDraft(); }}>新建草稿版本</Button>}
          dataSource={versions} pagination={versionPage.total > 10 ? {
            ...versionPage, onChange: (pageNo, pageSize) => {
              if (selectedTemplate && !saving) void openVersions(selectedTemplate, { pageNo, pageSize }, true);
            }
          } : undefined} columns={[
            { title: '版本', dataIndex: 'versionNo', width: 90 }, { title: '名称', dataIndex: 'versionName' },
            { title: '状态', dataIndex: 'status', render: templateStatusTag }, { title: '校验', dataIndex: 'validationStatus', render: validationStatusText },
            { title: '操作', key: 'actions', width: 220, render: (_, version) => <Space wrap>
              <Button ref={element => { versionEntries.current[version.id] = element; }} type="link" aria-label={`${canManage && version.status === 'DRAFT' ? '编辑' : '查看'}版本 ${version.versionNo}`} disabled={saving || drawerLoading} onClick={() => { versionOrigin.current = version.id; selectVersion(version); setVersionWorkspace(true); }}>{canManage && version.status === 'DRAFT' ? '编辑' : '查看'}</Button>
              {version.status === 'DRAFT' && canManage && <Button type="link" danger disabled={saving || drawerLoading} aria-label={`删除草稿版本 ${version.versionName}`} onClick={() => confirmDeleteDraftVersion(version)}>删除草稿</Button>}
            </Space> }
          ]} />}
      </Drawer>

      <Drawer
        open={debugRun.open}
        title="调试签署流程"
        onClose={closeDebugSigning}
        width={760}
      >
        <Spin spinning={debugRun.creating || debugRun.refreshing}>
          <Space direction="vertical" size={16} style={{ width: '100%' }}>
            <Alert
              type="info"
              showIcon
              message="调试会创建一条真实合同实例"
              description="系统会复用发布版本样例数据和默认我方签署配置，走合同生成、PDF 文件、eSign 发起、回调归档的完整链路；供应商内部 ID 仍只留存在 eSign 模块。"
            />
            {debugRun.error ? <Alert type="error" showIcon message={debugRun.error} /> : null}
            {debugRun.createResult ? debugSigningDetail(debugRun) : debugRun.preparedPayload ? (
              debugSigningCounterpartyForm(debugRun)
            ) : debugRun.creating ? (
              <Typography.Text type="secondary">正在准备调试签署参数...</Typography.Text>
            ) : null}
          </Space>
        </Spin>
      </Drawer>
    </>
  )}</>;

  function debugSigningCounterpartyForm(run: DebugSigningRun) {
    const signers = run.businessSigners ?? [];
    return (
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <Alert
          type="warning"
          showIcon
          message="填写业务相对方真实签署账号"
          description="样例数据只用于填充合同正文，不会作为 eSign 签署参数。请在这里填写本次调试运行时的真实业务相对方手机号或邮箱；我方签署主体、签署人授权和印章仍使用模板发布版本绑定的默认配置。"
        />
        {signers.length === 0 ? (
          <Typography.Text type="secondary">当前模板没有业务相对方签署人，可直接开始调试。</Typography.Text>
        ) : signers.map((signer, index) => (
          <Card key={signer.signerKey} size="small" title={`${signer.signerRole}（${signer.signerKey}）`}>
            <Space direction="vertical" size={12} style={{ width: '100%' }}>
              <Input
                aria-label={`${signer.signerRole}姓名`}
                addonBefore="姓名"
                value={signer.name}
                placeholder="请输入真实签署人姓名"
                onChange={(event) => updateDebugBusinessSigner(index, { name: event.target.value })}
              />
              {signer.signerType === 'ORGANIZATION' ? (
                <Input
                  aria-label={`${signer.signerRole}机构名称`}
                  addonBefore="机构名称"
                  value={signer.organizationName}
                  placeholder="请输入真实机构名称"
                  onChange={(event) => updateDebugBusinessSigner(index, { organizationName: event.target.value })}
                />
              ) : null}
              <Input
                aria-label={`${signer.signerRole}手机号`}
                addonBefore="手机号"
                value={signer.mobile}
                placeholder="手机号或邮箱至少填一项"
                onChange={(event) => updateDebugBusinessSigner(index, { mobile: event.target.value })}
              />
              <Input
                aria-label={`${signer.signerRole}邮箱`}
                addonBefore="邮箱"
                value={signer.email}
                placeholder="手机号或邮箱至少填一项"
                onChange={(event) => updateDebugBusinessSigner(index, { email: event.target.value })}
              />
              <Typography.Text type="secondary">
                eSign 个人签署人使用手机号或邮箱识别；机构签署人还需要机构名称，并由该账号作为经办人。
              </Typography.Text>
            </Space>
          </Card>
        ))}
        <Space wrap>
          <Button
            type="primary"
            icon={<PlayCircleOutlined />}
            aria-label="开始调试签署"
            loading={run.creating}
            onClick={() => void submitDebugSigning()}
          >
            开始调试签署
          </Button>
        </Space>
      </Space>
    );
  }

  function debugSigningDetail(run: DebugSigningRun) {
    const createResult = run.createResult;
    if (!createResult) {
      return null;
    }
    const instance = run.instance;
    return (
      <Space direction="vertical" size={16} style={{ width: '100%' }}>
        <Descriptions bordered column={2} size="small">
          <Descriptions.Item label="模板">{run.template?.templateName ?? '-'}</Descriptions.Item>
          <Descriptions.Item label="发布版本">{run.version?.versionName ?? run.version?.versionNo ?? '-'}</Descriptions.Item>
          <Descriptions.Item label="合同编号">{instance?.contractNo ?? createResult.contractNo}</Descriptions.Item>
          <Descriptions.Item label="合同实例 ID">{createResult.contractInstanceId}</Descriptions.Item>
          <Descriptions.Item label="生成任务 ID">{createResult.jobId}</Descriptions.Item>
          <Descriptions.Item label="合同状态">{statusTag(instance?.status ?? createResult.status)}</Descriptions.Item>
          <Descriptions.Item label="最近签署状态">
            {instance?.latestSigningAttempt ? statusLabels[instance.latestSigningAttempt.status] : '尚未发起'}
          </Descriptions.Item>
          <Descriptions.Item label="业务引用">
            {instance ? `${instance.bizType} / ${instance.bizId}` : '-'}
          </Descriptions.Item>
        </Descriptions>
        {isFailedSigningAttempt(instance?.latestSigningAttempt?.status) ? (
          <Alert
            type="error"
            showIcon
            message="签署发起失败，已停止自动刷新"
            description={(
              <Space direction="vertical" size={4}>
                <span>合同 PDF 已生成，但 eSign 签署流程创建失败。修正签署配置或供应商侧参数后，可在合同实例页重新发起签署。</span>
                {instance?.latestSigningAttempt?.failureReason ? (
                  <Typography.Text type="danger">{instance.latestSigningAttempt.failureReason}</Typography.Text>
                ) : null}
              </Space>
            )}
          />
        ) : null}
        {isSignedButArchivePending(instance) ? (
          <Alert
            type="warning"
            showIcon
            message="签署已完成，签后文件归档中"
            description="双方已经完成签署；签后 PDF 仍在归档，归档完成后会出现“查看已签合同”。归档失败不影响合同签署完成，可检查 eSign 归档任务后重试。"
          />
        ) : null}
        <Space wrap>
          <Button
            icon={<ReloadOutlined />}
            loading={run.refreshing}
            onClick={() => void refreshDebugInstance(createResult.contractInstanceId)}
          >
            刷新状态
          </Button>
          {instance?.generatedFileCode ? (
            <Button
              icon={<FileSearchOutlined />}
              aria-label="查看生成合同"
              onClick={() => void openDebugContractFile(instance, instance.generatedFileCode!)}
            >
              查看生成合同
            </Button>
          ) : null}
          {instance?.signedFileCode ? (
            <Button
              type="primary"
              icon={<FileSearchOutlined />}
              aria-label="查看已签合同"
              onClick={() => void openDebugContractFile(instance, instance.signedFileCode!)}
            >
              查看已签合同
            </Button>
          ) : null}
        </Space>
        <Typography.Text type="secondary">
          如状态长时间停在 PREPARING，可检查异步任务 worker、eSign 转换配置和供应商回调；调试实例可在“合同实例”页用业务类型 CONTRACT_TEMPLATE_DEBUG 查询。
        </Typography.Text>
        {debugEsignFlowDetail(run.esignFlow)}
      </Space>
    );
  }

  function debugEsignFlowDetail(flow?: EsignFlow) {
    if (!flow) {
      return null;
    }
    const signers = [...flow.signers].sort((left, right) => (left.signOrder ?? 0) - (right.signOrder ?? 0));
    return (
      <Card size="small" title="eSign 签署入口">
        <Space direction="vertical" size={12} style={{ width: '100%' }}>
          <Descriptions bordered column={2} size="small">
            <Descriptions.Item label="eSign 状态">{statusTag(flow.status)}</Descriptions.Item>
            <Descriptions.Item label="签署模式">{flow.signMode ?? '-'}</Descriptions.Item>
          </Descriptions>
          {signers.length === 0 ? (
            <Typography.Text type="secondary">暂无签署人运行时数据。</Typography.Text>
          ) : signers.map((signer) => (
            <Card key={signer.signerId} size="small" title={`${signer.signerRole}（${signer.signerKey}）`}>
              <Space direction="vertical" size={8} style={{ width: '100%' }}>
                <Descriptions bordered column={2} size="small">
                  <Descriptions.Item label="签署人">{esignSignerName(signer)}</Descriptions.Item>
                  <Descriptions.Item label="签署状态">{statusTag(signer.status)}</Descriptions.Item>
                  <Descriptions.Item label="通知状态">
                    {providerSmsNoticeText(signer.providerSmsNoticeStatus)}
                  </Descriptions.Item>
                  <Descriptions.Item label="链接有效期">{formatDateTime(signer.signUrlExpiresAt)}</Descriptions.Item>
                </Descriptions>
                {signer.providerSmsNoticeFailureReason ? (
                  <Typography.Text type="danger">{signer.providerSmsNoticeFailureReason}</Typography.Text>
                ) : null}
                {signer.signUrl ? (
                  <Button href={signer.signUrl} target="_blank" rel="noopener noreferrer">
                    打开签署链接
                  </Button>
                ) : (
                  <Typography.Text type="secondary">
                    暂无签署链接；顺序签时，后续签署人通常会在前序签署完成后生成入口。
                  </Typography.Text>
                )}
              </Space>
            </Card>
          ))}
        </Space>
      </Card>
    );
  }

  function draftEditor(version: ContractTemplateVersion) {
    const mappingOptions = documents.documents.find((item) => item.documentTemplateId === selectedDocumentId && item.documentRevisionId === selectedDocumentRevisionId)?.mappings ?? [];
    const signerNames = new Map(identities.signers.map((item) => [item.id, item.signerName]));
    const allowedGrants = identities.authorizations.filter(item => selectedEntityIds.includes(item.signingEntityId));
    const invalidGrants = selectedAuthorizationIds.filter(id => !allowedGrants.some(item => item.id === id));
    const { value: { variableSchema, signerSchema, signFieldSchema, sampleData }, errors } = readDraftJson({
      variableSchema: variableSchemaText, signerSchema: signerSchemaText,
      signFieldSchema: signFieldSchemaText, sampleData: sampleDataText
    }, advancedJsonMode);
    const editorDisabled = !canManage || saving || Boolean(versionListError || unconfirmedDraft) || version.status !== 'DRAFT';
    const currentDraftValues = {
      ...(draftForm.getFieldsValue(true) as DraftForm),
      documentTemplateId: selectedDocumentId,
      documentRevisionId: selectedDocumentRevisionId,
      documentMappingId: selectedDocumentMappingId
    };
    const currentPreviewFingerprint = safePreviewFingerprintFor(
      currentDraftValues,
      signFieldSchema,
      sampleData
    );
    const previewRequired = previewProofRequiredFor(
      {
        ...currentDraftValues,
        documentTemplateId: currentDraftValues.documentTemplateId ?? '',
        documentRevisionId: currentDraftValues.documentRevisionId ?? '',
        documentMappingId: currentDraftValues.documentMappingId ?? ''
      },
      signFieldSchema,
      sampleData
    );
    const previewMatchesCurrentDraft = Boolean(currentPreviewFingerprint)
      && preview.state.fingerprint === currentPreviewFingerprint;
    const previewFresh = preview.state.status === 'succeeded' && previewMatchesCurrentDraft;
    const previewStale = previewRequired && !previewFresh;
    const effectivePreviewState = pdfPreviewState === 'idle' && previewStale && !previewMatchesCurrentDraft
      ? 'stale'
      : pdfPreviewState;
    const updateSignFields = (next: ContractSignFieldDefinition[]) => {
      draftForm.setFieldValue('signFieldSchema', pretty(next));
    };
    function applyJson(nextSection?: string) {
      if (!parseDraftValues(draftForm.getFieldsValue(true) as DraftForm)) return;
      setAdvancedJsonMode(false);
      if (nextSection) setDraftSection(nextSection);
    }

    function changeSection(next: string) {
      if (next === 'layout' && hasConflict) return revealIdentifierConflict();
      if (next === 'layout' && advancedJsonMode) applyJson(next);
      else setDraftSection(next);
    }

    return (
      <Card title="草稿配置">
        {!editorDisabled && !version.previewInputHash && (
          <Alert type="info" showIcon style={{ marginBottom: 16 }}
            message="此版本尚未保存预览。保存草稿时会自动生成 PDF 预览，保存后可进行后端校验。" />
        )}
        <Form
          scrollToFirstError={{ focus: true }} form={draftForm}
          layout="vertical"
          disabled={editorDisabled}
          onValuesChange={(changes: Partial<DraftForm>, values: DraftForm) => {
            if (changes.entityIds && values.defaultEntityId && !values.entityIds.includes(values.defaultEntityId)) {
              draftForm.setFieldValue('defaultEntityId', undefined);
            }
            if (changes.entityIds || changes.authorizationIds) {
              const next = reconcileSigningOptions(
                values.entityIds, values.authorizationIds, values.defaultAuthorizationByEntity, identities.authorizations
              );
              draftForm.setFieldValue('authorizationIds', next.ids);
              draftForm.setFieldValue('defaultAuthorizationByEntity', next.defaults);
            }
            if (changes.entityIds || changes.sealIds) {
              const next = reconcileSigningOptions(values.entityIds, values.sealIds, values.defaultSealByEntity, identities.seals);
              draftForm.setFieldValue('sealIds', next.ids);
              draftForm.setFieldValue('defaultSealByEntity', next.defaults);
            }
          }}
          onFinish={(values) => void saveDraft(values)}
          onFinishFailed={({ errorFields }) => { if (errorFields[0]) revealDraftField(errorFields[0].name); }}
        >
          <ConsoleTabs tabListLabel="模板草稿设置" activeKey={draftSection} onChange={changeSection} items={[
            { key: 'basic', label: '基础配置', forceRender: true, children: <>
          <Space wrap align="start" style={{ width: '100%' }} styles={{ item: { minWidth: 0, maxWidth: '100%' } }}>
            <Form.Item name="versionName" label="版本名称" rules={[{ required: true }]}><Input /></Form.Item>
            <Form.Item name="documentTemplateId" hidden><Input /></Form.Item>
            <Form.Item name="documentRevisionId" label="文档发布版本" rules={[{ required: true }]}>
              <ContractDocumentRevisionSelect documents={documents.documents}
                onReferenceChange={(reference) => draftForm.setFieldsValue(reference)} />
            </Form.Item>
            <Form.Item name="documentMappingId" label="字段映射" rules={[{ required: true }]}>
              <Select showSearch optionFilterProp="label" style={{ width: 220, maxWidth: '100%' }} options={[...mappingOptions.map((item) => ({
                value: item.documentMappingId, label: item.mappingName
              })), ...(selectedDocumentMappingId && !mappingOptions.some((item) => item.documentMappingId === selectedDocumentMappingId)
                ? [{ value: selectedDocumentMappingId, label: `已固定映射 ${selectedDocumentMappingId}` }] : [])]} />
            </Form.Item>
          </Space>
          <Space wrap align="start" style={{ width: '100%' }} styles={{ item: { minWidth: 0, maxWidth: '100%' } }}>
            <Form.Item name="signMode" label="签署模式"><Radio.Group options={[
              { value: 'SEQUENTIAL', label: '顺序签署' }, { value: 'PARALLEL', label: '并行签署' }
            ]} /></Form.Item>
            <Form.Item name="signDeadlineDays" label="签署期限（天）" rules={[
              { required: true, type: 'integer', min: 1, max: 2_147_483_647, message: '签署期限必须为正整数，最多 2147483647 天' }
            ]}>
              <InputNumber />
            </Form.Item>
            <Form.Item name="allowRuntimeSelection" valuePropName="checked" label="运行时可选">
              <Checkbox>允许业务发起时选择其他已授权配置</Checkbox>
            </Form.Item>
          </Space>
          <Form.Item name="entityIds" label="允许的签署主体" rules={[
            { required: true, type: 'array', min: 1, message: '请至少选择一个签署主体' }
          ]}>
            <Checkbox.Group options={identities.entities.map((item) => ({ value: item.id, label: item.entityName }))} />
          </Form.Item>
          <Form.Item name="defaultEntityId" label="默认签署主体" dependencies={['entityIds']} rules={[
            { required: true, message: '请选择默认签署主体' }
          ]}>
            <Radio.Group options={identities.entities.map((item) => ({
              value: item.id, label: item.entityName, disabled: editorDisabled || !selectedEntityIds.includes(item.id)
            }))} />
          </Form.Item>
          <Form.Item name="authorizationIds" label="允许的签署人授权" rules={[{
            async validator(_, ids: string[]) {
              if (ids.some(id => !allowedGrants.some(grant => grant.id === id))) {
                throw new Error('请移除失效授权或选择其他有效授权');
              }
            }
          }]}>
            <Checkbox.Group options={[
              ...allowedGrants.map(item => ({
                value: item.id,
                label: `${signerNames.get(item.signerProfileId) ?? item.signerProfileId} / ${capacityLabel(item.capacity)}`
              })),
              ...invalidGrants.map((id, index) => ({ value: id, label: `签署人授权已失效（${index + 1}）` }))
            ]} />
          </Form.Item>
          {selectedEntityIds.map((entityId) => {
            const entityName = identities.entities.find((item) => item.id === entityId)?.entityName ?? entityId;
            const options = identities.authorizations
              .filter((item) => item.signingEntityId === entityId && selectedAuthorizationIds.includes(item.id))
              .map((item) => ({
                value: item.id,
                label: `${signerNames.get(item.signerProfileId) ?? item.signerProfileId} / ${capacityLabel(item.capacity)}`
              }));
            return (
              <Form.Item
                key={`authorization-${entityId}`}
                name={['defaultAuthorizationByEntity', entityId]}
                label={`${entityName}默认签署人授权`}
                rules={[{ required: true, message: `请选择${entityName}的默认签署人授权` }]}
              >
                <Select showSearch optionFilterProp="label" aria-label={`${entityName}默认签署人授权`}
                  options={options} placeholder="请选择签署人授权" notFoundContent="请先勾选有效的签署人授权"
                  labelRender={({ value }) => options.find(item => item.value === value)?.label ?? '请重新选择签署人授权'} />
              </Form.Item>
            );
          })}
          <Form.Item name="sealIds" label="允许的印章">
            <Checkbox.Group options={identities.seals.filter(item => selectedEntityIds.includes(item.signingEntityId))
              .map((item) => ({ value: item.id, label: item.sealName }))} />
          </Form.Item>
          {selectedEntityIds.map((entityId) => {
            const entityName = identities.entities.find((item) => item.id === entityId)?.entityName ?? entityId;
            const options = identities.seals
              .filter((item) => item.signingEntityId === entityId && selectedSealIds.includes(item.id))
              .map((item) => ({ value: item.id, label: item.sealName }));
            return (
              <Form.Item
                key={`seal-${entityId}`}
                name={['defaultSealByEntity', entityId]}
                label={`${entityName}默认印章`}
                rules={[{ required: options.length > 0, message: `请选择${entityName}的默认印章` }]}
              >
                <Select showSearch optionFilterProp="label" aria-label={`${entityName}默认印章`} allowClear options={options} />
              </Form.Item>
            );
          })}
            {!identities.entities.length && <Alert type="info" message="尚无签署身份配置" description="请在合同管理的签署身份中维护主体、签署人授权和印章；当前草稿会保留。" />}
            <Form.Item name="changeSummary" label="变更说明"><Input /></Form.Item>
            </> },
            { key: 'content', label: '变量与样例', forceRender: true, children: <>
          <Checkbox
            checked={advancedJsonMode}
            disabled={editorDisabled || hasConflict}
            onChange={event => event.target.checked ? setAdvancedJsonMode(true) : applyJson()}
            style={{ marginBottom: 12 }}
          >高级 JSON 模式</Checkbox>
          {advancedJsonMode ? (
            <>
              <Form.Item name="variableSchema" label="变量 Schema（JSON）"
                validateStatus={errors.variableSchema ? 'error' : undefined} help={errors.variableSchema}>
                <Input.TextArea aria-label="变量 Schema JSON" aria-invalid={Boolean(errors.variableSchema)} rows={8} />
              </Form.Item>
              <Form.Item name="signerSchema" label="签署角色定义（JSON 数组）"
                validateStatus={errors.signerSchema ? 'error' : undefined} help={errors.signerSchema}>
                <Input.TextArea aria-label="签署角色定义 JSON" aria-invalid={Boolean(errors.signerSchema)} rows={10} />
              </Form.Item>
              <Form.Item name="signFieldSchema" label="签署区域定义（JSON 数组）"
                validateStatus={errors.signFieldSchema ? 'error' : undefined} help={errors.signFieldSchema}>
                <Input.TextArea aria-label="签署区域定义 JSON" aria-invalid={Boolean(errors.signFieldSchema)} rows={12} />
              </Form.Item>
              <Button onClick={() => applyJson('layout')}>应用并返回签署版面</Button>
              <Form.Item name="sampleData" label="校验样例（JSON）"
                validateStatus={errors.sampleData ? 'error' : undefined} help={errors.sampleData}>
                <Input.TextArea aria-label="校验样例 JSON" aria-invalid={Boolean(errors.sampleData)} rows={8} />
              </Form.Item>
            </>
          ) : (
            <>
              <Form.Item name="variableSchema" hidden rules={[{ required: true }]}><Input /></Form.Item>
              <Form.Item name="signerSchema" hidden rules={[{ required: true }]}><Input /></Form.Item>
              <Form.Item name="signFieldSchema" hidden rules={[{ required: true }]}><Input /></Form.Item>
              <Form.Item name="sampleData" hidden rules={[{ required: true }]}><Input /></Form.Item>
              <Space ref={identifierFields} direction="vertical" size={16} style={{ width: '100%' }}>
                <ContractVariableSchemaEditor edits={edits}
                  value={variableSchema}
                  disabled={editorDisabled}
                  onChange={(next) => {
                    const nextSampleData = reconcileSampleData(
                      sampleData,
                      readVariableDefinitions(variableSchema),
                      readVariableDefinitions(next)
                    );
                    draftForm.setFieldValue('variableSchema', pretty(next));
                    draftForm.setFieldValue('sampleData', pretty(nextSampleData));
                  }}
                />
                <ContractSignerSchemaEditor edits={edits}
                  value={signerSchema}
                  disabled={editorDisabled}
                  onChange={(next) => {
                    draftForm.setFieldValue('signerSchema', pretty(next));
                    draftForm.setFieldValue(
                      'signFieldSchema',
                      pretty(reconcileSignFields(signFieldSchema, signerSchema, next))
                    );
                  }}
                />

                <ContractSampleDataEditor
                  schema={variableSchema}
                  value={sampleData}
                  disabled={editorDisabled}
                  onChange={(next) => draftForm.setFieldValue('sampleData', pretty(next))}
                />
              </Space>
            </>
          )}
            </> },
            { key: 'layout', label: '签署版面', forceRender: true, children: <ContractTemplatePdfWorkbench key={version.id} showLifecycleActions={false}
                  document={pdfDocument}
                  previewJob={preview.state.job}
                  previewState={effectivePreviewState}
                  signers={signerSchema}
                  fields={signFieldSchema}
                  sampleData={sampleData}
                  readonly={editorDisabled}
                  focusFieldKey={fieldKeyFocus}
                  onEditFieldsJson={() => {
                    setAdvancedJsonMode(true);
                    revealDraftField(['signFieldSchema']);
                  }}
                  onFieldsChange={updateSignFields}
                  onRefreshPreview={() => void refreshPreview()}
                  onSave={() => void draftForm.submit()}
                  onValidate={() => void validateVersion()}
                  onPublish={() => void publishVersion()}
                /> }
          ]} />
          {version.validationErrors.length ? <Alert type="error" showIcon message="后端校验未通过" description={version.validationErrors.join('；')} /> : null}

        </Form>
      </Card>
    );
  }

  function publishedDetail(version: ContractTemplateVersion) {
    const document = documents.documents.find((item) => item.documentTemplateId === version.documentTemplateId && item.documentRevisionId === version.documentRevisionId);
    const mapping = document?.mappings.find((item) => item.documentMappingId === version.documentMappingId);
    const signerByKey = new Map(version.signerSchema.map((item) => [item.signerKey, item]));
    const entityById = new Map(identities.entities.map((item) => [item.id, item]));
    const signerById = new Map(identities.signers.map((item) => [item.id, item]));
    const authorizationById = new Map(identities.authorizations.map((item) => [item.id, item]));
    const sealById = new Map(identities.seals.map((item) => [item.id, item]));
    const signerColumns: ColumnsType<ContractSignerDefinition> = [
      {
        title: '签署角色', key: 'signer',
        render: (_, signer) => `${signer.signerRole}（${signer.signerKey}）`
      },
      { title: '来源', dataIndex: 'source', render: signerSourceText },
      { title: '允许类型', dataIndex: 'allowedSignerTypes', render: signerTypesText },
      { title: '签署顺序', dataIndex: 'signOrder' },
      { title: '必填', dataIndex: 'required', render: booleanRequiredText }
    ];
    const fieldColumns: ColumnsType<ContractSignFieldDefinition> = [
      { title: '签署区', dataIndex: 'fieldKey' },
      {
        title: '签署角色',
        dataIndex: 'signerKey',
        render: (signerKey: string) => {
          const signer = signerByKey.get(signerKey);
          return signer ? `${signer.signerRole}（${signer.signerKey}）` : signerKey;
        }
      },
      {
        title: '签署动作',
        dataIndex: 'actionsBySignerType',
        render: (_, field) => signFieldActionsText(field)
      },
      { title: '定位', key: 'position', render: (_, field) => signFieldPositionText(field) },
      { title: '尺寸', key: 'size', render: (_, field) => `${field.width} x ${field.height}` },
      { title: '印章用途', dataIndex: 'sealPurpose', render: (value?: string) => value ?? '-' }
    ];
    return (
      <Card>
        <Alert type="info" showIcon message={version.status === 'RETIRED' ? '已退役版本只读' : '已发布版本只读'}
          description="如需调整，请新建草稿版本。" />
        {version.status === 'RETIRED' ? (
          <PermissionGate permissions={['contract:template:manage']}>
            <Button
              type="primary"
              loading={saving}
              disabled={Boolean(versionListError)}
              onClick={() => confirmRestoreHistoricalVersion(version)}
              style={{ marginTop: 12 }}
            >
              切换为当前版本
            </Button>
          </PermissionGate>
        ) : null}
        {version.validationErrors.length ? (
          <Alert style={{ marginTop: 12 }} type="error" showIcon message="后端校验记录" description={version.validationErrors.join('；')} />
        ) : null}
        <Descriptions bordered column={{ xs: 1, sm: 1, md: 2, lg: 3 }} size="small"
          styles={{ content: { overflowWrap: 'anywhere' } }} style={{ marginTop: 16 }}>
          <Descriptions.Item label="版本状态">{templateStatusTag(version.status)}</Descriptions.Item>
          <Descriptions.Item label="校验状态">{validationStatusText(version.validationStatus)}</Descriptions.Item>
          <Descriptions.Item label="行版本">{version.rowVersionNo}</Descriptions.Item>
          <Descriptions.Item label="文档模板">
            {document ? `${document.templateName} / ${document.templateVersion}` : version.documentTemplateId}
          </Descriptions.Item>
          <Descriptions.Item label="文档固定修订">{version.documentRevisionId}</Descriptions.Item>
          <Descriptions.Item label="字段映射">
            {mapping ? mapping.mappingName : version.documentMappingId}
          </Descriptions.Item>
          <Descriptions.Item label="变更说明">{version.changeSummary ?? '-'}</Descriptions.Item>
          <Descriptions.Item label="签署模式">{signModeText(version.signingPolicy?.signMode)}</Descriptions.Item>
          <Descriptions.Item label="签署期限">
            {version.signingPolicy ? `${version.signingPolicy.signDeadlineDays} 天` : '-'}
          </Descriptions.Item>
          <Descriptions.Item label="运行时可选">
            {version.signingPolicy ? allowRuntimeSelectionText(version.signingPolicy.allowRuntimeSelection) : '-'}
          </Descriptions.Item>
          <Descriptions.Item label="创建时间">{formatDateTime(version.createdAt)}</Descriptions.Item>
          <Descriptions.Item label="更新时间">{formatDateTime(version.updatedAt)}</Descriptions.Item>
          <Descriptions.Item label="发布时间">{formatDateTime(version.publishedAt)}</Descriptions.Item>
          <Descriptions.Item label="预览页数">{version.previewPageCount ?? '-'}</Descriptions.Item>
          <Descriptions.Item label="预览时间">{formatDateTime(version.previewedAt)}</Descriptions.Item>
          <Descriptions.Item label="预览校验值">{version.previewPdfChecksum ?? '-'}</Descriptions.Item>
        </Descriptions>
        <Typography.Title level={5} style={{ marginTop: 16 }}>我方签署配置</Typography.Title>
        <Descriptions bordered column={1} size="small">
          <Descriptions.Item label="允许的签署主体">
            {version.signingOptions.entities.length ? (
              <Space wrap>
                {version.signingOptions.entities.map((option) => (
                  <Tag key={option.signingEntityId}>
                    {optionLabel(entityById.get(option.signingEntityId)?.entityName, option.signingEntityId, option.defaultOption)}
                  </Tag>
                ))}
              </Space>
            ) : '-'}
          </Descriptions.Item>
          <Descriptions.Item label="允许的签署人授权">
            {version.signingOptions.signers.length ? (
              <Space wrap>
                {version.signingOptions.signers.map((option) => {
                  const authorization = authorizationById.get(option.signingAuthorizationId);
                  const signerName = authorization
                    ? signerById.get(authorization.signerProfileId)?.signerName ?? authorization.signerProfileId
                    : undefined;
                  const capacity = authorization ? capacityLabel(authorization.capacity) : undefined;
                  return (
                    <Tag key={option.signingAuthorizationId}>
                      {optionLabel(
                        signerName && capacity ? `${signerName} / ${capacity}` : signerName,
                        option.signingAuthorizationId,
                        option.defaultOption
                      )}
                    </Tag>
                  );
                })}
              </Space>
            ) : '-'}
          </Descriptions.Item>
          <Descriptions.Item label="允许的印章">
            {version.signingOptions.seals.length ? (
              <Space wrap>
                {version.signingOptions.seals.map((option) => (
                  <Tag key={option.sealProfileId}>
                    {optionLabel(sealById.get(option.sealProfileId)?.sealName, option.sealProfileId, option.defaultOption)}
                  </Tag>
                ))}
              </Space>
            ) : '-'}
          </Descriptions.Item>
        </Descriptions>
        <div style={{ marginTop: 16 }}>
          <ContractTemplatePdfWorkbench key={version.id} showLifecycleActions={false}
            document={pdfDocument}
            previewJob={preview.state.job}
            previewState={pdfPreviewState}
            signers={version.signerSchema}
            fields={version.signFieldSchema}
            sampleData={version.sampleData}
            readonly
            onFieldsChange={() => undefined}
            onRefreshPreview={() => void refreshPreview()}
            onSave={() => undefined}
            onValidate={() => undefined}
            onPublish={() => undefined}
          />
        </div>
        <Typography.Title level={5} style={{ marginTop: 16 }}>签署角色快照</Typography.Title>
        <ResponsiveTable
          recordLayout={{ title: 'signer', showTitleLabel: true }}
          scroll={{ x: 'max-content' }}
          rowKey="signerKey"
          size="small"
          pagination={false}
          dataSource={[...version.signerSchema].sort((left, right) => left.signOrder - right.signOrder)}
          columns={signerColumns}
        />
        <Typography.Title level={5} style={{ marginTop: 16 }}>签署区域快照</Typography.Title>
        <ResponsiveTable
          recordLayout={{ title: 'fieldKey', showTitleLabel: true }}
          scroll={{ x: 'max-content' }}
          rowKey="fieldKey"
          size="small"
          pagination={false}
          dataSource={version.signFieldSchema}
          columns={fieldColumns}
        />
        <Typography.Title level={5} style={{ marginTop: 16 }}>业务变量快照</Typography.Title>
        <pre>{pretty(version.variableSchema)}</pre>
        <Typography.Title level={5}>样例数据快照</Typography.Title>
        <pre>{pretty(version.sampleData)}</pre>
      </Card>
    );
  }

  function parseDraftValues(values: DraftForm) {
    const { value, errors } = readDraftJson(values, advancedJsonMode);
    const invalid = Object.entries(errors).find(([, issue]) => issue);
    if (!invalid) return value;
    if (!advancedJsonMode) setVersionError(invalid[1]);
    revealDraftField([invalid[0]]);
  }

  function previewFingerprintFor(
    values: DraftForm,
    signFields: ContractSignFieldDefinition[],
    sampleData: JsonObject
  ) {
    if (!selectedTemplate || !selectedVersion) {
      return undefined;
    }
    if (!values.documentTemplateId || !values.documentRevisionId || !values.documentMappingId) {
      return undefined;
    }
    return contractTemplatePreviewFingerprint({
      templateId: selectedTemplate.id,
      versionId: selectedVersion.id,
      documentTemplateId: values.documentTemplateId,
      documentRevisionId: values.documentRevisionId,
      documentMappingId: values.documentMappingId,
      sampleData,
      signFields
    });
  }

  function previewProofFor(
    values: DraftForm,
    signFields: ContractSignFieldDefinition[],
    sampleData: JsonObject
  ) {
    const fingerprint = previewFingerprintFor(values, signFields, sampleData);
    const job = preview.state.job;
    if (
      preview.state.status === 'succeeded'
      && fingerprint
      && preview.state.fingerprint === fingerprint
      && job?.previewId
      && job.pdfChecksum
    ) {
      return {
        previewId: job.previewId,
        previewPdfChecksum: job.pdfChecksum
      };
    }
    return {};
  }

  function previewProofFromJob(job?: { status: string; previewId?: string; pdfChecksum?: string }) {
    if (job?.status === 'SUCCEEDED' && job.previewId && job.pdfChecksum) {
      return {
        previewId: job.previewId,
        previewPdfChecksum: job.pdfChecksum
      };
    }
    return {};
  }

  function previewProofRequiredFor(
    values: DraftForm,
    signFields: ContractSignFieldDefinition[],
    sampleData: JsonObject
  ) {
    if (!selectedTemplate || !selectedVersion) {
      return false;
    }
    const current = previewFingerprintFor(values, signFields, sampleData);
    const saved = safeContractTemplatePreviewFingerprint({
      templateId: selectedTemplate.id,
      versionId: selectedVersion.id,
      documentTemplateId: selectedVersion.documentTemplateId,
      documentRevisionId: selectedVersion.documentRevisionId,
      documentMappingId: selectedVersion.documentMappingId,
      sampleData: selectedVersion.sampleData,
      signFields: selectedVersion.signFieldSchema
    });
    return current !== undefined && current !== saved;
  }

  function safePreviewFingerprintFor(
    values: DraftForm,
    signFields: ContractSignFieldDefinition[],
    sampleData: JsonObject
  ) {
    try {
      return previewFingerprintFor(values, signFields, sampleData);
    } catch {
      return undefined;
    }
  }
}

function safeContractTemplatePreviewFingerprint(
  input: Parameters<typeof contractTemplatePreviewFingerprint>[0]
) {
  try {
    return contractTemplatePreviewFingerprint(input);
  } catch {
    return undefined;
  }
}

// A draft is created before the user saves the first configuration. Reopening it
// must use that exact document revision and mapping, without changing any saved choice.
function initializeEmptyDraft(
  version: ContractTemplateVersion,
  catalog: ContractDocumentOptionCatalog,
  identities: ContractSigningIdentityCatalog
): ContractTemplateVersion {
  if (version.status !== 'DRAFT' || version.validationStatus !== 'NOT_VALIDATED' || version.previewInputHash ||
    version.signerSchema.length || version.signFieldSchema.length || Object.keys(version.variableSchema).length ||
    Object.keys(version.sampleData).length || hasSigningOptions(version.signingOptions)) return version;
  const document = catalog.documents.find((item) =>
    item.documentTemplateId === version.documentTemplateId && item.documentRevisionId === version.documentRevisionId
  );
  const mapping = document?.mappings.find((item) => item.documentMappingId === version.documentMappingId);
  if (!document || !mapping) return version;
  const { variableSchema, signerSchema, sampleData } = buildInitialContractDraftConfiguration(document, mapping);
  return { ...version, variableSchema, signerSchema, sampleData, signingOptions: buildDefaultSigningOptions(identities) };
}

async function findPublishedVersion(template: ContractTemplate, isCurrent: () => boolean) {
  // Several pages of newer drafts can precede the current published version.
  for (let pageNo = 1; isCurrent(); pageNo += 1) {
    const page = await listContractTemplateVersions(template.id, { pageNo, pageSize: MAX_PAGE_SIZE });
    const published = page.items.find((item) =>
      item.id === template.currentPublishedVersionId && item.status === 'PUBLISHED'
    );
    if (published || !page.hasNext || page.pageNo !== pageNo || !page.items.length) return published;
  }
}

function nextDraftVersionName(versions: ContractTemplateVersion[]) {
  const nextVersionNo = versions.reduce((max, item) => {
    const value = Number.parseInt(item.versionNo, 10);
    return Number.isFinite(value) ? Math.max(max, value) : max;
  }, 0) + 1;
  return `v${nextVersionNo}`;
}

function hasSigningOptions(options: ContractTemplateSigningOptions) {
  return options.entities.length > 0 || options.signers.length > 0 || options.seals.length > 0;
}

function buildDefaultSigningOptions(identities: ContractSigningIdentityCatalog): ContractTemplateSigningOptions {
  const entity = identities.entities.find((item) => item.status === 'ACTIVE');
  if (!entity) {
    return { entities: [], signers: [], seals: [] };
  }
  const authorizations = identities.authorizations.filter((item) => (
    item.signingEntityId === entity.id && item.authorizationStatus === 'ACTIVE'
  ));
  const seals = identities.seals.filter((item) => (
    item.signingEntityId === entity.id && item.status === 'ACTIVE'
  ));
  return {
    entities: [{ id: '', signingEntityId: entity.id, defaultOption: true }],
    signers: authorizations.map((item, index) => ({
      id: '',
      signingAuthorizationId: item.id,
      defaultOption: index === 0
    })),
    seals: seals.map((item, index) => ({
      id: '',
      sealProfileId: item.id,
      defaultOption: index === 0
    }))
  };
}

function defaultAuthorizationMap(
  version: ContractTemplateVersion,
  identities: ContractSigningIdentityCatalog
) {
  const authorizationById = new Map(identities.authorizations.map((item) => [item.id, item]));
  return Object.fromEntries(version.signingOptions.entities.map((entityOption) => {
    const compatible = version.signingOptions.signers.filter((option) => (
      authorizationById.get(option.signingAuthorizationId)?.signingEntityId === entityOption.signingEntityId
    ));
    const selected = compatible.find((option) => option.defaultOption) ?? compatible[0];
    return [entityOption.signingEntityId, selected?.signingAuthorizationId];
  }).filter((entry): entry is [string, string] => Boolean(entry[1])));
}

function defaultSealMap(
  version: ContractTemplateVersion,
  identities: ContractSigningIdentityCatalog
) {
  const sealById = new Map(identities.seals.map((item) => [item.id, item]));
  return Object.fromEntries(version.signingOptions.entities.map((entityOption) => {
    const compatible = version.signingOptions.seals.filter((option) => (
      sealById.get(option.sealProfileId)?.signingEntityId === entityOption.signingEntityId
    ));
    const selected = compatible.find((option) => option.defaultOption) ?? compatible[0];
    return [entityOption.signingEntityId, selected?.sealProfileId];
  }).filter((entry): entry is [string, string] => Boolean(entry[1])));
}

function buildDebugContractInstancePayload(
  template: ContractTemplate,
  version: ContractTemplateVersion,
  identities: ContractSigningIdentityCatalog
): CreateContractInstancePayload {
  const timestamp = Date.now();
  const signingEntityId = resolveDefaultSigningEntityId(version, identities);
  const signingAuthorizationId = resolveDefaultSigningAuthorizationId(version, identities, signingEntityId);
  const sealProfileId = resolveDefaultSealProfileId(version, identities, signingEntityId);
  return {
    bizType: 'CONTRACT_TEMPLATE_DEBUG',
    bizId: `contract-template-debug-${template.id}-${version.id}-${timestamp}`,
    contractTemplateCode: template.templateCode,
    variables: version.sampleData,
    businessSigners: buildDebugBusinessSigners(version, timestamp),
    signingEntityId,
    signingAuthorizationId,
    sealProfileId,
    idempotencyKey: `contract-template-debug:${template.id}:${version.id}:${timestamp}`
  };
}

function resolveDefaultSigningEntityId(
  version: ContractTemplateVersion,
  identities: ContractSigningIdentityCatalog
) {
  const defaults = version.signingOptions.entities.filter((item) => item.defaultOption);
  if (defaults.length !== 1 || !identities.entities.some((entity) => entity.id === defaults[0].signingEntityId)) {
    throw new Error('发布版本的默认我方签署主体不可用，无法调试签署。请检查主体状态和发布配置。');
  }
  return defaults[0].signingEntityId;
}

function resolveDefaultSigningAuthorizationId(
  version: ContractTemplateVersion,
  identities: ContractSigningIdentityCatalog,
  signingEntityId: string
) {
  const authorizationById = new Map(identities.authorizations.map((item) => [item.id, item]));
  const defaults = version.signingOptions.signers.filter((option) => (
    option.defaultOption && authorizationById.get(option.signingAuthorizationId)?.signingEntityId === signingEntityId
  ));
  if (defaults.length !== 1) {
    throw new Error('发布版本的默认我方签署人授权不可用，无法调试签署。请检查授权有效期和签署人状态。');
  }
  return defaults[0].signingAuthorizationId;
}

function resolveDefaultSealProfileId(
  version: ContractTemplateVersion,
  identities: ContractSigningIdentityCatalog,
  signingEntityId: string
) {
  const ourSideSignerKeys = new Set(
    version.signerSchema.filter((signer) => signer.source === 'OUR_SIDE').map((signer) => signer.signerKey)
  );
  const requiresOrganizationSeal = version.signFieldSchema.some((field) => (
    ourSideSignerKeys.has(field.signerKey)
      && Object.values(field.actionsBySignerType).includes('ORG_SEAL')
  ));
  const sealById = new Map(identities.seals.map((item) => [item.id, item]));
  const defaults = version.signingOptions.seals.filter((option) => option.defaultOption);
  const matches = defaults.filter((option) => sealById.get(option.sealProfileId)?.signingEntityId === signingEntityId);
  // When the request omits the seal, the server loads all declared default seals before matching the entity.
  const unavailable = defaults.some((option) => !sealById.has(option.sealProfileId));
  if (matches.length > 1 || (!matches.length && (requiresOrganizationSeal || unavailable))) {
    throw new Error('发布版本的默认我方印章不可用，无法调试签署。请检查印章状态和发布配置。');
  }
  return matches[0]?.sealProfileId;
}

function buildDebugBusinessSigners(
  version: ContractTemplateVersion,
  timestamp: number
): ContractBusinessSignerPayload[] {
  return version.signerSchema
    .filter((signer) => signer.source === 'BUSINESS_PARTY')
    .map((signer) => {
      const signerType = defaultBusinessSignerType(signer.allowedSignerTypes);
      const base = {
        signerKey: signer.signerKey,
        signerType,
        refType: 'CONTRACT_TEMPLATE_DEBUG',
        refId: `${version.templateId}:${version.id}:${timestamp}`
      };
      return signerType === 'ORGANIZATION'
        ? { ...base }
        : base;
    });
}

function debugBusinessSignerDrafts(
  version: ContractTemplateVersion,
  businessSigners: ContractBusinessSignerPayload[]
): DebugBusinessSignerDraft[] {
  const signerByKey = new Map(version.signerSchema.map((item) => [item.signerKey, item]));
  return businessSigners.map((signer) => {
    const definition = signerByKey.get(signer.signerKey);
    return {
      signerKey: signer.signerKey,
      signerRole: definition?.signerRole ?? signer.signerKey,
      signerType: signer.signerType,
      name: '',
      mobile: '',
      email: '',
      organizationName: signer.signerType === 'ORGANIZATION' ? '' : undefined,
      refType: signer.refType,
      refId: signer.refId
    };
  });
}

function debugBusinessSignerPayload(draft: DebugBusinessSignerDraft): ContractBusinessSignerPayload {
  const base = {
    signerKey: draft.signerKey,
    signerType: draft.signerType,
    name: draft.name.trim(),
    mobile: trimOptional(draft.mobile),
    email: trimOptional(draft.email),
    refType: draft.refType,
    refId: draft.refId
  };
  return draft.signerType === 'ORGANIZATION'
    ? { ...base, organizationName: trimOptional(draft.organizationName) ?? draft.name.trim() }
    : base;
}

function validateDebugBusinessSigners(signers: ContractBusinessSignerPayload[]) {
  for (const signer of signers) {
    if (!signer.name?.trim()) {
      return '请填写调试运行时业务相对方签署人姓名。';
    }
    if (signer.signerType === 'ORGANIZATION' && !signer.organizationName?.trim()) {
      return '请填写调试运行时业务相对方机构名称。';
    }
    const mobile = trimOptional(signer.mobile);
    const email = trimOptional(signer.email);
    if (!mobile && !email) {
      return '请填写调试运行时业务相对方真实签署账号。';
    }
    if (isPlaceholderDebugAccount(mobile) || isPlaceholderDebugAccount(email)) {
      return '请填写调试运行时业务相对方真实签署账号。';
    }
  }
  return undefined;
}

function isPlaceholderDebugAccount(value?: string) {
  const normalized = value?.trim().toLowerCase();
  return normalized === 'partner@example.com'
    || normalized === 'debug-signer@example.com'
    || normalized === '+85290000000'
    || normalized === '85290000000';
}

function trimOptional(value?: string) {
  const trimmed = value?.trim();
  return trimmed ? trimmed : undefined;
}

function defaultBusinessSignerType(allowed: ContractSignerType[]) {
  if (allowed.includes('PERSON')) {
    return 'PERSON';
  }
  if (allowed.includes('ORGANIZATION')) {
    return 'ORGANIZATION';
  }
  return allowed[0] ?? 'PERSON';
}

function optionLabel(name: string | undefined, fallback: string, defaultOption: boolean) {
  return `${name ?? fallback}${defaultOption ? '（默认）' : ''}`;
}

function validationStatusText(value: string) {
  return ({ NOT_VALIDATED: '未校验', VALID: '通过', INVALID: '未通过' }[value] ?? value);
}

function signModeText(value?: ContractSignMode) {
  if (value === 'PARALLEL') {
    return '并行签署';
  }
  if (value === 'SEQUENTIAL') {
    return '顺序签署';
  }
  return '-';
}

function allowRuntimeSelectionText(value: boolean) {
  return value ? '允许' : '不允许';
}

function booleanRequiredText(value: boolean) {
  return value ? '是' : '否';
}

function signerSourceText(value: ContractSignerDefinition['source']) {
  return value === 'OUR_SIDE' ? '我方' : '业务相对方';
}

function signerTypesText(values: ContractSignerType[]) {
  return values.map(signerTypeText).join(' / ');
}

function signerTypeText(value: ContractSignerType) {
  switch (value) {
    case 'PERSON':
      return '个人';
    case 'ORGANIZATION':
      return '机构';
    case 'LEGAL_REPRESENTATIVE':
      return '法定代表人';
    default:
      return value;
  }
}


function signFieldActionsText(field: ContractSignFieldDefinition) {
  return Object.entries(field.actionsBySignerType)
    .map(([type, action]) => `${signerTypeText(type as ContractSignerType)}：${signActionText(action)}`)
    .join(' / ') || '-';
}

function signActionText(value: string) {
  return ({
    PERSON_SIGNATURE: '个人签名',
    ORG_SEAL: '机构盖章',
    LEGAL_REP_SIGNATURE: '法定代表人签名'
  }[value] ?? value);
}

function signFieldPositionText(field: ContractSignFieldDefinition) {
  if (field.positionType === 'KEYWORD') {
    const occurrence = field.keywordOccurrence ? `，第 ${field.keywordOccurrence} 处` : '';
    const offsetX = field.keywordOffsetX ?? '0';
    const offsetY = field.keywordOffsetY ?? '0';
    return `关键字：${field.keyword ?? '-'}${occurrence}，偏移 ${offsetX}, ${offsetY}`;
  }
  return `第 ${field.pageNo ?? '-'} 页，${field.x ?? '-'}, ${field.y ?? '-'}`;
}

function isContractInstanceTerminal(status?: ContractInstanceStatus) {
  return status ? ['SIGNED', 'FAILED', 'SIGN_REJECTED', 'SIGN_EXPIRED', 'CANCELLED'].includes(status) : false;
}

function shouldStopDebugSigningPolling(instance?: ContractInstance) {
  return Boolean(instance && (isContractInstanceTerminal(instance.status)
    || isFailedSigningAttempt(instance.latestSigningAttempt?.status)));
}

function pretty(value: unknown) { return JSON.stringify(value, null, 2); }
function workbenchPreviewState(status: ReturnType<typeof useContractTemplatePreview>['state']['status']) {
  if (status === 'submitting' || status === 'polling') {
    return 'loading';
  }
  if (status === 'failed' || status === 'expired') {
    return status;
  }
  return 'idle';
}
const stalePreviewText = '模板内容已变化，请重新生成 PDF 预览后再保存/发布';
const autoPreviewFailedText = 'PDF 预览自动刷新失败，请检查模板配置后重试';
function uncertainVersionResponse(reason: unknown) {
  return reason instanceof ApiError && (reason.kind === 'network' || reason.kind === 'server' || reason.status === 408);
}

function errorText(reason: unknown, fallback: string) {
  if (reason instanceof ApiError && reason.code === 'CONTRACT_TEMPLATE_PREVIEW_STALE') {
    return stalePreviewText;
  }
  if (reason instanceof ApiError && reason.code === 'CONTRACT_TEMPLATE_PREVIEW_EXPIRED') {
    return 'PDF 预览已过期，请重新生成后再保存/发布';
  }
  if (reason instanceof ApiError && reason.code === 'CONTRACT_TEMPLATE_SCHEMA_INVALID') {
    return '合同模板结构配置不完整，请检查业务变量、签署角色、签署区和样例数据';
  }
  if (reason instanceof ApiError) {
    return previewErrorCodeMessage(reason.code) ?? reason.message;
  }
  return reason instanceof Error ? reason.message : fallback;
}
