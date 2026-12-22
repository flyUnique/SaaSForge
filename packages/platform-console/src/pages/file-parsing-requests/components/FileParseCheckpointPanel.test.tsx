import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import type { ReactNode } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import type { FileParseCheckpoint, FileParseRequestRecord } from '../../../entities/file-parsing/types';

const apiMocks = vi.hoisted(() => ({
  confirmFileParseCheckpoint: vi.fn(),
  confirmFileParseRoute: vi.fn(),
  getFileParseCheckpoint: vi.fn(),
  rejectFileParseCheckpoint: vi.fn()
}));

vi.mock('../../../shared/api/fileParsingApi', () => apiMocks);
vi.mock('../../../features/permissions/PermissionGate', () => ({
  PermissionGate: ({ children }: { children: ReactNode }) => <>{children}</>
}));

import { FileParseCheckpointPanel } from './FileParseCheckpointPanel';

describe('FileParseCheckpointPanel', () => {
  beforeEach(() => {
    apiMocks.getFileParseCheckpoint.mockResolvedValue(checkpoint());
    apiMocks.confirmFileParseCheckpoint.mockResolvedValue(checkpoint('CONFIRMED'));
  });

  afterEach(() => {
    cleanup();
    vi.resetAllMocks();
  });

  it('does not report a missing checkpoint on a failed read and can retry locally', async () => {
    apiMocks.getFileParseCheckpoint.mockRejectedValueOnce(new Error('checkpoint 离线')).mockResolvedValueOnce(checkpoint());
    renderPanel(vi.fn());
    expect(await screen.findByRole('button', { name: '重试加载检查点' })).toBeInTheDocument();
    expect(screen.queryByText('当前请求没有打开的 checkpoint。')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '重试加载检查点' }));
    expect(await screen.findByText('GROUP_CONFIRMATION')).toBeInTheDocument();
  });

  it('confirms an open checkpoint with selected groups and artifacts', async () => {
    const user = userEvent.setup();
    const onChanged = vi.fn();
    renderPanel(onChanged);

    await screen.findByText('GROUP_CONFIRMATION');
    await user.click(screen.getByRole('button', { name: /确认 checkpoint/ }));

    await waitFor(() => expect(apiMocks.confirmFileParseCheckpoint).toHaveBeenCalledWith('10', {
      checkpointId: '8401',
      checkpointVersionNo: '3',
      confirmedGroups: [{ groupCode: 'group-1', artifactIds: ['601'] }],
      confirmedArtifactOrder: ['601'],
      riskAcknowledgements: [],
      comment: ''
    }));
    expect(onChanged).toHaveBeenCalled();
    expect(await screen.findByText('CONFIRMED')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /确认 checkpoint/ })).not.toBeInTheDocument();
  });

  it('requires each group to select an offered route and submits their explicit selection and reason', async () => {
    const user = userEvent.setup();
    const onChanged = vi.fn();
    const request = requestRecord();
    request.groups.push({ ...request.groups[0]!, groupId: '702', groupCode: 'group-2', groupOrder: 2 });
    const routeChoices = [
      { groupId: '701', routeCodes: ['format-1', 'format-2'] },
      { groupId: '702', routeCodes: ['format-3'] }
    ];
    const routeCheckpoint = {
      ...checkpoint(),
      stageCode: 'ROUTE',
      checkpointType: 'ROUTE_CONFIRMATION',
      routeChoices,
      safeSummary: { choices: { '701': ['format-1', 'format-2'], '702': ['format-3'] } }
    };
    apiMocks.getFileParseCheckpoint.mockResolvedValue(routeCheckpoint);
    apiMocks.confirmFileParseRoute.mockResolvedValue({ ...routeCheckpoint, state: 'CONFIRMED', versionNo: '4' });
    render(<AntdApp><FileParseCheckpointPanel request={request} canReview onChanged={onChanged} /></AntdApp>);

    const confirm = await screen.findByRole('button', { name: '确认路由' });
    expect(confirm).toBeDisabled();
    expect(screen.queryByRole('combobox', { name: 'group-1 包含的工件' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('combobox', { name: 'group-1 的路由' }));
    await user.click(await screen.findByRole('option', { name: 'format-2' }));
    await user.type(screen.getByLabelText('路由确认原因'), '核对页首标记');
    expect(confirm).toBeDisabled();
    await user.click(screen.getByRole('combobox', { name: 'group-2 的路由' }));
    await user.click(await screen.findByRole('option', { name: 'format-3' }));
    await user.click(confirm);

    await waitFor(() => expect(apiMocks.confirmFileParseRoute).toHaveBeenCalledWith('10', {
      checkpointId: '8401', checkpointVersionNo: '3',
      selectedRoutes: { '701': 'format-2', '702': 'format-3' }, reason: '核对页首标记'
    }));
    expect(apiMocks.confirmFileParseCheckpoint).not.toHaveBeenCalled();
    expect(onChanged).toHaveBeenCalledOnce();
  });

  it('does not refresh a different request when the previous checkpoint submission finishes late', async () => {
    let finish!: (value: unknown) => void;
    apiMocks.confirmFileParseCheckpoint.mockImplementationOnce(() => new Promise(resolve => { finish = resolve; }));
    const oldChanged = vi.fn();
    const nextChanged = vi.fn();
    const user = userEvent.setup();
    const view = render(<AntdApp><FileParseCheckpointPanel request={requestRecord()} canReview onChanged={oldChanged} /></AntdApp>);
    await screen.findByText('GROUP_CONFIRMATION');
    await user.click(screen.getByRole('button', { name: /确认 checkpoint/ }));
    view.rerender(<AntdApp><FileParseCheckpointPanel request={{ ...requestRecord(), requestId: '20' }} canReview onChanged={nextChanged} /></AntdApp>);
    await act(async () => finish(checkpoint('CONFIRMED')));
    expect(oldChanged).not.toHaveBeenCalled();
    expect(nextChanged).not.toHaveBeenCalled();
  });

  it('initializes only the explicit native members instead of all groupable archive artifacts', async () => {
    const request = requestWithArtifacts(['500', '501', '601', '602']);
    request.groups[0]!.safeSummary = { artifactIds: ['602', '601'] };
    renderRequest(request);
    await screen.findByText('GROUP_CONFIRMATION');
    fireEvent.click(screen.getByRole('button', { name: '确认 checkpoint' }));
    await waitFor(() => expect(apiMocks.confirmFileParseCheckpoint).toHaveBeenCalledWith('10', expect.objectContaining({
      confirmedGroups: [{ groupCode: 'group-1', artifactIds: ['602', '601'] }],
      confirmedArtifactOrder: ['602', '601']
    })));
  });

  it('keeps the declared member order for multiple groups and the overall confirmation order', async () => {
    const request = requestWithArtifacts(['601', '602', '603']);
    request.groups = [
      { ...request.groups[0]!, safeSummary: { artifactIds: ['603', '601'] } },
      { ...request.groups[0]!, groupId: '702', groupCode: 'group-2', groupOrder: 2, safeSummary: { artifactIds: ['602'] } }
    ];
    renderRequest(request);
    await screen.findByText('GROUP_CONFIRMATION');
    fireEvent.click(screen.getByRole('button', { name: '确认 checkpoint' }));
    await waitFor(() => expect(apiMocks.confirmFileParseCheckpoint).toHaveBeenCalledWith('10', expect.objectContaining({
      confirmedGroups: [{ groupCode: 'group-1', artifactIds: ['603', '601'] }, { groupCode: 'group-2', artifactIds: ['602'] }],
      confirmedArtifactOrder: ['603', '601', '602']
    })));
  });

  it('uses only unique string members that remain groupable artifacts of this request', async () => {
    const request = requestWithArtifacts(['601', '602', '603', '604']);
    request.artifacts[3]!.groupable = false;
    request.groups[0]!.safeSummary = { artifactIds: ['603', 'missing', '604', '601', '603', 602] };
    renderRequest(request);
    await screen.findByText('GROUP_CONFIRMATION');
    fireEvent.click(screen.getByRole('button', { name: '确认 checkpoint' }));
    await waitFor(() => expect(apiMocks.confirmFileParseCheckpoint).toHaveBeenCalledWith('10', expect.objectContaining({
      confirmedGroups: [{ groupCode: 'group-1', artifactIds: ['603', '601'] }],
      confirmedArtifactOrder: ['603', '601']
    })));
  });

  it.each([{}, { artifactIds: [] }, { artifactIds: '601' }, { artifactIds: [601] }])(
    'requires an explicit human choice when group membership is absent or invalid: %j', async (safeSummary) => {
      const request = requestRecord();
      request.groups[0]!.safeSummary = safeSummary;
      renderRequest(request);
      await screen.findByText('GROUP_CONFIRMATION');
      expect(screen.getByRole('button', { name: '确认 checkpoint' })).toBeDisabled();
      expect(apiMocks.confirmFileParseCheckpoint).not.toHaveBeenCalled();
    }
  );

  it('preserves a manually cleared selection and notes when the same checkpoint request refreshes', async () => {
    const user = userEvent.setup();
    const request = requestRecord();
    const view = renderRequest(request);
    await screen.findByText('GROUP_CONFIRMATION');
    await user.click(screen.getByRole('combobox', { name: 'group-1 包含的工件' }));
    await user.keyboard('{Backspace}{Escape}');
    await user.type(screen.getByLabelText('确认备注'), '人工备注');
    expect(screen.getByRole('button', { name: '确认 checkpoint' })).toBeDisabled();
    view.rerender(panel({ ...request, versionNo: '4', artifacts: [...request.artifacts], groups: [...request.groups] }));
    expect(screen.getByRole('button', { name: '确认 checkpoint' })).toBeDisabled();
    expect(screen.getByLabelText('确认备注')).toHaveValue('人工备注');
    expect(apiMocks.getFileParseCheckpoint).toHaveBeenCalledTimes(1);
  });

  it('removes expired artifact options on refresh without selecting newly available artifacts', async () => {
    const request = requestWithArtifacts(['601', '602']);
    request.groups[0]!.safeSummary = { artifactIds: ['601', '602'] };
    const view = renderRequest(request);
    await screen.findByText('GROUP_CONFIRMATION');
    const refreshed = requestWithArtifacts(['601', '602', '603']);
    refreshed.artifacts[0]!.groupable = false;
    refreshed.artifacts = refreshed.artifacts.filter(artifact => artifact.artifactId !== '602');
    view.rerender(panel(refreshed));
    expect(screen.getByRole('button', { name: '确认 checkpoint' })).toBeDisabled();
    const restored = requestWithArtifacts(['601', '602', '603']);
    view.rerender(panel(restored));
    expect(screen.getByRole('button', { name: '确认 checkpoint' })).toBeDisabled();
  });

  it('discards a removed group selection before that group is later offered with new explicit members', async () => {
    const request = requestWithArtifacts(['601', '602']);
    const view = renderRequest(request);
    await screen.findByText('GROUP_CONFIRMATION');
    view.rerender(panel({ ...request, groups: [] }));
    expect(screen.getByRole('button', { name: '确认 checkpoint' })).toBeDisabled();
    view.rerender(panel({ ...request, groups: [{ ...request.groups[0]!, safeSummary: { artifactIds: ['602'] } }] }));
    fireEvent.click(screen.getByRole('button', { name: '确认 checkpoint' }));
    await waitFor(() => expect(apiMocks.confirmFileParseCheckpoint).toHaveBeenCalledWith('10', expect.objectContaining({
      confirmedGroups: [{ groupCode: 'group-1', artifactIds: ['602'] }]
    })));
  });

  it('loads a new checkpoint and resets its selection, notes and risks within the same request', async () => {
    const user = userEvent.setup();
    apiMocks.getFileParseCheckpoint.mockResolvedValueOnce(checkpoint()).mockResolvedValueOnce({ ...checkpoint(), checkpointId: '8402' });
    const request = requestWithArtifacts(['601', '602']);
    const view = renderRequest(request);
    await screen.findByText('GROUP_CONFIRMATION');
    await user.type(screen.getByLabelText('确认备注'), '旧备注');
    await user.type(screen.getByLabelText('风险确认，可用英文逗号分隔'), '旧风险');
    view.rerender(panel({ ...request, activeCheckpointId: '8402', groups: [{ ...request.groups[0]!, safeSummary: { artifactIds: ['602'] } }] }));
    await screen.findByText('8402');
    expect(screen.getByLabelText('确认备注')).toHaveValue('');
    expect(screen.getByLabelText('风险确认，可用英文逗号分隔')).toHaveValue('');
    fireEvent.click(screen.getByRole('button', { name: '确认 checkpoint' }));
    await waitFor(() => expect(apiMocks.confirmFileParseCheckpoint).toHaveBeenCalledWith('10', expect.objectContaining({
      checkpointId: '8402', confirmedGroups: [{ groupCode: 'group-1', artifactIds: ['602'] }]
    })));
    expect(apiMocks.getFileParseCheckpoint).toHaveBeenCalledTimes(2);
  });

  it('resets edits and declared members when the request identity changes', async () => {
    const user = userEvent.setup();
    const request = requestWithArtifacts(['601', '602']);
    const view = renderRequest(request);
    await screen.findByText('GROUP_CONFIRMATION');
    await user.type(screen.getByLabelText('确认备注'), '旧请求');
    apiMocks.getFileParseCheckpoint.mockResolvedValueOnce({ ...checkpoint(), requestId: '20', checkpointId: '9401' });
    view.rerender(panel({ ...request, requestId: '20', activeCheckpointId: '9401', groups: [{ ...request.groups[0]!, safeSummary: { artifactIds: ['602'] } }] }));
    await screen.findByText('9401');
    expect(screen.getByLabelText('确认备注')).toHaveValue('');
    fireEvent.click(screen.getByRole('button', { name: '确认 checkpoint' }));
    await waitFor(() => expect(apiMocks.confirmFileParseCheckpoint).toHaveBeenCalledWith('20', expect.objectContaining({
      checkpointId: '9401', confirmedGroups: [{ groupCode: 'group-1', artifactIds: ['602'] }]
    })));
  });

  it('disables checkpoint confirmation until groups and artifacts are available', async () => {
    render(
      <AntdApp>
        <FileParseCheckpointPanel
          request={{
            ...requestRecord(),
            groups: [],
            artifacts: []
          }}
          canReview
        />
      </AntdApp>
    );

    expect(await screen.findByRole('button', { name: /确认 checkpoint/ })).toBeDisabled();
  });
});

function renderPanel(onChanged: () => void) {
  render(
    <AntdApp>
      <FileParseCheckpointPanel request={requestRecord()} canReview onChanged={onChanged} />
    </AntdApp>
  );
}

function requestRecord(): FileParseRequestRecord {
  return {
    id: '10',
    requestId: '10',
    profileCode: 'generic-doc',
    bizType: 'GENERIC_DOC',
    bizId: 'doc-100',
    inputFileCode: 'file-1',
    status: 'CANDIDATE_READY',
    inputItemCount: 1,
    artifactCount: 1,
    groupCount: 1,
    candidateItemCount: 1,
    blockingIssueCount: 0,
    warningIssueCount: 0,
    safeSummary: {},
    artifacts: [{
      artifactId: '601',
      inputItemId: '401',
      stageReceiptId: '501',
      artifactRole: 'PREPROCESS_PAGE',
      fileCode: 'page-1',
      contentType: 'image/png',
      sizeBytes: 2048,
      checksumSha256: 'sha256-1',
      pageIndex: 1,
      pageLabel: 'page 1',
      width: 1200,
      height: 1600,
      groupable: true,
      restricted: false,
      safeSummary: {},
      createdAt: '2026-09-01T10:00:00Z'
    }],
    groups: [{
      groupId: '701',
      groupCode: 'group-1',
      groupType: 'GENERIC',
      groupOrder: 1,
      state: 'CONFIRMED',
      confidence: 0.92,
      safeSummary: { artifactIds: ['601'] },
      createdAt: '2026-09-01T10:00:00Z',
      updatedAt: '2026-09-01T10:01:00Z'
    }],
    issues: [],
    stageTimeline: [],
    activeCheckpointId: '8401',
    retryEligible: false,
    cancelEligible: false,
    detailStatusRevealed: false,
    asyncJobId: '9001',
    createdAt: '2026-09-01T10:00:00Z',
    versionNo: '3'
  };
}

function checkpoint(state: FileParseCheckpoint['state'] = 'OPEN'): FileParseCheckpoint {
  return {
    checkpointId: '8401',
    requestId: '10',
    asyncJobId: '9001',
    stageCode: 'PREPROCESS',
    stageOrder: 2,
    stageAttempt: 1,
    checkpointType: 'GROUP_CONFIRMATION',
    state,
    safeSummary: { groupCount: 1 },
    versionNo: '3',
    deadlineAt: '2026-09-01T10:30:00Z',
    createdAt: '2026-09-01T10:00:00Z'
  };
}

function panel(request: FileParseRequestRecord) {
  return <AntdApp><FileParseCheckpointPanel request={request} canReview /></AntdApp>;
}

function renderRequest(request: FileParseRequestRecord) {
  return render(panel(request));
}

function requestWithArtifacts(ids: string[]): FileParseRequestRecord {
  const request = requestRecord();
  request.artifacts = ids.map(artifactId => ({ ...request.artifacts[0]!, artifactId, fileCode: `file-${artifactId}` }));
  return request;
}
