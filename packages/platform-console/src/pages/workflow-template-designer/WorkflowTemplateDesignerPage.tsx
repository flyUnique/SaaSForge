import { ActionPopconfirm } from '../../shared/design/ActionPopconfirm';
import { ConsolePageHeader } from '../../shared/design/ConsolePageHeader';
import { formatDateTime } from '../../shared/utils/dateTime';
import { useWorkflowTemplateAuthoring } from '../../features/workflow-designer/useWorkflowTemplateAuthoring';
import {
  useWorkflowDesignerResources,
  type RemoteState,
  type RemoteResource
} from '../../features/workflow-designer/useWorkflowDesignerResources';
import { WorkflowFieldDraftContext } from '../../features/workflow-designer/WorkflowFieldDraftContext';
import { Alert, Button, Select, Space, Spin, Typography } from 'antd';
import { useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { useLocation, useNavigate, useParams } from 'react-router-dom';

import type {
  WorkflowRunRuntime,
  WorkflowTemplateScope,
  WorkflowTemplateValidationError
} from '../../entities/workflow/types';
import type { AgentCapability, AgentDefinitionSummary } from '../../entities/agent/types';
import { usePermission } from '../../features/permissions/usePermission';
import { HTTP_PROFILE_REQUIREMENT, useHttpProfileAccess } from '../../features/http-profiles/useHttpProfileAccess';
import { DraftRouteGuard, useDraftNavigationGuard } from '../../shared/hooks/useDraftNavigationGuard';
import { DetailDrawer } from '../../shared/design/DetailDrawer';
import { WorkflowDesignerHeader } from '../../features/workflow-designer/WorkflowDesignerHeader';
import { WorkflowEdgeInspector } from '../../features/workflow-designer/WorkflowEdgeInspector';
import { WorkflowDesignerRunInspector } from '../../features/workflow-designer/WorkflowDesignerRunInspector';
import { WorkflowDesignerNodeTestPanel } from '../../features/workflow-designer/WorkflowDesignerNodeTestPanel';
import { useWorkflowDesignerViewport } from '../../features/workflow-designer/useWorkflowDesignerViewport';
import { workflowDesignerReason } from '../../features/workflow-designer/workflowDesignerReason';
import { buildWorkflowRuntimeOverlay } from '../../features/workflow-designer/workflowRuntimeOverlay';
import { WorkflowNodeInspector } from '../../features/workflow-designer/WorkflowNodeInspector';
import {
  CozeWorkflowDesigner,
  type CozeWorkflowDesignerHandle
} from '../../features/workflow-designer/CozeWorkflowDesigner';
import { addNodeAfterSelection } from '../../features/workflow-designer/workflowGraphDocument';
import type {
  WorkflowDesignerDiagnostic,
  WorkflowDesignerDocument,
  WorkflowDesignerFocusRequest,
  WorkflowDesignerSelection,
  WorkflowUnavailableNodeTypes
} from '../../features/workflow-designer/workflowDesignerModel';
import { primaryOutputPort } from '../../features/workflow-designer/workflowConnectionPolicy';

import './WorkflowTemplateDesignerPage.css';

type DesignerDrawer = 'issues' | 'trial';

export function WorkflowTemplateDesignerPage() {
  useWorkflowDesignerViewport();
  const navigate = useNavigate();
  const location = useLocation();
  const requestedReturnTo: unknown = location.state?.returnTo;
  const returnTo = typeof requestedReturnTo === 'string'
    && /^\/platform\/workflow-templates(?:\?[^#]*)?$/.test(requestedReturnTo)
    ? requestedReturnTo
    : '/platform/workflow-templates';
  const canEdit = usePermission(['workflow:template:edit']);
  const { canSelectInWorkflow: canUseHttpProfiles } = useHttpProfileAccess();
  const canReadHistory = usePermission(['workflow:run:runtime-read']);
  const params = useParams<{ flowCode: string; version: string }>();
  const routeParams = useMemo(
    () => parseRouteParams(params.flowCode, params.version, new URLSearchParams(location.search).get('metadataScope')),
    [params.flowCode, params.version, location.search]
  );
  const [selection, setSelection] = useState<WorkflowDesignerSelection>({ type: 'none' });
  const [focusRequest, setFocusRequest] = useState<WorkflowDesignerFocusRequest>();
  const [fieldFocus, setFieldFocus] = useState<{ field?: string; requestId: number }>();
  const [historyRuntime, setHistoryRuntime] = useState<WorkflowRunRuntime>();
  const historyOverlay = useMemo(() => historyRuntime ? buildWorkflowRuntimeOverlay(historyRuntime) : undefined, [historyRuntime]);
  const [drawer, setDrawer] = useState<DesignerDrawer>();
  const [canvasError, setCanvasError] = useState<string>();
  const [readingCanvas, setReadingCanvas] = useState(false);
  const commandInFlight = useRef(false);
  const commandRef = useRef<{ check: () => Promise<unknown>; save: () => Promise<unknown>; publish: () => Promise<unknown> }>();
  const trialOpener = useRef<HTMLButtonElement | null>(null);
  const focusAfterClose = useRef<{ drawer: DesignerDrawer; focus: () => void }>();
  const cozeDesignerRef = useRef<CozeWorkflowDesignerHandle>(null);
  const canvasBodyRef = useRef<HTMLDivElement>(null);
  const {
    feedbackError, template, document, fieldDrafts, updateFieldDraft, discardFieldDrafts, backendValidation, validationFailed,
    loading, saving, validating, publishing, confirmingPublish, publishCandidate, copying,
    loadError, dirty, operationError, recoverableDraft, recoverySavedAt, snapshots, recoveryKey, setRecoveryKey, storageWarning, loadGeneration, draftKey, sessionVersion,
    dataAnalysis, fieldDiagnostics, localDiagnostics, editable, readOnly,
    loadTemplate, updateDocument, updateFlowName, updateNode, updateEdge, handleRemoveNodePort,
    runBackendValidation, handleSaveDraft, handlePublish, cancelPublish, confirmPublish,
    handleCreateVersion, restoreDraft, ignoreDraft, reloadServerVersion
  } = useWorkflowTemplateAuthoring({
    target: routeParams,
    canEdit,
    onShowIssues: (diagnostic) => {
      if (diagnostic && document) {
        const item = diagnosticDisplayItem(diagnostic, document);
        if (item.selection) {
          focusDiagnostic(item.selection, item.field);
          return;
        }
      }
      setDrawer('issues');
    },
    onSelectionChange: setSelection,
    onCreated: (draft) => navigate(`/platform/workflow-templates/${encodeURIComponent(draft.flowCode)}/versions/${draft.version}/designer?metadataScope=${draft.metadataScope}`, { state: { returnTo } }),
    onLoaded: () => {
      setDrawer(undefined);
      trialOpener.current = null;
      focusAfterClose.current = undefined;
      setCanvasError(undefined);
      setSelection({ type: 'none' });
      setFocusRequest(undefined);
      setFieldFocus(undefined);
    }
  });
  useLayoutEffect(() => {
    commandRef.current = { check: runBackendValidation, save: handleSaveDraft, publish: handlePublish };
  });

  async function runCanvasCommand(command: 'check' | 'save' | 'publish') {
    if (commandInFlight.current) return;
    commandInFlight.current = true;
    setReadingCanvas(true);
    try {
      setCanvasError(undefined);
      await cozeDesignerRef.current?.flush();
      setReadingCanvas(false);
      await commandRef.current?.[command]();
    } catch (error) {
      setCanvasError(error instanceof Error ? error.message : '无法读取当前画布。');
    } finally {
      commandInFlight.current = false;
      setReadingCanvas(false);
    }
  }

  const guard = useDraftNavigationGuard(dirty || saving || publishing, () => navigate(returnTo, { state: { restoreListLink: true } }), { pending: saving || publishing });
  useEffect(() => { setHistoryRuntime(undefined); }, [draftKey]);

  useEffect(() => {
    if (!document || selection.type === 'none') {
      return;
    }
    if (selection.type === 'node' && !document.nodes.some((node) => node.nodeKey === selection.nodeKey)) {
      setSelection({ type: 'none' });
    }
    if (selection.type === 'edge' && !document.edges.some((edge) => edge.edgeKey === selection.edgeKey)) {
      setSelection({ type: 'none' });
    }
  }, [document, selection]);

  const selectedAgentDefinitionId = useMemo(() => {
    if (!document || selection.type !== 'node') {
      return undefined;
    }
    const node = document.nodes.find((candidate) => candidate.nodeKey === selection.nodeKey);
    const definitionId = node?.nodeType === 'AGENT' ? node.config.agentDefinitionId : undefined;
    return typeof definitionId === 'string' || typeof definitionId === 'number'
      ? String(definitionId)
      : undefined;
  }, [document, selection]);

  const {
    designerCatalog, designerCatalogLoading, agentDefinitions, agentCapabilities,
    agentDefinitionsLoading, agentCapabilityLoading, agentReleases, inspectorCatalog,
    loadDesignerCatalog, loadAgentDefinitions, loadAgentCapabilities, loadAgentReleases
  } = useWorkflowDesignerResources({ metadataScope: routeParams?.metadataScope, selectedAgentDefinitionId, loadGeneration, sessionVersion });

  const contractErrors = (dataAnalysis.analysis?.diagnostics ?? []).map((error) => ({ ...error, message: workflowDesignerReason(error.code) !== error.code ? workflowDesignerReason(error.code)! : error.message }));
  const combinedBackendErrors = [...new Map([...(backendValidation?.errors ?? []), ...contractErrors].map((error) => [JSON.stringify(error), error])).values()];
  const issueCount = localDiagnostics.length + combinedBackendErrors.length + Number(validationFailed);
  const agentUnavailableReason = agentCreationUnavailableReason(agentDefinitions);
  const unavailableNodeTypes: WorkflowUnavailableNodeTypes = {
    ...(agentUnavailableReason ? { AGENT: agentUnavailableReason } : {}),
    ...(!canUseHttpProfiles ? { HTTP: HTTP_PROFILE_REQUIREMENT } : {}),
    ...Object.fromEntries((designerCatalog.data.nodeCapabilities ?? [])
      .filter((capability) => !capability.mode && !capability.available)
      .map((capability) => [capability.nodeType, workflowDesignerReason(capability.unavailableReason) ?? '当前运行环境尚未开放此组件']))
  };

  if (!routeParams) {
    return (
      <Alert
        type="error"
        showIcon
        message="工作流设计器地址无效"
        description="请从模板列表选择明确范围和版本，重新进入设计器。"
      />
    );
  }

  if (loading && !document) {
    return (
      <>
        <ConsolePageHeader title="工作流设计器" />
        <div role="status"><Spin /> 正在加载工作流模板…</div>
      </>
    );
  }

  if (loadError && !document) {
    return (
      <>
        <ConsolePageHeader title="工作流设计器" />
        <Alert
          type="error"
          showIcon
          message="工作流模板加载失败"
          action={<Button onClick={() => void loadTemplate()}>重试</Button>}
        />
      </>
    );
  }

  if (!document || !template) {
    return null;
  }
  const currentDocument = document;
  const selectedAgentReleaseState = selectedAgentDefinitionId
    ? agentReleases[selectedAgentDefinitionId]
    : undefined;
  const startOnlyDocument = currentDocument.nodes.length === 1
    && currentDocument.nodes[0]?.nodeType === 'START'
    && currentDocument.edges.length === 0;
  const startOutputPort = startOnlyDocument
    ? primaryOutputPort(currentDocument.nodes[0])
    : undefined;
  const canAddRequiredEnd = editable
    && startOnlyDocument
    && Boolean(startOutputPort)
    && localDiagnostics.some((diagnostic) => diagnostic.code === 'WORKFLOW_END_NODE_MISSING');

  function focusDiagnostic(nextSelection: WorkflowDesignerSelection, field?: string) {
    const focus = () => {
      setFieldFocus((current) => ({ field, requestId: (current?.requestId ?? 0) + 1 }));
      setSelection(nextSelection);
      setFocusRequest((current) => ({
        requestId: (current?.requestId ?? 0) + 1,
        selection: nextSelection,
        field
      }));
    };
    if (drawer) {
      if (drawer === 'trial') trialOpener.current = null;
      focusAfterClose.current = { drawer, focus };
      setDrawer(undefined);
    } else {
      focus();
    }
  }

  function handleDrawerMotion(panel: DesignerDrawer, open: boolean) {
    const pending = focusAfterClose.current;
    if (!open && pending?.drawer === panel) {
      focusAfterClose.current = undefined;
      // Drawer restores its trigger synchronously after notifying the caller.
      window.requestAnimationFrame(pending.focus);
    }
  }

  function handleSelectionChange(nextSelection: WorkflowDesignerSelection) {
    setSelection(nextSelection);
    setFieldFocus(current => {
      const sameNode = selection.type === 'node' && nextSelection.type === 'node' && selection.nodeKey === nextSelection.nodeKey;
      const sameEdge = selection.type === 'edge' && nextSelection.type === 'edge' && selection.edgeKey === nextSelection.edgeKey;
      return sameNode || sameEdge ? current : undefined;
    });
  }

  function handleAddRequiredEnd() {
    const startNode = currentDocument.nodes[0];
    if (!canAddRequiredEnd || !startNode || !startOutputPort) return;
    const mutation = addNodeAfterSelection(currentDocument, 'END', {
      source: { nodeKey: startNode.nodeKey, portKey: startOutputPort }
    });
    updateDocument(mutation.document);
    focusDiagnostic(mutation.selection);
  }

  const selectedNode = selection.type === 'node'
    ? currentDocument.nodes.find((node) => node.nodeKey === selection.nodeKey)
    : undefined;
  const selectedEdge = selection.type === 'edge'
    ? currentDocument.edges.find((edge) => edge.edgeKey === selection.edgeKey)
    : undefined;

  return <>{feedbackError}{(
    <div className="workflow-template-designer-page">
      {guard.hasRouter ? <DraftRouteGuard blocked={dirty || saving || publishing} pending={saving || publishing} /> : null}
      {canvasError ? <Alert type="error" showIcon message={canvasError} closable onClose={() => setCanvasError(undefined)} /> : null}
      {operationError ? <Alert type="error" showIcon message={operationError} action={<Button onClick={() => void reloadServerVersion()}>重新加载</Button>} /> : null}
      {storageWarning && <Alert type="warning" showIcon message={storageWarning} />}
      {recoverableDraft && canEdit && <Alert type="warning" showIcon
        message={snapshots.length > 1 ? <Select aria-label="选择本地草稿" value={recoveryKey} onChange={setRecoveryKey}
          disabled={!editable || validating} style={{ width: 'min(390px, 100%)' }} options={snapshots.map((item, index) => ({
            value: item.storageKey, label: `副本 ${index + 1} · ${item.document.flowName} · ${formatDateTime(new Date(item.savedAt).toISOString())}`
          }))} /> : <>本地草稿「{recoverableDraft.flowName}」 · v{recoverableDraft.version} · {formatDateTime(new Date(recoverySavedAt!).toISOString())}</>}
        action={<Space wrap>
          <Button disabled={!editable || validating} onClick={() => void restoreDraft()}>恢复草稿</Button>
          <Button disabled={!editable || validating} onClick={ignoreDraft}>忽略草稿</Button>
        </Space>} />}
      <WorkflowDesignerHeader
        document={currentDocument}
        editable={editable}
        dirty={dirty}
        saving={saving}
        validating={validating}
        publishing={publishing}
        confirmingPublish={confirmingPublish}
        copying={copying}
        loading={loading || readingCanvas}
        publishCandidate={publishCandidate}
        onBack={guard.onBack}
        onNameChange={updateFlowName}
        onCheck={() => void runCanvasCommand('check')}
        issueCount={issueCount}
        onShowIssues={() => setDrawer('issues')}
        onConnect={() => cozeDesignerRef.current?.openConnectionEditor()}
        onSave={() => void runCanvasCommand('save')}
        onPreparePublish={() => void runCanvasCommand('publish')}
        onConfirmPublish={() => void confirmPublish()}
        onCancelPublish={cancelPublish}
        onCopy={() => void handleCreateVersion()}
      />

      <div
        className="workflow-template-designer-page__feedback"
        role="region"
        aria-label="工作流设计器资源提示"
        tabIndex={0}
      >
        <RemoteResourceAlert
          resource="designer-catalog"
          state={designerCatalog}
          loading={designerCatalogLoading}
          onRetry={loadDesignerCatalog}
        />
        <RemoteResourceAlert
          resource="agent-definitions"
          state={agentDefinitions}
          loading={agentDefinitionsLoading}
          onRetry={loadAgentDefinitions}
        />
        {shouldShowCapabilityAlert(agentDefinitions, agentCapabilities.APP) ? (
          <RemoteResourceAlert
            resource="app-capabilities"
            state={agentCapabilities.APP}
            loading={agentCapabilityLoading.APP}
            onRetry={() => loadAgentCapabilities('APP')}
          />
        ) : null}
        {shouldShowCapabilityAlert(agentDefinitions, agentCapabilities.TENANT) ? (
          <RemoteResourceAlert
            resource="tenant-capabilities"
            state={agentCapabilities.TENANT}
            loading={agentCapabilityLoading.TENANT}
            onRetry={() => loadAgentCapabilities('TENANT')}
          />
        ) : null}
        {selectedAgentReleaseState ? (
          <RemoteResourceAlert
            resource="agent-releases"
            state={selectedAgentReleaseState}
            loading={selectedAgentReleaseState.status === 'loading'}
            onRetry={selectedAgentDefinitionId
              ? () => loadAgentReleases(selectedAgentDefinitionId)
              : undefined}
          />
        ) : null}
        {dataAnalysis.error ? <Alert type="warning" message={dataAnalysis.error} action={<Button size="small" onClick={dataAnalysis.retry}>重新检查字段</Button>} /> : null}
      </div>

      <div ref={canvasBodyRef} className="workflow-template-designer-page__body" data-testid="workflow-template-designer-body">
        <CozeWorkflowDesigner
          key={`${sessionVersion}/${draftKey}/${loadGeneration}`}
          ref={cozeDesignerRef}
          document={currentDocument}
          editable={!readOnly}
          inspectProperties
          focusRequest={focusRequest}
          unavailableNodeTypes={unavailableNodeTypes}
          locked={loading || saving || publishing}
          onTrial={opener => {
            trialOpener.current = opener;
            setDrawer('trial');
          }}
          runtimeOverlay={historyOverlay}
          onChange={updateDocument}
          onSelectionChange={handleSelectionChange}
          properties={selectedNode ? {
            selection: { type: 'node', nodeKey: selectedNode.nodeKey },
            focus: fieldFocus,
            content: (
              <WorkflowNodeInspector
                node={selectedNode}
                nativeHeader
                editable={editable}
                catalog={inspectorCatalog}
                contract={dataAnalysis.contracts?.nodes.find((node) => node.nodeKey === selectedNode.nodeKey)}
                nodeNames={Object.fromEntries(currentDocument.nodes.map((node) => [node.nodeKey, node.nodeName]))}
                onFocusNode={(nodeKey) => focusDiagnostic({ type: 'node', nodeKey })}
                fieldDrafts={fieldDrafts[selectedNode.nodeKey] ?? {}}
                onFieldDraftChange={(field, draft) => updateFieldDraft(selectedNode.nodeKey, field, draft)}
                onChange={(patch) => updateNode(selectedNode.nodeKey, patch)}
                onRemovePort={(portKey) => handleRemoveNodePort(selectedNode.nodeKey, portKey)}
              />
            )
          } : selectedEdge ? {
            selection: { type: 'edge', edgeKey: selectedEdge.edgeKey },
            focus: fieldFocus,
            content: (
              <div className="workflow-edge-properties">
                <WorkflowFieldDraftContext.Provider key={selectedEdge.edgeKey} value={{
                  drafts: fieldDrafts[`@edge/${selectedEdge.edgeKey}`] ?? {},
                  onChange: (field, draft) => updateFieldDraft(`@edge/${selectedEdge.edgeKey}`, field, draft)
                }}>
                  <WorkflowEdgeInspector
                    key={selectedEdge.edgeKey}
                    edge={selectedEdge}
                    nodes={currentDocument.nodes}
                    contract={dataAnalysis.contracts?.edges.find((edge) => edge.edgeKey === selectedEdge.edgeKey)}
                    onFocusNode={(nodeKey) => focusDiagnostic({ type: 'node', nodeKey })}
                    editable={editable}
                    onChange={(patch) => updateEdge(selectedEdge.edgeKey, patch)}
                  />
                </WorkflowFieldDraftContext.Provider>
                {editable ? (
                  <Button danger type="text" onClick={() => cozeDesignerRef.current?.removeEdge(selectedEdge.edgeKey)}>删除连线</Button>
                ) : null}
              </div>
            )
          } : undefined}
        />
      </div>
      {canReadHistory ? <WorkflowDesignerRunInspector document={currentDocument} selectedNodeKey={selection.type === 'node' ? selection.nodeKey : undefined}
        getPanelContainer={() => canvasBodyRef.current} onFocusNode={(nodeKey) => focusDiagnostic({ type: 'node', nodeKey })}
        onRuntimeChange={setHistoryRuntime} /> : null}
      <DetailDrawer
        title="检查结果"
        open={drawer === 'issues'}
        onClose={() => setDrawer(undefined)}
        width={378}
        footer={null}
        afterOpenChange={open => handleDrawerMotion('issues', open)}
      >
        <ValidationPanel
          localDiagnostics={localDiagnostics}
          onDiscardIncomplete={fieldDiagnostics.length ? discardFieldDrafts : undefined}
          backendErrors={combinedBackendErrors}
          backendValid={backendValidation?.valid}
          validationRetry={validationFailed ? () => void runCanvasCommand('check') : undefined}
          validating={validating || readingCanvas}
          readOnly={readOnly}
          document={currentDocument}
          canAddEnd={canAddRequiredEnd}
          onAddEnd={handleAddRequiredEnd}
          onFocus={focusDiagnostic}
        />
      </DetailDrawer>
      <DetailDrawer
        title="节点试运行"
        open={drawer === 'trial'}
        returnFocusTo={() => trialOpener.current}
        onClose={() => setDrawer(undefined)}
        width={736}
        afterOpenChange={open => handleDrawerMotion('trial', open)}
      >
        <WorkflowDesignerNodeTestPanel document={currentDocument} selection={selection} analysis={fieldDiagnostics.length ? undefined : dataAnalysis.analysis}
          onFocusNode={(nodeKey) => focusDiagnostic({ type: 'node', nodeKey })} />
      </DetailDrawer>
    </div>
  )}</>;
}

function RemoteResourceAlert({
  resource,
  state,
  loading,
  onRetry
}: {
  resource: RemoteResource;
  state: RemoteState<unknown>;
  loading: boolean;
  onRetry?: () => void | Promise<void>;
}) {
  const presentation = remoteAlertPresentation(resource, state);
  if (!presentation) {
    return null;
  }
  return (
    <Alert
      type={presentation.type}
      showIcon
      message={presentation.message}
      description={presentation.description}
      action={presentation.retryable && onRetry ? (
        <Button
          size="small"
          loading={loading}
          onClick={() => void onRetry()}
        >
          {`重试加载${remoteResourceRetryLabel(resource)}`}
        </Button>
      ) : undefined}
    />
  );
}

function shouldShowCapabilityAlert(
  definitions: RemoteState<AgentDefinitionSummary[]>,
  capabilities: RemoteState<AgentCapability[]>
) {
  const duplicatedStableFailure = definitions.failureKind === capabilities.failureKind
    && definitions.failureKind !== undefined
    && definitions.failureKind !== 'transient';
  return !duplicatedStableFailure;
}

type ValidationPanelProps = {
  localDiagnostics: WorkflowDesignerDiagnostic[];
  backendErrors: WorkflowTemplateValidationError[];
  backendValid?: boolean;
  validationRetry?: () => void;
  validating: boolean;
  readOnly: boolean;
  document: WorkflowDesignerDocument;
  canAddEnd: boolean;
  onDiscardIncomplete?: () => void;
  onAddEnd: () => void;
  onFocus: (selection: WorkflowDesignerSelection, field?: string) => void;
};

type DiagnosticDisplayItem = {
  group?: string;
  message: string;
  selection?: WorkflowDesignerSelection;
  field?: string;
};

function ValidationPanel({
  localDiagnostics,
  backendErrors,
  backendValid,
  validationRetry,
  validating,
  readOnly,
  document,
  canAddEnd,
  onDiscardIncomplete,
  onAddEnd,
  onFocus
}: ValidationPanelProps) {
  const localErrors = localDiagnostics.filter((diagnostic) => diagnostic.severity === 'error');
  const localWarnings = localDiagnostics.filter((diagnostic) => diagnostic.severity === 'warning');
  if (localErrors.length === 0
    && localWarnings.length === 0
    && backendErrors.length === 0
    && backendValid === undefined
    && !validationRetry) {
    return <Typography.Text type="secondary">{readOnly ? '当前流程未发现结构问题。' : '暂无错误。可执行后端校验确认发布条件。'}</Typography.Text>;
  }

  return (
    <Space direction="vertical" size={12} style={{ width: '100%' }}>
      {validationRetry ? (
        <Alert type="error" showIcon message="后端校验失败" action={<Button size="small" loading={validating} onClick={validationRetry}>重试校验</Button>} />
      ) : null}
      {localErrors.length === 0 ? (
        <Alert type="success" showIcon message="本地结构校验通过" />
      ) : (
        <DiagnosticList
          title="本地结构校验"
          items={localErrors.map((diagnostic) => diagnosticDisplayItem(diagnostic, document))}
          action={canAddEnd || onDiscardIncomplete ? (
            <Space wrap>
              {canAddEnd ? <Button size="small" type="primary" onClick={onAddEnd}>添加结束节点</Button> : null}
              {onDiscardIncomplete ? (
                <ActionPopconfirm
                  title="放弃所有未完成的字段输入？"
                  description="这些字段将恢复为上一个有效值。"
                  okText="放弃输入"
                  cancelText="继续编辑"
                  onConfirm={onDiscardIncomplete}
                >
                  <Button size="small">放弃未完成的输入</Button>
                </ActionPopconfirm>
              ) : null}
            </Space>
          ) : undefined}
          onFocus={onFocus}
        />
      )}
      {localWarnings.length > 0 ? (
        <DiagnosticList
          type="warning"
          title="本地配置提示"
          items={localWarnings.map((diagnostic) => diagnosticDisplayItem(diagnostic, document))}
          onFocus={onFocus}
        />
      ) : null}
      {backendValid === true ? (
        <Alert type="success" showIcon message="后端编译校验通过" />
      ) : null}
      {backendErrors.length > 0 ? (
        <DiagnosticList
          title="后端编译校验"
          items={backendErrors.map((error) => diagnosticDisplayItem(error, document))}
          onFocus={onFocus}
        />
      ) : null}
    </Space>
  );
}

function DiagnosticList({
  title,
  items,
  type = 'error',
  action,
  onFocus
}: {
  title: string;
  items: DiagnosticDisplayItem[];
  type?: 'error' | 'warning';
  action?: ReactNode;
  onFocus: (selection: WorkflowDesignerSelection, field?: string) => void;
}) {
  const groups = new Map<string, DiagnosticDisplayItem[]>();
  items.forEach((item) => { const group = item.group || '流程整体'; groups.set(group, [...(groups.get(group) ?? []), item]); });
  return (
    <Alert
      type={type}
      showIcon
      message={title}
      description={(
        <>
          {[...groups].map(([group, groupItems]) => <div key={group}>
            <Typography.Text strong>{group}</Typography.Text>
          <ul className="workflow-template-designer-page__diagnostic-list">
            {groupItems.map((item, index) => (
              <li key={`${index}:${item.message}`}>
                {item.selection ? (
                  <Button
                    type="link"
                    htmlType="button"
                    className="workflow-template-designer-page__diagnostic-button"
                    onClick={() => item.selection && onFocus(item.selection, item.field)}
                  >
                    {item.message}
                  </Button>
                ) : item.message}
              </li>
            ))}
          </ul>
          </div>)}
          {action ? (
            <div className="workflow-template-designer-page__diagnostic-actions">{action}</div>
          ) : null}
        </>
      )}
    />
  );
}

function diagnosticDisplayItem(
  diagnostic: Pick<WorkflowDesignerDiagnostic, 'message' | 'nodeKey' | 'edgeKey' | 'field'>,
  document: WorkflowDesignerDocument
): DiagnosticDisplayItem {
  if (diagnostic.edgeKey && document.edges.some((edge) => edge.edgeKey === diagnostic.edgeKey)) {
    return {
      message: diagnostic.message,
      field: diagnostic.field,
      group: (() => { const edge = document.edges.find((item) => item.edgeKey === diagnostic.edgeKey)!; return `${document.nodes.find((node) => node.nodeKey === edge.sourceNodeKey)?.nodeName || edge.sourceNodeKey} → ${document.nodes.find((node) => node.nodeKey === edge.targetNodeKey)?.nodeName || edge.targetNodeKey}`; })(),
      selection: { type: 'edge', edgeKey: diagnostic.edgeKey }
    };
  }
  if (diagnostic.nodeKey && document.nodes.some((node) => node.nodeKey === diagnostic.nodeKey)) {
    return {
      message: diagnostic.message,
      field: diagnostic.field,
      group: document.nodes.find((node) => node.nodeKey === diagnostic.nodeKey)?.nodeName || diagnostic.nodeKey,
      selection: { type: 'node', nodeKey: diagnostic.nodeKey }
    };
  }
  return { message: diagnostic.message };
}

function agentCreationUnavailableReason(state: RemoteState<AgentDefinitionSummary[]>) {
  if (state.status === 'idle' || state.status === 'loading') {
    return 'Agent 资源加载中';
  }
  if (state.status === 'ready') {
    return undefined;
  }
  if (state.failureKind === 'optional-feature') {
    return 'Agent 能力未启用';
  }
  if (state.failureKind === 'permission') {
    return '无权查看 Agent 配置';
  }
  if (state.failureKind === 'auth-required') {
    return '请重新登录后加载 Agent 定义';
  }
  return 'Agent 定义加载失败';
}

function remoteAlertPresentation(
  resource: RemoteResource,
  state: RemoteState<unknown>
): {
  type: 'error' | 'info' | 'warning';
  message: string;
  description: string;
  retryable: boolean;
} | undefined {
  if (!state.failureKind) {
    return undefined;
  }
  if (state.failureKind === 'permission') {
    return {
      type: 'info',
      message: remotePermissionHeading(resource),
      description: remotePermissionDescription(resource),
      retryable: false
    };
  }
  if (state.failureKind === 'auth-required') {
    const label = remoteResourceLabel(resource);
    return {
      type: 'error',
      message: `${label}需要重新登录`,
      description: `登录状态已失效，请重新登录后再加载${spacedResourceLabel(resource)}。`,
      retryable: false
    };
  }
  if (state.failureKind === 'optional-feature') {
    return remoteOptionalFeaturePresentation(resource);
  }
  if (state.failureKind === 'not-found') {
    return {
      type: 'info',
      message: 'Agent 发布版本不可用',
      description: '所选 Agent 定义不存在或当前账号不可见，节点中的原配置已保留。',
      retryable: false
    };
  }
  return {
    type: 'warning',
    message: `${remoteResourceLabel(resource)}加载失败`,
    description: remoteTransientDescription(resource),
    retryable: true
  };
}

function remoteResourceLabel(resource: RemoteResource) {
  switch (resource) {
    case 'designer-catalog':
      return '设计器资源';
    case 'agent-definitions':
      return 'Agent 定义';
    case 'app-capabilities':
      return 'App Agent 能力';
    case 'tenant-capabilities':
      return '租户 Agent 能力';
    case 'agent-releases':
      return 'Agent 发布版本';
  }
}

function remoteResourceRetryLabel(resource: RemoteResource) {
  if (resource === 'agent-releases') {
    return '发布版本';
  }
  return spacedResourceLabel(resource);
}

function spacedResourceLabel(resource: RemoteResource) {
  const label = remoteResourceLabel(resource);
  return /^[A-Za-z]/.test(label) ? ` ${label}` : label;
}

function remotePermissionHeading(resource: RemoteResource) {
  if (resource === 'agent-definitions') {
    return '无权查看 Agent 配置资源';
  }
  return `无权查看${spacedResourceLabel(resource)}`;
}

function remotePermissionDescription(resource: RemoteResource) {
  switch (resource) {
    case 'designer-catalog':
      return '当前账号无权读取沙箱模板、运行配置和归并器候选项。';
    case 'agent-definitions':
      return '当前账号没有读取 Agent 候选项的权限，其他工作流配置不会受影响。';
    case 'app-capabilities':
      return '当前账号无权读取 App 级 Agent 能力候选项，已加载的其他候选项已保留。';
    case 'tenant-capabilities':
      return '当前账号无权读取租户级 Agent 能力候选项，已加载的其他候选项已保留。';
    case 'agent-releases':
      return '当前账号无权读取所选 Agent 的发布版本，节点中的原配置已保留。';
  }
}

function remoteOptionalFeaturePresentation(resource: RemoteResource) {
  if (resource === 'agent-definitions') {
    return {
      type: 'info' as const,
      message: 'Agent 能力未启用',
      description: 'Agent 节点候选项暂不可用，其他节点仍可正常配置。',
      retryable: false
    };
  }
  return {
    type: 'info' as const,
    message: `${remoteResourceLabel(resource)}未启用`,
    description: resource === 'agent-releases'
      ? 'Agent 能力未启用，节点中的原配置已保留。'
      : '该 Agent 能力候选项暂不可用，已加载的其他候选项已保留。',
    retryable: false
  };
}

function remoteTransientDescription(resource: RemoteResource) {
  switch (resource) {
    case 'designer-catalog':
      return '沙箱模板、运行配置和归并器候选项暂不可用，当前草稿不会受影响。';
    case 'agent-definitions':
      return 'Agent 定义候选项暂不可用，其他工作流配置不会受影响。';
    case 'app-capabilities':
      return 'App 级 Agent 能力候选项暂不可用，已加载的其他候选项已保留。';
    case 'tenant-capabilities':
      return '租户级 Agent 能力候选项暂不可用，已加载的其他候选项已保留。';
    case 'agent-releases':
      return '所选 Agent 的发布版本暂不可用，节点中的原配置不会丢失。';
  }
}

function parseRouteParams(flowCode?: string, version?: string, metadataScope?: string | null): { flowCode: string; version: number; metadataScope: WorkflowTemplateScope } | undefined {
  const normalizedFlowCode = flowCode?.trim();
  const parsedVersion = Number(version);
  if (!normalizedFlowCode || !Number.isSafeInteger(parsedVersion) || parsedVersion <= 0 || (metadataScope !== 'APP' && metadataScope !== 'TENANT')) {
    return undefined;
  }
  return {
    metadataScope,
    flowCode: normalizedFlowCode,
    version: parsedVersion
  };
}
