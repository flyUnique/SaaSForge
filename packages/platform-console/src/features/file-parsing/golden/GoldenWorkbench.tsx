import { ConsoleTabs } from '../../../shared/design/ConsoleTabs';
import { useGoldenProfileEntry } from './useGoldenProfileEntry';
import { ConsolePageHeader } from '../../../shared/design/ConsolePageHeader';
import { DetailDrawer as Drawer, type DrawerFocusReturnTarget } from '../../../shared/design/DetailDrawer';
import type { GoldenProfileEntryRequest } from './goldenProfileEntry';
import {
  Alert,
  Button,
  Card,
  Empty,
  Flex,
  Space,
  Tag,
  Typography
} from 'antd';
import type { ReactNode } from 'react';
import { useGoldenTheme } from './useGoldenTheme';
import {
  Fragment,
  useCallback,
  useLayoutEffect,
  useRef,
  useState,
  useSyncExternalStore
} from 'react';
import type {
  FileParseDebugRevision,
  FileParseDebugTargetSelection,
  FileParseDiagnosticEntry
} from '../../../entities/file-parsing/debugTypes';
import {
  getAuthSessionRevision,
  getAuthSessionVersion,
  subscribeAuthSession
} from '../../../shared/api/authSessionStorage';
import { useRequestEpoch } from '../../../shared/hooks/useRequestEpoch';
import { useSubmissionLock } from '../../../shared/hooks/useSubmissionLock';
import { getFileParseRequest } from '../../../shared/api/fileParsingApi';
import { useAuth } from '../../auth/AuthProvider';
import { usePermission } from '../../permissions/usePermission';
import { GoldenCases } from './GoldenCases';
import type { GoldenFormState } from './GoldenManagementPresentation';
import { GoldenRunComposer } from './GoldenRunComposer';
import { GoldenRuns } from './GoldenRuns';
import type {
  GoldenDiagnosticRenderer,
  GoldenDiagnosticSelection
} from './GoldenRuns';
import { revealDiagnostic } from '../diagnostics/revealDiagnostic';
import { GoldenProductionPicker } from './GoldenProductionPicker';
import { useGoldenQuery } from './useGoldenQuery';
import { QueryFeedback } from './GoldenFeedback';
import { GoldenSampleNavigator } from './GoldenSampleNavigator';
import { GoldenRunWorkspace } from './GoldenRunWorkspace';
import type { GoldenWorkspaceRunSelection } from './GoldenRunWorkspace';
import { GoldenDraftEditor } from './GoldenDraftEditor';
import type {
  GoldenDraftEditorHandle,
  GoldenDraftRequest
} from './GoldenDraftEditor';
import { diagnosticIdentity } from './goldenResultModel';
import {
  DraftRouteGuard,
  useDraftNavigationGuard
} from '../../../shared/hooks/useDraftNavigationGuard';
import './workbench.css';

export type GoldenProductionDiagnosticSelection = {
  requestId: string;
  evidenceArtifactId: string;
  rootCode?: string;
};
export type GoldenWorkbenchProps = {
  profileEntry?: GoldenProfileEntryRequest;
  onClearProfileEntry?: () => void;
  renderProductionTimeline?: (
    requestId: string,
    controls: { onForbidden: () => void }
  ) => ReactNode;
  renderDiagnostics?: GoldenDiagnosticRenderer;
  renderProductionDiagnostics?: (
    selection: GoldenProductionDiagnosticSelection,
    controls: { onForbidden: () => void }
  ) => ReactNode;
};
const workbenchTitle = <>文件解析工作区 <Tag color="blue">Golden 调试</Tag></>;

function WorkbenchNotice({ children }: { children: ReactNode }) {
  return (
    <Flex vertical gap={12}>
      <ConsolePageHeader title={workbenchTitle} />
      {children}
    </Flex>
  );
}

function PermissionRecovery({ onVerified }: { onVerified: () => void }) {
  const { refreshMe, sessionVersion } = useAuth();
  const { pending, run } = useSubmissionLock();
  const requests = useRequestEpoch();
  const [failed, setFailed] = useState(false);
  const retry = () => {
    void run(async () => {
      const current = requests.begin('verify');
      if (!current() || sessionVersion !== getAuthSessionVersion()) return;
      setFailed(false);
      try {
        const me = await refreshMe();
        if (!current()) return;
        if (me) onVerified();
        else setFailed(true);
      } catch {
        if (current()) setFailed(true);
      }
    });
  };

  return (
    <WorkbenchNotice>
      <Alert
        type="error"
        message="当前读取已被拒绝，工作台私有内容已清空。"
        description={failed ? '权限核验失败，请重试。' : '重新核验当前权限后才能重新选择来源和运行。'}
        action={
          <Button loading={pending} aria-busy={pending} onClick={retry}>
            重新核验权限
          </Button>
        }
      />
    </WorkbenchNotice>
  );
}

const subscribe = (listener: () => void) => subscribeAuthSession(listener);
export function GoldenWorkbench(props: GoldenWorkbenchProps) {
  const auth = useAuth();
  const storedRevision = useSyncExternalStore(
    subscribe,
    getAuthSessionRevision,
    getAuthSessionRevision
  );
  const canManage = usePermission(['file-parsing:debug-case:manage']);
  const canExecute = usePermission(['file-parsing:debug-run:execute']);
  const canRead = usePermission(['file-parsing:debug-result:read']);
  const canSensitive = usePermission(['file-parsing:request:read-sensitive']);
  const canBrowse = usePermission(
    ['file-parsing:profile:read', 'file-parsing:request:read'],
    'all'
  );
  const canReadProfile = usePermission(['file-parsing:profile:read']);
  const canWriteProfile = usePermission(['file-parsing:profile:write']);
  const owner = JSON.stringify([
    storedRevision,
    auth.sessionVersion,
    auth.me?.app,
    auth.me?.tenant,
    auth.me?.principal,
    [...auth.permissionsSet].sort(),
    [...auth.rolesSet].sort(),
    auth.me?.dataScopes,
    auth.me?.primaryOrgId,
    auth.me?.orgIds,
    auth.me?.positionIds,
    auth.me?.authMethod,
    auth.isAuthenticated,
    auth.isInitializing,
    auth.isSwitchingTenant
  ]);
  const currentOwner = useRef(owner);
  currentOwner.current = owner;
  const [blocked, setBlocked] = useState<string>();
  const forbidden = useCallback(() => {
    if (currentOwner.current === owner) setBlocked(owner);
  }, [owner]);
  if (
    !auth.isAuthenticated ||
    !auth.me ||
    auth.isInitializing ||
    auth.isSwitchingTenant ||
    !auth.sessionVersion ||
    auth.sessionVersion !== getAuthSessionVersion()
  )
    return (
      <WorkbenchNotice>
        <Alert type="info" message="正在确认当前身份与应用租户，工作台内容已清空。" />
      </WorkbenchNotice>
    );
  if (blocked === owner)
    return (
      <PermissionRecovery
        key={owner}
        onVerified={() => {
          if (currentOwner.current === owner) setBlocked(undefined);
        }}
      />
    );
  if (!canManage && !canExecute && !canRead)
    return (
      <WorkbenchNotice>
        <Alert type="warning" message="没有 Golden 工作台权限" />
      </WorkbenchNotice>
    );
  return (
    <WorkbenchSession
      key={JSON.stringify([owner, props.profileEntry])}
      {...props}
      canManage={canManage}
      canExecute={canExecute}
      canRead={canRead}
      canBrowse={canBrowse}
      canSensitive={canSensitive}
      canReadProfile={canReadProfile}
      canWriteProfile={canWriteProfile}
      onForbidden={forbidden}
    />
  );
}
function WorkbenchSession({
  canManage,
  canExecute,
  canRead,
  canBrowse,
  canSensitive,
  canReadProfile,
  canWriteProfile,
  onForbidden,
  ...props
}: GoldenWorkbenchProps & {
  canManage: boolean;
  canExecute: boolean;
  canRead: boolean;
  canBrowse: boolean;
  canSensitive: boolean;
  canReadProfile: boolean;
  canWriteProfile: boolean;
  onForbidden: () => void;
}) {
  const goldenTheme = useGoldenTheme();
  const profileEntry = useGoldenProfileEntry(props.profileEntry ?? {}, canReadProfile, onForbidden);
  const entryBlocked = profileEntry.requested && !profileEntry.target;
  const [section, setSection] = useState(canRead ? 'work' : 'cases');
  const [revisions, setRevisions] = useState<FileParseDebugRevision[]>([]);
  const [selectedRevision, setSelectedRevision] =
    useState<FileParseDebugRevision>();
  const [result, setResult] = useState<GoldenWorkspaceRunSelection>();
  const resultOwner = useRef(result);
  resultOwner.current = result;
  const [resultRevision, setResultRevision] =
    useState<FileParseDebugRevision>();
  const [locked, setLocked] = useState(false);
  const [pending, setPending] = useState(false);
  const [settings, setSettings] = useState<{ open: boolean; returnTo?: DrawerFocusReturnTarget }>({ open: false });
  const closeSettings = () => setSettings(current => ({ ...current, open: false }));
  const reviewSubmission = useRef<HTMLButtonElement>(null);
  const [runId, setRunId] = useState<string>();
  const [acceptedRunId, setAcceptedRunId] = useState<string>();
  const [candidateOverrides, setCandidateOverrides] = useState<
    Record<string, FileParseDebugTargetSelection>
  >({});
  const [draftRequest, setDraftRequest] = useState<GoldenDraftRequest>();
  const [draftEpoch, setDraftEpoch] = useState(0);
  const [draftOpen, setDraftOpen] = useState(false);
  const [draftDirty, setDraftDirty] = useState(false);
  const [draftPending, setDraftPending] = useState(false);
  const [savedDraft, setSavedDraft] = useState<{
    target: FileParseDebugTargetSelection;
    profileCode: string;
  }>();
  const draftEditor = useRef<GoldenDraftEditorHandle>(null);
  const [caseForm, setCaseForm] = useState<GoldenFormState>({
    dirty: false,
    pending: false
  });
  const onCaseFormChange = useCallback(
    (state: GoldenFormState) =>
      setCaseForm((current) =>
        current.dirty === state.dirty && current.pending === state.pending
          ? current
          : state
      ),
    []
  );
  const navigationBlocked =
    pending ||
    (locked && !acceptedRunId) ||
    draftDirty ||
    draftPending ||
    caseForm.dirty ||
    caseForm.pending;
  const guard = useDraftNavigationGuard(navigationBlocked, undefined, { pending: pending || (locked && !acceptedRunId) || draftPending || caseForm.pending });
  const [selectionError, setSelectionError] = useState<string>();
  const [browse, setBrowse] = useState(false);
  const [request, setRequest] = useState<{ id: string; opener?: HTMLElement }>();
  const requestId = request?.id;
  const requestHeading = useRef<HTMLHeadingElement>(null);
  useLayoutEffect(() => {
    if (request) revealDiagnostic(requestHeading.current);
  }, [request]);
  const selectRevision = useCallback(
    (revision: FileParseDebugRevision, returnToSample: DrawerFocusReturnTarget) => {
      if (locked) {
        setSelectionError('当前评估命令已冻结，请先明确开始新的评估。');
        return;
      }
      setRevisions((current) => {
        if (current.some((item) => item.revisionId === revision.revisionId))
          return current;
        if (current.length >= 100) {
          setSelectionError('最多选择 100 个不同 Golden 版本');
          return current;
        }
        return [...current, revision];
      });
      setSettings({ open: true, returnTo: returnToSample });
    },
    [locked]
  );
  const openRevision = useCallback((revision: FileParseDebugRevision) => {
    setSelectedRevision(revision);
    setResult(undefined);
    setSection('work');
  }, []);
  const openResult = useCallback((selection: GoldenWorkspaceRunSelection) => {
    setResult(selection);
    setRunId(undefined);
    setSelectedRevision(undefined);
    setResultRevision(undefined);
    setSection('work');
  }, []);
  const revisionRead = useCallback(
    (
      selection: GoldenDiagnosticSelection,
      revision: FileParseDebugRevision
    ) => {
      const current = resultOwner.current;
      if (
        current?.runId === selection.runId &&
        current.runCaseId === selection.runCaseId &&
        current.side === selection.side
      )
        setResultRevision(revision);
    },
    []
  );
  const editDraft = useCallback(
    async (profileCode: string, entry?: FileParseDiagnosticEntry) => {
      const identity = (request?: GoldenDraftRequest) =>
        request
          ? `${request.profileCode}:${request.entry ? diagnosticIdentity(request.entry) : ''}`
          : '';
      const next = { profileCode, entry };
      if (identity(next) !== identity(draftRequest)) {
        if (draftRequest && !(await draftEditor.current?.mayLeave())) return;
        setDraftEpoch((value) => value + 1);
        setDraftDirty(false);
        setDraftPending(false);
      }
      setDraftRequest(next);
      setDraftOpen(true);
    },
    [draftRequest]
  );
  const workingRevision = result ? resultRevision : selectedRevision;
  function prepareSingle(target?: FileParseDebugTargetSelection) {
    if (!workingRevision) return;
    if (locked) {
      setSelectionError('当前命令已冻结，请先在运行设置中明确开始新的评估。');
      setSettings({ open: true });
      return;
    }
    if (draftDirty || draftPending) {
      setDraftOpen(true);
      return;
    }
    setSelectionError(undefined);
    setRevisions([workingRevision]);
    setCandidateOverrides(
      target ? { [workingRevision.revisionId]: { ...target } } : {}
    );
    setSettings({ open: true });
  }
  const selectionWarning = selectionError && (
    <Alert
      type="warning"
      message={selectionError}
      closable
      onClose={() => setSelectionError(undefined)}
    />
  );
  return (
    <section
      className="golden-workbench"
      style={goldenTheme}
      aria-label="文件解析工作台"
    >
      {guard.hasRouter && <DraftRouteGuard blocked={navigationBlocked} pending={pending || (locked && !acceptedRunId) || draftPending || caseForm.pending} />}
      <ConsolePageHeader
        title={workbenchTitle}
        description="用固定样本与人工期望结果验证规则和配置，发布前比较差异。调试运行不执行业务审核采纳或通知。"
        primaryAction={(canBrowse || canExecute) && <Space wrap>
          {canBrowse && (
            <Button onClick={() => setBrowse(true)}>生产来源诊断</Button>
          )}
          {canExecute && (
            <Button
              ref={reviewSubmission}
              disabled={!locked && (draftDirty || draftPending)}
              onClick={() => setSettings({ open: true })}
            >
              {locked ? '查看本次提交' : '批量评估'}
            </Button>
          )}
        </Space>}
      />
      {profileEntry.requested && <div><Alert style={{ overflowWrap: 'anywhere' }} type={profileEntry.error ? 'error' : 'info'} showIcon message={profileEntry.error ?? (profileEntry.loading ? '正在核对入口配置版本' : `待验证配置：${props.profileEntry?.entry?.profileCode}`)}
        description={profileEntry.target ? <Space direction="vertical" size={2} style={{ overflowWrap: 'anywhere' }}>
          <span>入口默认候选版本 {profileEntry.target.versionId} · CAS {profileEntry.target.rowVersion} · {profileEntry.target.kind === 'DRAFT_SNAPSHOT' ? '草稿快照' : '已发布'}</span>
          <span>内容摘要：{profileEntry.target.contentHash}</span><span>先选择 Golden 样本，再选择回放或解析对比并提交；不会自动执行。</span>
        </Space> : undefined}
        />
        <Space wrap style={{ marginTop: 8 }}>{profileEntry.error && canReadProfile && <Button disabled={navigationBlocked} onClick={profileEntry.reload}>重新核对版本</Button>}
          {profileEntry.target && <Button disabled={navigationBlocked} onClick={() => setSection('cases')}>选择 Golden 样本</Button>}
          {props.onClearProfileEntry && <Button disabled={navigationBlocked} onClick={props.onClearProfileEntry}>清除入口目标</Button>}</Space></div>}
      {!settings.open && selectionWarning}
      {acceptedRunId && (
        <Alert
          type="success"
          message={`已受理运行 ${acceptedRunId}`}
          description="执行状态与评估结论以当前运行记录为准。"
        />
      )}
      {draftDirty && (
        <Alert
          type="warning"
          message="规则草稿有未保存修改，请先保存或放弃后开始新评估"
          action={<Button onClick={() => setDraftOpen(true)}>继续编辑</Button>}
        />
      )}
      {savedDraft && !draftDirty && (
        <Alert
          type="info"
          message={`配置 ${savedDraft.profileCode} 的草稿已保存，可显式用于新评估`}
          action={
            <Button
              disabled={!canExecute || !workingRevision || draftPending}
              onClick={() => prepareSingle(savedDraft.target)}
            >
              用于当前样本的新评估
            </Button>
          }
        />
      )}
      <ConsoleTabs
        tabListLabel="标注工作台"
        focusOnActiveChange={section !== 'runs' || !runId}
        activeKey={section}
        onChange={setSection}
        items={[
          {
            key: 'work',
            label: '工作区',
            children: (
              <div className="golden-workspace">
                <div className="golden-workspace-toolbar">
                  <Space wrap>
                    <Typography.Text strong>
                      {result
                        ? `运行 ${result.runId}`
                        : selectedRevision
                          ? `Golden v${selectedRevision.revisionNo}`
                          : '选择一个样本或运行结果'}
                    </Typography.Text>
                    {selectedRevision && (
                      <Tag>版本 {selectedRevision.revisionId}</Tag>
                    )}
                    {result && (
                      <Tag>{result.side === 'CANDIDATE' ? '候选' : '基线'}</Tag>
                    )}
                  </Space>
                  <Space wrap>
                    {canExecute && (
                      <Button onClick={() => setSettings({ open: true })}>
                        运行设置
                      </Button>
                    )}
                    {canExecute && workingRevision && (
                      <Button
                        type="primary"
                        disabled={draftDirty || draftPending || !canReadProfile}
                        onClick={() => prepareSingle()}
                      >
                        运行此样本
                      </Button>
                    )}
                  </Space>
                </div>
                {result && canRead ? (
                  <GoldenRunWorkspace
                    key={result.runId}
                    selection={result}
                    onSelect={openResult}
                    canReadProfile={canReadProfile}
                    canWriteProfile={canWriteProfile}
                    onForbidden={onForbidden}
                    onEditDraft={(code, entry) => {
                      void editDraft(code, entry);
                    }}
                    onRevisionRead={revisionRead}
                    renderExecution={(selection) =>
                      props.renderDiagnostics?.(selection, { onForbidden })
                    }
                    onViewHistory={() => {
                      setRunId(result.runId);
                      setSection('runs');
                    }}
                  />
                ) : (
                  <div className="golden-workspace-layout">
                    {canRead && (
                      <GoldenSampleNavigator
                        selected={selectedRevision}
                        onSelecting={() => {
                          setSelectedRevision(undefined);
                          setResult(undefined);
                        }}
                        onSelect={openRevision}
                        onForbidden={onForbidden}
                      />
                    )}
                    <section
                      className="golden-workspace-center"
                      aria-label="原文与解析结果"
                    >
                      {selectedRevision ? (
                        <Card
                          title={`Golden v${selectedRevision.revisionNo} · 来源概览`}
                        >
                          <Typography.Paragraph>
                            来源请求 {selectedRevision.source.sourceRequestId}
                          </Typography.Paragraph>
                          {selectedRevision.source.roots.map((root, index) => (
                            <Typography.Paragraph key={index}>
                              {root.rootCode ?? '未提供 ROOT 名称'} ·{' '}
                              {root.pageArtifactIds.length} 个已选页面 ·{' '}
                              {root.replayArtifactIds.length} 条回放
                            </Typography.Paragraph>
                          ))}
                          <Alert
                            type="info"
                            message="选择一次已有运行结果查看受保护正文与字段定位，或通过运行设置发起评估。"
                          />
                        </Card>
                      ) : (
                        <Empty description="选择样本与版本，或查看已有运行结果">
                          <Button onClick={() => setSection('cases')}>
                            前往样本库
                          </Button>
                          {canRead && (
                            <Button onClick={() => setSection('runs')}>
                              查看运行记录
                            </Button>
                          )}
                        </Empty>
                      )}
                    </section>
                  </div>
                )}
              </div>
            )
          },
          {
            key: 'cases',
            label: '样本库',
            children: (
              <div className="golden-maintenance">
                <GoldenCases
                  canExecute={canExecute}
                  onFormStateChange={onCaseFormChange}
                  canBrowseProduction={canBrowse}
                  canManage={canManage}
                  canRead={canRead}
                  onSelectRevision={selectRevision}
                  onOpenRevision={openRevision}
                  onForbidden={onForbidden}
                />
              </div>
            )
          },
          ...(canRead
            ? [
                {
                  key: 'runs',
                  label: '运行记录',
                  children: (
                    <div className="golden-maintenance">
                      <GoldenRuns
                        submittedRunId={acceptedRunId}
                        runId={runId}
                        onSelectRun={setRunId}
                        canExecute={canExecute}
                        onForbidden={onForbidden}
                        onOpenResult={openResult}
                        renderDiagnostics={props.renderDiagnostics}
                      />
                    </div>
                  )
                }
              ]
            : [])
        ]}
      />
      {canExecute && (
        <Drawer
          title={<span id="golden-settings-title">运行设置与提交</span>}
          aria-labelledby="golden-settings-title"
          width="min(760px, calc(100vw - 24px))"
          open={settings.open}
          returnFocusTo={settings.returnTo}
          onClose={() => {
            if (!pending) closeSettings();
          }}
          closable={!pending}
          maskClosable={!pending}
          keyboard={!pending}
          forceRender
          footer={
            <Button disabled={pending} onClick={closeSettings}>
              返回工作区
            </Button>
          }
        >
          {settings.open && selectionWarning}
          <GoldenRunComposer
            revisions={revisions}
            canExecute={
              canExecute && !entryBlocked && (locked || (!draftDirty && !draftPending))
            }
            canReadProfile={canReadProfile}
            candidateOverrides={candidateOverrides}
            defaultCandidate={profileEntry.target}
            onSubmitted={(run) => {
              setAcceptedRunId(run.runId);
              setSettings({ open: false, returnTo: () => reviewSubmission.current });
              if (canRead) openResult({ runId: run.runId, side: 'CANDIDATE' });
            }}
            onRemove={(id) => {
              setSelectionError(undefined);
              setRevisions((current) =>
                current.filter((item) => item.revisionId !== id)
              );
              setCandidateOverrides((current) => {
                if (!current[id]) return current;
                const next = { ...current };
                delete next[id];
                return next;
              });
            }}
            onLocked={(value) => {
              setLocked(value);
              setSelectionError(undefined);
              if (!value) setAcceptedRunId(undefined);
            }}
            onPendingChange={setPending}
            onForbidden={onForbidden}
          />
        </Drawer>
      )}
      <GoldenDraftEditor
        guardNavigation={false}
        key={draftEpoch}
        ref={draftEditor}
        request={draftRequest}
        open={draftOpen}
        canWriteProfile={canReadProfile && canWriteProfile}
        onClose={() => {
          setDraftOpen(false);
          setDraftRequest(undefined);
          setDraftDirty(false);
          setDraftPending(false);
        }}
        onSaved={(target, profileCode) =>
          setSavedDraft({ target, profileCode })
        }
        onPendingChange={setDraftPending}
        onDirtyChange={setDraftDirty}
        onForbidden={onForbidden}
      />
      {canBrowse && (
        <Drawer
          title={<span id="golden-production-title">生产来源诊断</span>}
          aria-labelledby="golden-production-title"
          width="min(1100px, calc(100vw - 24px))"
          open={browse}
          onClose={() => {
            setBrowse(false);
            setRequest(undefined);
          }}
        >
          <GoldenProductionPicker
            selectedRequestId={requestId}
            onChange={(row, opener) => setRequest(row ? { id: row.requestId, opener } : undefined)}
            onForbidden={onForbidden}
          />
          {request && (
            <Flex gap="small" align="center" justify="space-between" wrap className="golden-production-heading">
              <h2 className="console-section-heading" tabIndex={-1} ref={requestHeading}>请求 {request.id} 的诊断</h2>
              <Button onClick={() => {
                revealDiagnostic(request.opener ?? null);
                setRequest(undefined);
              }}>返回请求列表</Button>
            </Flex>
          )}
          {requestId && !canSensitive && (
            <Alert
              type="warning"
              message="需要敏感诊断读取权限才能查看生产诊断与历史。"
            />
          )}
          {requestId && canSensitive && (
            <ProductionEvidence
              key={requestId}
              requestId={requestId}
              onForbidden={onForbidden}
              render={props.renderProductionDiagnostics}
              renderTimeline={props.renderProductionTimeline}
            />
          )}
        </Drawer>
      )}
    </section>
  );
}
function ProductionEvidence({
  requestId,
  onForbidden,
  render,
  renderTimeline
}: {
  requestId: string;
  onForbidden: () => void;
  render?: GoldenWorkbenchProps['renderProductionDiagnostics'];
  renderTimeline?: GoldenWorkbenchProps['renderProductionTimeline'];
}) {
  const load = useCallback(
    (signal: AbortSignal) => getFileParseRequest(requestId, signal),
    [requestId]
  );
  const query = useGoldenQuery(requestId, load, onForbidden);
  const [evidenceArtifactId, setEvidenceArtifactId] = useState<string>();
  return (
    <Space direction="vertical" className="golden-full-width golden-production">
      <QueryFeedback query={query} />
      {renderTimeline?.(requestId, { onForbidden })}
      {query.data?.artifacts
        .filter((artifact) => artifact.artifactRole === 'EVIDENCE')
        .map((artifact) => (
          <Button
            key={artifact.artifactId}
            aria-pressed={evidenceArtifactId === artifact.artifactId}
            type={evidenceArtifactId === artifact.artifactId ? 'primary' : 'default'}
            onClick={() => setEvidenceArtifactId(artifact.artifactId)}
          >
            选择诊断 Evidence {artifact.artifactId}
          </Button>
        ))}
      {evidenceArtifactId &&
        query.data?.artifacts.some(
          (artifact) =>
            artifact.artifactId === evidenceArtifactId &&
            artifact.artifactRole === 'EVIDENCE'
        ) && (
          <Fragment key={`diagnostics:${evidenceArtifactId}`}>
            {render?.({ requestId, evidenceArtifactId }, { onForbidden })}
          </Fragment>
        )}
    </Space>
  );
}
