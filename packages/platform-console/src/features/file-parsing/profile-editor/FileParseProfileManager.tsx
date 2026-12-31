import { CopyableText } from '../../../shared/design/CopyableText';
import { FilterPanel } from '../../../shared/design/FilterPanel';
import { DetailDrawer as Drawer } from '../../../shared/design/DetailDrawer';
import { useAuth } from '../../auth/AuthProvider';
import { useEditorInteraction } from '../../../shared/hooks/useEditorInteraction';
import { captureOverlayOpener } from '../../../shared/hooks/useOverlayFocusRestore';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { usePageFeedback } from '../../../shared/design/usePageFeedback';
import { restoreOverlayFocus } from '../../../shared/utils/overlayFocus';

import { checkProfileTransition, matchesInitialProfile, type ProfileTransition } from './profileTransition';
import { FileParseProfileActions } from './FileParseProfileActions';
import { FileParseProfileNavigation, profileEditorPages, profileEditorPageTitles, type FileParseProfileEditorPage } from './FileParseProfileNavigation';
import './fileParseProfileEditor.css';
import { ManagementWorkspace, WorkspaceSectionMenu } from '../../../shared/design/ManagementWorkspace';
import { useMediaQuery } from '../../../shared/hooks/useMediaQuery';
import { useResponsiveListFocus } from '../../../shared/hooks/useResponsiveListFocus';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../../shared/hooks/useDraftNavigationGuard';

import { MetadataVersionsAction } from '../../metadata-change/MetadataVersionsAction';
import {
  EyeOutlined,
  PlusOutlined,
  ReloadOutlined,
  SaveOutlined,
} from '@ant-design/icons';
import { Alert, Button, Card, Descriptions, Form, Input, List, Modal, Popover, Select, Space, Tag, Tooltip, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';

import type {
  CreateFileParseProfilePayload,
  FileParseCapabilityCatalog,
  FileParseProfileDetail,
  FileParseProfileStatus,
  FileParseProfileSummary,
  FileParseProfileValidationResult,
  FileParseProfileVersion,
  SaveFileParseProfileDraftPayload
} from '../../../entities/file-parsing/types';
import { fileParseProfileStatuses } from '../../../entities/file-parsing/types';
import { PermissionGate } from '../../permissions/PermissionGate';
import { usePermissionRequirement } from '../../permissions/usePermission';
import { ApiError } from '../../../shared/api/httpClient';
import { isMutationRejected } from '../../../shared/api/mutationOutcome';
import {
  createFileParseProfile,
  canonicalProfileDefinition,
  createFileParseProfileDraft,
  disableFileParseProfile,
  enableFileParseProfile,
  getFileParseCapabilityCatalog,
  getFileParseProfile,
  listFileParseProfiles,
  publishFileParseProfileDraft,
  saveFileParseProfileDraft,
  validateFileParseProfileDraft
} from '../../../shared/api/fileParsingApi';
import { DataTableShell } from '../../../shared/ui/DataTableShell/DataTableShell';
import { StatusTag } from '../../../shared/ui/StatusTag/StatusTag';
import { buildGoldenProfileEntryHref } from '../golden/goldenProfileEntry';
import {
  FileParseProfileDefinitionEditor,
  type FileParseProfileDefinitionEditorHandle
} from './FileParseProfileDefinitionEditor';
import {
  businessHandlerSelectOptions,
  createDefaultDefinitionFormValue,
  definitionFormValueFromVersion,
  type FileParseProfileDefinitionFormValue
} from './fileParseProfileEditorOptions';

type CreateProfileFormValues = {
  profileCode: string;
  displayName: string;
  businessHandlerCode: string;
};

const transitionLabels = {
  'create-draft': { action: '创建草稿', verified: '已核对到新草稿' },
  'publish-draft': { action: '发布', verified: '已核对到发布版本' },
  enable: { action: '启用', verified: '已核对到配置启用' },
  disable: { action: '停用', verified: '已核对到配置停用' }
} as const;

type TransitionRecovery = { action: ProfileTransition; state: 'unconfirmed' | 'verified' | 'conflict' };

type DraftRecovery =
  | { state: 'unconfirmed'; payload: SaveFileParseProfileDraftPayload }
  | { state: 'verified' }
  | { state: 'conflict'; message?: string };

type ProfileFilters = {
  keyword?: string;
  status?: FileParseProfileStatus;
};

type ListPosition = {
  row?: { profileId: string; action: 'view' | 'edit' };
  scrollY: number;
  sessionVersion: ReturnType<typeof useAuth>['sessionVersion'];
};

type ProfileRouteState = {
  profileCode?: string;
  section?: { page: FileParseProfileEditorPage; sessionVersion: ListPosition['sessionVersion'] };
  returnTo?: string;
  returnState?: ProfileRouteState;
  listPosition?: ListPosition;
};

const profilesPath = '/platform/file-parsing/profiles';
const profileIdPattern = /^[1-9]\d*$/;

export function FileParseProfileManager({ mode = 'list', profileId }: { mode?: 'list' | 'detail' | 'editor'; profileId?: string }) {
  const auth = useAuth();
  const owner = JSON.stringify([auth.sessionVersion, auth.me?.app, auth.me?.tenant, auth.me?.principal, [...auth.permissionsSet].sort(), [...auth.rolesSet].sort()]);
  return <FileParsingProfilesContent key={`${owner}:${mode}:${profileId ?? ''}`} mode={mode} profileId={profileId} />;
}

function FileParsingProfilesContent({ mode, profileId }: { mode: 'list' | 'detail' | 'editor'; profileId?: string }) {
  const { sessionVersion } = useAuth();
  const handleCreateLock = useSubmissionLock();
  const requests = useRequestEpoch();
  const { message, feedbackError } = usePageFeedback();
  const [filterForm] = Form.useForm<ProfileFilters>();
  const [createForm] = Form.useForm<CreateProfileFormValues>();
  const navigate = useNavigate();
  const location = useLocation();
  const mobile = useMediaQuery('(max-width: 767px)');
  const listFocus = useResponsiveListFocus(mobile);
  const [versionSearch, setVersionSearch] = useState<string | null>(null);
  const routeState = location.state as ProfileRouteState | null;
  const [workspaceError, setWorkspaceError] = useState<string>();
  const [workspaceLoading, setWorkspaceLoading] = useState(mode !== 'list');
  const [selectedVersionId, setSelectedVersionId] = useState<string>();
  const initialFilters = profileFiltersFromSearch(location.search);
  const [detailDirty, setDetailDirty] = useState(false);
  const [recovery, setRecovery] = useState<DraftRecovery>();
  const [transition, setTransition] = useState<TransitionRecovery>();
  const blocked = transition?.state === 'unconfirmed' || transition?.state === 'conflict';
  const verifying = recovery?.state === 'unconfirmed';
  const stale = recovery?.state === 'conflict';
  const needsReview = verifying || stale;
  const [detailPage, setDetailPage] = useState<FileParseProfileEditorPage>(() => (
    routeState?.section?.sessionVersion === sessionVersion
      ? profileEditorPages.find(page => page === routeState.section?.page) ?? 'input'
      : 'input'
  ));
  const [createPage, setCreatePage] = useState<FileParseProfileEditorPage>('input');
  const [historyOpen, setHistoryOpen] = useState(false);
  const createEditorRef = useRef<FileParseProfileDefinitionEditorHandle>(null);
  const draftAction = useRef<HTMLButtonElement>(null);
  const createAction = useRef<HTMLButtonElement>(null);
  const verifyAction = useRef<HTMLButtonElement>(null);
  const returnToAction = useRef<ReturnType<typeof captureOverlayOpener>>();
  const detailEditorRef = useRef<FileParseProfileDefinitionEditorHandle>(null);
  const [profiles, setProfiles] = useState<FileParseProfileSummary[]>([]);
  const [profileFilters, setProfileFilters] = useState<ProfileFilters>(initialFilters);
  const [loading, setLoading] = useState(mode === 'list');
  const [listError, setListError] = useState<string>();
  const listRef = useRef<HTMLDivElement>(null);
  const openedListPosition = useRef<ListPosition>();
  const restoredListPosition = useRef<ListPosition>();
  const [detail, setDetail] = useState<FileParseProfileDetail | null>(null);
  const [detailOpen, setDetailOpen] = useState(mode !== 'list');
  const [editingInDrawer, setEditingInDrawer] = useState(false);
  const [createOpen, setCreateOpen] = useState(false);
  const [createConfigured, setCreateConfigured] = useState(false);
  const createdProfile = useRef<FileParseProfileDetail>();
  const createButton = useRef<HTMLButtonElement>(null);
  const [unconfirmedCreation, setUnconfirmedCreation] = useState<CreateFileParseProfilePayload>();
  const createSections = useRef<HTMLDivElement>(null);
  const [createDirty, setCreateDirty] = useState(false);
  const [editor, setEditor] = useState<FileParseProfileDefinitionFormValue>(createDefaultDefinitionFormValue);
  const [editorKey, setEditorKey] = useState('default');
  const editorEpoch = useRef(0);
  const [createEditor, setCreateEditor] = useState<FileParseProfileDefinitionFormValue>(
    createDefaultDefinitionFormValue
  );
  const [createEditorKey, setCreateEditorKey] = useState(0);
  const [validation, setValidation] = useState<FileParseProfileValidationResult>();
  const [actionKey, setActionKey] = useState<string>();
  const [catalog, setCatalog] = useState<FileParseCapabilityCatalog>();
  const [catalogError, setCatalogError] = useState<string>();
  const [catalogLoading, setCatalogLoading] = useState(false);
  const catalogPending = useRef<Promise<void>>();
  const initializeCreateCatalog = useRef(false);
  const canRead = usePermissionRequirement({ permissions: ['file-parsing:profile:read'] });
  const canWrite = usePermissionRequirement({ permissions: ['file-parsing:profile:write'] });
  const canPublish = usePermissionRequirement({ permissions: ['file-parsing:profile:publish'] });
  const canDisable = usePermissionRequirement({ permissions: ['file-parsing:profile:disable'] });
  const detailInteraction = useEditorInteraction({ open: detailOpen, identity: detail?.profileCode, onClose: closeDetail });
  const modalEditor1 = useEditorInteraction({ open: createOpen, busy: actionKey === 'create', onClose: () => setCreateOpen(false) });
  useEffect(() => {
    if (detailInteraction.pending || !returnToAction.current) return;
    const restore = returnToAction.current;
    returnToAction.current = undefined;
    restore();
  }, [detail, detailInteraction.pending]);

  useEffect(() => {
    if (createOpen && unconfirmedCreation && !modalEditor1.pending) {
      restoreOverlayFocus(() => createButton.current);
    }
  }, [createOpen, unconfirmedCreation, modalEditor1.pending]);

  const navigationPending = detailInteraction.pending || modalEditor1.pending;
  const navigationDirty = detailDirty || (createOpen && createDirty);
  function markCreateDirty() { setCreateDirty(true); modalEditor1.setError(undefined); modalEditor1.markDirty(); }
  const canGolden = usePermissionRequirement({ permissions: ['file-parsing:debug-run:execute'] });
  function markDetailDirty() {
    editorEpoch.current += 1;
    if (recovery?.state === 'verified') setRecovery(undefined);
    if (transition?.state === 'verified') setTransition(undefined);
    setValidation(undefined);
    detailInteraction.setError(undefined);
    setDetailDirty(true);
    detailInteraction.markDirty();
  }
  const watchedBusinessHandler = Form.useWatch('businessHandlerCode', createForm);
  const businessHandlerOptions = useMemo(
    () => businessHandlerSelectOptions(catalog, watchedBusinessHandler),
    [catalog, watchedBusinessHandler]
  );

  const loadProfiles = useCallback(async () => {
    const isCurrent = requests.begin('loadProfiles');
    setLoading(true);
    setListError(undefined);
    try {
      const response = await listFileParseProfiles();
      if (!isCurrent()) return;
      setProfiles(response);
    } catch (error) {
      if (!isCurrent()) return;
      setProfiles([]);
      setListError(resolveErrorMessage(error, '文件解析配置加载失败'));
    } finally {
      if (isCurrent()) {
      setLoading(false);

      }
    }
  }, [requests, ]);

  const loadCatalog = useCallback(() => {
    if (catalogPending.current) return catalogPending.current;
    const isCurrent = requests.begin('loadCatalog');
    setCatalogError(undefined);
    setCatalogLoading(true);
    const task = (async () => {
      try {
        const response = await getFileParseCapabilityCatalog();
        if (!isCurrent()) return;
        setCatalog(response);
        if (initializeCreateCatalog.current) {
          initializeCreateCatalog.current = false;
          setCreateEditor(createDefaultDefinitionFormValue(response));
          setCreateEditorKey(current => current + 1);
        }
      } catch (error) {
        if (isCurrent()) setCatalogError(resolveErrorMessage(error, '解析能力目录加载失败'));
      } finally {
        catalogPending.current = undefined;
        if (isCurrent()) setCatalogLoading(false);
      }
    })();
    catalogPending.current = task;
    return task;
  }, [requests, ]);

  useEffect(() => {
    if (mode === 'list' && canRead) void loadProfiles();
  }, [loadProfiles, mode, canRead]);

  useEffect(() => {
    if (mode === 'list' || !canRead) return;
    void loadWorkspace();
  // Ownership and resource identity remount the feature; search-only version changes retain dirty protection.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [mode, profileId, canRead]);

  useEffect(() => {
    if (canRead && (createOpen || (detailOpen && (mode !== 'list' || editingInDrawer))) && !catalog) void loadCatalog();
  }, [createOpen, detailOpen, editingInDrawer, catalog, loadCatalog, mode, canRead]);

  const filteredProfiles = useMemo(() => {
    const keyword = profileFilters.keyword?.trim().toLowerCase();
    return profiles.filter((profile) => {
      const matchedKeyword = !keyword
        || profile.profileCode.toLowerCase().includes(keyword)
        || profile.displayName.toLowerCase().includes(keyword)
        || profile.businessHandlerCode.toLowerCase().includes(keyword);
      const matchedStatus = !profileFilters.status || profile.status === profileFilters.status;
      return matchedKeyword && matchedStatus;
    });
  }, [profileFilters.keyword, profileFilters.status, profiles]);

  function handleFilter(values: ProfileFilters) {
    const next = { keyword: values.keyword?.trim() || undefined, status: values.status };
    setProfileFilters(next);
    const search = new URLSearchParams(location.search);
    if (next.keyword) search.set('keyword', next.keyword); else search.delete('keyword');
    if (next.status) search.set('status', next.status); else search.delete('status');
    navigate({ pathname: location.pathname, search: search.toString() }, { replace: true });
  }

  function resetFilter() {
    filterForm.setFieldsValue({ keyword: undefined, status: undefined });
    handleFilter({});
  }

  function applyEditorFromVersion(version?: FileParseProfileVersion) {
    setTransition(undefined);
    setRecovery(undefined);
    setValidation(undefined);
    const next = definitionFormValueFromVersion(version);
    setEditor(next);
    setSelectedVersionId(version?.profileVersionId);
    detailInteraction.markClean(); setDetailDirty(false);
    setEditorKey(`${version?.profileVersionId ?? 'empty'}:${version?.rowVersionNo ?? '0'}:${++editorEpoch.current}`);
  }

  async function loadWorkspace() {
    const isCurrent = requests.begin('openDetail');
    setWorkspaceLoading(true); setWorkspaceError(undefined);
    try {
      if (!profileId || !profileIdPattern.test(profileId)) throw new Error('配置不存在或当前无权访问');
      let code = typeof routeState?.profileCode === 'string' ? routeState.profileCode : undefined;
      if (!code) {
        const authorized = await listFileParseProfiles();
        if (!isCurrent()) return;
        code = authorized.find(item => item.profileId === profileId)?.profileCode;
      }
      if (!code) throw new Error('配置不存在或当前无权访问');
      const loaded = await getFileParseProfile(code);
      if (!isCurrent()) return;
      if (loaded.profileId !== profileId) throw new Error('配置不存在或当前无权访问');
      const requestedVersion = new URLSearchParams(location.search).get('versionId');
      const version = requestedVersion ? loaded.versions.find(item => item.profileVersionId === requestedVersion) : loaded.draftVersion ?? loaded.currentVersion;
      if (requestedVersion && !version) throw new Error('指定配置版本不存在或当前无权访问');
      setDetail(loaded); applyEditorFromVersion(version); setDetailOpen(true);
    } catch (error) {
      if (isCurrent()) { setDetail(null); setWorkspaceError(resolveErrorMessage(error, '配置详情加载失败')); }
    } finally { if (isCurrent()) setWorkspaceLoading(false); }
  }

  const requestedReturn = typeof routeState?.returnTo === 'string' ? routeState.returnTo : '';
  const sourcePath = requestedReturn.split(/[?#]/)[0]?.replace(/\/$/, '');
  const returningToDetail = mode === 'editor' && sourcePath === `${profilesPath}/${profileId}`;
  const returnTo = sourcePath === profilesPath || returningToDetail ? requestedReturn : profilesPath;
  const navigation = useDraftNavigationGuard(navigationDirty || navigationPending, () => {
    navigate(returnTo, { state: returnTo === requestedReturn ? routeState?.returnState : undefined });
  }, { pending: navigationPending });

  function captureListPosition(row?: ListPosition['row']): ListPosition {
    return { row, scrollY: window.scrollY, sessionVersion };
  }

  function navigateToWorkspace(profile: FileParseProfileSummary, nextMode: 'detail' | 'editor', versionId?: string, listPosition?: ListPosition) {
    if (detailInteraction.pending || (nextMode === 'editor' && !canWrite)) return;
    const version = versionId ? `?versionId=${encodeURIComponent(versionId)}` : '';
    const section = mode === 'detail' ? { page: detailPage, sessionVersion } : undefined;
    let returnSearch = location.search;
    if (mode === 'detail' && versionId) {
      const params = new URLSearchParams(returnSearch);
      params.set('versionId', versionId);
      returnSearch = `?${params}`;
    }
    const state: ProfileRouteState = {
      profileCode: profile.profileCode,
      section,
      returnTo: location.pathname + returnSearch + location.hash,
      returnState: mode === 'list' ? { listPosition } : { ...routeState, section }
    };
    navigate(`${profilesPath}/${encodeURIComponent(profile.profileId)}${nextMode === 'editor' ? '/editor' : ''}${version}`, { state });
  }

  function openWorkspace(nextMode: 'detail' | 'editor') {
    if (detail) navigateToWorkspace(detail, nextMode, selectedVersionId, openedListPosition.current);
  }
  function selectVersion(versionId?: string) {
    if (!detail) return;
    void detailInteraction.discard(() => {
      const next = versionId ? detail.versions.find(item => item.profileVersionId === versionId) : detail.draftVersion ?? detail.currentVersion;
      if (!next) return;
      applyEditorFromVersion(next); setValidation(undefined);
      if (mode !== 'list') {
        const query = new URLSearchParams(location.search);
        if (versionId) query.set('versionId', versionId); else query.delete('versionId');
        setVersionSearch(query.toString());
      }
    });
  }

  useEffect(() => {
    if (versionSearch === null || detailDirty || detailInteraction.pending) return;
    navigate({ pathname: location.pathname, search: versionSearch }, { replace: true, state: location.state });
    setVersionSearch(null);
  }, [detailDirty, detailInteraction.pending, location.pathname, location.state, navigate, versionSearch]);

  useEffect(() => {
    if (mode === 'list' || !detail || versionSearch !== null) return;
    const requested = new URLSearchParams(location.search).get('versionId');
    const version = requested ? detail.versions.find(item => item.profileVersionId === requested) : detail.draftVersion ?? detail.currentVersion;
    if (!version) { setWorkspaceError('指定配置版本不存在或当前无权访问'); setDetail(null); return; }
    if (version.profileVersionId !== selectedVersionId) applyEditorFromVersion(version);
  // Route navigation owns this change; draft/save responses must not reset an intentional selection.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [location.search]);

  const listPosition = routeState?.listPosition;
  useEffect(() => {
    if (mode !== 'list' || !canRead || loading || listError || !listPosition || restoredListPosition.current === listPosition) return;
    const { row, scrollY } = listPosition;
    if (listPosition.sessionVersion !== sessionVersion || !Number.isFinite(scrollY) || scrollY < 0) return;
    const restore = requestAnimationFrame(() => {
      restoredListPosition.current = listPosition;
      // A slow list may finish after the user has moved on to a filter or the tenant switcher.
      const active = document.activeElement;
      if (active && active !== document.body && active !== listRef.current?.closest('main')) return;
      window.scrollTo(0, scrollY);
      if (row && typeof row.profileId === 'string' && profileIdPattern.test(row.profileId) && (row.action === 'view' || row.action === 'edit')) {
        restoreOverlayFocus(() => listRef.current?.querySelector<HTMLElement>(
          `[data-profile-list-id="${row.profileId}"][data-profile-list-action="${row.action}"]`
        ));
      }
    });
    return () => cancelAnimationFrame(restore);
  }, [canRead, listError, listPosition, loading, mode, sessionVersion]);

  async function openDetail(profile: FileParseProfileSummary, action: 'view' | 'edit' = 'view') {
    if (action === 'edit' && !canWrite) return;
    const { profileCode } = profile;
    const position = captureListPosition({ profileId: profile.profileId, action });
    const isCurrent = requests.begin('openDetail');
    setActionKey(`detail:${action}:${profileCode}`);
    setValidation(undefined);
    setDetailPage('input'); setHistoryOpen(false);
    try {
      const loaded = await getFileParseProfile(profileCode);
      if (!isCurrent()) return;
      if (loaded.profileId !== profile.profileId) throw new Error('配置不存在或当前无权访问');
      openedListPosition.current = position;
      setDetail(loaded);
      applyEditorFromVersion(loaded.draftVersion ?? loaded.currentVersion);
      setEditingInDrawer(action === 'edit');
      setDetailOpen(true);
    } catch (error) {
      if (!isCurrent()) return;
      message.error(resolveErrorMessage(error, '配置详情加载失败'));
    } finally {
      if (isCurrent()) {
      setActionKey(undefined);

      }
    }
  }

  function closeDetail() {
    requests.invalidate('openDetail');
    setDetailOpen(false);
    setDetailDirty(false);
  }

  function clearClosedDetail(open: boolean) {
    if (open || detailOpen) return;
    setDetail(null);
    setRecovery(undefined);
    setTransition(undefined);
    setValidation(undefined);
  }

  function switchCreateStep(configure: boolean) {
    setCreateConfigured(configure);
    // The previous step's button leaves the DOM. Keep keyboard navigation and Esc inside the modal.
    requestAnimationFrame(() => {
      if (!createSections.current) return;
      if (configure) createSections.current.querySelector<HTMLElement>('[role="tab"][aria-selected="true"]')?.focus();
      else createForm.getFieldInstance('profileCode')?.focus();
    });
  }

  function openCreate() {
    openedListPosition.current = captureListPosition();
    createForm.resetFields();
    createdProfile.current = undefined;
    setUnconfirmedCreation(undefined);
    setCreateConfigured(false);
    setCreateDirty(false);
    initializeCreateCatalog.current = !catalog;
    setCreateEditor(createDefaultDefinitionFormValue(catalog));
    setCreateEditorKey((current) => current + 1);
    setCreatePage('input');
    setCreateOpen(true);
  }

  async function createOrVerify(payload: CreateFileParseProfilePayload, current: () => boolean) {
    if (!unconfirmedCreation) {
      try {
        const created = await createFileParseProfile(payload);
        if (created.profileCode === payload.profileCode && created.draftVersion) return { created, recovered: false };
      } catch (error) {
        if (!(error instanceof ApiError) || isMutationRejected(error)) throw error;
      }
    }
    if (!current()) return;
    let loaded: FileParseProfileDetail;
    try {
      loaded = await getFileParseProfile(payload.profileCode);
    } catch (error) {
      if (!current()) return;
      if (error instanceof ApiError && error.status === 404) {
        setUnconfirmedCreation(undefined);
        throw new Error('未查到新配置，输入已保留，请核对后重试。');
      }
      setUnconfirmedCreation(payload);
      return;
    }
    if (!current()) return;
    setUnconfirmedCreation(undefined);
    if (!matchesInitialProfile(loaded, payload)) {
      throw new Error('同编码配置与本次输入不一致，请返回基础信息核对编码。');
    }
    return { created: loaded, recovered: true };
  }

  async function handleCreate(values: CreateProfileFormValues) {
    return handleCreateLock.run(async () => {
      const isCurrent = requests.begin('create');
      setActionKey('create');
      try {
        let payload = unconfirmedCreation;
        if (!payload) {
          if (catalog && !catalog.businessHandlers.some(item => item.handlerCode === values.businessHandlerCode.trim())) {
            throw new Error(`业务处理器未注册：${values.businessHandlerCode.trim()}`);
          }
          const definition = await createEditorRef.current?.validate();
          if (!isCurrent()) return;
          if (!definition) throw new Error('配置表单未就绪');
          payload = {
            profileCode: values.profileCode.trim(),
            displayName: values.displayName.trim(),
            businessHandlerCode: values.businessHandlerCode.trim(),
            ...definition
          };
        }
        const result = await createOrVerify(payload, isCurrent);
        if (!isCurrent() || !result) return;
        message.success(result.recovered ? '已核对到与输入一致的首版草稿' : '配置已创建为草稿');
        createdProfile.current = result.created;
        setCreateOpen(false);
      } catch (error) {
        if (isCurrent()) modalEditor1.setError(resolveErrorMessage(error, '配置创建失败'));
      } finally {
        if (isCurrent()) setActionKey(undefined);
      }
    });
  }

  async function handleCreateDraft() {
    if (!detail || detail.draftVersion || !detail.currentVersion || blocked) return;
    await runTransition('create-draft', () => createFileParseProfileDraft(detail.profileCode));
  }

  async function runTransition(action: ProfileTransition, write?: () => Promise<FileParseProfileDetail>) {
    if (!detail) return;
    const original = detail;
    await runDetailAction(action, async (isCurrent) => {
      let updated: FileParseProfileDetail | undefined;
      if (write) {
        setTransition(undefined);
        try {
          updated = await write();
        } catch (error) {
          if (!isCurrent()) return;
          if (!(error instanceof ApiError) || isMutationRejected(error)) throw error;
        }
      }
      if (!isCurrent()) return;
      const confirming = !updated;
      if (!updated) {
        try {
          updated = await getFileParseProfile(original.profileCode);
        } catch {
          if (isCurrent()) setTransition({ action, state: 'unconfirmed' });
          return;
        }
        if (!isCurrent()) return;
        const state = checkProfileTransition(action, original, updated);
        if (state === 'unchanged') {
          setTransition(undefined);
          detailInteraction.setError('配置仍为原状态，请核对后再提交。');
          return;
        }
        if (state === 'conflict') {
          setTransition({ action, state });
          return;
        }
      }
      if (updated.profileId !== original.profileId || updated.profileCode !== original.profileCode) {
        setTransition({ action, state: 'conflict' });
        return;
      }
      setDetail(updated);
      if (action === 'create-draft') {
        applyEditorFromVersion(updated.draftVersion);
        if (mode !== 'list') {
          const query = new URLSearchParams(location.search);
          query.delete('versionId');
          setVersionSearch(query.toString());
        }
      } else if (action === 'publish-draft') {
        applyEditorFromVersion(updated.currentVersion);
      }
      // Changing status must not reset an unsaved draft in the same editor.
      if (confirming) setTransition({ action, state: 'verified' });
      else message.success({
        'create-draft': '已创建新草稿', 'publish-draft': '草稿已发布', enable: '配置已启用', disable: '配置已停用'
      }[action]);
      if (mode === 'list') await loadProfiles();
    });
  }

  async function verifyDraftSave(
    current: FileParseProfileDetail, draftVersion: FileParseProfileVersion,
    payload: SaveFileParseProfileDraftPayload, isCurrent: () => boolean
  ) {
    let loaded: FileParseProfileDetail;
    try {
      loaded = await getFileParseProfile(current.profileCode);
    } catch {
      if (isCurrent()) setRecovery({ state: 'unconfirmed', payload });
      return;
    }
    if (!isCurrent()) return;
    const saved = loaded.draftVersion;
    if (loaded.profileId === current.profileId && loaded.profileCode === current.profileCode
      && saved && sameDraft(current, draftVersion, saved)) {
      if (saved.rowVersionNo === payload.expectedVersionNo && saved.contentHash === draftVersion.contentHash) {
        setRecovery(undefined);
        detailInteraction.setError('草稿仍为原修订，输入已保留，请核对后再提交。');
        return;
      }
      if (matchesDraftSave(saved, payload)) {
        setDetail(loaded);
        applyEditorFromVersion(saved);
        setRecovery({ state: 'verified' });
        return;
      }
    }
    setRecovery({ state: 'conflict' });
  }

  async function handleSaveDraft() {
    const currentDetail = detail;
    const draftVersion = currentDetail?.draftVersion;
    if (!currentDetail || !draftVersion || stale) {
      return;
    }
    await runDetailAction('save-draft', async (isCurrent) => {
      if (recovery?.state === 'unconfirmed') {
        await verifyDraftSave(currentDetail, draftVersion, recovery.payload, isCurrent);
        return;
      }
      setRecovery(undefined);
      const definition = await detailEditorRef.current?.validate();
      if (!isCurrent()) return;
      if (!definition) {
        throw new Error('配置表单未就绪');
      }
      const payload: SaveFileParseProfileDraftPayload = {
        businessHandlerCode: currentDetail.businessHandlerCode,
        ...definition,
        expectedVersionNo: draftVersion.rowVersionNo
      };
      let saved: FileParseProfileVersion;
      try {
        saved = await saveFileParseProfileDraft(currentDetail.profileCode, payload);
      } catch (error) {
        if (!isCurrent()) return;
        if (error instanceof ApiError && error.status === 409) {
          setRecovery({ state: 'conflict' });
          return;
        }
        if (!(error instanceof ApiError) || isMutationRejected(error)) throw error;
        markDetailDirty();
        await verifyDraftSave(currentDetail, draftVersion, payload, isCurrent);
        return;
      }
      if (!isCurrent()) return;
      if (!sameDraft(currentDetail, draftVersion, saved)) {
        setRecovery({ state: 'conflict', message: '保存回执与当前草稿不一致，输入已保留，请刷新配置后核对。' });
        return;
      }
      // The write returns the persisted version. A second read could fail or replace it with another revision.
      setDetail(current => updateDraftVersion(current, saved));
      applyEditorFromVersion(saved);
      message.success('草稿已保存');
    });
  }

  async function handleValidateDraft() {
    if (!detail?.draftVersion || detailDirty || needsReview) return;
    const draftVersion = detail.draftVersion;
    const revision = editorEpoch.current;
    setValidation(undefined);
    await runDetailAction('validate-draft', async (isCurrent) => {
      const result = await validateFileParseProfileDraft(detail.profileCode);
      if (!isCurrent() || revision !== editorEpoch.current) return;
      // The validation endpoint checks the server draft by code. Verify which revision it could have validated.
      const saved = (await getFileParseProfile(detail.profileCode)).draftVersion;
      if (!isCurrent() || revision !== editorEpoch.current) return;
      if (!saved || saved.profileVersionId !== draftVersion.profileVersionId
        || saved.rowVersionNo !== draftVersion.rowVersionNo || saved.contentHash !== draftVersion.contentHash) {
        setValidation({ valid: false, errors: ['草稿版本已变化，请刷新配置后重新校验。'] });
        return;
      }
      setValidation(result);
    });
  }

  async function handlePublishDraft() {
    const currentDetail = detail;
    const draftVersion = currentDetail?.draftVersion;
    if (!currentDetail || !draftVersion || detailDirty || needsReview || validation?.valid === false) {
      return;
    }
    if (blocked) return;
    await runTransition('publish-draft', () =>
      publishFileParseProfileDraft(currentDetail.profileCode, draftVersion.rowVersionNo));
  }

  async function handleEnableDisable(nextEnabled: boolean) {
    if (!detail || blocked || (nextEnabled && !detail.currentVersionId)) return;
    await runTransition(nextEnabled ? 'enable' : 'disable', () => nextEnabled
      ? enableFileParseProfile(detail.profileCode, detail.rowVersionNo)
      : disableFileParseProfile(detail.profileCode, detail.rowVersionNo));
  }

  async function refreshDetail(profileCode: string, isCurrent: () => boolean) {
    const expectedId = mode === 'list' ? detail?.profileId : profileId;
    const loaded = await getFileParseProfile(profileCode);
    if (!isCurrent()) return;
    if (loaded.profileId !== expectedId) throw new Error('配置不存在或当前无权访问');
    setDetail(loaded);
    applyEditorFromVersion(loaded.versions.find(version => version.profileVersionId === selectedVersionId) ?? loaded.draftVersion ?? loaded.currentVersion);
  }

  function requestRefreshDetail() {
    if (!detail) return;
    const profileCode = detail.profileCode;
    void detailInteraction.discard(() => {
      void runDetailAction('refresh-detail', (isCurrent) => refreshDetail(profileCode, isCurrent));
    });
  }

  async function runDetailAction(key: string, action: (isCurrent: () => boolean) => Promise<void>) {
    // Busy buttons may lose focus. Creating a draft replaces the trigger with Save or Edit.
    if (detailInteraction.isLocked()) return;
    const refreshTrigger = key === 'refresh-detail' ? verifyAction.current : undefined;
    returnToAction.current = captureOverlayOpener(refreshTrigger, () => verifyAction.current ??
      (refreshTrigger ? draftAction.current ?? createAction.current :
        key === 'create-draft' ? draftAction.current : key === 'publish-draft' ? createAction.current : undefined));
    setActionKey(key);
    return detailInteraction.submit(async (isCurrent) => {
      try {
        await action(isCurrent);
      } catch (error) {
        if (!isCurrent()) return;
        detailInteraction.setError(error instanceof ApiError && error.status === 409
          ? '配置已被他人更新，请刷新后重试'
          : resolveErrorMessage(error, '配置操作失败'));
      } finally {
        if (isCurrent()) setActionKey(undefined);
      }
    });
  }

  function renderRowActions(profile: FileParseProfileSummary) {
    return <Space size={mobile ? 8 : 0} wrap className="file-parse-profile-row-actions">
      <Button type={mobile ? 'default' : 'link'} size={mobile ? 'middle' : 'small'} aria-label="查看"
        icon={mobile ? undefined : <EyeOutlined aria-hidden />}
        data-profile-list-id={profile.profileId} data-profile-list-action="view"
        loading={actionKey === `detail:view:${profile.profileCode}`} onClick={() => void openDetail(profile)}>
        查看
      </Button>
      {canWrite && <Button type={mobile ? 'default' : 'link'} size={mobile ? 'middle' : 'small'} aria-label="编辑"
        data-profile-list-id={profile.profileId} data-profile-list-action="edit"
        loading={actionKey === `detail:edit:${profile.profileCode}`}
        onClick={() => void openDetail(profile, 'edit')}>
        编辑
      </Button>}
    </Space>;
  }

  const columns: ColumnsType<FileParseProfileSummary> = [
    {
      title: '配置编码',
      dataIndex: 'profileCode',
      width: 166,
      fixed: 'left'
    },
    {
      title: '名称',
      dataIndex: 'displayName',
      width: 166
    },
    {
      title: '业务处理器',
      dataIndex: 'businessHandlerCode',
      width: 180
    },
    {
      title: '当前版本',
      dataIndex: 'currentVersionId',
      width: 210,
      render: (value?: string) => value ? <CopyableText label="当前版本" value={value} /> : '—'
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 96,
      render: (status: FileParseProfileStatus) => (
        <StatusTag tone={profileStatusTone(status)}>{profileStatusLabel(status)}</StatusTag>
      )
    },
    {
      title: '修订号',
      dataIndex: 'rowVersionNo',
      width: 96
    },
    {
      title: '操作',
      key: 'actions',
      fixed: 'right',
      width: 142,
      render: (_, record) => renderRowActions(record)
    }
  ];

  const displayedVersion = detail?.versions.find(version => version.profileVersionId === selectedVersionId) ?? detail?.draftVersion ?? detail?.currentVersion;
  const draft = detail?.draftVersion?.profileVersionId === displayedVersion?.profileVersionId ? detail?.draftVersion : undefined;
  const goldenHref = useMemo(() => {
    if (!detail || !displayedVersion || !['DRAFT','PUBLISHED'].includes(displayedVersion.status)) return undefined;
    try { return buildGoldenProfileEntryHref(detail.profileCode, displayedVersion); } catch { return undefined; }
  }, [detail, displayedVersion]);
  const goldenDisabledReason = !canGolden ? '需要 Golden 运行执行权限。' : detailInteraction.pending ? '当前操作处理中，请稍候。' : needsReview ? '请先核对当前草稿。' : detailDirty ? '请先保存当前草稿，再进入 Golden 验证。' : !goldenHref ? '当前没有可验证的持久版本，请刷新配置。' : undefined;
  const publicationDisabledReason = needsReview || blocked ? '请先核对当前配置，再从版本历史发布。'
    : detailDirty ? '编辑器中有未保存的修改，请先保存草稿再发布。'
      : validation?.valid === false ? '草稿校验未通过，请修正后再发布。' : undefined;
  const canCreateDraft = Boolean(detail && canWrite && !detail.draftVersion && detail.currentVersion);
  const canEditVersion = (mode === 'editor' || editingInDrawer) && Boolean(draft) && canWrite;
  const editorDisabled = !canEditVersion || blocked || verifying || detailInteraction.pending || !catalog;

  function submitCreate() {
    void modalEditor1.submit(async () => {
      let values: CreateProfileFormValues;
      try { values = await createForm.validateFields(); }
      catch (failure) { setCreateConfigured(false); requestAnimationFrame(() => createForm.scrollToField('profileCode', { focus: true })); throw failure; }
      await handleCreate(values);
    }, createForm);
  }


  const saveLabel = verifying ? '核对保存结果' : '保存草稿';
  const saveDraftButton = canEditVersion ? <Button ref={draftAction} type="primary" aria-label={saveLabel} icon={<SaveOutlined />}
    disabled={stale || blocked || Boolean(actionKey && actionKey !== 'save-draft') || !catalog}
    aria-busy={actionKey === 'save-draft'} loading={actionKey === 'save-draft'} onClick={() => void handleSaveDraft()}>{saveLabel}</Button> : undefined;
  const workspaceActions = detail && <FileParseProfileActions create={createAction} busy={detailInteraction.pending || blocked} dirty={detailDirty || needsReview} hasDraft={Boolean(draft)} canWrite={canWrite}
    invalid={validation?.valid === false} canPublish={canPublish} canDisable={canDisable} canCreateDraft={canCreateDraft} active={detail.status === 'ACTIVE'} canEnable={Boolean(detail.currentVersionId)} action={actionKey}
    onRefresh={requestRefreshDetail} onHistory={() => setHistoryOpen(true)} onCreateDraft={handleCreateDraft}
    onValidate={handleValidateDraft} onPublish={handlePublishDraft} onToggle={handleEnableDisable}
    saveAction={saveDraftButton} />;
  const workspaceFooter = detail && <FileParseProfileNavigation page={detailPage} onChange={setDetailPage} busy={detailInteraction.pending}
    left={<Typography.Text type="secondary">{needsReview ? '待核对草稿' : detailDirty ? '存在未保存修改' : canEditVersion ? '保存后校验并发布' : '只读版本内容'}</Typography.Text>}
    actions={workspaceActions} />;
  const editorBody = (
    <section aria-label={detail ? `文件解析配置：${detail.profileCode}` : '文件解析配置工作区'} className="file-parse-profile-workspace">
      {workspaceLoading && <Typography.Paragraph role="status">正在读取配置详情</Typography.Paragraph>}
      {workspaceError && <Alert type="error" showIcon message={workspaceError} action={<Button onClick={() => void loadWorkspace()}>重试详情</Button>} />}
      {detailInteraction.error && <Alert type="error" showIcon message={detailInteraction.error} />}
      {transition?.state === 'unconfirmed' && <Alert type="warning" showIcon
        message="尚未确认操作结果。核对只读取配置，不会重复提交。"
        action={<Button ref={verifyAction} disabled={detailInteraction.pending}
          onClick={() => void runTransition(transition.action)}>核对{transitionLabels[transition.action].action}结果</Button>} />}
      {transition?.state === 'conflict' && <Alert type="warning" showIcon
        message="配置已变化，无法确认本次操作结果。请刷新后核对。"
        action={<Button ref={verifyAction} disabled={detailInteraction.pending} onClick={requestRefreshDetail}>刷新配置</Button>} />}
      {transition?.state === 'verified' && <Alert type="info" showIcon
        message={`未收到操作回执，${transitionLabels[transition.action].verified}。`} />}
      {verifying && <Alert type="warning" showIcon message="暂时无法确认草稿是否已保存，请核对保存结果。核对只读取配置，不会重复写入。" />}
      {recovery?.state === 'verified' && <Alert type="info" showIcon message="未收到保存回执，已核对到与输入一致的草稿。" />}
      {stale && <Alert type="warning" showIcon message={recovery.message ?? '草稿版本已变化，输入已保留，请刷新配置后核对。'}
        action={<Button ref={verifyAction} disabled={detailInteraction.pending} onClick={requestRefreshDetail}>刷新配置</Button>} />}
      {catalogError && <Alert type="error" showIcon message={catalogError} action={<Button loading={catalogLoading} onClick={() => void loadCatalog()}>重试能力目录</Button>} />}
      {catalogLoading && <Typography.Paragraph role="status">正在读取解析能力目录</Typography.Paragraph>}
      {detail && <>
        <div className="file-parse-profile-summary">
          <StatusTag tone={profileStatusTone(detail.status)}>{profileStatusLabel(detail.status)}</StatusTag>
          {!canEditVersion && <Tag>只读</Tag>}
          <Select aria-label="查看配置版本" disabled={detailInteraction.pending || blocked} value={displayedVersion?.profileVersionId}
            className="file-parse-profile-version-choice"
            labelRender={() => displayedVersion ? profileVersionLabel(displayedVersion) : '选择版本'}
            options={detail.versions.map(version => ({ value: version.profileVersionId, label: `${profileVersionLabel(version)} · ${version.profileVersionId}` }))}
            onChange={selectVersion} />
          {displayedVersion?.profileVersionId !== (detail.draftVersion ?? detail.currentVersion)?.profileVersionId && <Button disabled={detailInteraction.pending || blocked} onClick={() => selectVersion()}>查看最新版本</Button>}
          <ProfileVersionInfo detail={detail} displayedVersion={displayedVersion} />
          <Tooltip title={goldenDisabledReason}><span><Button size="small" disabled={Boolean(goldenDisabledReason)} onClick={() => { if (!goldenDisabledReason && goldenHref) navigate(goldenHref); }}>进入 Golden 验证</Button></span></Tooltip>
          {goldenDisabledReason && <Typography.Text type="secondary" className="file-parse-profile-golden-note">{goldenDisabledReason}</Typography.Text>}
        </div>
        {detailDirty && !needsReview && <Alert type="info" showIcon message="草稿已修改，保存后请重新校验。" />}
        {draft && canPublish && !detailDirty && !needsReview && !validation && !detailInteraction.pending && (
          <Typography.Text type="secondary">本次尚未校验，发布时系统会校验已保存的草稿。</Typography.Text>
        )}
        {!detailDirty && !needsReview && validation && <Alert showIcon type={validation.valid ? 'success' : 'warning'}
          message={validation.valid ? '草稿校验通过' : '草稿校验未通过'}
          description={validation.errors.length > 0 ? validation.errors.join('；') : undefined} />}
        <MetadataVersionsAction identity={{ scope: 'APP', resourceType: 'FILE_PARSE_PROFILE', resourceKey: detail.profileCode }}
          publicationDisabledReason={publicationDisabledReason}
          showTrigger={false} open={historyOpen} onOpenChange={setHistoryOpen} onPublished={() => { requestRefreshDetail(); if (mode === 'list') void loadProfiles(); }} />
        <FileParseProfileDefinitionEditor
          authoringContext={draft && !editorDisabled ? { profileCode: detail.profileCode, rowVersionNo: draft.rowVersionNo } : undefined}
          sectionNavigation={mode === 'editor' ? 'content' : 'tabs'}
          page={detailPage} onPageChange={setDetailPage} showNavigation={false}
          key={editorKey} ref={detailEditorRef} value={editor} onEdit={markDetailDirty}
          onChange={(next) => { markDetailDirty(); setEditor(next); }} catalog={catalog} disabled={editorDisabled} />
      </>}
    </section>
  );
  const workspace = <ManagementWorkspace compactHeader title={detail ? `${mode === 'editor' ? '编辑' : '详情'} · ${detail.displayName}` : '文件解析配置'}
    description={detail?.profileCode}
    onBack={() => void navigation.onBack()} backLabel={returningToDetail ? '返回来源页面' : '返回列表'} backDisabled={detailInteraction.pending}
    footer={workspaceFooter}
    navigation={mode === 'editor' && detail ? <WorkspaceSectionMenu
      selectedKeys={[detailPage]}
      items={profileEditorPages.map((key, index) => ({
        key, label: profileEditorPageTitles[index], disabled: detailInteraction.pending
      }))}
      onClick={({ key }) => setDetailPage(key as FileParseProfileEditorPage)}
    /> : undefined}
    actions={mode === 'detail' && canWrite && detail ? <Button ref={draftAction} type="primary" onClick={() => openWorkspace('editor')}>编辑配置</Button> : undefined}>
    {editorBody}
  </ManagementWorkspace>;

  if (!canRead) return <Alert type="warning" showIcon message="无权查看文件解析配置" />;
  return <>{feedbackError}{navigation.hasRouter && <DraftRouteGuard blocked={navigationDirty || navigationPending} pending={navigationPending} />}{mode !== 'list' ? workspace : (
    <Space direction="vertical" size={16} style={{ width: '100%' }}>
      <div className="file-parsing-profiles-heading">
        <div><Typography.Title level={1} className="console-workspace-heading" style={{ marginBottom: 4 }}>
          文件解析配置
        </Typography.Title>
        <Typography.Paragraph type="secondary" style={{ marginBottom: 0 }}>
          维护通用解析 profile：输入约束、阶段路由、输出 Schema、质量、人审和留存策略。
        </Typography.Paragraph>
        </div>
        <Space wrap>
          <Button onClick={() => navigate('/platform/file-parsing/tools')}>工具目录</Button>
          <Button
            icon={<ReloadOutlined aria-hidden />}
            onClick={() => {
              void loadProfiles();
            }}
          >
            刷新
          </Button>
          <PermissionGate permissions={['file-parsing:profile:write']}>
            <Button type="primary" icon={<PlusOutlined aria-hidden />} onClick={openCreate}>
              新建配置
            </Button>
          </PermissionGate>
        </Space>
      </div>


      <FilterPanel applied={{
        关键词: profileFilters.keyword, 状态: profileFilters.status && profileStatusLabel(profileFilters.status)
      }} onClear={resetFilter}><Form
        initialValues={initialFilters} scrollToFirstError={{ focus: true }} form={filterForm}
        layout="inline" className="file-parsing-profiles-filters"
        onFinish={handleFilter}
      >
        <Form.Item name="keyword" label="关键字" className="file-parsing-profiles-keyword">
          <Input allowClear placeholder="profileCode / 名称 / 业务处理器" style={{ width: '100%' }} />
        </Form.Item>
        <Form.Item name="status" label="状态" className="file-parsing-profiles-status">
          <Select notFoundContent="暂无可选项"
            allowClear
            placeholder="全部状态"
            style={{ width: '100%' }}
            options={fileParseProfileStatuses.map((status) => ({
              value: status,
              label: profileStatusLabel(status)
            }))}
          />
        </Form.Item>
        <Form.Item>
          <Space>
            <Button type="primary" htmlType="submit">
              查询
            </Button>
            <Button onClick={resetFilter}>
              重置
            </Button>
          </Space>
        </Form.Item>
      </Form></FilterPanel>

      <div ref={listRef} {...listFocus}>
        {mobile ? <Card size="small" role="region" aria-label="解析配置列表" aria-busy={loading}>
          {listError ? <Alert type="error" showIcon message={listError} action={<Button onClick={() => void loadProfiles()}>重试</Button>} /> :
            <List rowKey="profileId" dataSource={filteredProfiles} loading={{ spinning: loading, tip: '正在加载…' }}
              locale={{ emptyText: '暂无数据' }}
              renderItem={profile => <List.Item data-row-key={profile.profileId}>
                <div className="file-parse-profile-list__record">
                  <div className="file-parse-profile-list__heading">
                    <Typography.Text strong>{profile.displayName}</Typography.Text>
                    <StatusTag tone={profileStatusTone(profile.status)}>{profileStatusLabel(profile.status)}</StatusTag>
                  </div>
                  <dl className="file-parse-profile-list__fields">
                    <dt>配置编码</dt><dd>{profile.profileCode}</dd>
                    <dt>业务处理器</dt><dd>{profile.businessHandlerCode}</dd>
                    <dt>当前版本</dt><dd>{profile.currentVersionId ? <CopyableText label="当前版本" value={profile.currentVersionId} /> : '—'}</dd>
                    <dt>修订号</dt><dd>{profile.rowVersionNo}</dd>
                  </dl>
                  {renderRowActions(profile)}
                </div>
              </List.Item>} />}
        </Card> : <DataTableShell error={listError} onRetry={() => void loadProfiles()} ariaLabel="解析配置列表"
          recordLayout={{ title: 'displayName', status: 'status' }}
          columns={columns} dataSource={filteredProfiles} loading={loading} scrollX={1056} />}
      </div>

      <Drawer title={editingInDrawer ? `编辑解析配置 · ${detail?.displayName ?? ''}` : detail ? `文件解析配置：${detail.profileCode}` : '文件解析配置'}
        open={detailOpen} afterOpenChange={clearClosedDetail} width={editingInDrawer ? 736 : 378} closable={!detailInteraction.pending}
        onClose={() => void detailInteraction.close()} destroyOnHidden
        returnFocusTo={() => {
          const row = openedListPosition.current?.row;
          return row && Array.from(listRef.current?.querySelectorAll<HTMLElement>('[data-profile-list-action]') ?? [])
            .find(element => element.dataset.profileListId === row.profileId && element.dataset.profileListAction === row.action);
        }}
        footer={editingInDrawer ? <Space wrap>
          <Button disabled={detailInteraction.pending} onClick={() => void detailInteraction.close()}>取消</Button>
          <Button disabled={detailInteraction.pending} onClick={() => {
            if (navigation.hasRouter) openWorkspace('editor');
            else void detailInteraction.discard(() => openWorkspace('editor'));
          }}>打开完整编辑</Button>
          {canCreateDraft && <Button ref={createAction} disabled={detailInteraction.pending || blocked} loading={actionKey === 'create-draft'} onClick={() => void handleCreateDraft()}>创建草稿</Button>}
          {saveDraftButton}
        </Space> : <Space wrap><Button onClick={() => void detailInteraction.close()}>返回列表</Button><Button onClick={() => openWorkspace('detail')}>查看完整详情</Button>{canWrite && <Button type="primary" onClick={() => openWorkspace('editor')}>编辑配置</Button>}</Space>}>
        {editingInDrawer ? editorBody : detail && <Space direction="vertical" size={16} style={{ width: '100%' }}>
          <Typography.Title level={3} className="console-section-heading" style={{ margin: 0 }}>{detail.displayName}</Typography.Title>
          <Space wrap><StatusTag tone={profileStatusTone(detail.status)}>{profileStatusLabel(detail.status)}</StatusTag><Tag>{detail.draftVersion ? '草稿' : '已发布'} v{displayedVersion?.versionNo ?? '—'}</Tag></Space>
          <Descriptions size="small" column={1}><Descriptions.Item label="配置编码">{detail.profileCode}</Descriptions.Item><Descriptions.Item label="业务处理器">{detail.businessHandlerCode}</Descriptions.Item><Descriptions.Item label="当前版本 ID">{detail.currentVersionId ?? '—'}</Descriptions.Item><Descriptions.Item label="草稿版本 ID">{detail.draftVersion?.profileVersionId ?? '—'}</Descriptions.Item><Descriptions.Item label="修订号">{detail.rowVersionNo}</Descriptions.Item></Descriptions>
          <Typography.Paragraph type="secondary">在完整详情中查看输入、阶段、输出 Schema、质量、人审、留存及版本历史。</Typography.Paragraph>
        </Space>}
      </Drawer>

      <Modal maskClosable={!modalEditor1.pending} keyboard={!modalEditor1.pending} closable={!modalEditor1.pending}
        title="新建文件解析配置" open={createOpen} width={createConfigured ? 736 : 520}
        style={createConfigured ? { top: 24 } : undefined}
        footer={createConfigured ? <FileParseProfileNavigation page={createPage} onChange={setCreatePage} busy={modalEditor1.pending}
          left={<Button disabled={modalEditor1.pending || Boolean(unconfirmedCreation)} onClick={() => switchCreateStep(false)}>返回基础信息</Button>}
          actions={createPage === 'quality' ? <Button ref={createButton} type="primary"
            disabled={modalEditor1.pending || !catalog} loading={actionKey === 'create'} onClick={submitCreate}>
            {unconfirmedCreation ? '核对创建结果' : '创建草稿'}
          </Button> : undefined} />
          : <Space wrap><Button disabled={modalEditor1.pending} onClick={() => void modalEditor1.close()}>取消</Button>
            <Button type="primary" disabled={modalEditor1.pending || !catalog || !businessHandlerOptions.length}
              onClick={() => void modalEditor1.submit(async isCurrent => {
                await createForm.validateFields();
                if (isCurrent()) switchCreateStep(true);
              }, createForm)}>继续配置</Button></Space>}
        onCancel={() => void modalEditor1.close()} destroyOnHidden
        afterOpenChange={open => {
          if (open || !createdProfile.current) return;
          const created = createdProfile.current;
          createdProfile.current = undefined;
          navigateToWorkspace(created, 'editor', created.draftVersion?.profileVersionId, openedListPosition.current);
        }}
        styles={createConfigured ? { body: { maxHeight: 'min(70vh, calc(100dvh - 190px))', overflowY: 'auto' } } : undefined}>
        {unconfirmedCreation && <Alert type="warning" showIcon message="暂时无法确认是否创建成功，核对创建结果只读取配置，不会重复提交。" />}
        {modalEditor1.error && <Alert type="error" showIcon message={modalEditor1.error} />}
        {catalogError && <Alert type="error" showIcon message={catalogError} action={<Button loading={catalogLoading} onClick={() => void loadCatalog()}>重试能力目录</Button>} />}
        {catalogLoading && <Typography.Paragraph role="status">正在读取解析能力目录</Typography.Paragraph>}
        <div hidden={createConfigured}>
        <Form disabled={modalEditor1.pending} scrollToFirstError={{ focus: true }} onValuesChange={markCreateDirty} form={createForm} layout="vertical">
            <Form.Item
              name="profileCode"
              label="profileCode"
              rules={[{ required: true, whitespace: true, message: '请输入 profileCode' }]}
            >
              <Input placeholder="document_parse / generic_extract" />
            </Form.Item>
            <Form.Item
              name="displayName"
              label="显示名称"
              rules={[{ required: true, whitespace: true, message: '请输入显示名称' }]}
            >
              <Input placeholder="通用文件解析" />
            </Form.Item>
            <Form.Item
              name="businessHandlerCode"
              label="businessHandlerCode"
              rules={[{ required: true, message: '请选择业务处理器' }]}
              extra={
                businessHandlerOptions.length === 0
                  ? '当前没有已注册的 BusinessHandler，请先在业务模块注册后再创建'
                  : '仅可选择已注册的 BusinessHandler'
              }
            >
              <Select style={{ width: '100%' }} notFoundContent="暂无可选项"
                showSearch
                allowClear={false}
                options={businessHandlerOptions}
                optionFilterProp="label"
                placeholder="选择已注册业务处理器"
                disabled={(businessHandlerOptions.length === 0) || modalEditor1.pending}
              />
            </Form.Item>
        </Form>
        </div>
        {catalog && createOpen && <div ref={createSections} hidden={!createConfigured}>
          <FileParseProfileDefinitionEditor
            page={createPage} onPageChange={setCreatePage} showNavigation={false}
            key={createEditorKey} disabled={modalEditor1.pending || Boolean(unconfirmedCreation)} ref={createEditorRef} value={createEditor}
            onEdit={markCreateDirty} onChange={next => { markCreateDirty(); setCreateEditor(next); }} catalog={catalog} />
        </div>}
      </Modal>
    </Space>
  )}</>;
}

function ProfileVersionInfo({ detail, displayedVersion }: {
  detail: FileParseProfileDetail; displayedVersion?: FileParseProfileVersion | null;
}) {
  const [open, setOpen] = useState(false);
  return <Popover title="版本信息" trigger="click" placement="bottomRight" open={open} onOpenChange={setOpen}
    content={(
      <Descriptions bordered size="small" column={1} className="file-parse-profile-version-info">
        <Descriptions.Item label="配置编码">{detail.profileCode}</Descriptions.Item>
        <Descriptions.Item label="状态">{profileStatusLabel(detail.status)}</Descriptions.Item>
        <Descriptions.Item label="名称">{detail.displayName}</Descriptions.Item>
        <Descriptions.Item label="业务处理器">{detail.businessHandlerCode}</Descriptions.Item>
        <Descriptions.Item label="当前版本 ID">{detail.currentVersionId ?? '-'}</Descriptions.Item>
        <Descriptions.Item label="修订号">{detail.rowVersionNo}</Descriptions.Item>
        <Descriptions.Item label="显示版本 ID">{displayedVersion?.profileVersionId ?? '—'}</Descriptions.Item>
        <Descriptions.Item label="版本修订号">{displayedVersion?.rowVersionNo ?? '—'}</Descriptions.Item>
        <Descriptions.Item label="内容摘要">{displayedVersion?.contentHash ?? '—'}</Descriptions.Item>
      </Descriptions>
    )}>
    <Button type="text" aria-expanded={open} onKeyDown={event => {
      if (!open) return;
      if (event.key === 'Tab') setOpen(false);
      if (event.key === 'Escape') {
        event.preventDefault();
        event.stopPropagation();
        setOpen(false);
      }
    }}>版本信息</Button>
  </Popover>;
}

function sameDraft(current: FileParseProfileDetail, draft: FileParseProfileVersion, saved: FileParseProfileVersion) {
  return saved.profileId === current.profileId && saved.profileCode === current.profileCode
    && saved.profileVersionId === draft.profileVersionId && saved.versionNo === draft.versionNo
    && saved.businessHandlerCode === current.businessHandlerCode && saved.status === 'DRAFT';
}

function matchesDraftSave(saved: FileParseProfileVersion, payload: SaveFileParseProfileDraftPayload) {
  try {
    return BigInt(saved.rowVersionNo) === BigInt(payload.expectedVersionNo) + 1n
      && canonicalProfileDefinition(saved) === canonicalProfileDefinition(payload);
  } catch {
    return false;
  }
}

function updateDraftVersion(
  detail: FileParseProfileDetail | null,
  saved: FileParseProfileVersion
): FileParseProfileDetail | null {
  if (!detail) {
    return detail;
  }
  return {
    ...detail,
    draftVersion: saved,
    versions: detail.versions.map((version) => (
      version.profileVersionId === saved.profileVersionId ? saved : version
    ))
  };
}

function profileVersionLabel(version: FileParseProfileVersion) {
  const status = version.status === 'DRAFT' ? '草稿' : version.status === 'RETIRED' ? '已退役' : '已发布';
  return `${status} v${version.versionNo}`;
}

function profileStatusTone(status: FileParseProfileStatus) {
  if (status === 'ACTIVE') {
    return 'success';
  }
  if (status === 'DISABLED') {
    return 'default';
  }
  return 'processing';
}

function profileStatusLabel(status: FileParseProfileStatus) {
  const labels: Record<FileParseProfileStatus, string> = {
    DRAFT: '草稿',
    ACTIVE: '启用',
    DISABLED: '停用'
  };
  return labels[status];
}

function resolveErrorMessage(error: unknown, fallback: string) {
  if (isFormValidationError(error)) {
    return '请完善配置表单后再提交';
  }
  if (error instanceof ApiError && error.message) {
    return error.message;
  }
  if (error instanceof Error && error.message) {
    return error.message;
  }
  return fallback;
}

function isFormValidationError(error: unknown): boolean {
  return Boolean(
    error
    && typeof error === 'object'
    && 'errorFields' in error
    && Array.isArray((error as { errorFields?: unknown }).errorFields)
  );
}

function profileFiltersFromSearch(search: string): ProfileFilters {
  const query = new URLSearchParams(search);
  const status = query.get('status');
  return { keyword: query.get('keyword') ?? undefined, status: fileParseProfileStatuses.find(item => item === status) };
}
