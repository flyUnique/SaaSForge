import { act, cleanup, fireEvent, renderHook, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { DesignProvider } from '../../shared/design/DesignProvider';
import type { WorkflowTemplateDetail } from '../../entities/workflow/types';
import { useWorkflowTemplateAuthoring } from './useWorkflowTemplateAuthoring';

const api = vi.hoisted(() => ({
  getWorkflowTemplate: vi.fn(),
  createWorkflowTemplateDraft: vi.fn(),
  updateWorkflowTemplateDraft: vi.fn(),
  validateWorkflowTemplateDraft: vi.fn(),
  publishWorkflowTemplate: vi.fn()
}));
const analysis = vi.hoisted(() => ({ analyzeWorkflowDesigner: vi.fn() }));
const auth = vi.hoisted(() => ({
  me: {
    app: { appId: '2' },
    tenant: { tenantId: '9' },
    principal: { principalId: '1' }
  },
  sessionVersion: 'session-1',
  isInitializing: false,
  isSwitchingTenant: false
}));
vi.mock('../auth/AuthProvider', () => ({ useAuth: () => auth }));
vi.mock('../../shared/api/workflowTemplateApi', async () => ({
  ...(await vi.importActual<
    typeof import('../../shared/api/workflowTemplateApi')
  >('../../shared/api/workflowTemplateApi')),
  ...api
}));
vi.mock('../../shared/api/workflowDesignerAnalysisApi', () => analysis);

const target = {
  flowCode: 'notice',
  version: 1,
  metadataScope: 'APP' as const
};
const snapshot: WorkflowTemplateDetail = {
  ...target,
  flowName: 'Notice',
  flowMode: 'GRAPH',
  status: 'DRAFT',
  authoringDigest: 'sha256:' + 'a'.repeat(64),
  revisionDigest: 'sha256:' + 'b'.repeat(64),
  nodes: [
    {
      nodeKey: 'start',
      nodeName: 'Start',
      nodeType: 'START',
      ownerType: 'PLATFORM',
      viewCode: 'start',
      sortNo: 1,
      required: true,
      config: {},
      actionSchema: {},
      nextRules: {},
      extension: {
        ports: [{ portKey: 'success', label: 'success', direction: 'output' }]
      }
    },
    {
      nodeKey: 'end',
      nodeName: 'End',
      nodeType: 'END',
      ownerType: 'PLATFORM',
      viewCode: 'end',
      sortNo: 2,
      required: true,
      config: {},
      actionSchema: {},
      nextRules: {},
      extension: {
        ports: [{ portKey: 'in', label: 'in', direction: 'input' }]
      }
    }
  ],
  graphDefinition: {
    edges: [
      {
        edgeKey: 'start-end',
        sourceNodeKey: 'start',
        sourcePort: 'success',
        targetNodeKey: 'end',
        inputMapping: {}
      }
    ],
    limits: {},
    designerPayload: {}
  }
};
const callbacks = {
  onLoaded: vi.fn(),
  onShowIssues: vi.fn(),
  onSelectionChange: vi.fn(),
  onCreated: vi.fn()
};
function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((yes) => {
    resolve = yes;
  });
  return { promise, resolve };
}

beforeEach(() => {
  vi.resetAllMocks();
  window.localStorage.clear();
  auth.sessionVersion = 'session-1';
  auth.me.app.appId = '2';
  api.getWorkflowTemplate.mockResolvedValue(snapshot);
  api.validateWorkflowTemplateDraft.mockResolvedValue({
    valid: true,
    errors: []
  });
  analysis.analyzeWorkflowDesigner.mockResolvedValue({ diagnostics: [] });
});
afterEach(cleanup);

describe('workflow authoring feature', () => {
  it('saves once with both original CAS digests and accepts only the saved revision', async () => {
    const saved = deferred<WorkflowTemplateDetail>();
    api.updateWorkflowTemplateDraft.mockReturnValueOnce(saved.promise);
    const { result } = renderHook(
      () =>
        useWorkflowTemplateAuthoring({ target, canEdit: true, ...callbacks }),
      { wrapper: DesignProvider }
    );
    await waitFor(() =>
      expect(result.current.document?.flowName).toBe('Notice')
    );
    act(() => result.current.updateFlowName('Edited notice'));
    let request!: Promise<void>;
    act(() => {
      request = result.current.handleSaveDraft();
      void result.current.handleSaveDraft();
    });
    expect(api.updateWorkflowTemplateDraft).toHaveBeenCalledTimes(1);
    expect(api.updateWorkflowTemplateDraft).toHaveBeenCalledWith(
      'notice',
      1,
      expect.objectContaining({
        metadataScope: 'APP',
        flowName: 'Edited notice',
        expectedAuthoringDigest: 'sha256:' + 'a'.repeat(64),
        expectedRevisionDigest: 'sha256:' + 'b'.repeat(64)
      })
    );
    expect(result.current.editable).toBe(false);
    expect(result.current.dirty).toBe(true);
    await act(async () => {
      saved.resolve({
        ...snapshot,
        flowName: 'Saved notice',
        revisionDigest: 'sha256:' + 'c'.repeat(64)
      });
      await request;
    });
    expect(result.current.document?.flowName).toBe('Saved notice');
    expect(result.current.template?.revisionDigest).toBe(
      'sha256:' + 'c'.repeat(64)
    );
    expect(result.current.dirty).toBe(false);
    expect(
      window.localStorage.getItem(result.current.draftKey!)
    ).toBeNull();
  });

  it('prepares the exact saved revision and retains local recovery after an unknown publish result', async () => {
    api.updateWorkflowTemplateDraft.mockResolvedValue({
      ...snapshot,
      flowName: 'Edited notice',
      revisionDigest: 'sha256:' + 'c'.repeat(64)
    });
    api.publishWorkflowTemplate.mockRejectedValueOnce(
      new Error('connection closed after commit')
    );
    const { result } = renderHook(
      () =>
        useWorkflowTemplateAuthoring({ target, canEdit: true, ...callbacks }),
      { wrapper: DesignProvider }
    );
    await waitFor(() => expect(result.current.document).toBeDefined());
    act(() => result.current.updateFlowName('Edited notice'));
    await act(async () => result.current.handlePublish());
    expect(result.current.publishCandidate?.revisionDigest).toBe(
      'sha256:' + 'c'.repeat(64)
    );
    expect(api.publishWorkflowTemplate).not.toHaveBeenCalled();
    await act(async () => result.current.confirmPublish());
    expect(api.publishWorkflowTemplate).toHaveBeenCalledWith(
      'notice',
      1,
      'APP',
      {
        expectedAuthoringDigest: 'sha256:' + 'a'.repeat(64),
        expectedRevisionDigest: 'sha256:' + 'c'.repeat(64)
      }
    );
    expect(result.current.document?.flowName).toBe('Edited notice');
    expect(result.current.dirty).toBe(true);
    expect(result.current.operationError).toMatch(/本地修改已保留/);
    expect(result.current.publishCandidate).toBeUndefined();
    expect(
      JSON.parse(
        window.localStorage.getItem(
          result.current.draftKey!
        ) ?? '{}'
      ).revisionDigest
    ).toBe('sha256:' + 'c'.repeat(64));
    expect(api.publishWorkflowTemplate).toHaveBeenCalledTimes(1);
  });

  it('keeps independent recovery revisions for simultaneous editors of one workflow', async () => {
    const open = () => renderHook(() => useWorkflowTemplateAuthoring({ target, canEdit:true, ...callbacks }), {wrapper: DesignProvider});
    const a = open(), b = open();
    await waitFor(() => expect(a.result.current.document && b.result.current.document).toBeDefined());
    act(() => { a.result.current.updateFlowName('A version'); b.result.current.updateFlowName('B version'); });
    expect(a.result.current.draftKey).not.toBe(b.result.current.draftKey);
    const pending = deferred<WorkflowTemplateDetail>();
    api.updateWorkflowTemplateDraft.mockReturnValueOnce(pending.promise);
    let submitted!: Promise<void>;
    act(() => { submitted = a.result.current.handleSaveDraft(); });
    act(() => b.result.current.updateFlowName('B updated'));
    await act(async () => { pending.resolve({...snapshot,flowName:'A version'}); await submitted; });
    expect(localStorage.getItem(a.result.current.draftKey!)).toBeNull();
    expect(JSON.parse(localStorage.getItem(b.result.current.draftKey!)!).document.flowName).toBe('B updated');
    b.unmount();
    const restored = open();
    await waitFor(() => expect(restored.result.current.recoverableDraft?.flowName).toBe('B updated'));
  });

  it('recovers an existing scoped backup alongside independent editors and migrates only after the restored copy is safe', async () => {
    const open = () => renderHook(() => useWorkflowTemplateAuthoring({ target, canEdit: true, ...callbacks }), { wrapper: DesignProvider });
    const active = open();
    await waitFor(() => expect(active.result.current.document).toBeDefined());
    act(() => active.result.current.updateFlowName('New tab'));
    const activeKey = active.result.current.draftKey!;
    const scope = activeKey.split(':editor:')[0];
    const activeValue = localStorage.getItem(activeKey)!;
    const original = JSON.parse(activeValue);
    delete original.revision;
    original.document.flowName = 'Existing backup';
    localStorage.setItem(scope, JSON.stringify(original));
    const view = open();
    await waitFor(() => expect(view.result.current.snapshots).toHaveLength(2));
    act(() => view.result.current.setRecoveryKey(scope));
    expect(view.result.current.recoverableDraft?.flowName).toBe('Existing backup');
    await act(async () => view.result.current.restoreDraft());
    expect(JSON.parse(localStorage.getItem(view.result.current.draftKey!)!).document.flowName).toBe('Existing backup');
    expect(localStorage.getItem(scope)).toBeNull();
    expect(localStorage.getItem(activeKey)).toBe(activeValue);
    view.unmount();
    const reopened = open();
    await waitFor(() => expect(reopened.result.current.snapshots).toHaveLength(2));
    expect(reopened.result.current.snapshots.map(item => item.document.flowName)).toEqual(expect.arrayContaining(['New tab', 'Existing backup']));
  });

  it('ignores damaged snapshots without removing a concurrent update of the prior scoped backup', async () => {
    const open = () => renderHook(() => useWorkflowTemplateAuthoring({ target, canEdit: true, ...callbacks }), { wrapper: DesignProvider });
    const first = open();
    await waitFor(() => expect(first.result.current.document).toBeDefined());
    const scope = first.result.current.draftKey!.split(':editor:')[0];
    const stored = { document: { ...first.result.current.document, flowName: 'Original' }, savedAt: Date.now() };
    localStorage.setItem(scope, JSON.stringify(stored));
    localStorage.setItem(scope + ':editor:invalid', JSON.stringify({
      ...stored, document: { ...stored.document, nodes: [null] }, fieldDrafts: {}, revision: 1
    }));
    const view = open();
    await waitFor(() => expect(view.result.current.recoverableDraft?.flowName).toBe('Original'));
    expect(view.result.current.snapshots).toHaveLength(1);
    const latest = JSON.stringify({ ...stored, document: { ...stored.document, flowName: 'Later' } });
    localStorage.setItem(scope, latest);
    await act(async () => view.result.current.restoreDraft());
    expect(view.result.current.document?.flowName).toBe('Original');
    expect(localStorage.getItem(scope)).toBe(latest);
  });

  it('leaves a newer local revision untouched when a save returns late', async () => {
    const pending = deferred<WorkflowTemplateDetail>();
    api.updateWorkflowTemplateDraft.mockReturnValueOnce(pending.promise);
    const view = renderHook(() => useWorkflowTemplateAuthoring({ target, canEdit: true, ...callbacks }), { wrapper: DesignProvider });
    await waitFor(() => expect(view.result.current.document).toBeDefined());
    act(() => view.result.current.updateFlowName('Submitted'));
    const key = view.result.current.draftKey!;
    const stored = JSON.parse(localStorage.getItem(key)!);
    let submitted!: Promise<void>;
    act(() => { submitted = view.result.current.handleSaveDraft(); });
    const next = { ...stored, revision: stored.revision + 1, document: { ...stored.document, flowName: 'Newer' } };
    localStorage.setItem(key, JSON.stringify(next));
    await act(async () => { pending.resolve({ ...snapshot, flowName: 'Submitted' }); await submitted; });
    expect(JSON.parse(localStorage.getItem(key)!)).toEqual(next);
    expect(view.result.current.storageWarning).toMatch(/较新/);
  });

  async function reopenWithEdits() {
    const open = () => renderHook(() => useWorkflowTemplateAuthoring({ target, canEdit: true, ...callbacks }),
      { wrapper: DesignProvider });
    const first = open();
    await waitFor(() => expect(first.result.current.document).toBeDefined());
    act(() => first.result.current.updateFlowName('旧编辑'));
    first.unmount();
    const second = open();
    await waitFor(() => expect(second.result.current.recoverableDraft?.flowName).toBe('旧编辑'));
    act(() => second.result.current.updateFlowName('新编辑'));
    return second;
  }

  it('keeps the latest backup after ignoring an earlier snapshot', async () => {
    const { result } = await reopenWithEdits();
    act(() => result.current.ignoreDraft());
    const key = result.current.draftKey!;
    expect(JSON.parse(localStorage.getItem(key) ?? '{}').document?.flowName).toBe('新编辑');
    expect(result.current.recoverableDraft).toBeUndefined();
  });

  it('confirms switching to an older snapshot and keeps the displaced edits recoverable', async () => {
    const { result } = await reopenWithEdits();
    act(() => { void result.current.restoreDraft(); });
    expect(result.current.document?.flowName).toBe('新编辑');
    fireEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
    await waitFor(() => expect(screen.queryByRole('button', { name: '继续编辑' })).not.toBeInTheDocument());
    expect(result.current.document?.flowName).toBe('新编辑');
    act(() => { void result.current.restoreDraft(); });
    fireEvent.click(await screen.findByRole('button', { name: '确认恢复' }));
    await waitFor(() => expect(result.current.document?.flowName).toBe('旧编辑'));
    expect(result.current.recoverableDraft?.flowName).toBe('新编辑');
  });

  it('reports when local persistence is unavailable', async () => {
    const { result } = await reopenWithEdits();
    const write = vi.spyOn(window.localStorage, 'setItem').mockImplementation(() => { throw new Error('quota'); });
    try {
      act(() => result.current.updateFlowName('保留在页面'));
      expect(result.current.storageWarning).toBeTruthy();
      expect(result.current.document?.flowName).toBe('保留在页面');
    } finally { write.mockRestore(); }
  });

  it('recovers only the matching App draft for the same user, tenant and template', async () => {
    const first = renderHook(
      () =>
        useWorkflowTemplateAuthoring({ target, canEdit: true, ...callbacks }),
      { wrapper: DesignProvider }
    );
    await waitFor(() => expect(first.result.current.document).toBeDefined());
    act(() => first.result.current.updateFlowName('App two local draft'));
    first.unmount();
    auth.me.app.appId = '3';
    const second = renderHook(
      () =>
        useWorkflowTemplateAuthoring({ target, canEdit: true, ...callbacks }),
      { wrapper: DesignProvider }
    );
    await waitFor(() => expect(second.result.current.document).toBeDefined());
    expect(second.result.current.recoverableDraft).toBeUndefined();
    act(() => second.result.current.updateFlowName('App three local draft'));
    second.unmount();
    auth.me.app.appId = '2';
    const resumed = renderHook(
      () =>
        useWorkflowTemplateAuthoring({ target, canEdit: true, ...callbacks }),
      { wrapper: DesignProvider }
    );
    await waitFor(() =>
      expect(resumed.result.current.recoverableDraft?.flowName).toBe(
        'App two local draft'
      )
    );
    await act(async () => resumed.result.current.restoreDraft());
    expect(resumed.result.current.document?.flowName).toBe(
      'App two local draft'
    );
    expect(resumed.result.current.dirty).toBe(true);
    expect(
      JSON.parse(
        window.localStorage.getItem(
          second.result.current.draftKey!
        ) ?? '{}'
      ).document.flowName
    ).toBe('App three local draft');
  });

  it('discards an old save after the trusted session changes without replacing the new draft', async () => {
    const saved = deferred<WorkflowTemplateDetail>();
    api.updateWorkflowTemplateDraft.mockReturnValueOnce(saved.promise);
    const { result, rerender } = renderHook(
      () =>
        useWorkflowTemplateAuthoring({ target, canEdit: true, ...callbacks }),
      { wrapper: DesignProvider }
    );
    await waitFor(() => expect(result.current.document).toBeDefined());
    act(() => result.current.updateFlowName('Old local draft'));
    let request!: Promise<void>;
    act(() => {
      request = result.current.handleSaveDraft();
    });
    api.getWorkflowTemplate.mockResolvedValueOnce({
      ...snapshot,
      flowName: 'Current session draft'
    });
    auth.sessionVersion = 'session-2';
    rerender();
    await waitFor(() =>
      expect(result.current.document?.flowName).toBe('Current session draft')
    );
    await act(async () => {
      saved.resolve({ ...snapshot, flowName: 'Late saved draft' });
      await request;
    });
    expect(result.current.document?.flowName).toBe('Current session draft');
    expect(result.current.saving).toBe(false);
    expect(result.current.operationError).toBeUndefined();
  });
});
