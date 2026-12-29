import { FileParsingGoldenPage } from '../../../pages/file-parsing-debug/FileParsingGoldenPage';
import * as parsingApi from '../../../shared/api/fileParsingApi';
import type { FileParseProfileDetail, FileParseProfileVersion } from '../../../entities/file-parsing/types';
import { buildGoldenProfileEntryHref } from './goldenProfileEntry';
import {
  act,
  cleanup,
  fireEvent,
  screen,
  waitFor,
  within
} from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { PlatformConsoleAuthProvider } from '../../auth/AuthProvider';
import type { PlatformConsoleAuthState } from '../../../types';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { GoldenWorkbench } from './GoldenWorkbench';
import {
  clearAuthSession,
  setAuthSession
} from '../../../shared/api/authSessionStorage';
import { emptyGoldenAssertions } from './GoldenAssertionsEditor';
function auth(
  permissions: string[],
  appId = '2',
  tenantId = '9',
  sessionVersion = 'one'
): PlatformConsoleAuthState {
  setAuthSession({
    accessToken: 'test-token',
    refreshToken: 'test-refresh',
    accessTokenExpiresAt: '2099-01-01T00:00:00Z',
    refreshTokenExpiresAt: '2099-01-01T00:00:00Z',
    sessionId: '1',
    version: sessionVersion
  });
  return {
    me: {
      app: { appId, appCode: 'test', appName: 'Test', appVersion: '0' },
      tenant: {
        tenantId,
        tenantType: 'ADMIN',
        tenantCode: 'test',
        tenantName: 'Test',
        tenantVersion: '0'
      },
      principal: {
        principalType: 'SYS_USER',
        principalId: '1',
        displayName: 'Fixture',
        userType: 'INTERNAL'
      },
      roleCodes: [],
      permissionCodes: permissions,
      dataScopes: [],
      primaryOrgId: null,
      orgIds: [],
      positionIds: [],
      traceId: null,
      authMethod: 'BEARER'
    },
    sessionVersion,
    permissionsSet: new Set(permissions),
    rolesSet: new Set(),
    isAuthenticated: true,
    isInitializing: false,
    isSwitchingTenant: false,
    availableTenants: [],
    logout: vi.fn(),
    loadAvailableTenants: vi.fn(),
    switchTenant: vi.fn(),
    refreshMe: vi.fn()
  };
}
const manage = 'file-parsing:debug-case:manage';
const read = 'file-parsing:debug-result:read';
const wire = (data: unknown) =>
  new Response(JSON.stringify({ success: true, data }));
afterEach(() => {
  cleanup();
  clearAuthSession();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});
it('keeps sample maintenance and run history independently navigable without stacking them in the workspace', async () => {
  const methods: string[] = [];
  const fetcher = vi.fn((...request: [RequestInfo | URL, RequestInit?]) => {
    methods.push(request[1]?.method ?? 'GET');
    return Promise.resolve(wire([]));
  });
  vi.stubGlobal('fetch', fetcher);
  renderWithDesign(
    <PlatformConsoleAuthProvider auth={auth([manage, read])}>
      <GoldenWorkbench />
    </PlatformConsoleAuthProvider>
  );
  expect(screen.getByRole('tab', { name: '工作区' })).toHaveAttribute(
    'aria-selected',
    'true'
  );
  expect(
    screen.queryByRole('button', { name: '新建样本' })
  ).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('tab', { name: '样本库' }));
  fireEvent.click(screen.getByRole('button', { name: '新建样本' }));
  fireEvent.change(screen.getByLabelText('样本编码'), {
    target: { value: 'retained-sample-draft' }
  });
  const modal = screen.getByRole('dialog', { name: '新建样本' });
  fireEvent.click(within(modal).getByRole('button', { name: '取消' }));
  fireEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
  await waitFor(() =>
    expect(
      screen.queryByRole('button', { name: '继续编辑' })
    ).not.toBeInTheDocument()
  );
  await waitFor(() =>
    expect(screen.getByDisplayValue('retained-sample-draft')).toBeVisible()
  );
  fireEvent.click(within(modal).getByRole('button', { name: '取消' }));
  fireEvent.click(await screen.findByRole('button', { name: '放弃修改' }));
  await waitFor(() =>
    expect(
      screen.queryByRole('dialog', { name: '新建样本' })
    ).not.toBeInTheDocument()
  );
  fireEvent.click(screen.getByRole('tab', { name: '运行记录' }));
  expect(await screen.findByText('本页没有可见运行')).toBeVisible();
  expect(
    screen.queryByRole('button', { name: '新建样本' })
  ).not.toBeInTheDocument();
  expect(methods.every((method) => method === 'GET')).toBe(true);
});
it.each(['app', 'tenant', 'session', 'permission'])(
  'clears private drafts when trusted %s changes',
  async (change) => {
    vi.stubGlobal(
      'fetch',
      vi.fn(() => Promise.resolve(wire([])))
    );
    const first = auth([manage, read]);
    const view = renderWithDesign(
      <PlatformConsoleAuthProvider auth={first}>
        <GoldenWorkbench />
      </PlatformConsoleAuthProvider>
    );
    fireEvent.click(screen.getByRole('tab', { name: '样本库' }));
    fireEvent.click(screen.getByRole('button', { name: '新建样本' }));
    fireEvent.change(screen.getByLabelText('样本编码'), {
      target: { value: 'private-draft' }
    });
    const next = auth(
      change === 'permission' ? [read] : [manage, read],
      change === 'app' ? '3' : '2',
      change === 'tenant' ? '10' : '9',
      change === 'session' ? 'two' : 'one'
    );
    view.rerender(
      <PlatformConsoleAuthProvider auth={next}>
        <GoldenWorkbench />
      </PlatformConsoleAuthProvider>
    );
    expect(screen.queryByDisplayValue('private-draft')).not.toBeInTheDocument();
    await waitFor(() => expect(fetch).toHaveBeenCalled());
  }
);
it('clears the whole owner on current 403 and ignores a late success from another query', async () => {
  let finish: (response: Response) => void = () => undefined;
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string) =>
      url.includes('/runs')
        ? new Promise((resolve) => {
            finish = resolve;
          })
        : Promise.resolve(
            new Response('{"success":false,"message":"revoked"}', {
              status: 403
            })
          )
    )
  );
  renderWithDesign(
    <PlatformConsoleAuthProvider auth={auth([manage, read])}>
      <GoldenWorkbench />
    </PlatformConsoleAuthProvider>
  );
  await screen.findByText(/当前读取已被拒绝/);
  await act(async () => finish(wire([])));
  expect(
    screen.queryByRole('button', { name: '新建样本' })
  ).not.toBeInTheDocument();
  expect(screen.queryByText('本页没有可见运行')).not.toBeInTheDocument();
});
const workbenchHeading = () =>
  screen.getByRole('heading', { level: 1, name: /文件解析工作区.*Golden 调试/ });
const denied = () => new Response('{"success":false}', { status: 403 });
const recoveryButton = () => screen.getByRole('button', { name: '重新核验权限' });

it('keeps a named page without reading private data while confirming identity or missing permissions', () => {
  const fetcher = vi.fn();
  vi.stubGlobal('fetch', fetcher);
  const access = auth([]);
  const view = renderWithDesign(
    <PlatformConsoleAuthProvider auth={{ ...access, isInitializing: true }}>
      <GoldenWorkbench />
    </PlatformConsoleAuthProvider>
  );
  expect(workbenchHeading()).toBeVisible();
  expect(screen.getByText(/正在确认当前身份/)).toBeVisible();
  view.rerender(
    <PlatformConsoleAuthProvider auth={access}>
      <GoldenWorkbench />
    </PlatformConsoleAuthProvider>
  );
  expect(workbenchHeading()).toBeVisible();
  expect(screen.getByText(/没有 Golden 工作台权限/)).toBeVisible();
  expect(fetcher).not.toHaveBeenCalled();
});

it('keeps one verification in flight and does not reopen the workbench on an empty or rejected result', async () => {
  let allowed = false;
  const fetcher = vi.fn(async () => allowed ? wire([]) : denied());
  vi.stubGlobal('fetch', fetcher);
  const access = auth([manage, read]);
  let finish!: () => void;
  vi.mocked(access.refreshMe)
    .mockImplementationOnce(() => new Promise<typeof access.me>(resolve => { finish = () => resolve(null); }))
    .mockRejectedValueOnce(new Error('private failure'))
    .mockResolvedValueOnce(access.me);
  renderWithDesign(
    <PlatformConsoleAuthProvider auth={access}>
      <GoldenWorkbench />
    </PlatformConsoleAuthProvider>
  );
  await screen.findByText(/当前读取已被拒绝/);
  const reads = fetcher.mock.calls.length;
  const retry = recoveryButton();
  fireEvent.click(retry);
  fireEvent.click(retry);
  await waitFor(() => expect(access.refreshMe).toHaveBeenCalledTimes(1));
  expect(retry).toHaveAttribute('aria-busy', 'true');
  expect(workbenchHeading()).toBeVisible();
  await act(async () => finish());
  expect(await screen.findByText(/权限核验失败/)).toBeVisible();
  expect(screen.getByRole('alert')).toContainElement(retry);
  expect(screen.getByRole('alert')).toHaveTextContent(/权限核验失败/);
  await act(async () => { fireEvent.click(retry); });
  expect(access.refreshMe).toHaveBeenCalledTimes(2);
  expect(await screen.findByText(/权限核验失败/)).toBeVisible();
  expect(screen.queryByText(/private failure/)).not.toBeInTheDocument();
  expect(screen.queryByRole('tab')).not.toBeInTheDocument();
  expect(fetcher).toHaveBeenCalledTimes(reads);
  allowed = true;
  fireEvent.click(retry);
  expect(await screen.findByRole('tab', { name: '工作区' })).toHaveAttribute('aria-selected', 'true');
  await waitFor(() => expect(fetcher.mock.calls.length).toBeGreaterThan(reads));
  expect(access.refreshMe).toHaveBeenCalledTimes(3);
  expect(screen.queryByText(/权限核验失败|当前读取已被拒绝/)).not.toBeInTheDocument();
  expect(workbenchHeading()).toBeVisible();
});

it('does not start a queued verification after leaving the workbench', async () => {
  vi.stubGlobal('fetch', vi.fn(async () => denied()));
  const access = auth([read]);
  const view = renderWithDesign(
    <PlatformConsoleAuthProvider auth={access}>
      <GoldenWorkbench />
    </PlatformConsoleAuthProvider>
  );
  await screen.findByText(/当前读取已被拒绝/);
  fireEvent.click(recoveryButton());
  view.unmount();
  await act(async () => {});
  expect(access.refreshMe).not.toHaveBeenCalled();
});

it('isolates verification errors and late successes across App changes', async () => {
  const fetcher = vi.fn(async () => denied());
  vi.stubGlobal('fetch', fetcher);
  const first = auth([read]);
  const owner = (access: PlatformConsoleAuthState) => (
    <PlatformConsoleAuthProvider auth={access}>
      <GoldenWorkbench />
    </PlatformConsoleAuthProvider>
  );
  let finish!: () => void;
  vi.mocked(first.refreshMe)
    .mockRejectedValueOnce(new Error('denied'))
    .mockImplementationOnce(() => new Promise<typeof first.me>(resolve => { finish = () => resolve(first.me); }));
  const view = renderWithDesign(owner(first));
  await screen.findByText(/当前读取已被拒绝/);
  fireEvent.click(recoveryButton());
  await screen.findByText(/权限核验失败/);
  const second = auth([read], '3');
  view.rerender(owner(second));
  await screen.findByText(/当前读取已被拒绝/);
  expect(screen.queryByText(/权限核验失败/)).not.toBeInTheDocument();
  view.rerender(owner(first));
  await screen.findByText(/当前读取已被拒绝/);
  fireEvent.click(recoveryButton());
  await waitFor(() => expect(first.refreshMe).toHaveBeenCalledTimes(2));
  view.rerender(owner(second));
  await screen.findByText(/当前读取已被拒绝/);
  view.rerender(owner(first));
  await screen.findByText(/当前读取已被拒绝/);
  const reads = fetcher.mock.calls.length;
  await act(async () => finish());
  expect(fetcher).toHaveBeenCalledTimes(reads);
  expect(recoveryButton()).toBeEnabled();
});

it('case-only access permits creation without private list reads or execute', async () => {
  const fetcher = vi.fn();
  vi.stubGlobal('fetch', fetcher);
  renderWithDesign(
    <PlatformConsoleAuthProvider auth={auth([manage])}>
      <GoldenWorkbench />
    </PlatformConsoleAuthProvider>
  );
  expect(screen.getByRole('button', { name: '新建样本' })).toBeEnabled();
  expect(
    screen.queryByRole('button', { name: '提交评估' })
  ).not.toBeInTheDocument();
  expect(fetcher).not.toHaveBeenCalled();
});

it('clears and suspends the workbench when storage logs out before the auth provider catches up', async () => {
  vi.stubGlobal(
    'fetch',
    vi.fn(() => Promise.resolve(wire([])))
  );
  renderWithDesign(
    <PlatformConsoleAuthProvider auth={auth([manage])}>
      <GoldenWorkbench />
    </PlatformConsoleAuthProvider>
  );
  fireEvent.click(screen.getByRole('button', { name: '新建样本' }));
  fireEvent.change(screen.getByLabelText('样本编码'), {
    target: { value: 'private-before-logout' }
  });
  act(() => {
    clearAuthSession();
    window.dispatchEvent(
      new StorageEvent('storage', {
        key: 'saasforge.admin.authSession',
        newValue: null
      })
    );
  });
  expect(
    screen.queryByDisplayValue('private-before-logout')
  ).not.toBeInTheDocument();
  expect(
    screen.queryByRole('button', { name: '新建样本' })
  ).not.toBeInTheDocument();
});

it.each(['success', 'forbidden'])(
  'does not publish old App query %s into the new owner',
  async (late) => {
    let resolveOld: (response: Response) => void = () => undefined;
    let calls = 0;
    const caseRow = (code: string) => ({
      caseId: '6',
      code,
      description: '',
      tags: [],
      currentRevisionId: null,
      archived: false,
      versionNo: '1',
      createdAt: 'now',
      updatedAt: 'now'
    });
    vi.stubGlobal(
      'fetch',
      vi.fn((url: string) => {
        if (url.includes('/cases?') && ++calls === 1)
          return new Promise((resolve) => {
            resolveOld = resolve;
          });
        return Promise.resolve(
          wire(url.includes('/cases?') ? [caseRow('new-app')] : [])
        );
      })
    );
    const view = renderWithDesign(
      <PlatformConsoleAuthProvider auth={auth([read])}>
        <GoldenWorkbench />
      </PlatformConsoleAuthProvider>
    );
    await waitFor(() => expect(calls).toBe(1));
    view.rerender(
      <PlatformConsoleAuthProvider auth={auth([read], '3')}>
        <GoldenWorkbench />
      </PlatformConsoleAuthProvider>
    );
    await screen.findByRole('button', { name: '打开样例 new-app' });
    await act(async () =>
      resolveOld(
        late === 'forbidden'
          ? new Response('{"success":false,"message":"old forbidden"}', {
              status: 403
            })
          : wire([caseRow('old-private')])
      )
    );
    expect(
      screen.getByRole('button', { name: '打开样例 new-app' })
    ).toBeVisible();
    expect(
      screen.queryByText(/old-private|old forbidden|当前读取已被拒绝/)
    ).not.toBeInTheDocument();
  }
);

it.each(['accepted', 'retry', 'single'])(
  'composes a real revision into PARSE_COMPARE with two exact targets and preserves the %s command across navigation',
  async (submission) => {
    const hash = 'a'.repeat(64);
    const writes: string[] = [];
    const item = {
      caseId: '6',
      code: 'sample',
      description: '',
      tags: [],
      currentRevisionId: '5',
      archived: false,
      versionNo: '2',
      createdAt: 'now',
      updatedAt: 'now'
    };
    const revision = {
      revisionId: '5',
      caseId: '6',
      revisionNo: 1,
      previousRevisionId: null,
      source: {
        sourceRequestId: '11',
        roots: [
          {
            rootCode: 'actual',
            groupId: '13',
            pageArtifactIds: ['21'],
            replayArtifactIds: ['31']
          }
        ]
      },
      sourceDigest: hash,
      expectedDigest: hash,
      assertions: emptyGoldenAssertions(),
      actionAt: 'now'
    };
    const profile = {
      profileId: '4',
      profileCode: 'actual',
      displayName: 'Actual',
      businessHandlerCode: 'h',
      status: 'ACTIVE',
      rowVersionNo: '1',
      summaryColumns: []
    };
    const version = {
      ...profile,
      profileVersionId: '51',
      versionNo: 3,
      status: 'PUBLISHED',
      rowVersionNo: '1',
      contentHash: hash,
      inputPolicy: {
        allowedContentTypes: ['image/png'],
        maxBytes: '100',
        maxPages: 1,
        maxPixelsPerPage: '100'
      },
      stageConfig: [],
      outputSchema: {},
      qualityPolicy: { minQualityScore: 0 },
      reviewPolicy: { required: false },
      retentionPolicy: { intermediateDays: 1 }
    };
    const run = {
      runId: '7',
      asyncJobId: '17',
      mode: 'PARSE_COMPARE',
      state: 'COMPLETED',
      frozenDigest: hash,
      resumeFromRunId: null,
      reuseDepth: 0,
      caseCount: 1,
      passCount: 1,
      failCount: 0,
      errorCount: 0,
      cancelledCount: 0,
      outputBytes: '0',
      createdAt: 'now',
      deadline: 'later',
      completedAt: 'done',
      selections: []
    };
    vi.stubGlobal(
      'fetch',
      vi.fn((url: string, init: RequestInit) => {
        if (init.method === 'POST') {
          writes.push(String(init.body));
          if (submission === 'retry' && writes.length === 1)
            return Promise.reject(new Error('提交结果待确认'));
          return Promise.resolve(wire(run));
        }
        const data = url.endsWith('/lifecycle')
          ? {
              revisionId: '5',
              caseId: '6',
              isRetired: false,
              retiredAt: null,
              caseVersion: '2',
              caseArchived: false,
              currentRevisionId: '5',
              isCurrent: true
            }
          : url.endsWith('/expected')
            ? { n: 1 }
            : url.endsWith('/revisions')
              ? [revision]
              : url.endsWith('/cases/6')
                ? item
                : url.includes('/debug/cases?')
                  ? [item]
                  : url.endsWith('/profiles')
                    ? [profile]
                    : url.endsWith('/profiles/actual')
                      ? { ...profile, versions: [version] }
                      : url.endsWith('/runs/7/snapshot')
                        ? { run, cases: [] }
                        : [];
        return Promise.resolve(wire(data));
      })
    );
    renderWithDesign(
      <PlatformConsoleAuthProvider
        auth={auth([
          read,
          'file-parsing:debug-run:execute',
          'file-parsing:profile:read'
        ])}
      >
        <GoldenWorkbench />
      </PlatformConsoleAuthProvider>
    );
    fireEvent.click(screen.getByRole('tab', { name: '样本库' }));
    const samples = within(screen.getByRole('tabpanel', { name: /^(?:Tab 2 of 3 )?样本库$/ }));
    fireEvent.click(
      await samples.findByRole('button', { name: '查看样本 sample' })
    );
    const caseDetails = within(await screen.findByRole('dialog', { name: '样本详情 · sample' }));
    fireEvent.click(
      await caseDetails.findByRole('button', { name: '查看样本版本 1' })
    );
    const revisionDetails = within(await screen.findByRole('dialog', { name: '样本版本 v1' }));
    await waitFor(() =>
      expect(revisionDetails.getByRole('button', { name: '加入运行选择' })).toBeEnabled()
    );
    if (submission === 'single') {
      fireEvent.click(revisionDetails.getByRole('button', { name: '在工作区查看' }));
      fireEvent.click(within(screen.getByRole('tabpanel', { name: /^(?:Tab 1 of 3 )?工作区$/ })).getByRole('button', { name: '运行此样本' }));
    } else {
      fireEvent.click(revisionDetails.getByRole('button', { name: '加入运行选择' }));
    }
    let settings = within(await screen.findByRole('dialog', { name: '运行设置与提交' }));
    expect(settings.getByText('选中 1 / 100 个不同的不可变版本')).toBeVisible();
    fireEvent.mouseDown(settings.getByRole('combobox', { name: '评估模式' }));
    fireEvent.click(await screen.findByText('解析对比（两侧可能调用 OCR/AI）'));
    expect(settings.getByRole('button', { name: '提交评估' })).toBeDisabled();
    fireEvent.click(
      await settings.findByRole('button', { name: /候选 Profile Actual/ })
    );
    fireEvent.click(
      await settings.findByRole('button', { name: /候选 PUBLISHED 3/ })
    );
    expect(settings.getByRole('button', { name: '提交评估' })).toBeDisabled();
    fireEvent.click(
      await settings.findByRole('button', { name: /基线 Profile Actual/ })
    );
    fireEvent.click(
      await settings.findByRole('button', { name: /基线 PUBLISHED 3/ })
    );
    fireEvent.click(settings.getByRole('button', { name: '提交评估' }));
    if (submission === 'retry') {
      await settings.findByText(/网络异常/);
      fireEvent.click(settings.getByRole('button', { name: '返回工作区' }));
      fireEvent.click(screen.getByRole('tab', { name: '运行记录' }));
      fireEvent.click(screen.getByRole('button', { name: '查看本次提交' }));
      settings = within(await screen.findByRole('dialog', { name: '运行设置与提交' }));
      expect(settings.getByRole('combobox', { name: '评估模式' })).toBeDisabled();
      fireEvent.click(settings.getByRole('button', { name: '重试相同评估命令' }));
    }
    await screen.findByText('已受理运行 7');
    const command = JSON.parse(writes[0]);
    expect(command.mode).toBe('PARSE_COMPARE');
    expect(command.cases).toHaveLength(1);
    expect(
      command.cases[0].targets.map((target: { side: string }) => target.side)
    ).toEqual(['CANDIDATE', 'BASELINE']);
    expect(
      command.cases[0].targets.every(
        (target: { versionId: string; templates: unknown[] }) =>
          target.versionId === '51' && target.templates.length === 0
      )
    ).toBe(true);
    expect(
      within(screen.getByRole('tabpanel', { name: /^(?:Tab 1 of 3 )?工作区$/ })).getByText(
        'Run 7'
      )
    ).toBeVisible();
    expect(writes).toHaveLength(submission === 'retry' ? 2 : 1);
    if (submission === 'retry') expect(writes[1]).toBe(writes[0]);
  }
);

it('opens a stored run-case in the linked field workspace instead of appending diagnostics beneath history', async () => {
  const hash = 'a'.repeat(64);
  const run = {
    runId: '7',
    asyncJobId: '17',
    mode: 'RULE_REPLAY',
    state: 'COMPLETED',
    frozenDigest: hash,
    resumeFromRunId: null,
    reuseDepth: 0,
    caseCount: 1,
    passCount: 1,
    failCount: 0,
    errorCount: 0,
    cancelledCount: 0,
    outputBytes: '0',
    createdAt: 'now',
    deadline: 'later',
    completedAt: 'done',
    selections: [
      { caseOrder: 0, revisionId: '5', sourceRequestId: '11', targets: [] }
    ]
  };
  const runCase = {
    runCaseId: '8',
    revisionId: '5',
    caseOrder: 0,
    state: 'PASS',
    attempt: 1,
    nextRunAt: null,
    reusedFromRunCaseId: null, resultAvailable: true,
    outputBytes: '0',
    errorCode: null
  };
  const candidate = {
    rootCode: 'root',
    sourceGroupId: null,
    sourceRefs: [],
    value: { amount: '1280.00' },
    evidence: []
  };
  vi.stubGlobal(
    'fetch',
    vi.fn((url: string) =>
      Promise.resolve(
        wire(
          url.includes('/runs?')
            ? [run]
            : url.endsWith('/runs/7/snapshot')
              ? { run, cases: [runCase] }
                : url.endsWith('/output')
                  ? {
                      candidate: {
                        completeness: 'PARTIAL_DEBUG',
                        candidates: [candidate],
                        issues: [],
                        transformations: [],
                        diagnostics: [],
                        decisions: [],
                        counts: { pageCount: 1, candidateCount: 1 }
                      },
                      candidateValue: candidate.value
                    }
                  : url.endsWith('/diff')
                    ? {
                        candidateGolden: {
                          status: 'PASS',
                          truncated: false,
                          errorCode: null,
                          differences: []
                        }
                      }
                    : url.includes('/diagnostics?')
                      ? {
                          version: 2,
                          schema: 'layout-diagnostics-v2',
                          entries: [],
                          offset: 0,
                          limit: 100,
                          hasMore: false,
                          truncated: false,
                          truncatedRules: [],
                          contexts: []
                        }
                      : url.endsWith('/revisions/5')
                        ? {
                            revisionId: '5',
                            caseId: '6',
                            revisionNo: 1,
                            previousRevisionId: null,
                            source: { sourceRequestId: '11', roots: [] },
                            sourceDigest: hash,
                            expectedDigest: hash,
                            assertions: emptyGoldenAssertions(),
                            actionAt: 'now'
                          }
                        : []
        )
      )
    )
  );
  renderWithDesign(
    <PlatformConsoleAuthProvider auth={auth([read])}>
      <GoldenWorkbench />
    </PlatformConsoleAuthProvider>
  );
  fireEvent.click(screen.getByRole('tab', { name: '运行记录' }));
  fireEvent.click(await screen.findByRole('button', { name: '查看运行 7' }));
  const openRunCase = await screen.findByRole('button', { name: '查看执行项 8' });
  await act(async () => { fireEvent.click(openRunCase); });
  expect(
    await screen.findByRole('button', { name: '选择字段 /amount' })
  ).toHaveTextContent('1280.00');
  expect(screen.getByRole('tab', { name: '工作区' })).toHaveAttribute(
    'aria-selected',
    'true'
  );
  await waitFor(() =>
    expect(
      screen.queryByRole('dialog', { name: '运行详情 · 7' })
    ).not.toBeInTheDocument()
  );
  fireEvent.click(screen.getByRole('button', { name: '运行详情' }));
  expect(
    await screen.findByRole('dialog', { name: '运行详情 · 7' })
  ).toBeVisible();
});

it('includes sample dialog drafts in the single workbench route guard', async () => {
  const NativeRequest = Request;
  vi.stubGlobal(
    'Request',
    class extends NativeRequest {
      constructor(input: RequestInfo | URL, init?: RequestInit) {
        super(input, { ...init, signal: undefined });
      }
    }
  );
  vi.stubGlobal(
    'fetch',
    vi.fn(() => Promise.resolve(wire([])))
  );
  const state = auth([manage, read]);
  const router = createMemoryRouter([
    { path: '/', element: <GoldenWorkbench /> },
    { path: '/next', element: <div>next-page</div> }
  ]);
  renderWithDesign(
    <PlatformConsoleAuthProvider auth={state}>
      <RouterProvider router={router} />
    </PlatformConsoleAuthProvider>
  );
  fireEvent.click(screen.getByRole('tab', { name: '样本库' }));
  fireEvent.click(screen.getByRole('button', { name: '新建样本' }));
  fireEvent.change(screen.getByLabelText('样本编码'), {
    target: { value: 'guarded-draft' }
  });
  await act(async () => {
    void router.navigate('/next');
  });
  expect(await screen.findByRole('button', { name: '继续编辑' })).toBeVisible();
  expect(router.state.location.pathname).toBe('/');
  fireEvent.click(screen.getByRole('button', { name: '继续编辑' }));
  await waitFor(() =>
    expect(
      screen.queryByRole('button', { name: '继续编辑' })
    ).not.toBeInTheDocument()
  );
  expect(screen.getByDisplayValue('guarded-draft')).toBeVisible();
  router.dispose();
});

const entryHash='a'.repeat(64);
const entryVersion={profileVersionId:'51',rowVersionNo:'7',contentHash:entryHash,status:'DRAFT'} as FileParseProfileVersion;
const entryRequest={entry:{profileCode:'documents',versionId:'51',rowVersion:'7',contentHash:entryHash}};
const entryDetail={profileCode:'documents',versions:[entryVersion]} as FileParseProfileDetail;
it('carries a URL version through the real Golden page without automatic execution',async()=>{
 const NativeRequest = Request; vi.stubGlobal('Request', class extends NativeRequest { constructor(input: RequestInfo | URL, init?: RequestInit) { super(input, { ...init, signal: undefined }); } });
 vi.stubGlobal('fetch',vi.fn(()=>Promise.resolve(wire([]))));const readProfile=vi.spyOn(parsingApi,'getFileParseProfile').mockResolvedValue(entryDetail);const submit=vi.spyOn(parsingApi,'submitFileParseDebugRun');
 const router=createMemoryRouter([{path:'/platform/file-parsing/debug',element:<FileParsingGoldenPage/>}],{initialEntries:[buildGoldenProfileEntryHref('documents',entryVersion)]});
 renderWithDesign(<PlatformConsoleAuthProvider auth={auth([read,'file-parsing:debug-run:execute','file-parsing:profile:read'])}><RouterProvider router={router}/></PlatformConsoleAuthProvider>);
 expect(await screen.findByText('待验证配置：documents')).toBeVisible();expect(screen.getByText(/候选版本 51/)).toBeVisible();expect(readProfile).toHaveBeenCalledWith('documents',expect.any(AbortSignal));expect(submit).not.toHaveBeenCalled();
 fireEvent.click(screen.getByRole('button',{name:'选择 Golden 样本'}));const samples = screen.getByRole('tab', { name: /样本库$/ });
 expect(samples).toHaveAttribute('aria-selected', 'true');
 expect(samples).toHaveFocus();
 expect(screen.getByRole('button',{name:'清除入口目标'})).toBeEnabled();fireEvent.click(screen.getByRole('button',{name:'清除入口目标'}));await waitFor(()=>expect(router.state.location.search).toBe(''));expect(screen.queryByText('待验证配置：documents')).not.toBeInTheDocument();
});
it.each(['app','tenant'] as const)('does not carry a foreign or late entry selection across a trusted %s change',async(scope)=>{
 vi.stubGlobal('fetch',vi.fn(()=>Promise.resolve(wire([]))));let resolve!:(value:FileParseProfileDetail)=>void;
 vi.spyOn(parsingApi,'getFileParseProfile').mockImplementationOnce(()=>new Promise<FileParseProfileDetail>(yes=>{resolve=yes;})).mockResolvedValueOnce({...entryDetail,versions:[{...entryVersion,profileVersionId:'61'}]});
 const permissions=[read,'file-parsing:debug-run:execute','file-parsing:profile:read'];const view=renderWithDesign(<PlatformConsoleAuthProvider auth={auth(permissions)}><GoldenWorkbench profileEntry={entryRequest}/></PlatformConsoleAuthProvider>);
 await screen.findByText('正在核对入口配置版本');view.rerender(<PlatformConsoleAuthProvider auth={auth(permissions,scope==='app'?'3':'2',scope==='tenant'?'10':'9')}><GoldenWorkbench profileEntry={entryRequest}/></PlatformConsoleAuthProvider>);
 await screen.findByText(/入口配置版本已变化/);await act(async()=>resolve(entryDetail));expect(screen.queryByText(/候选版本 51/)).not.toBeInTheDocument();expect(screen.getByText(/入口配置版本已变化/)).toBeVisible();
});
