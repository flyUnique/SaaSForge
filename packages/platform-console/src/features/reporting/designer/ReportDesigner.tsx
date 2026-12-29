import { reportVersionStatusLabel, reportVersionStatusColor, reportVersionActionLabel } from './reportVersionPresentation';
import { DetailDrawer as Drawer } from '../../../shared/design/DetailDrawer';
import { useActionGroupFocus } from '../../../shared/hooks/useActionGroupFocus';
import { useMediaQuery } from '../../../shared/hooks/useMediaQuery';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { ArrowLeftOutlined, CheckCircleOutlined, CopyOutlined, DeleteOutlined, EditOutlined, EyeOutlined, FullscreenExitOutlined, FullscreenOutlined, HistoryOutlined, MoreOutlined, PlusOutlined, SaveOutlined, SendOutlined } from '@ant-design/icons';
import { useConfirmAction, useFeedback } from '../../../shared/design/useFeedback';
import { Alert, Button, Collapse, Dropdown, Empty, Input, Segmented, Select, Space, Spin, Tag, Tooltip, Typography, type InputRef } from 'antd';
import type { ButtonProps } from 'antd/es/button';
import { useCallback, useEffect, useId, useMemo, useRef, useState } from 'react';

import type { ReportCanvasCellHighlight, ReportCanvasEvent, ReportCanvasSelection, ReportGridRange } from '../../../entities/reporting/canvasTypes';
import type { ReportCellDefinition, ReportCellStyle, ReportDefinitionPayload, ReportId, ReportSheetDefinition, ReportVersionDetail, ReportVersionId, ReportWorkbookDocument } from '../../../entities/reporting/definitionTypes';
import type { ReportPreviewResult } from '../../../entities/reporting/executionTypes';
import type { ReportRendererCatalogItem } from '../../../entities/reporting/rendererTypes';
import type { ReportScalar } from '../../../entities/reporting/formulaTypes';
import type { ReportSnapshotView, ReportSlotView } from '../../../entities/reporting/snapshotTypes';
import { ApiError } from '../../../shared/api/httpClient';
import { reportingApi } from '../../../shared/api/reportingApi';
import type { ReportVersionSummary } from '../../../shared/api/reportingApi';
import { formatCellAddress, parseCellAddress, type ReportCellAddressIndex } from '../formula-editor/a1Projection';
import { parseReportExpressionText, reportExpressionDisplay } from '../formula-editor/reportExpressionDisplay';
import { inferReportExpressionValueType } from '../formula-editor/reportFormulaValueType';
import { ReportFormulaBar, type ReportFormulaReferenceInsertion } from '../formula-editor/ReportFormulaBar';
import { RepeatRegionEditor } from '../repeat-region/RepeatRegionEditor';
import {
  bindRepeatRegionDataset,
  createRepeatRegion,
  nextRepeatRegionKey,
  setRepeatRegionGroup,
  setRepeatRegionSort,
  type RepeatRegionBandCounts,
  updateRepeatRegionBands,
  updateRepeatRegionSettings
} from '../repeat-region/repeatRegionModel';
import { SpreadsheetCanvasHost } from '../spreadsheet-canvas/SpreadsheetCanvasHost';
import { initialReportGridSize, type SpreadsheetCanvasAdapter } from '../spreadsheet-canvas/SpreadsheetCanvasAdapter';
import { createReportCanvas, loadReportPreview } from './reportWorkspaceModules';
import { useReportWorkspaceModule } from './useReportWorkspaceModule';
import {
  applyReportCanvasCommand,
  applyStyleToRange,
  defaultReportCellStyle,
  ensurePlaceholderCellsInRange,
  normalizeGridRange
} from '../spreadsheet-canvas/reportWorkbookModel';
import type { ReportRendererHostProps } from '../renderer/ReportRendererHost';
import { ReportParameterForm } from '../parameters/ReportParameterForm';
import { parseReportParameters, type ReportParameterErrors } from '../parameters/reportParameters';
import type { ReportSnapshotCommands } from '../renderer/ReportRendererRegistry';
import { createDefaultReportRendererRegistry, rendererRegistrationCompatibilityIssues } from '../renderer/ReportRendererRegistry';
import { ReportFormatToolbar } from './ReportFormatToolbar';
import { ReportPropertyPanel } from './ReportPropertyPanel';
import { useReportDatasetCatalog } from './resources/useReportDatasetCatalog';
import { ReportResourcePanel, type ReportResourceEditorTarget } from './resources/ReportResourcePanel';
import { reportResourceDiagnostics, selectedRenderer, type RendererCatalogStatus, type ReportWorkbookReference } from './resources/reportResourceModel';
import {
  collectExpressionDependencies,
  createCellAddressIndex,
  findCellByKey,
  selectedCell,
  type ReportExpressionDependency
} from './reportDesignerModel';
import { ReportPublishedResult } from './ReportPublishedResult';
import { ReportPublishReview } from './ReportPublishReview';
import { useReportDraft } from './useReportDraft';
import { useReportDraftNavigationGuard, ReportDraftRouteGuard } from './useReportDraftNavigationGuard';
import './ReportDesigner.css';

type ReportDesignerProps = {
  canWrite?: boolean;
  canPublish?: boolean;
  reportId?: string;
  publishedReportCode?: string;
  readOnly?: boolean;
  onBack?: () => void;
  onDraftCreated?: (version: ReportVersionDetail) => void;
  onOpenDraft?: (reportId: ReportId) => void;
  onOpenViewer?: (code: string) => void;
  adapter?: SpreadsheetCanvasAdapter;
};

const PREVIEW_REPEAT_COLUMN_MIN_WIDTH = 160;
const VERSION_HISTORY_PAGE_SIZE = 20;

type DesignerPreviewState = {
  result: ReportPreviewResult;
  createdAt: string;
  reportId: ReportId;
  reportVersionId: ReportVersionId;
  definitionContentDigest: string;
};

type DesignerSelectionState = {
  sheetKey?: string;
  cellKey?: string;
  range?: ReportGridRange;
};

type DesignerStage = 'design' | 'verify' | 'preview';
type DesignerPanel = 'resources' | 'canvas' | 'properties';

const previewSnapshotCommands: ReportSnapshotCommands = {};

export function ReportDesigner({
  canWrite = true,
  canPublish = true,
  reportId,
  publishedReportCode,
  readOnly = false,
  onBack,
  onDraftCreated,
  onOpenDraft,
  onOpenViewer,
  adapter
}: ReportDesignerProps) {
  const requests = useRequestEpoch();
  const singlePanel = useMediaQuery('(max-width: 1199px)');
  const compactToolbar = useMediaQuery('(max-width: 767px)');
  const panelGroupName = useId();
  const formulaErrorId = useId();
  const {
    draft,
    validation,
    reportDefinition,
    loading,
    saving,
    creatingDraft,
    canCreateDraftFromCurrentVersion,
    error,
    clearError,
    retryRead,
    updateDefinition: updateDraftDefinition,
    applyServerVersion,
    save,
    saveLatest,
    getCurrentDraft,
    createDraftFromCurrentVersion
  } = useReportDraft(
    reportId,
    { publishedReportCode: readOnly ? publishedReportCode : undefined }
  );
  const [rendererConfigEditing, setRendererConfigEditing] = useState(false);
  const [invalidRegionInput, setInvalidRegionInput] = useState(false);
  const [selection, setSelection] = useState<DesignerSelectionState>({});
  const [warning, setWarning] = useState<string>();
  const { message } = useFeedback();
  const confirmPublish = useConfirmAction();
  const editResource = useRef<(target: ReportResourceEditorTarget) => void>(null);
  const [published, setPublished] = useState(false);
  const [preview, setPreview] = useState<DesignerPreviewState>();
  const [activeStage, setActiveStage] = useState<DesignerStage>('design');
  const [canvasOnly, setCanvasOnly] = useState(false);
  const [activePanel, setActivePanel] = useState<DesignerPanel>('canvas');
  const workbook = draft?.definition.workbook;
  const sheet = workbook?.sheets.find((candidate) => candidate.sheetKey === selection.sheetKey)
    ?? workbook?.sheets[0];
  const index = useMemo(() => createCellAddressIndex(workbook ?? { sheets: [] }, sheet?.sheetKey ?? ''),
    [workbook, sheet?.sheetKey]);
  const hasSheets = Boolean(workbook?.sheets.length);
  const canvasOwner = draft && !loading && !published && !adapter && hasSheets
    ? `${draft.reportId}:${draft.draftVersionId}` : undefined;
  const canvas = useReportWorkspaceModule(createReportCanvas, '工作簿画布', canvasOwner,
    activeStage === 'design' && (!singlePanel || activePanel === 'canvas'));
  const canvasAdapter = adapter ?? canvas.value;
  const [parameters, setParameters] = useState<Record<string, string>>({});
  const [parameterErrors, setParameterErrors] = useState<ReportParameterErrors>({});
  const [running, setRunning] = useState<'validate' | 'preview' | 'publish'>();
  const catalog = useReportDatasetCatalog(draft?.definition, draft?.reportId, draft?.draftVersionId);
  const catalogDatasets = catalog.datasets;
  const [rendererCatalog, setRendererCatalog] = useState<ReportRendererCatalogItem[]>([]);
  const [rendererCatalogStatus, setRendererCatalogStatus] = useState<RendererCatalogStatus>('LOADING');
  const definition = draft?.definition;
  const { checkedResources, resourceDiagnostics } = useMemo(() => {
    if (!definition) return { checkedResources: [], resourceDiagnostics: [] };
    const renderer = selectedRenderer(definition, rendererCatalog);
    const checkedResources = reportResourceDiagnostics(definition, catalogDatasets, renderer, rendererCatalogStatus, catalog.checking);
    const registration = renderer === undefined ? [] : rendererRegistrationCompatibilityIssues(
      renderer, createDefaultReportRendererRegistry().get(renderer.rendererKey, renderer.contractVersion)
    ).map((message) => ({ severity: 'ERROR' as const, code: 'REPORT_RENDERER_REGISTRATION_MISMATCH', location: 'presentation', message: `Renderer 注册不兼容：${message}` }));
    return { checkedResources, resourceDiagnostics: [...checkedResources, ...registration] };
  }, [definition, catalogDatasets, rendererCatalog, rendererCatalogStatus, catalog.checking]);
  const [selectedRegionKey, setSelectedRegionKey] = useState<string>();
  const [copiedStyle, setCopiedStyle] = useState<ReportCellStyle>();
  const blankReferences = useRef(new Map<string, ReportGridRange>());
  const [formulaError, setFormulaError] = useState<string>();
  const [formulaPicking, setFormulaPicking] = useState(false);
  const [formulaReferenceInsertion, setFormulaReferenceInsertion] = useState<ReportFormulaReferenceInsertion>();
  const [renamingSheetKey, setRenamingSheetKey] = useState<string>();
  const [renamingSheetTitle, setRenamingSheetTitle] = useState('');
  const [versionHistoryOpen, setVersionHistoryOpen] = useState(false);
  const [versionHistoryLoading, setVersionHistoryLoading] = useState(false);
  const [versionHistoryError, setVersionHistoryError] = useState<string>();
  const [versionHistory, setVersionHistory] = useState<ReportVersionSummary[]>([]);
  const designStageButton = useRef<HTMLButtonElement>(null);
  const previewParameterSection = useRef<HTMLElement>(null);
  const designPane = useRef<HTMLDivElement>(null);
  const addressInput = useRef<InputRef>(null);
  const regionPanel = useRef<HTMLElement>(null);
  const referenceFocus = useRef<ReportWorkbookReference['type']>();
  const focusPreviewParameter = useRef(false);
  const currentDraftRef = useRef(draft);
  const initializedDraftVersionRef = useRef<string>();
  const pendingProgrammaticSelectionRef = useRef<ReportCanvasSelection>();
  const pendingSheetSelection = useRef<ReportCanvasSelection>();
  const pendingProgrammaticSelectionTimerRef = useRef<ReturnType<typeof setTimeout>>();
  const formulaReferenceInsertionSequenceRef = useRef(0);
  const actionSequence = useRef(0);
  const actionBusy = useRef(false);
  const publishingRef = useRef(false);
  const lastFormulaReferenceSelectionRef = useRef<string>();
  currentDraftRef.current = draft;
  const pending = Boolean(saving || running || creatingDraft || versionHistoryLoading);
  const actions = useActionGroupFocus(pending);
  const workspace = useRef<HTMLElement>(null);
  const stageHeading = () => workspace.current?.querySelector<HTMLElement>('[data-report-stage-title]');
  const editing = rendererConfigEditing || invalidRegionInput || formulaPicking || renamingSheetKey !== undefined;
  const blocked = Boolean(draft?.dirty || editing || saving || running);
  const navigationGuard = useReportDraftNavigationGuard(blocked, onBack, { pending });
  const canSave = Boolean(draft?.dirty && !readOnly && canWrite && draft.status === 'DRAFT' && !pending && !editing);
  const focusMode = canvasOnly && !singlePanel && activeStage === 'design';

  useEffect(() => {
    if (loading || !draft || published) return;
    function handleKey(event: KeyboardEvent) {
      if (event.defaultPrevented || event.isComposing || event.altKey || event.shiftKey ||
        (event.target instanceof Element && event.target.closest('[role="dialog"], [role="alertdialog"]'))) return;
      // The spreadsheet has its own React root. Use the native event and limit Go To to this designer.
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'g' && !editing && !pending &&
        event.target instanceof Node && designPane.current?.contains(event.target) && addressInput.current) {
        event.preventDefault();
        addressInput.current.focus({ cursor: 'all' });
      }
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 's') {
        event.preventDefault();
        if (canSave && !actionBusy.current) void save();
        else if (editing) void message.info('请先完成当前编辑，再保存草稿。');
      }
      if (event.key === 'Escape' && focusMode && !editing && !versionHistoryOpen && !pending) setCanvasOnly(false);
    }
    window.addEventListener('keydown', handleKey);
    return () => window.removeEventListener('keydown', handleKey);
  }, [canSave, draft, editing, focusMode, loading, message, pending, published, save, versionHistoryOpen]);

  useEffect(() => {
    initializedDraftVersionRef.current = undefined;
    actionSequence.current += 1;
    actionBusy.current = false;
    publishingRef.current = false;
    focusPreviewParameter.current = false;
    setRunning(undefined);
    setRendererConfigEditing(false);
    setParameters({});
    setParameterErrors({});
    setSelection({});
    setPreview(undefined);
    setActiveStage('design');
    setCanvasOnly(false);
    setFormulaError(undefined);
    blankReferences.current.clear();
    setActivePanel('canvas');
    setPublished(false);
    setCopiedStyle(undefined);
    setFormulaPicking(false);
    setFormulaReferenceInsertion(undefined);
    setRenamingSheetKey(undefined);
    setRenamingSheetTitle('');
    lastFormulaReferenceSelectionRef.current = undefined;
    setVersionHistoryOpen(false);
    setVersionHistoryError(undefined);
    setVersionHistory([]);
    return () => { actionSequence.current += 1; };
  }, [publishedReportCode, reportId]);

  useEffect(() => {
    if (referenceFocus.current === 'CELL') addressInput.current?.focus({ cursor: 'all' });
    if (referenceFocus.current === 'REGION') regionPanel.current?.querySelector<HTMLElement>('[role="combobox"]')?.focus();
    referenceFocus.current = undefined;
  }, [activePanel, selection]);

  useEffect(() => {
    if (!focusPreviewParameter.current || running || activePanel !== 'properties' || !Object.keys(parameterErrors).length) return;
    focusPreviewParameter.current = false;
    previewParameterSection.current?.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus();
  }, [activePanel, parameterErrors, running]);

  useEffect(() => {
    if (draft?.dirty) { setPreview(undefined); setActiveStage('design'); }
  }, [draft?.definition, draft?.dirty]);

  useEffect(() => {
    if (draft === undefined || initializedDraftVersionRef.current === draft.draftVersionId) return;
    initializedDraftVersionRef.current = draft.draftVersionId;
    const sheet = draft.definition.workbook.sheets[0];
    if (sheet) {
      const initial = defaultSelectionForSheet(sheet);
      setSelection({ sheetKey: sheet.sheetKey, cellKey: initial.activeCellKey, range: initial.range });
    }
  }, [draft]);

  const syncCanvasSelection = useCallback((nextSelection: ReportCanvasSelection) => {
    if (!canvasAdapter) return;
    pendingProgrammaticSelectionRef.current = nextSelection;
    if (pendingProgrammaticSelectionTimerRef.current !== undefined) {
      clearTimeout(pendingProgrammaticSelectionTimerRef.current);
    }
    pendingProgrammaticSelectionTimerRef.current = setTimeout(() => {
      pendingProgrammaticSelectionRef.current = undefined;
      pendingProgrammaticSelectionTimerRef.current = undefined;
    }, 150);
    canvasAdapter.execute({ type: 'SELECT', selection: nextSelection });
  }, [canvasAdapter]);

  useEffect(() => {
    // The canvas host applies the new workbook before this effect selects its sheet.
    const next = pendingSheetSelection.current;
    if (!next || !canvasAdapter || !workbook?.sheets.some((item) => item.sheetKey === next.sheetKey)) return;
    pendingSheetSelection.current = undefined;
    syncCanvasSelection(next);
  }, [canvasAdapter, syncCanvasSelection, workbook]);

  useEffect(() => {
    if (rendererCatalogStatus !== 'LOADING') return;
    let active = true;
    void reportingApi.listRendererCatalog().then((items) => {
      if (active) {
        setRendererCatalog(items);
        setRendererCatalogStatus('READY');
      }
    }).catch(() => {
      if (active) setRendererCatalogStatus('ERROR');
    });
    return () => { active = false; };
  }, [rendererCatalogStatus]);

  useEffect(() => () => {
    if (pendingProgrammaticSelectionTimerRef.current !== undefined) {
      clearTimeout(pendingProgrammaticSelectionTimerRef.current);
    }
  }, []);

  if (loading) return <section className="report-designer-terminal">
    <Typography.Title level={1} className="report-designer-title">报表设计</Typography.Title>
    <Space role="status" aria-live="polite"><Spin />正在读取报表设计…</Space>
  </section>;
  if (published && draft) {
    return <ReportPublishedResult key={draft.reportId} reportId={draft.reportId} name={draft.definition.title}
      onBack={onBack} onOpenViewer={onOpenViewer} />;
  }
  if (draft === undefined) {
    if (readOnly) {
      return <ReportDesignerTerminalState
        type="error"
        title="发布版本加载失败"
        onRetry={retryRead}
        message={error ?? '当前报表没有可查看的发布版本。'}
        onBack={onBack}
      />;
    }
    const noDesignVersion = error === 'REPORT_DESIGN_VERSION_NOT_FOUND';
    return <ReportDesignerTerminalState
      type={noDesignVersion ? 'info' : 'error'}
      onRetry={retryRead}
      title={noDesignVersion ? '没有可用设计版本' : '报表设计加载失败'}
      message={noDesignVersion ? '当前报表没有草稿，也没有可查看的发布版本。' : error ?? '未找到报表设计'}
      onBack={onBack}
    />;
  }
  const currentDraft = draft;
  const draftVersion = !readOnly && currentDraft.status === 'DRAFT';
  const editable = canWrite && draftVersion;
  const canEdit = editable && running !== 'publish';

  function updateDefinition(update: (definition: ReportDefinitionPayload) => ReportDefinitionPayload) {
    if (editable && !publishingRef.current) updateDraftDefinition(update);
  }

  function showStage(stage: DesignerStage) {
    setActiveStage(stage);
    setActivePanel('canvas');
  }

  function returnToDesign() {
    showStage('design');
    designStageButton.current?.focus();
  }

  function rememberFocusedPanel(panel: DesignerPanel) {
    if (!singlePanel) setActivePanel(panel);
  }

  function showPreviewParameterErrors(errors: ReportParameterErrors) {
    setParameterErrors(errors);
    if (Object.keys(errors).length) {
      setCanvasOnly(false);
      focusPreviewParameter.current = true;
      setActiveStage('design');
      setActivePanel('properties');
    }
  }

  const cell = selectedCell(draft.definition.workbook, sheet?.sheetKey, selection.cellKey);
  const selectedRegion = sheet?.repeatRegions.find((region) => region.regionKey === selectedRegionKey) ?? sheet?.repeatRegions[0];
  const formulaDisplay = cell?.expression === null || cell?.expression === undefined
    ? { text: '', a1Formula: null, editableAsA1: true }
    : reportExpressionDisplay(cell.expression, index);
  const formula = formulaDisplay.text;
  const selectedRange = selection.range ?? (cell === undefined ? undefined : gridRangeFromPosition(cell.position));
  const normalizedSelectedRange = selectedRange === undefined ? undefined : normalizeGridRange(selectedRange);
  const hasGridSelection = sheet !== undefined && normalizedSelectedRange !== undefined;
  const activeAddress = normalizedSelectedRange && formatCellAddress({
    rowIndex: normalizedSelectedRange.startRowIndex, columnIndex: normalizedSelectedRange.startColumnIndex
  });
  const canEditFormula = canEdit && hasGridSelection && !isMultiCellRange(normalizedSelectedRange);
  const selectedStyle = hasGridSelection ? cell?.style ?? defaultReportCellStyle() : undefined;
  const canMergeSelection = editable && hasGridSelection && normalizedSelectedRange !== undefined
    && isMultiCellRange(normalizedSelectedRange);
  const formulaParseContext = {
    addressIndex: index,
    datasetKeys: draft.definition.datasets.map((dataset) => dataset.datasetKey),
    regionKeys: draft.definition.workbook.sheets.flatMap((candidate) => candidate.repeatRegions.map((region) => region.regionKey))
  };
  const formulaDependencies = collectExpressionDependencies(cell?.expression);
  const formulaDependencyCells = formulaDependencies.flatMap((dependency) => {
    if (dependency.type !== 'CELL') {
      return [];
    }
    const location = findCellByKey(draft.definition.workbook, dependency.cellKey);
    return location === undefined ? [] : [location];
  });
  const formulaHighlightedCells: ReportCanvasCellHighlight[] = formulaDependencyCells.map((dependency) => ({
    sheetKey: dependency.sheetKey,
    cellKey: dependency.cell.cellKey,
    kind: 'FORMULA_DEPENDENCY'
  }));
  const hasResourceErrors = catalog.checking || resourceDiagnostics.some((diagnostic) => diagnostic.severity === 'ERROR');
  const saveTooltip = editing ? '请先完成当前编辑' : draft.dirty ? '保存草稿 (Ctrl / ⌘ + S)' : '暂无修改可保存';
  const publishTooltip = catalog.checking ? '正在核对已绑定的数据集版本' : publishButtonTooltip(draft.dirty, validation?.successful === true, hasResourceErrors);
  const previewButton = (
    <ToolbarIconButton
      tooltip="预览报表结果"
      aria-label="预览"
      icon={compactToolbar ? undefined : <EyeOutlined />}
      loading={running === 'preview'}
      disabled={!canWrite || editing || pending}
      onClick={(event) => { actions.remember(event.currentTarget); void loadPreview(); }}
    >预览</ToolbarIconButton>
  );

  function updateFormula(nextFormula: string) {
    if (!editable) return;
    if (sheet === undefined || normalizedSelectedRange === undefined || isMultiCellRange(normalizedSelectedRange)) return;
    const targetSheetKey = sheet.sheetKey;
    const shouldCreateTargetCell = cell === undefined;
    if (shouldCreateTargetCell && nextFormula.trim() === '') return;
    // A cancelled reference pick must never add placeholder cells to the draft.
    let workbookWithTarget = shouldCreateTargetCell
      ? ensurePlaceholderCellsInRange(currentDraft.definition.workbook, targetSheetKey, normalizedSelectedRange)
      : currentDraft.definition.workbook;
    for (const [address, range] of blankReferences.current) {
      if (new RegExp(`\\b${address}\\b`, 'i').test(nextFormula)) {
        workbookWithTarget = ensurePlaceholderCellsInRange(workbookWithTarget, targetSheetKey, range);
      }
    }
    const targetCell = cell ?? cellFromSelection(workbookWithTarget, { sheetKey: targetSheetKey, range: normalizedSelectedRange });
    if (targetCell === undefined) return;
    try {
      const expression = nextFormula.trim()
        ? parseReportExpressionText(nextFormula.trim(), {
          ...formulaParseContext,
          addressIndex: createCellAddressIndex(workbookWithTarget, targetSheetKey)
        })
        : null;
      const valueType = expression === null ? undefined : inferReportExpressionValueType(
        expression, currentDraft.definition, catalogDatasets, targetSheetKey, targetCell.position.rowIndex
      );
      if (expression !== null && valueType === undefined && targetCell.valueType === 'NULL') {
        throw new Error('无法确定公式结果类型，请检查引用的数据集版本和字段');
      }
      const nextWorkbook = applyReportCanvasCommand(workbookWithTarget, {
        type: 'SET_CELL_EXPRESSION', sheetKey: targetSheetKey, cellKey: targetCell.cellKey, expression, valueType
      });
      updateDefinition(definition => ({ ...definition, workbook: nextWorkbook }));
      setSelection({ sheetKey: targetSheetKey, cellKey: targetCell.cellKey, range: normalizedSelectedRange });
      setWarning(undefined);
      restoreFormulaTarget();
      return true;
    } catch (caught) {
      setFormulaError(caught instanceof Error ? caught.message : '公式无法解析');
      return false;
    }
  }

  function restoreFormulaTarget() {
    setFormulaError(undefined);
    if (sheet && normalizedSelectedRange) {
      syncCanvasSelection({ sheetKey: sheet.sheetKey, activeCellKey: cell?.cellKey, range: normalizedSelectedRange });
    }
  }

  function updateSelectedStyle(patch: Partial<ReportCellStyle>) {
    if (!editable) return;
    if (sheet === undefined || normalizedSelectedRange === undefined) return;
    const targetSheetKey = sheet.sheetKey;
    const targetRange = normalizedSelectedRange;
    const nextWorkbook = applyStyleToRange(currentDraft.definition.workbook, targetSheetKey, targetRange, patch);
    const activeCell = cellFromSelection(nextWorkbook, { sheetKey: targetSheetKey, range: targetRange });
    updateDefinition((definition) => {
      if (definition !== currentDraft.definition) {
        return { ...definition, workbook: applyStyleToRange(definition.workbook, targetSheetKey, targetRange, patch) };
      }
      return { ...definition, workbook: nextWorkbook };
    });
    setSelection({ sheetKey: targetSheetKey, cellKey: activeCell?.cellKey, range: targetRange });
    setWarning(undefined);
  }

  function copySelectedFormat() {
    if (cell === undefined) return;
    setCopiedStyle({ ...cell.style });
    setWarning(undefined);
    message.success('已复制格式。');
  }

  function pasteSelectedFormat() {
    if (copiedStyle === undefined) return;
    updateSelectedStyle(copiedStyle);
    message.success('已粘贴格式。');
  }

  function clearSelectedFormat() {
    updateSelectedStyle(defaultReportCellStyle());
    message.success('已清除格式。');
  }

  function mergeSelectedRange() {
    if (!canMergeSelection || sheet === undefined || normalizedSelectedRange === undefined) return;
    const command = {
      type: 'MERGE_RANGE' as const,
      sheetKey: sheet.sheetKey,
      range: normalizedSelectedRange
    };
    try {
      const nextWorkbook = applyReportCanvasCommand(currentDraft.definition.workbook, command);
      updateDefinition((definition) => ({
        ...definition,
        workbook: definition.workbook === currentDraft.definition.workbook
          ? nextWorkbook
          : applyReportCanvasCommand(definition.workbook, command)
      }));
      setWarning(undefined);
    } catch (caught) {
      setWarning(reportWorkbookModelErrorMessage(caught));
    }
  }

  function unmergeSelectedRange() {
    if (!editable || sheet === undefined || normalizedSelectedRange === undefined) return;
    updateDefinition((definition) => ({
      ...definition,
      workbook: applyReportCanvasCommand(definition.workbook, {
        type: 'UNMERGE_RANGE',
        sheetKey: sheet.sheetKey,
        range: normalizedSelectedRange
      })
    }));
    setWarning(undefined);
  }

  function onCanvasEvent(event: ReportCanvasEvent) {
    if (event.type === 'SELECTION_CHANGED') {
      if (shouldIgnoreProgrammaticSelection(event.selection)) {
        return;
      }
      if (insertFormulaReferenceFromSelection(event.selection)) {
        return;
      }
      lastFormulaReferenceSelectionRef.current = undefined;
      const activeCell = cellFromSelection(currentDraft.definition.workbook, event.selection);
      setSelection({ sheetKey: event.selection.sheetKey, cellKey: activeCell?.cellKey, range: event.selection.range });
      setFormulaPicking(false);
      return;
    }
    if (!editable) return;
    if (event.type === 'COMMAND_APPLIED') {
      if (event.command.type === 'SELECT') {
        // A sheet rebuild may acknowledge an address jump after formula editing has started.
        const pending = pendingProgrammaticSelectionRef.current;
        if (pending && sameSelectionTarget(event.command.selection, pending)) clearProgrammaticSelection();
        return;
      }
      try {
        const nextWorkbook = applyReportCanvasCommand(currentDraft.definition.workbook, event.command);
        updateDefinition((definition) => ({
          ...definition,
          workbook: definition.workbook === currentDraft.definition.workbook
            ? nextWorkbook
            : applyReportCanvasCommand(definition.workbook, event.command)
        }));
        if (event.command.type === 'SET_CELL_VALUE') {
          const range = gridRangeFromPosition(event.command.position);
          const activeCell = cellFromSelection(nextWorkbook, { sheetKey: event.command.sheetKey, range });
          setSelection({ sheetKey: event.command.sheetKey, cellKey: activeCell?.cellKey, range });
          setFormulaPicking(false);
        }
        setWarning(undefined);
      } catch (caught) {
        setWarning(reportWorkbookModelErrorMessage(caught));
      }
      return;
    }
    setWarning(event.reason === 'UNIVER_FORMULA_NOT_MAPPED'
      ? '公式无法解析，本次编辑已全部撤销。请检查公式和引用的单元格后重试。'
      : '当前画布操作尚不支持，草稿未发生变化。');
  }

  function insertFormulaReferenceFromSelection(nextSelection: ReportCanvasSelection): boolean {
    if (!formulaPicking || sheet === undefined) {
      return false;
    }
    const selectionIdentity = formulaReferenceSelectionIdentity(nextSelection);
    if (lastFormulaReferenceSelectionRef.current === selectionIdentity) {
      return true;
    }
    if (nextSelection.sheetKey !== sheet.sheetKey) {
      setWarning('暂不支持跨工作表点选公式引用。');
      return true;
    }
    const referenceCell = cellFromSelection(currentDraft.definition.workbook, nextSelection);
    if (referenceCell === undefined) {
      const referenceRange = normalizeGridRange(nextSelection.range);
      if (isMultiCellRange(referenceRange)) {
        setWarning('暂不支持区域公式引用。');
        return true;
      }
      const address = formatCellAddress({
        rowIndex: referenceRange.startRowIndex, columnIndex: referenceRange.startColumnIndex
      });
      blankReferences.current.set(address, referenceRange);
      lastFormulaReferenceSelectionRef.current = selectionIdentity;
      insertFormulaReferenceText(address);
      return true;
    }
    const referenceIndex = createCellAddressIndex(currentDraft.definition.workbook, nextSelection.sheetKey);
    const referenceText = referenceIndex.cellKeyToAddress[referenceCell.cellKey] ?? referenceCell.cellKey;
    lastFormulaReferenceSelectionRef.current = selectionIdentity;
    insertFormulaReferenceText(referenceText);
    return true;
  }

  function handleFormulaEditingChange(editing: boolean) {
    setFormulaPicking(editing);
    setFormulaError(undefined);
    if (!editing) {
      blankReferences.current.clear();
      setFormulaReferenceInsertion(undefined);
    }
    lastFormulaReferenceSelectionRef.current = undefined;
  }

  function insertFormulaReferenceText(referenceText: string) {
    formulaReferenceInsertionSequenceRef.current += 1;
    setFormulaReferenceInsertion({ id: formulaReferenceInsertionSequenceRef.current, text: referenceText });
    setWarning(undefined);
  }

  function locateCell(address: string) {
    if (!sheet || formulaPicking) return false;
    const position = parseCellAddress(address);
    const extent = gridSize(sheet);
    if (!position || position.rowIndex >= extent.rows || position.columnIndex >= extent.columns) {
      const last = formatCellAddress({ rowIndex: extent.rows - 1, columnIndex: extent.columns - 1 });
      void message.warning(`请输入 A1 到 ${last} 范围内的单元格地址。`);
      return false;
    }
    const cellKey = index.addressToCellKey[formatCellAddress(position)];
    const range = gridRangeFromPosition(position);
    setSelection({ sheetKey: sheet.sheetKey, cellKey, range });
    syncCanvasSelection({ sheetKey: sheet.sheetKey, activeCellKey: cellKey, range });
    return true;
  }

  function selectDependencyCell(cellKey: string) {
    const target = findCellByKey(currentDraft.definition.workbook, cellKey);
    if (!target || !canvasAdapter || formulaPicking) return;
    const range = gridRangeFromPosition(target.cell.position);
    setSelection({ sheetKey: target.sheetKey, cellKey, range });
    syncCanvasSelection({ sheetKey: target.sheetKey, activeCellKey: cellKey, range });
  }

  function locateWorkbookReference(target: ReportWorkbookReference) {
    const source = currentDraft.definition.workbook.sheets.find(candidate => candidate.sheetKey === target.sheetKey);
    if (!source || !canvasAdapter || formulaPicking) return;
    if (target.type === 'CELL') {
      if (!source.cells.some(candidate => candidate.cellKey === target.key)) return;
      showStage('design');
      selectDependencyCell(target.key);
    } else {
      if (!source.repeatRegions.some(candidate => candidate.regionKey === target.key)) return;
      selectWorksheet(target.sheetKey);
      setSelectedRegionKey(target.key);
      setActiveStage('design');
      setActivePanel('properties');
    }
    referenceFocus.current = target.type;
  }

  function selectWorksheet(sheetKey: string) {
    if (formulaPicking) {
      void message.info('请先按 Enter 应用公式，或按 Esc 取消编辑。');
      return;
    }
    const nextSheet = currentDraft.definition.workbook.sheets.find((candidate) => candidate.sheetKey === sheetKey);
    if (nextSheet === undefined) {
      return;
    }
    const nextSelection = defaultSelectionForSheet(nextSheet);
    setSelection({
      sheetKey: nextSelection.sheetKey,
      cellKey: nextSelection.activeCellKey,
      range: nextSelection.range
    });
    setSelectedRegionKey(undefined);
    setFormulaPicking(false);
    setFormulaReferenceInsertion(undefined);
    lastFormulaReferenceSelectionRef.current = undefined;
    syncCanvasSelection(nextSelection);
  }

  function addWorksheet() {
    if (!editable) return;
    const nextSheet = createEmptyWorksheet(currentDraft.definition.workbook);
    const nextSelection = defaultSelectionForSheet(nextSheet);
    updateDefinition((definition) => ({
      ...definition,
      workbook: {
        ...definition.workbook,
        sheets: [...definition.workbook.sheets, nextSheet]
      }
    }));
    setSelection({
      sheetKey: nextSelection.sheetKey,
      cellKey: nextSelection.activeCellKey,
      range: nextSelection.range
    });
    setSelectedRegionKey(undefined);
    setFormulaPicking(false);
    setFormulaReferenceInsertion(undefined);
    lastFormulaReferenceSelectionRef.current = undefined;
    pendingSheetSelection.current = nextSelection;
    setWarning(undefined);
  }

  function startRenameWorksheet(nextSheet: ReportSheetDefinition) {
    if (!editable) return;
    setRenamingSheetKey(nextSheet.sheetKey);
    setRenamingSheetTitle(nextSheet.title);
    setWarning(undefined);
  }

  function commitRenameWorksheet(sheetKey: string) {
    if (!editable || renamingSheetKey !== sheetKey) return;
    const title = renamingSheetTitle.trim();
    if (title.length === 0) {
      setWarning('工作表名称不能为空。');
      return;
    }
    const duplicated = currentDraft.definition.workbook.sheets.some((candidate) => (
      candidate.sheetKey !== sheetKey && candidate.title === title
    ));
    if (duplicated) {
      setWarning('工作表名称不能重复。');
      return;
    }
    updateDefinition((definition) => ({
      ...definition,
      workbook: {
        ...definition.workbook,
        sheets: definition.workbook.sheets.map((candidate) => (
          candidate.sheetKey === sheetKey ? { ...candidate, title } : candidate
        ))
      }
    }));
    setRenamingSheetKey(undefined);
    setRenamingSheetTitle('');
    setWarning(undefined);
  }

  function cancelRenameWorksheet() {
    setRenamingSheetKey(undefined);
    setRenamingSheetTitle('');
    setWarning(undefined);
  }

  function deleteWorksheet(sheetKey: string) {
    if (!editable) return;
    const sheets = currentDraft.definition.workbook.sheets;
    if (sheets.length <= 1) {
      setWarning('至少保留一个工作表。');
      return;
    }
    const sheetIndex = sheets.findIndex((candidate) => candidate.sheetKey === sheetKey);
    if (sheetIndex < 0) {
      return;
    }
    const nextSheets = sheets.filter((candidate) => candidate.sheetKey !== sheetKey);
    const fallbackSheet = nextSheets[Math.max(0, Math.min(sheetIndex, nextSheets.length - 1))];
    const activeSheetKey = selection.sheetKey ?? sheet?.sheetKey;
    updateDefinition((definition) => ({
      ...definition,
      workbook: {
        ...definition.workbook,
        sheets: definition.workbook.sheets.filter((candidate) => candidate.sheetKey !== sheetKey)
      }
    }));
    if (renamingSheetKey === sheetKey) {
      setRenamingSheetKey(undefined);
      setRenamingSheetTitle('');
    }
    setWarning(undefined);
    if (activeSheetKey === sheetKey && fallbackSheet !== undefined) {
      const nextSelection = defaultSelectionForSheet(fallbackSheet);
      setSelection({
        sheetKey: nextSelection.sheetKey,
        cellKey: nextSelection.activeCellKey,
        range: nextSelection.range
      });
      setSelectedRegionKey(undefined);
      setFormulaPicking(false);
      setFormulaReferenceInsertion(undefined);
      lastFormulaReferenceSelectionRef.current = undefined;
      pendingSheetSelection.current = nextSelection;
    }
  }

  function clearProgrammaticSelection() {
    pendingProgrammaticSelectionRef.current = undefined;
    if (pendingProgrammaticSelectionTimerRef.current !== undefined) {
      clearTimeout(pendingProgrammaticSelectionTimerRef.current);
      pendingProgrammaticSelectionTimerRef.current = undefined;
    }
  }

  function shouldIgnoreProgrammaticSelection(nextSelection: ReportCanvasSelection) {
    const pendingSelection = pendingProgrammaticSelectionRef.current;
    if (pendingSelection === undefined) {
      return false;
    }
    if (sameSelectionTarget(nextSelection, pendingSelection)) {
      clearProgrammaticSelection();
      return false;
    }
    return true;
  }

  function addRepeatRegion(trigger: HTMLElement) {
    if (!editable || !sheet) return;
    const binding = currentDraft.definition.datasets[0];
    if (!binding) {
      editResource.current?.({ type: 'DATASET', trigger });
      return;
    }
    const datasetKey = binding.datasetKey;
    const regionKey = nextRepeatRegionKey(currentDraft.definition.workbook);
    const targetRange = normalizedSelectedRange ?? (cell === undefined ? undefined : gridRangeFromPosition(cell.position));
    const anchor = targetRange === undefined
      ? nextRepeatRegionAnchor(sheet)
      : { rowIndex: targetRange.startRowIndex, columnIndex: targetRange.startColumnIndex };
    const width = targetRange === undefined ? 1 : targetRange.endColumnIndex - targetRange.startColumnIndex + 1;
    const itemBandRowCount = targetRange === undefined ? 1 : targetRange.endRowIndex - targetRange.startRowIndex + 1;
    const input = {
      sheetKey: sheet.sheetKey, regionKey, datasetKey, anchor, width, itemBandRowCount, rowAlias: 'row',
      maximumRows: Math.min(100, binding.maximumRows)
    };
    try {
      createRepeatRegion(currentDraft.definition.workbook, input);
      updateDefinition((definition) => ({
        ...definition,
        workbook: createRepeatRegion(definition.workbook, input)
      }));
      setSelectedRegionKey(regionKey);
      setWarning(undefined);
    } catch (caught) {
      setWarning(repeatRegionModelErrorMessage(caught));
    }
  }

  function resizeRepeatRegion(counts: RepeatRegionBandCounts): string | undefined {
    if (!editable || !sheet || !selectedRegion) return '当前区域不可编辑';
    try {
      const workbook = updateRepeatRegionBands(currentDraft.definition.workbook, sheet.sheetKey, selectedRegion.regionKey, counts);
      updateDefinition(definition => ({ ...definition, workbook }));
      setWarning(undefined);
    } catch (caught) {
      return repeatRegionModelErrorMessage(caught);
    }
  }

  function updateRepeatRegion(nextRegion: NonNullable<typeof selectedRegion>, sort?: { fieldKey: string; direction: 'ASC' | 'DESC' } | null) {
    if (!editable) return;
    if (sheet === undefined || selectedRegion === undefined) return;
    updateDefinition((definition) => {
      let workbook = definition.workbook;
      if (nextRegion.datasetKey !== selectedRegion.datasetKey) {
        workbook = bindRepeatRegionDataset(workbook, sheet.sheetKey, selectedRegion.regionKey, nextRegion.datasetKey);
      }
      if (nextRegion.groupByField !== selectedRegion.groupByField) {
        workbook = setRepeatRegionGroup(workbook, sheet.sheetKey, selectedRegion.regionKey, nextRegion.groupByField ?? null);
      }
      workbook = updateRepeatRegionSettings(workbook, sheet.sheetKey, selectedRegion.regionKey, {
        rowAlias: nextRegion.rowAlias,
        rowKeyField: nextRegion.rowKeyField ?? null,
        maximumRows: nextRegion.maximumRows
      });
      const next = { ...definition, workbook };
      return sort === undefined ? next : setRepeatRegionSort(next, sheet.sheetKey, selectedRegion.regionKey, sort);
    });
  }

  async function validate() {
    if (!editable) return;
    if (editing || actionBusy.current || saving || creatingDraft || versionHistoryLoading) return;
    actionBusy.current = true;
    const generation = ++actionSequence.current;
    setRunning('validate');
    try {
      const target = await saveLatest();
      if (target === undefined || generation !== actionSequence.current) return;
      const version = await reportingApi.validate(target.reportId, { draftVersionId: target.draftVersionId, expectedVersionNo: target.expectedVersionNo });
      if (generation !== actionSequence.current) return;
      const latestDraft = getCurrentDraft();
      if (latestDraft?.draftVersionId !== target.draftVersionId) return;
      applyServerVersion(version);
      if (latestDraft.dirty) { setWarning('校验期间有新修改，请再次校验。'); return; }
      if (version.validation?.successful === true) {
        setWarning(undefined);
        message.success('校验通过，可以发布。');
      } else {
        actions.focusResult(stageHeading);
        showStage('verify');
        setWarning(`校验未通过，共 ${version.validation?.issues.length ?? 0} 项`);
      }
    } catch (caught) {
      if (generation !== actionSequence.current) return;
      setWarning(reportDesignerErrorMessage(caught, '校验失败'));
    } finally { if (generation === actionSequence.current) { actionBusy.current = false; setRunning(undefined); } }
  }

  async function loadPreview() {
    if (!canWrite || editing || actionBusy.current || saving || creatingDraft || versionHistoryLoading) return;
    const parsed = parseReportParameters(currentDraft.definition.parameters, parameters);
    showPreviewParameterErrors(parsed.errors);
    if (!parsed.successful) return;
    actionBusy.current = true;
    const generation = ++actionSequence.current;
    setRunning('preview');
    try {
      const target = await saveLatest();
      if (target === undefined || generation !== actionSequence.current) return;
      const latestParameters = parseReportParameters(target.definition.parameters, parameters);
      showPreviewParameterErrors(latestParameters.errors);
      if (!latestParameters.successful) return;
      const result = await reportingApi.preview(target.reportId, {
        reportVersionId: target.draftVersionId,
        expectedVersionNo: target.expectedVersionNo,
        parameters: latestParameters.parameters
      });
      if (generation !== actionSequence.current) return;
      const latest = getCurrentDraft();
      if (latest?.draftVersionId !== target.draftVersionId || latest.dirty || latest.definition !== target.definition) {
        setWarning('预览期间有新修改，请再次预览。'); return;
      }
      setPreview({
        result,
        createdAt: new Date().toISOString(),
        reportId: target.reportId,
        reportVersionId: target.draftVersionId,
        definitionContentDigest: target.definitionContentDigest
      });
      actions.focusResult(stageHeading);
      showStage('preview');
      setWarning(undefined);
    } catch (caught) {
      if (generation !== actionSequence.current) return;
      setWarning(reportDesignerErrorMessage(caught, '预览失败'));
    } finally { if (generation === actionSequence.current) { actionBusy.current = false; setRunning(undefined); } }
  }

  async function publish() {
    if (!canPublish || !draftVersion || currentDraft.dirty || validation?.successful !== true || hasResourceErrors || editing || actionBusy.current || saving || creatingDraft || versionHistoryLoading) return;
    actionBusy.current = true;
    publishingRef.current = true;
    const generation = ++actionSequence.current;
    setRunning('publish');
    try {
      const confirmed = await confirmPublish({
        title: `发布“${currentDraft.definition.title}”的版本 ${currentDraft.revisionNo}？`,
        content: '发布后当前草稿将结束。下次运行时会按已配置的版本策略选择报表。',
        okText: '确认发布'
      });
      if (!confirmed || generation !== actionSequence.current) return;
      await reportingApi.publish(currentDraft.reportId, { expectedDraftVersionNo: currentDraft.expectedVersionNo });
      if (generation !== actionSequence.current) return;
      setWarning(undefined);
      setPublished(true);
    }
    catch (caught) {
      if (generation !== actionSequence.current) return;
      setWarning(reportDesignerErrorMessage(caught, '发布失败'));
    }
    finally { if (generation === actionSequence.current) { actionBusy.current = false; publishingRef.current = false; setRunning(undefined); } }
  }

  async function createNewDraftVersion() {
    if (!canWrite) return;
    const created = await createDraftFromCurrentVersion();
    if (created !== undefined) {
      setWarning(undefined);
      message.success('已基于当前发布版本创建新草稿。');
      onDraftCreated?.(created);
    }
  }

  async function openVersionHistory() {
    setVersionHistoryOpen(true);
    await loadVersionHistory();
  }

  async function loadVersionHistory() {
    const isCurrent = requests.begin('loadVersionHistory');
    const activeDraft = currentDraftRef.current;
    if (activeDraft === undefined) return;
    setVersionHistoryLoading(true);
    setVersionHistoryError(undefined);
    try {
      const page = await reportingApi.listVersions(activeDraft.reportId, {
        pageNo: 1,
        pageSize: VERSION_HISTORY_PAGE_SIZE
      });
      if (!isCurrent()) return;
      setVersionHistory(page.items);
    } catch (caught) {
      if (!isCurrent()) return;
      setVersionHistoryError(reportDesignerErrorMessage(caught, '版本历史加载失败'));
    } finally {
      if (isCurrent()) {
      setVersionHistoryLoading(false);

      }
    }
  }

  async function openVersionFromHistory(version: ReportVersionSummary) {
    if (editing || actionBusy.current || saving || creatingDraft || versionHistoryLoading) return;
    const activeDraft = currentDraftRef.current;
    if (activeDraft === undefined) return;
    if (activeDraft.draftVersionId === version.id) {
      setVersionHistoryOpen(false);
      return;
    }
    if (activeDraft.dirty) {
      setVersionHistoryError('当前草稿有未保存修改，请先保存后再切换版本。');
      return;
    }
    setVersionHistoryLoading(true);
    setVersionHistoryError(undefined);
    try {
      const loadedVersion = await reportingApi.getVersion(activeDraft.reportId, version.id);
      const latestDraft = currentDraftRef.current;
      if (latestDraft === undefined || latestDraft.reportId !== loadedVersion.reportDefinitionId) {
        setVersionHistoryError('版本加载结果与当前报表不一致，请刷新后重试。');
        return;
      }
      if (latestDraft.dirty) {
        setVersionHistoryError('当前草稿有未保存修改，请先保存后再切换版本。');
        return;
      }
      applyServerVersion(loadedVersion);
      setPreview(undefined);
      showStage('design');
      setWarning(undefined);
      setVersionHistoryOpen(false);
    } catch (caught) {
      setVersionHistoryError(reportDesignerErrorMessage(caught, '版本加载失败'));
    } finally {
      setVersionHistoryLoading(false);
    }
  }

  const versionHistoryButton = (
    <ToolbarIconButton
      tooltip="版本历史"
      aria-label="版本历史"
      icon={<HistoryOutlined />}
      disabled={editing || Boolean(running)}
      loading={versionHistoryLoading && !versionHistoryOpen}
      onClick={() => void openVersionHistory()}
    />
  );

  const repeatRegionEditor = !canEdit || formulaPicking || !canvasAdapter ? undefined : (
    <section ref={regionPanel} style={{ marginTop: 16 }}>
      <Typography.Text strong>重复区域</Typography.Text>
      <Space.Compact block style={{ marginTop: 8 }}>
        <SelectRegion value={selectedRegion?.regionKey} regions={sheet?.repeatRegions ?? []} onChange={setSelectedRegionKey} />
        <Button aria-label="添加区域" icon={<PlusOutlined aria-hidden="true" />} onClick={event => addRepeatRegion(event.currentTarget)}>添加区域</Button>
      </Space.Compact>
      {!draft.definition.datasets.length && <Typography.Text type="secondary">添加区域前需先绑定数据集。</Typography.Text>}
      {sheet && selectedRegion && (
        <RepeatRegionEditor
          key={sheet.sheetKey + ':' + selectedRegion.regionKey}
          sheetRows={gridSize(sheet).rows}
          onBandChange={resizeRepeatRegion}
          onEditingChange={setInvalidRegionInput}
          region={selectedRegion}
          definitionDatasets={draft.definition.datasets}
          catalogDatasets={catalogDatasets}
          preview={preview?.result}
          onChange={updateRepeatRegion}
        />
      )}
    </section>
  );
  const previewParameterInputs = (
    <section aria-label="预览参数" ref={previewParameterSection}>
      <Typography.Text strong style={{ display: 'block', marginTop: 16 }}>预览参数</Typography.Text>
      {draft.definition.parameters.length === 0
        ? <Typography.Text type="secondary">无参数</Typography.Text>
        : <ReportParameterForm definitions={draft.definition.parameters} values={parameters} errors={parameterErrors} disabled={running !== undefined} onChange={setParameters} />}
    </section>
  );
  const worksheetTabs = (
    <WorksheetTabs
      sheets={draft.definition.workbook.sheets}
      activeSheetKey={sheet?.sheetKey}
      editable={canEdit && !formulaPicking}
      renamingSheetKey={renamingSheetKey}
      renamingSheetTitle={renamingSheetTitle}
      onSelect={selectWorksheet}
      onAdd={addWorksheet}
      onStartRename={startRenameWorksheet}
      onRenameTitleChange={setRenamingSheetTitle}
      onCommitRename={commitRenameWorksheet}
      onCancelRename={cancelRenameWorksheet}
      onDelete={deleteWorksheet}
    />
  );

  return <section className="report-designer">
    {navigationGuard.hasRouter && <ReportDraftRouteGuard blocked={blocked} pending={pending} />}
    <div className="report-designer-toolbar">
      <div className="report-designer-heading">
        <ToolbarIconButton tooltip="返回报表列表" aria-label="返回" icon={<ArrowLeftOutlined />} onClick={navigationGuard.onBack} />
        <Typography.Title className="report-designer-title" level={1} ellipsis={{ tooltip: true }}>{draft.definition.title}</Typography.Title>
        <Tag color={editable ? draft.dirty ? 'gold' : 'blue' : reportVersionStatusColor(draft.status)}>{editable ? draft.dirty ? '草稿未保存' : '草稿' : draft.status === 'ARCHIVED' ? '历史版本只读' : `${reportVersionStatusLabel(draft.status)}只读`}</Tag>
      </div>
      <div {...actions.group} className="report-designer-actions" role="group" aria-label="报表操作">
        {draftVersion ? <>
          <ToolbarIconButton tooltip={saveTooltip} hintPlacement={compactToolbar ? 'bottom' : 'top'} aria-label="保存草稿" icon={compactToolbar ? undefined : <SaveOutlined />} loading={saving} type={draft.dirty ? 'primary' : 'default'} disabled={!canSave} aria-keyshortcuts="Control+s Meta+s" onClick={(event) => { if (!actionBusy.current) { actions.remember(event.currentTarget); void save(); } }}>保存草稿</ToolbarIconButton>
          <ToolbarIconButton tooltip="校验报表定义" aria-label="校验" icon={compactToolbar ? undefined : <CheckCircleOutlined />} loading={running === 'validate'} disabled={!canWrite || editing || pending} onClick={(event) => { actions.remember(event.currentTarget); void validate(); }}>校验</ToolbarIconButton>
          {previewButton}
          <ToolbarIconButton tooltip={publishTooltip} aria-label="发布" icon={compactToolbar ? undefined : <SendOutlined />} loading={running === 'publish'} type={activeStage === 'verify' ? 'primary' : 'default'} disabled={!canPublish || editing || draft.dirty || validation?.successful !== true || hasResourceErrors || pending} onClick={() => void publish()}>发布</ToolbarIconButton>
          {versionHistoryButton}
        </> : <>
          {previewButton}
          {canWrite && currentDraft.status === 'PUBLISHED'
            ? canCreateDraftFromCurrentVersion
              ? <Button aria-label="新增版本" type="primary" icon={<PlusOutlined aria-hidden="true" />} loading={creatingDraft} onClick={() => void createNewDraftVersion()}>新增版本</Button>
              : reportDefinition?.currentDraftVersionId !== undefined && reportDefinition.currentDraftVersionId !== null && onOpenDraft !== undefined
                ? <Button type="primary" onClick={() => onOpenDraft(currentDraft.reportId)}>继续编辑草稿</Button>
                : null
            : null}
          {versionHistoryButton}
        </>}
      </div>
    </div>
    <nav className="report-designer-stage-nav" aria-label="报表设计步骤">
      <Button ref={designStageButton} type="text" aria-current={activeStage === 'design' ? 'step' : undefined} onClick={() => showStage('design')}>设计画布</Button>
      <Button type="text" aria-current={activeStage === 'verify' ? 'step' : undefined} disabled={formulaPicking} onClick={() => showStage('verify')}>检查发布条件</Button>
      <Button type="text" aria-current={activeStage === 'preview' ? 'step' : undefined}
        disabled={formulaPicking || !preview} onClick={() => showStage('preview')}>预览结果</Button>
      <Typography.Text role="status" type="secondary">{formulaPicking ? '点选单元格引用 · Enter 应用 · Esc 取消'
        : !editable ? '当前为只读版本' : saving ? '正在保存…' : draft.dirty ? '有未保存的修改'
          : validation?.successful && !hasResourceErrors ? '已通过校验' : '校验和预览会先保存草稿'}</Typography.Text>
      {!singlePanel && activeStage === 'design' && <ToolbarIconButton type="text" aria-pressed={focusMode}
        tooltip={focusMode ? '退出专注模式 (Esc)' : '专注模式，收起两侧面板'} aria-label={focusMode ? '退出专注模式' : '专注模式'}
        icon={focusMode ? <FullscreenExitOutlined /> : <FullscreenOutlined />}
        onClick={() => setCanvasOnly(!canvasOnly)} />}
    </nav>
    {rendererConfigEditing && <Alert type="warning" showIcon message="Renderer 配置尚未应用，请先检查并应用配置后再保存、校验或发布。" />}
    {error && <Alert type="error" showIcon closable message={error} onClose={clearError} />}
    {catalog.checking && <Typography.Text role="status">正在核对已绑定的数据集版本…</Typography.Text>}
    {(catalog.failure !== undefined || catalog.failures.length > 0) && <Alert type="warning" showIcon
      message={catalog.failure !== undefined ? reportDesignerErrorMessage(catalog.failure, '无法加载数据集目录') : catalog.failures.join('；')}
      action={<Button onClick={catalog.retry}>重新加载数据集</Button>} />}
    {rendererCatalogStatus === 'ERROR' && <Alert type="warning" showIcon
      message="报表视图目录加载失败"
      description="自定义视图暂时不可用。重新加载目录会保留当前报表内容。"
      action={<Button onClick={() => setRendererCatalogStatus('LOADING')}>重新加载视图目录</Button>} />}
    {formulaError && <Alert type="error" showIcon message={<span id={formulaErrorId}>{formulaError}</span>} />}
    {warning && <Alert type="warning" showIcon closable message={warning} onClose={() => setWarning(undefined)} />}
    {singlePanel && (
      <Segmented<DesignerPanel>
        className="report-designer-panel-switcher"
        aria-label="报表工作区"
        block
        name={panelGroupName}
        value={activePanel}
        onChange={setActivePanel}
        options={[
          { label: '资源', value: 'resources' },
          { label: '画布', value: 'canvas' },
          { label: '属性', value: 'properties' }
        ]}
      />
    )}
    <div className={`report-designer-main${focusMode || (activeStage !== 'design' && !singlePanel) ? ' report-designer-main--wide' : ''}`}>
      <aside className="report-designer-sidebar" aria-label="资源" hidden={singlePanel ? activePanel !== 'resources' : focusMode || activeStage !== 'design'} onFocusCapture={() => rememberFocusedPanel('resources')}>
        <ReportResourcePanel onLocateReference={canvasAdapter ? locateWorkbookReference : undefined}
          editResource={editResource} key={`${draft.reportId}:${draft.draftVersionId}`} definition={draft.definition} catalogDatasets={catalogDatasets} catalogPage={catalog.page} diagnostics={checkedResources} checkingDatasets={catalog.checking} rendererCatalog={rendererCatalog} rendererCatalogStatus={rendererCatalogStatus} validationIssues={validation?.issues} disabled={!canEdit || formulaPicking} onEditingChange={setRendererConfigEditing} onChange={(nextDefinition) => updateDefinition(() => nextDefinition)} />
      </aside>
      <section ref={workspace} className="report-designer-workspace" aria-label="画布" hidden={singlePanel && activePanel !== 'canvas'} onFocusCapture={() => rememberFocusedPanel('canvas')}>
        {activeStage === 'preview' && <PreviewPanel definition={draft.definition} revisionNo={draft.revisionNo} preview={preview} onExit={returnToDesign} />}
        {activeStage === 'verify' && <ReportPublishReview draft={currentDraft} validation={validation}
          diagnostics={resourceDiagnostics} checking={catalog.checking} editable={canEdit && !pending}
          onReturn={returnToDesign} onSelectSheet={key => {
            returnToDesign();
            selectWorksheet(key);
          }} onEdit={target => {
            setCanvasOnly(false);
            setActiveStage('design');
            setActivePanel('resources');
            editResource.current?.(target);
          }} />}
        <div ref={designPane} className="report-designer-design" hidden={activeStage !== 'design'}>
          {!canvasAdapter ? <>
            <div className="report-designer-canvas report-designer-canvas-state">
              {hasSheets ? canvas.fallback : <Empty description="暂无工作表" />}
            </div>
            {!hasSheets && worksheetTabs}
          </> : <>
            <ReportFormulaBar
              key={`${draft.draftVersionId}:${sheet?.sheetKey}`}
              value={formula}
              errorId={formulaError ? formulaErrorId : undefined}
              address={activeAddress}
              addressRef={addressInput}
              onLocate={locateCell}
              onCancel={restoreFormulaTarget}
              disabled={!canEditFormula}
              referenceInsertion={formulaReferenceInsertion}
              onCommit={updateFormula}
              onEditingChange={handleFormulaEditingChange}
            />
            <ReportFormatToolbar
              compact={compactToolbar}
              style={selectedStyle}
              disabled={!canEdit || formulaPicking}
              hasSelection={hasGridSelection}
              canMerge={canMergeSelection}
              canCopyFormat={cell !== undefined}
              canPasteFormat={copiedStyle !== undefined && hasGridSelection}
              onStyleChange={updateSelectedStyle}
              onCopyFormat={copySelectedFormat}
              onPasteFormat={pasteSelectedFormat}
              onClearFormat={clearSelectedFormat}
              onMerge={mergeSelectedRange}
              onUnmerge={unmergeSelectedRange}
            />
            <FormulaDependencyBar
              dependencies={formulaDependencies}
              workbook={draft.definition.workbook}
              addressIndex={index}
              onSelectCell={selectDependencyCell}
            />
            <div className="report-designer-canvas">
              <SpreadsheetCanvasHost
                adapter={canvasAdapter}
                onMountFailure={adapter ? undefined : canvas.onMountFailure}
                document={draft.definition.workbook}
                highlightedCells={formulaHighlightedCells}
                readOnly={!canEdit || formulaPicking}
                onEvent={onCanvasEvent}
              />
            </div>
            {worksheetTabs}
          </>}
        </div>
      </section>
      <aside className="report-designer-properties" aria-label="属性" hidden={singlePanel ? activePanel !== 'properties' : focusMode || activeStage !== 'design'} onFocusCapture={() => rememberFocusedPanel('properties')}>
        <Typography.Text strong>属性</Typography.Text><ReportPropertyPanel cell={cell} formula={formula} resultSlots={draft.definition.resultSlots} onStyleChange={canEdit && !formulaPicking && canvasAdapter ? updateSelectedStyle : undefined} repeatRegionEditor={repeatRegionEditor} />
        {previewParameterInputs}
      </aside>
    </div>
    <ReportVersionHistoryDrawer
      open={versionHistoryOpen}
      loading={versionHistoryLoading}
      error={versionHistoryError}
      versions={versionHistory}
      currentVersionId={currentDraft.draftVersionId}
      onClose={() => setVersionHistoryOpen(false)}
      onRefresh={() => void loadVersionHistory()}
      onOpenVersion={(version) => void openVersionFromHistory(version)}
    />
  </section>;
}

type ToolbarIconButtonProps = ButtonProps & {
  tooltip: string;
  hintPlacement?: 'bottom' | 'top';
};

function ToolbarIconButton({ tooltip, hintPlacement, ...buttonProps }: ToolbarIconButtonProps) {
  return (
    <Tooltip title={tooltip} placement={hintPlacement} mouseEnterDelay={0} mouseLeaveDelay={0}
      styles={{ root: { pointerEvents: 'none' } }}>
      <span className="report-designer-toolbar-tooltip-target">
        <Button autoInsertSpace={false} {...buttonProps} aria-label={buttonProps['aria-label'] ?? tooltip} />
      </span>
    </Tooltip>
  );
}

function WorksheetTabs({
  sheets,
  activeSheetKey,
  editable,
  renamingSheetKey,
  renamingSheetTitle,
  onSelect,
  onAdd,
  onStartRename,
  onRenameTitleChange,
  onCommitRename,
  onCancelRename,
  onDelete
}: {
  sheets: ReportSheetDefinition[];
  activeSheetKey?: string;
  editable: boolean;
  renamingSheetKey?: string;
  renamingSheetTitle: string;
  onSelect: (sheetKey: string) => void;
  onAdd: () => void;
  onStartRename: (sheet: ReportSheetDefinition) => void;
  onRenameTitleChange: (title: string) => void;
  onCommitRename: (sheetKey: string) => void;
  onCancelRename: () => void;
  onDelete: (sheetKey: string) => void;
}) {
  const canDelete = sheets.length > 1;
  return (
    <div className="report-designer-tabs" aria-label="工作表列表">
      <div className="report-designer-sheet-tabs">
        {sheets.map((sheet) => {
          const isActive = sheet.sheetKey === activeSheetKey;
          const isRenaming = sheet.sheetKey === renamingSheetKey;
          return (
            <div
              className={[
                'report-designer-sheet-tab',
                isActive ? 'report-designer-sheet-tab--active' : undefined
              ].filter(Boolean).join(' ')}
              key={sheet.sheetKey}
            >
              {isRenaming ? (
                <Input
                  aria-label={`工作表名称 ${sheet.title}`}
                  autoFocus
                  className="report-designer-sheet-name-input"
                  size="small"
                  value={renamingSheetTitle}
                  onBlur={() => onCommitRename(sheet.sheetKey)}
                  onChange={(event) => onRenameTitleChange(event.target.value)}
                  onKeyDown={(event) => {
                    if (event.key === 'Escape') {
                      event.preventDefault();
                      onCancelRename();
                    }
                  }}
                  onPressEnter={() => onCommitRename(sheet.sheetKey)}
                />
              ) : (
                <Button
                  className="report-designer-sheet-tab-button"
                  aria-current={isActive ? true : undefined}
                  size="small"
                  type="text"
                  onClick={() => onSelect(sheet.sheetKey)}
                >
                  {sheet.title}
                </Button>
              )}
              {editable && (
                <Dropdown
                  trigger={['click']}
                  menu={{
                    items: [
                      { key: 'rename', icon: <EditOutlined />, label: '重命名工作表' },
                      { key: 'delete', danger: true, disabled: !canDelete, icon: <DeleteOutlined />, label: '删除工作表' }
                    ],
                    onClick: ({ key }) => {
                      if (key === 'rename') {
                        onStartRename(sheet);
                        return;
                      }
                      if (key === 'delete') {
                        onDelete(sheet.sheetKey);
                      }
                    }
                  }}
                >
                  <Button
                    aria-label={`工作表操作 ${sheet.title}`}
                    className="report-designer-sheet-action"
                    icon={<MoreOutlined />}
                    size="small"
                    type="text"
                  />
                </Dropdown>
              )}
            </div>
          );
        })}
        {editable && (
          <Tooltip title="新增工作表" placement="right" mouseEnterDelay={0} mouseLeaveDelay={0}
            styles={{ root: { pointerEvents: 'none' } }}>
            <Button
              aria-label="新增工作表"
              className="report-designer-sheet-add"
              icon={<PlusOutlined />}
              size="small"
              type="text"
              onClick={onAdd}
            />
          </Tooltip>
        )}
      </div>
    </div>
  );
}

function publishButtonTooltip(dirty: boolean, validated: boolean, hasResourceErrors: boolean) {
  if (dirty) return '请先保存草稿';
  if (hasResourceErrors) return '请先处理资源错误';
  if (!validated) return '请先校验通过';
  return '发布当前版本';
}

function FormulaDependencyBar({
  dependencies,
  workbook,
  addressIndex,
  onSelectCell
}: {
  dependencies: ReportExpressionDependency[];
  workbook: ReportWorkbookDocument;
  addressIndex: ReportCellAddressIndex;
  onSelectCell: (cellKey: string) => void;
}) {
  return (
    <div className="report-designer-formula-dependencies" hidden={!dependencies.length} aria-label="公式依赖">
      <Typography.Text strong>公式依赖</Typography.Text>
      {dependencies.length === 0
        ? <Typography.Text className="report-designer-dependency-empty" type="secondary">无依赖</Typography.Text>
        : (
          <Space size={[6, 6]} wrap>
            {dependencies.map((dependency) => dependency.type === 'CELL'
              ? <FormulaDependencyCellButton
                key={formulaDependencyKey(dependency)}
                dependency={dependency}
                workbook={workbook}
                addressIndex={addressIndex}
                onSelectCell={onSelectCell}
              />
              : <FormulaDependencyTag key={formulaDependencyKey(dependency)} dependency={dependency} />)}
          </Space>
        )}
    </div>
  );
}

function FormulaDependencyCellButton({
  dependency,
  workbook,
  addressIndex,
  onSelectCell
}: {
  dependency: Extract<ReportExpressionDependency, { type: 'CELL' }>;
  workbook: ReportWorkbookDocument;
  addressIndex: ReportCellAddressIndex;
  onSelectCell: (cellKey: string) => void;
}) {
  const location = findCellByKey(workbook, dependency.cellKey);
  const address = location === undefined
    ? addressIndex.cellKeyToAddress[dependency.cellKey]
    : formatCellAddress(location.cell.position);
  const label = location === undefined ? humanizeKey(dependency.cellKey) : cellDisplayName(location.cell);
  const sheetTitle = location === undefined
    ? undefined
    : workbook.sheets.find((sheet) => sheet.sheetKey === location.sheetKey)?.title;
  const tooltip = [
    `实际编码: ${dependency.cellKey}`,
    address === undefined ? undefined : `当前坐标: ${address}`,
    sheetTitle === undefined ? undefined : `工作表: ${sheetTitle}`
  ].filter(Boolean).join(' / ');
  const accessibleAddress = address === undefined ? '' : ` ${address}`;
  return (
    <Tooltip title={tooltip} mouseEnterDelay={0} mouseLeaveDelay={0}>
      <Button
        className="report-designer-dependency-pill report-designer-dependency-pill--cell"
        size="small"
        type="text"
        disabled={location === undefined}
        aria-label={`定位依赖 ${label}${accessibleAddress}`}
        onClick={() => onSelectCell(dependency.cellKey)}
      >
        <span>{label}</span>
        {address !== undefined && <span className="report-designer-dependency-address">{accessibleAddress}</span>}
      </Button>
    </Tooltip>
  );
}

function FormulaDependencyTag({ dependency }: { dependency: Exclude<ReportExpressionDependency, { type: 'CELL' }> }) {
  const label = dependencyLabel(dependency);
  return (
    <Tooltip title={dependencyTooltip(dependency)} mouseEnterDelay={0} mouseLeaveDelay={0}>
      <Tag className="report-designer-dependency-tag">{label}</Tag>
    </Tooltip>
  );
}

function ReportVersionHistoryDrawer({
  open,
  loading,
  error,
  versions,
  currentVersionId,
  onClose,
  onRefresh,
  onOpenVersion
}: {
  open: boolean;
  loading: boolean;
  error?: string;
  versions: ReportVersionSummary[];
  currentVersionId: string;
  onClose: () => void;
  onRefresh: () => void;
  onOpenVersion: (version: ReportVersionSummary) => void;
}) {
  return (
    <Drawer
      title="版本历史"
      open={open}
      onClose={onClose}
      width={520}
      destroyOnClose
      extra={<Button size="small" loading={loading} onClick={onRefresh}>刷新</Button>}
    >
      <Space direction="vertical" size={12} style={{ width: '100%' }}>
        {error && <Alert type="warning" showIcon message={error} />}
        <Spin spinning={loading}>
          {versions.length === 0 ? (
            <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无版本记录" />
          ) : (
            <div className="report-designer-version-history-list">
              {versions.map((version) => {
                const isCurrent = version.id === currentVersionId;
                return (
                  <div className="report-designer-version-history-item" key={version.id}>
                    <div className="report-designer-version-history-meta">
                      <Space size={6} wrap>
                        <Typography.Text strong>版本 {version.revisionNo}</Typography.Text>
                        <Tag color={reportVersionStatusColor(version.status)}>{reportVersionStatusLabel(version.status)}</Tag>
                      </Space>
                      <Typography.Text type="secondary">行版本 {version.versionNo}</Typography.Text>
                    </div>
                    <Button
                      type="link"
                      size="small"
                      disabled={isCurrent}
                      onClick={() => onOpenVersion(version)}
                    >
                      {isCurrent ? '当前正在查看' : reportVersionActionLabel(version.status)}
                    </Button>
                  </div>
                );
              })}
            </div>
          )}
        </Spin>
      </Space>
    </Drawer>
  );
}

function ReportDesignerTerminalState({ type, title, message, onBack, onRetry }: {
  type: 'info' | 'error'; title: string; message: string; onBack?: () => void; onRetry?: () => void;
}) {
  return <section className="report-designer-terminal">
    <Alert
      type={type}
      showIcon
      message={<h1 style={{ margin: 0, font: 'inherit' }}>{title}</h1>}
      description={message}
      action={(onRetry || onBack) && <Space wrap>
        {onRetry && <Button type="primary" onClick={onRetry}>重试读取报表设计</Button>}
        {onBack && <Button onClick={onBack}>返回报表列表</Button>}
      </Space>}
    />
  </section>;
}

function PreviewRenderer(props: ReportRendererHostProps) {
  const renderer = useReportWorkspaceModule(loadReportPreview, '预览视图', props.snapshot.id);
  return renderer.value ? <renderer.value.ReportRendererHost {...props} /> : renderer.fallback;
}

function PreviewPanel({
  definition,
  revisionNo,
  preview,
  onExit
}: {
  definition: ReportDefinitionPayload;
  revisionNo: number;
  preview?: DesignerPreviewState;
  onExit: () => void;
}) {
  const { message } = useFeedback();

  async function copyPreviewValue(label: string, text: string) {
    try {
      await navigator.clipboard.writeText(text);
      message.success(`已复制 ${label}`);
    } catch {
      message.warning('复制失败，请手动选中内容复制');
    }
  }

  if (preview === undefined) {
    return (
      <div className="report-designer-preview">
        <PreviewPanelHeader onExit={onExit} />
        <Empty description="暂无预览结果" />
      </div>
    );
  }

  const snapshot = previewSnapshot(definition, preview);
  const cellEntries = Object.entries(preview.result.cellValues);
  const regions = Object.values(preview.result.regionResults);
  const issueGroups = groupIssues(preview.result.diagnostics, definition);
  const detailCount = cellEntries.length + regions.length + preview.result.diagnostics.length;
  return (
    <div className="report-designer-preview">
      <PreviewPanelHeader onExit={onExit} summary={`${cellEntries.length} 个动态单元格 · ${regions.length} 个重复区域`} />
      <section className="report-designer-preview-rendered" aria-label="用户呈现预览">
        <PreviewRenderer
          definition={definition}
          revisionNo={revisionNo}
          snapshot={snapshot}
          commands={previewSnapshotCommands}
          mode="preview"
        />
      </section>
      <Collapse
        className="report-designer-preview-details"
        items={[{
          key: 'calculation-details',
          label: <Space size={8}><span>计算明细</span><Tag>{detailCount}</Tag></Space>,
          children: (
            <div className="report-designer-preview-detail-body">
              <section className="report-designer-preview-section">
                <PreviewSectionHeader title="单元格值" count={cellEntries.length} />
                {cellEntries.length === 0 ? (
                  <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="无单元格结果" />
                ) : (
                  <div className="report-designer-preview-cells">
                    {cellEntries.map(([cellKey, value]) => {
                      const label = humanizeKey(cellKey);
                      const text = scalarText(value);
                      return (
                        <div className="report-designer-preview-cell-card" key={cellKey}>
                          <div className="report-designer-preview-cell-head">
                            <Tooltip title={cellKey}>
                              <Typography.Text type="secondary" ellipsis>{label}</Typography.Text>
                            </Tooltip>
                            <Tooltip title="复制">
                              <Button
                                aria-label={`复制 ${label}`}
                                icon={<CopyOutlined />}
                                size="small"
                                type="text"
                                onClick={() => void copyPreviewValue(label, text)}
                              />
                            </Tooltip>
                          </div>
                          <PreviewScalarText value={value} />
                        </div>
                      );
                    })}
                  </div>
                )}
              </section>
              <section className="report-designer-preview-section">
                <PreviewSectionHeader title="重复区域" count={regions.length} />
                {regions.length === 0 ? (
                  <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="无重复区域结果" />
                ) : regions.map((region) => (
                  <PreviewRepeatRegion key={region.regionKey} region={region} />
                ))}
              </section>
              <section className="report-designer-preview-section">
                <PreviewSectionHeader title="校验问题" count={preview.result.diagnostics.length} />
                {preview.result.diagnostics.length === 0 ? (
                  <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="无问题" />
                ) : Object.entries(issueGroups).map(([group, issues]) => (
                  <section className="report-designer-preview-issues" key={group}>
                    <Typography.Text strong>{group}</Typography.Text>
                    {issues.map((issue) => (
                      <Alert key={`${issue.location}-${issue.code}`} type="warning" message={`${issue.location}: ${issue.message}`} />
                    ))}
                  </section>
                ))}
              </section>
            </div>
          )
        }]}
      />
    </div>
  );
}

function PreviewPanelHeader({ onExit, summary }: { onExit: () => void; summary?: string }) {
  return (
    <header className="report-designer-preview-header">
      <div>
        <Typography.Title level={2} tabIndex={-1} data-report-stage-title>预览结果</Typography.Title>
        {summary && <Typography.Text type="secondary">{summary}</Typography.Text>}
      </div>
      <Button onClick={onExit}>返回设计</Button>
    </header>
  );
}

function previewSnapshot(definition: ReportDefinitionPayload, preview: DesignerPreviewState): ReportSnapshotView {
  return {
    id: 'PREVIEW',
    executionId: 'PREVIEW',
    reportDefinitionId: preview.reportId,
    reportVersionId: preview.reportVersionId,
    presentation: definition.presentation,
    manifest: {
      schemaVersion: 1,
      executionId: 'PREVIEW',
      reportDefinitionId: preview.reportId,
      reportVersionId: preview.reportVersionId,
      definitionContentDigest: preview.definitionContentDigest,
      compiledPlanDigest: 'PREVIEW',
      compilerVersion: 'preview',
      executedAt: preview.createdAt,
      zoneId: definition.zoneId,
      locale: definition.locale,
      datasetExecutionStamps: preview.result.datasetExecutionStamps,
      slotSchemas: previewSlotSchemas(preview.result.slotResults),
      repeatRegionRowCounts: Object.fromEntries(
        Object.entries(preview.result.regionResults).map(([regionKey, region]) => [
          regionKey,
          String(region.rows.length)
        ])
      ),
      encodedPayloadBytes: '0'
    },
    cellValues: preview.result.cellValues,
    regionResults: preview.result.regionResults,
    slotResults: preview.result.slotResults,
    createdAt: preview.createdAt
  };
}

function previewSlotSchemas(slots: Record<string, ReportSlotView>): Record<string, string[]> {
  return Object.fromEntries(Object.entries(slots).flatMap(([slotKey, slot]) => {
    if (slot.type !== 'TABLE') {
      return [];
    }
    if ('columns' in slot.value) {
      return [[slotKey, slot.value.columns.map((column) => column.columnKey)]];
    }
    return [[slotKey, repeatRegionColumns(slot.value.rows)]];
  }));
}


function PreviewSectionHeader({ title, count }: { title: string; count: number }) {
  return (
    <div className="report-designer-preview-section-head">
      <Typography.Title level={3}>{title}</Typography.Title>
      <Tag>{count}</Tag>
    </div>
  );
}

function PreviewRepeatRegion({
  region
}: {
  region: ReportPreviewResult['regionResults'][string];
}) {
  const columns = repeatRegionColumns(region.rows);
  const aggregates = Object.entries(region.regionAggregates);
  const minWidth = previewRepeatTableMinWidth(columns.length);
  return (
    <section className="report-designer-preview-region">
      <div className="report-designer-preview-region-head">
        <div>
          <Typography.Text strong>{region.regionKey}</Typography.Text>
          <Typography.Text type="secondary">{region.rows.length} 行</Typography.Text>
        </div>
        {aggregates.length > 0 && (
          <div className="report-designer-preview-aggregates">
            {aggregates.map(([key, value]) => (
              <span key={key}><Typography.Text type="secondary">{humanizeKey(key)}</Typography.Text> {scalarText(value)}</span>
            ))}
          </div>
        )}
      </div>
      {region.rows.length === 0 ? (
        <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="无行" />
      ) : (
        <div className="report-designer-preview-table-scroll" role="region" aria-label={`${region.regionKey} 表格滚动区域`} tabIndex={0}>
          <table className="report-designer-preview-table" aria-label={`${region.regionKey} 预览表格`} style={{ minWidth }}>
            <thead>
              <tr>
                <th style={{ minWidth: 72 }}>行号</th>
                <th style={{ minWidth: 120 }}>行键</th>
                {columns.map((column) => (
                  <th key={column} style={{ minWidth: PREVIEW_REPEAT_COLUMN_MIN_WIDTH }}>
                    <Tooltip title={column}>
                      <span>{humanizeKey(column)}</span>
                    </Tooltip>
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {region.rows.map((row) => {
                const values = repeatRegionRowValues(row);
                return (
                  <tr key={`${region.regionKey}-${row.rowIndex}`}>
                    <td>{row.rowIndex + 1}</td>
                    <PreviewTableCell value={row.rowKey} />
                    {columns.map((column) => <PreviewTableCell key={column} value={values[column]} />)}
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}

function PreviewTableCell({ value }: { value: ReportScalar | null | undefined }) {
  const text = scalarText(value);
  return (
    <Tooltip title={text} mouseEnterDelay={0} mouseLeaveDelay={0}>
      <td>
        <Typography.Text className={previewScalarClassName(value)} ellipsis>{text}</Typography.Text>
      </td>
    </Tooltip>
  );
}

function PreviewScalarText({ value }: { value: ReportScalar | null | undefined }) {
  const text = scalarText(value);
  return (
    <Tooltip title={text} mouseEnterDelay={0} mouseLeaveDelay={0}>
      <Typography.Text className={previewScalarClassName(value)} ellipsis>{text}</Typography.Text>
    </Tooltip>
  );
}

function repeatRegionColumns(rows: ReportPreviewResult['regionResults'][string]['rows']) {
  const keys: string[] = [];
  for (const row of rows) {
    for (const key of Object.keys(repeatRegionRowValues(row))) {
      if (!keys.includes(key)) keys.push(key);
    }
  }
  return keys;
}

function previewRepeatTableMinWidth(columnCount: number): number {
  return (columnCount + 2) * PREVIEW_REPEAT_COLUMN_MIN_WIDTH;
}

function repeatRegionRowValues(
  row: ReportPreviewResult['regionResults'][string]['rows'][number]
): Record<string, ReportScalar> {
  return { ...row.sourceValues, ...row.calculatedCells };
}

function humanizeKey(key: string): string {
  return key.replace(/[_-]+/g, ' ').trim() || key;
}

function cellDisplayName(cell: ReportCellDefinition): string {
  const label = cell.label?.trim();
  if (label) {
    return label;
  }
  if (cell.literal?.type === 'TEXT' && cell.literal.value.trim()) {
    return cell.literal.value.trim();
  }
  return humanizeKey(cell.cellKey);
}

function dependencyLabel(dependency: Exclude<ReportExpressionDependency, { type: 'CELL' }>): string {
  switch (dependency.type) {
    case 'PARAMETER':
      return `参数 ${dependency.parameterKey}`;
    case 'DATASET_FIELD':
      return `数据集 ${dependency.datasetKey}.${dependency.fieldKey}`;
    case 'ROW_FIELD':
      return dependency.regionKey === undefined || dependency.regionKey === null
        ? `行字段 ${dependency.fieldKey}`
        : `行字段 ${dependency.regionKey}.${dependency.fieldKey}`;
    case 'METRIC':
      return `指标 ${dependency.metricId ?? dependency.metricVersionId ?? '未绑定'}`;
    case 'NODE':
      return `节点 ${dependency.nodeKey}`;
    case 'LOOKUP_INDEX':
      return `索引 ${dependency.indexKey}`;
  }
}

function dependencyTooltip(dependency: Exclude<ReportExpressionDependency, { type: 'CELL' }>): string {
  switch (dependency.type) {
    case 'PARAMETER':
      return `实际编码: PARAM(${dependency.parameterKey})`;
    case 'DATASET_FIELD':
      return `实际编码: ${dependency.datasetKey}.${dependency.fieldKey}`;
    case 'ROW_FIELD':
      return dependency.regionKey === undefined || dependency.regionKey === null
        ? `实际编码: ROW.${dependency.fieldKey}`
        : `实际编码: ${dependency.regionKey}.${dependency.fieldKey}`;
    case 'METRIC':
      return `实际编码: METRIC(${dependency.metricId ?? dependency.metricVersionId ?? ''})`;
    case 'NODE':
      return `实际编码: NODE(${dependency.nodeKey})`;
    case 'LOOKUP_INDEX':
      return `实际编码: LOOKUP_INDEX(${dependency.indexKey})`;
  }
}

function formulaDependencyKey(dependency: ReportExpressionDependency): string {
  switch (dependency.type) {
    case 'CELL':
      return `cell:${dependency.cellKey}`;
    case 'PARAMETER':
      return `parameter:${dependency.parameterKey}`;
    case 'DATASET_FIELD':
      return `dataset:${dependency.datasetKey}:${dependency.fieldKey}`;
    case 'ROW_FIELD':
      return `row:${dependency.regionKey ?? ''}:${dependency.fieldKey}`;
    case 'METRIC':
      return `metric:${dependency.metricId ?? ''}:${dependency.metricVersionId ?? ''}`;
    case 'NODE':
      return `node:${dependency.nodeKey}`;
    case 'LOOKUP_INDEX':
      return `lookup-index:${dependency.indexKey}`;
  }
}

function isMultiCellRange(range: ReportGridRange): boolean {
  const normalized = normalizeGridRange(range);
  return normalized.startRowIndex !== normalized.endRowIndex
    || normalized.startColumnIndex !== normalized.endColumnIndex;
}

function gridRangeFromPosition(position: { rowIndex: number; columnIndex: number }): ReportGridRange {
  return {
    startRowIndex: position.rowIndex,
    startColumnIndex: position.columnIndex,
    endRowIndex: position.rowIndex,
    endColumnIndex: position.columnIndex
  };
}

function defaultSelectionForSheet(sheet: ReportSheetDefinition): ReportCanvasSelection {
  const firstCell = sheet.cells[0];
  if (firstCell === undefined) {
    return {
      sheetKey: sheet.sheetKey,
      range: {
        startRowIndex: 0,
        startColumnIndex: 0,
        endRowIndex: 0,
        endColumnIndex: 0
      }
    };
  }
  return {
    sheetKey: sheet.sheetKey,
    activeCellKey: firstCell.cellKey,
    range: gridRangeFromPosition(firstCell.position)
  };
}

function createEmptyWorksheet(workbook: ReportWorkbookDocument): ReportSheetDefinition {
  const sequence = nextWorksheetSequence(workbook);
  return {
    sheetKey: `sheet_${sequence}`,
    title: `工作表 ${sequence}`,
    cells: [],
    mergedRanges: [],
    repeatRegions: []
  };
}

function nextWorksheetSequence(workbook: ReportWorkbookDocument): number {
  const usedSheetKeys = new Set(workbook.sheets.map((sheet) => sheet.sheetKey));
  const usedTitles = new Set(workbook.sheets.map((sheet) => sheet.title));
  let sequence = workbook.sheets.length + 1;
  while (usedSheetKeys.has(`sheet_${sequence}`) || usedTitles.has(`工作表 ${sequence}`)) {
    sequence += 1;
  }
  return sequence;
}

function nextRepeatRegionAnchor(sheet: ReportSheetDefinition): { rowIndex: number; columnIndex: number } {
  const lastCellRow = sheet.cells.reduce((lastRow, cell) => Math.max(lastRow, cell.position.rowIndex), -1);
  const lastRegionRow = sheet.repeatRegions.reduce((lastRow, region) => Math.max(
    lastRow,
    region.headerBand?.endRowIndex ?? -1,
    region.itemBand.endRowIndex,
    region.groupHeaderBand?.endRowIndex ?? -1,
    region.groupFooterBand?.endRowIndex ?? -1,
    region.footerBand?.endRowIndex ?? -1
  ), -1);
  return { rowIndex: Math.max(lastCellRow, lastRegionRow) + 1, columnIndex: 0 };
}

function cellFromSelection(document: ReportWorkbookDocument, selection: ReportCanvasSelection): ReportCellDefinition | undefined {
  return selectedCell(document, selection.sheetKey, selection.activeCellKey)
    ?? document.sheets
      .find((sheet) => sheet.sheetKey === selection.sheetKey)
      ?.cells.find((cell) => cell.position.rowIndex === selection.range.startRowIndex
        && cell.position.columnIndex === selection.range.startColumnIndex);
}

function sameSelectionTarget(current: ReportCanvasSelection, target: ReportCanvasSelection): boolean {
  return current.sheetKey === target.sheetKey
    && ((current.activeCellKey !== undefined && current.activeCellKey === target.activeCellKey) || sameGridRange(current.range, target.range));
}

function sameGridRange(current: ReportCanvasSelection['range'], target: ReportCanvasSelection['range']): boolean {
  return current.startRowIndex === target.startRowIndex
    && current.startColumnIndex === target.startColumnIndex
    && current.endRowIndex === target.endRowIndex
    && current.endColumnIndex === target.endColumnIndex;
}

function formulaReferenceSelectionIdentity(selection: ReportCanvasSelection): string {
  const range = normalizeGridRange(selection.range);
  return [
    selection.sheetKey,
    selection.activeCellKey ?? '',
    range.startRowIndex,
    range.startColumnIndex,
    range.endRowIndex,
    range.endColumnIndex
  ].join(':');
}

function groupIssues(
  issues: ReportPreviewResult['diagnostics'],
  definition: ReportDefinitionPayload
): Record<string, typeof issues> {
  const sheetKeys = new Set(definition.workbook.sheets.map((sheet) => sheet.sheetKey));
  const cellKeys = new Set(definition.workbook.sheets.flatMap((sheet) => sheet.cells.map((cell) => cell.cellKey)));
  const regionKeys = new Set(definition.workbook.sheets.flatMap((sheet) => sheet.repeatRegions.map((region) => region.regionKey)));
  const slotKeys = new Set(definition.resultSlots.map((slot) => slot.slotKey));
  return issues.reduce<Record<string, typeof issues>>((groups, issue) => {
    const category = sheetKeys.has(issue.location) ? 'sheetKey'
      : cellKeys.has(issue.location) ? 'cellKey'
        : regionKeys.has(issue.location) ? 'regionKey'
          : slotKeys.has(issue.location) ? 'slotKey'
            : '其他';
    const key = `${category}: ${issue.location || '未定位'}`;
    groups[key] = [...(groups[key] ?? []), issue];
    return groups;
  }, {});
}

function scalarText(value: ReportScalar | null | undefined): string {
  if (value === null || value === undefined || value.type === 'NULL') return '';
  if (value.type === 'ERROR') return value.message;
  return String(value.value);
}

function previewScalarClassName(value: ReportScalar | null | undefined): string {
  return [
    'report-designer-preview-scalar',
    value?.type === 'NUMBER' ? 'report-designer-preview-scalar--number' : undefined,
    value?.type === 'DATE' || value?.type === 'DATETIME' ? 'report-designer-preview-scalar--date' : undefined,
    value?.type === 'BOOLEAN' ? 'report-designer-preview-scalar--boolean' : undefined,
    value?.type === 'ERROR' ? 'report-designer-preview-scalar--error' : undefined
  ].filter(Boolean).join(' ');
}

function reportWorkbookModelErrorMessage(error: unknown): string {
  if (error instanceof Error && error.message === 'REPORT_REPEAT_REGION_CROSS_BOUNDARY_MERGE') {
    return '不能跨重复区域边界合并单元格。';
  }
  return error instanceof Error ? error.message : '画布操作失败';
}

function repeatRegionModelErrorMessage(error: unknown): string {
  if (!(error instanceof Error)) {
    return '重复区域操作失败';
  }
  if (error.message === 'REPORT_REPEAT_REGION_INVALID_BAND') {
    return '行数无效或分带与分组行重叠，请调整行数。';
  }
  if (error.message === 'REPORT_REPEAT_REGION_CROSS_BOUNDARY_MERGE') {
    return '重复区域不能跨越合并单元格边界，请选择普通空白行后再添加。';
  }
  if (error.message === 'REPORT_REPEAT_REGION_OVERLAP') {
    return '重复区域不能与已有重复区域占用同一行带，请选择其他空白行。';
  }
  if (error.message === 'REPORT_REPEAT_REGION_NESTED') {
    return '暂不支持嵌套重复区域，请选择已有重复区域外的空白行。';
  }
  if (error.message === 'REPORT_REPEAT_REGION_INVALID_ROW_SCOPE') {
    return '重复区域公式只能引用当前区域行字段。';
  }
  return error.message;
}

function reportDesignerErrorMessage(error: unknown, fallback: string): string {
  if (error instanceof ApiError) {
    if (error.code === 'BI_DEPENDENCY_UNAVAILABLE') {
      return 'BI 数据集依赖不可用：请确认绑定的数据集已启用、存在当前发布版本，且底层查询或数据源仍然可用。';
    }
    if (error.code === 'BI_QUERY_UNAVAILABLE') {
      return 'BI 数据集底层查询不可用：请检查数据集引用的查询是否已发布、启用，且数据源连接可用。';
    }
    if (error.code === 'BI_SCHEMA_CHANGED') {
      return 'BI 数据集结构已变化：请重新选择数据集字段或发布兼容的数据集版本后再预览。';
    }
    if (error.code === 'BI_DATASET_PARAMETER_MISSING') {
      return 'BI 数据集缺少必填参数：请补全报表参数绑定或预览参数。';
    }
    if (error.code === 'BI_DATASET_FILTER_INVALID') {
      return 'BI 数据集筛选参数不合法：请检查参数类型、取值范围和绑定关系。';
    }
    if (error.code === 'REPORT_LIMIT_EXCEEDED') {
      return '报表超出限制，请检查数据集最大行数、重复区域和工作簿大小。';
    }
    if (error.code === 'REPORT_INVALID_REQUEST') {
      return '预览请求参数不合法，请刷新页面后重试。';
    }
    if (error.code === 'REPORT_DEPENDENCY_CHANGED') {
      return '报表依赖已变化，请重新校验后再发布。';
    }
    if (error.code === 'REPORT_STATE_CONFLICT' && error.message === 'REPORT_MANAGED_RELEASE_REQUIRED') {
      return '此报表由发布中心管理，无法直接发布。草稿已保留。';
    }
    if (error.code === 'REPORT_OPTIMISTIC_LOCK') {
      return '草稿已被其他操作更新，请刷新后重试。';
    }
    if (error.message === 'BI Dataset dependency is unavailable') {
      return 'BI 数据集依赖不可用：请确认绑定的数据集已启用、存在当前发布版本，且底层查询或数据源仍然可用。';
    }
    return error.message || fallback;
  }
  return error instanceof Error ? error.message : fallback;
}

function SelectRegion({ value, regions, onChange }: { value?: string; regions: Array<{ regionKey: string }>; onChange: (value: string) => void }) {
  return <Select showSearch optionFilterProp="label" style={{ width: '100%', minWidth: 0 }} placeholder="请选择重复区域" notFoundContent="暂无重复区域" aria-label="重复区域" value={value} options={regions.map((region) => ({ value: region.regionKey, label: region.regionKey }))} onChange={onChange} />;
}

function gridSize(sheet: ReportSheetDefinition) {
  const extent = { ...initialReportGridSize };
  for (const { position } of sheet.cells) {
    extent.rows = Math.max(extent.rows, position.rowIndex + 1);
    extent.columns = Math.max(extent.columns, position.columnIndex + 1);
  }
  return extent;
}
