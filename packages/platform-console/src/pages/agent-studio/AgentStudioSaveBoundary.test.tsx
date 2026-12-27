import { renderWithDesign as render } from '../../test-support/renderWithDesign';
vi.mock('../../features/auth/AuthProvider', () => ({ useAuth: () => ({ me: { app: { appId: '2' }, tenant: { tenantId: '9', tenantType: 'ADMIN' }, principal: { principalType: 'SYS_USER' as const, principalId: '1', displayName: 'Fixture', userType: 'INTERNAL' as const }, roleCodes: [], permissionCodes: [], dataScopes: [], primaryOrgId: null, orgIds: [], positionIds: [], traceId: null, authMethod: 'BEARER' as const }, sessionVersion: 'test-session', rolesSet: new Set(['SUPER_ADMIN']), permissionsSet: new Set<string>(), isAuthenticated: true }) }));
import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { App as AntdApp } from 'antd';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ApiError } from '../../shared/api/httpClient';
import { AgentStudioPage } from '../../pages/agent-studio/AgentStudioPage';

const agentApiMock = vi.hoisted(() => ({
  getAgentStudio: vi.fn(),
  getAgentStudioDraft: vi.fn(),
  saveAgentStudioDraft: vi.fn(),
  copyAgentDefinition: vi.fn(),
  createAgentStudioSchedule: vi.fn(),
  getAgentThreadMessage: vi.fn(),
  getAgentDefinition: vi.fn().mockResolvedValue({
    definition: { definitionId: '10', code: 'support', name: 'Support Agent' },
    aliases: []
  }),
  listAgentStudioResources: vi.fn().mockResolvedValue({
    models: [], capabilities: [], skills: [], boundSkills: []
  }),
  listAgentStudioSchedules: vi.fn(),
  listAgentStudioVersions: vi.fn(),
  optimizeAgentStudioPrompt: vi.fn(),
  previewAgentStudioDraft: vi.fn().mockResolvedValue({
    threadId: 'thread-20', inputMessageId: 'message-21', runId: 'run-30', messageSequence: '1',
    status: 'QUEUED', threadCreated: true, idempotentReplay: false
  }),
  publishAgentStudioDraft: vi.fn(),
  resetAgentStudioDraft: vi.fn(),
  rollbackAgentStudioAlias: vi.fn(),
  setAgentStudioScheduleEnabled: vi.fn(),
  validateAgentStudioDraftOnServer: vi.fn()
}));
vi.mock('../../shared/api/agentApi', () => agentApiMock);
vi.mock('../../features/permissions/usePermission', () => ({ usePermission: () => true }));
describe('AgentStudio persisted save boundary', () => {
  beforeEach(() => {
    agentApiMock.validateAgentStudioDraftOnServer.mockResolvedValue({ valid: true, issues: [] });
    agentApiMock.publishAgentStudioDraft.mockResolvedValue({ releaseNo: '1', aliasCode: 'prod' });
    agentApiMock.listAgentStudioVersions.mockResolvedValue({ releases: [], aliases: [] });
    agentApiMock.listAgentStudioSchedules.mockResolvedValue([]);
  });
  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  function openDraft(patch: Record<string, unknown> = {}) {
    agentApiMock.getAgentStudio.mockResolvedValue({permissions:{canPreview:true,canPublish:true},previewAvailable:true});
    agentApiMock.getAgentStudioDraft.mockResolvedValue({definitionId:'10',versionNo:'1',content:{...draftContent(), ...patch}});
    agentApiMock.saveAgentStudioDraft.mockImplementation(async (_, request) => ({ definitionId:'10',versionNo:'2',content:request.content }));
    renderStudio();
  }

  it('never autosaves or submits invalid output token budgets and preserves decimal Long digits', async () => {
    openDraft({ maxOutputTokens: '9007199254740993' });
    const budget = await screen.findByLabelText('最大输出 Token');
    expect(budget).toHaveValue('9007199254740993');
    const send = screen.getByRole('button', { name: '发送消息' });
    const publish = screen.getByRole('button', { name: /发\s*布$/ });
    for (const invalid of ['', '0', '0.5', '1e2', '9223372036854775808']) {
      fireEvent.change(budget, { target: { value: invalid } });
      expect(budget).toHaveAttribute('aria-invalid', 'true');
      expect(publish).toBeDisabled();
      expect(send).toBeDisabled();
    }
    fireEvent.keyDown(screen.getByLabelText('预览消息'), { key: 'Enter' });
    await act(async () => { await new Promise(resolve => setTimeout(resolve, 700)); });
    expect(agentApiMock.saveAgentStudioDraft).not.toHaveBeenCalled();
    expect(agentApiMock.previewAgentStudioDraft).not.toHaveBeenCalled();
    fireEvent.change(budget, { target: { value: '  009223372036854775807 ' } });
    expect(budget).toHaveValue('9223372036854775807');
    await waitFor(() => expect(agentApiMock.saveAgentStudioDraft).toHaveBeenCalledTimes(1), { timeout: 3000 });
    expect(agentApiMock.saveAgentStudioDraft.mock.calls[0][1].content.maxOutputTokens).toBe('9223372036854775807');
  });

  it('protects edits and only enables deletion for the current saved draft', async () => {
    const draft = { definitionId: '10', metadataScope: 'TENANT', versionNo: '2', draftId: '31', persisted: true };
    agentApiMock.getAgentStudio.mockResolvedValue({ definition: { definitionId: '10', metadataScope: 'TENANT',
      name: '示例', code: 'demo', lastReleaseNo: 0 }, permissions: { canPreview: false, canPublish: false } });
    agentApiMock.getAgentStudioDraft.mockResolvedValue({ ...draft, content: draftContent() });
    renderStudio();
    const remove = await screen.findByRole('button', { name: '删除未提交草稿' });
    expect(remove).toBeEnabled();
    const instruction = screen.getByRole('textbox', { name: '人设与回复逻辑' });
    fireEvent.click(remove);
    expect(instruction).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: /取\s*消/ }));
    await waitFor(() => expect(instruction).toBeEnabled());
    fireEvent.change(instruction, { target: { value: '测'.repeat(5462) } });
    expect(remove).toBeDisabled();
    expect(agentApiMock.saveAgentStudioDraft).not.toHaveBeenCalled();
  });

  it('keeps the full raw question input and blocks invalid UTF-8 lengths until corrected', async () => {
    openDraft();
    const user = userEvent.setup();
    const text = await screen.findByRole('textbox', {name:/预设问题/});
    await user.type(text, 'First{Enter}Second');
    expect(text).toHaveValue('First\nSecond');
    const nine = Array.from({length:9}, (_,index) => '问题 ' + index).join('\n');
    fireEvent.change(text, {target:{value:nine}});
    expect(text).toHaveValue(nine);
    expect(await screen.findByText(/9 条.*最多 8 条/)).toBeVisible();
    const instruction = screen.getByRole('textbox', {name:'人设与回复逻辑'});
    fireEvent.change(instruction, {target:{value:'测'.repeat(5461) + 'ab'}});
    expect(await screen.findByText(/16385.*16384/)).toBeVisible();
    await act(async () => { await new Promise(resolve => setTimeout(resolve,700)); });
    expect(agentApiMock.saveAgentStudioDraft).not.toHaveBeenCalled();
    fireEvent.change(instruction, {target:{value:'测'.repeat(5461) + 'a'}});
    fireEvent.change(text, {target:{value:'  First \nSecond\n'}});
    await waitFor(() => expect(agentApiMock.saveAgentStudioDraft).toHaveBeenCalledOnce(), {timeout:2500});
    expect(agentApiMock.saveAgentStudioDraft.mock.calls[0][1].content.conversationExperience.suggestedQuestions).toEqual(['First','Second']);
    expect(text).toHaveValue('  First \nSecond\n');
  });

  it('does not commit an intermediate composition as a suggested question', async () => {
    openDraft();
    const text = await screen.findByRole('textbox', { name: '预设问题' });
    fireEvent.compositionStart(text);
    fireEvent.change(text, { target: { value: 'wen' } });
    await act(async () => { await new Promise(resolve => setTimeout(resolve, 700)); });
    expect(agentApiMock.saveAgentStudioDraft).not.toHaveBeenCalled();
    fireEvent.change(text, { target: { value: '问题' } });
    fireEvent.compositionEnd(text);
    await waitFor(() => expect(agentApiMock.saveAgentStudioDraft).toHaveBeenCalledOnce(), { timeout: 3000 });
    expect(agentApiMock.saveAgentStudioDraft.mock.calls[0][1].content.conversationExperience.suggestedQuestions).toEqual(['问题']);
  });

  it('keeps the old skill after cancelling a switch and commits only an explicitly confirmed replacement', async () => {
    const next = { definitionId: '300', releaseId: '302', skillCode: 'first', skillName: 'Alpha', releaseNo: 2,
      contentHash: 'bbb', metadataScope: 'TENANT', available: true };
    const old = { skillReleaseId: '301', skillRef: { skillCode: 'first', releaseNo: 1 }, contentHash: 'aaa' };
    agentApiMock.listAgentStudioResources.mockResolvedValueOnce({ models: [], capabilities: [], skills: [next],
      boundSkills: [{ ...next, releaseId: '301', releaseNo: 1, contentHash: 'aaa', available: false }] });
    openDraft({ skillBindings: [old] });
    fireEvent.click(await screen.findByRole('tab', { name: /技能/ }));
    expect(await screen.findByText(/该版本不可用/)).toBeVisible();
    const choose = await screen.findByRole('button', { name: '改用 v2' });
    fireEvent.click(choose);
    fireEvent.click(await screen.findByRole('button', { name: '保持原版本' }));
    expect(screen.getByText('first · v1')).toBeVisible();
    expect(agentApiMock.saveAgentStudioDraft).not.toHaveBeenCalled();
    fireEvent.click(choose);
    fireEvent.click(await screen.findByRole('button', { name: '确认切换' }));
    await waitFor(() => expect(agentApiMock.saveAgentStudioDraft).toHaveBeenCalledOnce(), { timeout: 3000 });
    expect(agentApiMock.saveAgentStudioDraft.mock.calls[0][1].content.skillBindings).toEqual([
      { skillReleaseId: '302', skillRef: { skillCode: 'first', releaseNo: 2 }, contentHash: 'bbb' }
    ]);
  });

  it('retains a pinned skill outside the page and adds a later page item', async () => {
    const first = { definitionId:'300',releaseId:'302',skillCode:'first',skillName:'Alpha',releaseNo:2,contentHash:'bbb',metadataScope:'TENANT',available:true };
    const second = { ...first,definitionId:'400',releaseId:'401',skillCode:'second',skillName:'Beta',releaseNo:1 };
    const old = {skillReleaseId:'301',skillRef:{skillCode:'first',releaseNo:1},contentHash:'aaa'};
    agentApiMock.listAgentStudioResources.mockResolvedValueOnce({models:[],capabilities:[],skills:[first],nextSkillDefinitionId:'300',
      boundSkills:[{...first,releaseId:'301',releaseNo:1,contentHash:'aaa',available:true}]})
      .mockResolvedValueOnce({models:[],capabilities:[],skills:[second],boundSkills:[] });
    openDraft({skillBindings:[old]});
    fireEvent.click(await screen.findByRole('tab',{name:/技能/}));
    expect(await screen.findByText(/first · v1/)).toBeVisible();
    expect(agentApiMock.listAgentStudioResources.mock.calls[0][1]).toMatchObject({ skillReleaseIds: ['301'] });
    expect(screen.getByRole('button', { name: '改用 v2' })).toBeEnabled();
    fireEvent.click(await screen.findByRole('button',{name:'加载更多技能'}));
    fireEvent.click(await screen.findByText('Beta'));
    await waitFor(() => expect(agentApiMock.saveAgentStudioDraft).toHaveBeenCalledOnce(), {timeout:2500});
    const saved = agentApiMock.saveAgentStudioDraft.mock.calls[0][1].content.skillBindings;
    expect(saved[0]).toEqual(old);
    expect(saved.map((item: { skillReleaseId: string }) => item.skillReleaseId)).toEqual(['301','401']);
  });

  it.each([new Error('write network failure'), new ApiError('validation', 'version changed', 409, 'AGENT_DRAFT_VERSION_CONFLICT')])('does not publish an older persisted version when actual draft save fails: %s', async failure => {
    agentApiMock.getAgentStudio.mockResolvedValue({permissions:{canPreview:true,canPublish:true},previewAvailable:true});
    agentApiMock.getAgentStudioDraft.mockResolvedValue({definitionId:'10',versionNo:'1',content:draftContent()});
    agentApiMock.saveAgentStudioDraft.mockRejectedValue(failure);
    const user = userEvent.setup(); renderStudio();
    const instruction = await screen.findByRole('textbox', {name:'人设与回复逻辑'});
    fireEvent.change(instruction, {target:{value:'new draft instruction'}});
    await user.click(screen.getByRole('button', {name:/^发\s*布$/}));
    await waitFor(() => expect(agentApiMock.saveAgentStudioDraft).toHaveBeenCalled());
    await act(async () => {});
    expect(agentApiMock.publishAgentStudioDraft).not.toHaveBeenCalled();
  });
});

function renderStudio() { return render(studio()); }

function studio() {
  return (
    <MemoryRouter initialEntries={['/platform/agents/10/studio']}>
      <AntdApp>
        <Routes>
          <Route path="/platform/agents/:definitionId/studio" element={<AgentStudioPage />} />
        </Routes>
      </AntdApp>
    </MemoryRouter>
  );
}

function draftContent() {
  return {
    modelProfileCode: 'structured-default',
    modelParameterOverrides: {},
    systemInstruction: 'Help the user.',
    inputMessageClassification: 'INTERNAL',
    outputMessageClassification: 'INTERNAL',
    outputSchema: {},
    retentionPolicy: {
      messageContent: 'P30D', toolArguments: 'P30D', toolResult: 'P30D', approvalFrozenArguments: 'P30D'
    },
    timingPolicy: { approvalTtl: 'PT24H' },
    audiences: ['ADMIN_WEB'],
    allowedPrincipalTypes: ['SYS_USER'],
    allowedAuthenticationMethods: ['SESSION'],
    maxModelTurns: 3,
    maxToolCalls: 3,
    maxWriteActions: 1,
    maxWallClockMillis: '60000',
    maxInputTokens: '16000',
    maxOutputTokens: '2000',
    maxOutputBytes: '65536',
    minimumRiskLevel: 'LOW',
    minimumApprovalMode: 'NONE',
    conversationExperience: { prologue: '', suggestedQuestions: [], suggestReplies: false },
    capabilityBindings: [],
    skillBindings: []
  };
}
