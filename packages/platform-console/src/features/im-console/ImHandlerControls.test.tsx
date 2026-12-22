import { agUiAccepted } from '../../shared/api/im/imAgUi.test-support';
import { selectOption } from './testSelect';
import { act, fireEvent, screen, waitFor, within } from '@testing-library/react';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { beforeEach, afterEach, expect, it, vi } from 'vitest';
import { fixtures } from '../../entities/im/fixtures.test-support';
import { parseDispatch, parseMember } from '../../entities/im/messages';
import { replaceAuthSession } from '../../shared/api/authSessionStorage';
import { ImWorkbench } from './ImWorkbench';
import { rememberImControl } from './imControlRecovery';
import { ImHumanReply } from './ImHumanReply';
let mode = 'HUMAN'; let handlerId = '31'; let sent: string[]; let paths: string[]; let lost = false;
const json = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { headers: { 'Content-Type': 'application/json' } });
beforeEach(() => {
  mode = 'HUMAN'; handlerId = '31'; sent = []; paths = []; lost = false;
  replaceAuthSession({ accessToken: 'handler-test', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); sessionStorage.clear();
  vi.stubGlobal('fetch', vi.fn(async (input: string, init?: RequestInit) => {
    const url = new URL(input, 'http://localhost'); const path = url.pathname.replace('/api/v1', ''); paths.push(path + url.search);
    const c = { ...fixtures.conversation, id: '21', mode, handlerId: handlerId || null, version: '4' };
    if (path === '/im/availability') return json({ ...fixtures.availability, enabled: true, canRead: true, canSend: false, canHandle: true, canManageMembers: true, canDecide: false });
    if (path.endsWith('/stream')) return new Response(new ReadableStream(), { headers: { 'Content-Type': 'text/event-stream' } });
    if (path === '/im/conversations') return json([c]);
    if (path === '/im/conversations/21') return json(c);
    if (path.endsWith('/read-state')) return json({ conversationId: '21', readSequence: '0', latestVisibleSequence: '0', unreadCount: '0' });
    if (path.endsWith('/members')) return json([{ ...fixtures.member, id: '41', principalId: '31', displayName: 'Alice', active: true, handler: true }, { ...fixtures.member, id: '42', principalId: '32', displayName: 'Bob', active: true, handler: true }]);
    if (path.endsWith('/dispatches')) return json([{ ...fixtures.dispatch, id: '71', requestedBy: '32' }]);
    if (path.endsWith('/messages')) return json([]);
    if (path.endsWith('/reply-attachment-drafts')) return json({ ...fixtures.draft, conversationId: '21' });
    if (path === '/files/direct-upload') return json({
      fileCode: 'reply-file', originalFilename: 'reply.txt', contentType: 'text/plain', sizeBytes: '5',
      uploadMode: 'DIRECT', status: 'AVAILABLE', sensitivityLevel: 'INTERNAL',
      createdAt: '2026-09-09 09:02:03', updatedAt: '2026-09-09 09:02:03'
    });
    if (path.endsWith('/history')) return json([{ tenantId: '11', sourceAppId: '12', occurredAt: '2026-09-09 12:00:00', id: '9007199254740993', conversationId: '21', action: 'HUMAN_TRANSFERRED', actorId: '31', targetId: '32' }]);
    if (path.endsWith('/human-replies')) { sent.push(String(init?.body)); if (lost) throw new TypeError('lost'); return agUiAccepted(init?.body, fixtures.humanAcceptance); }
    if (path.endsWith('/transfer')) { handlerId = '32'; return json({ ...c, handlerId, version: '5' }); }
    return json([]);
  }));
});
afterEach(() => { vi.unstubAllGlobals(); });
async function showDetails() {
  fireEvent.click(await screen.findByRole('button', { name: /打开会话/ }));
  // Wait for the lazy conversation pane before querying controls inside it.
  await act(async () => { await vi.dynamicImportSettled(); });
  fireEvent.click(await screen.findByRole('button', { name: '会话详情' }));
}
async function open() {
  render(<ImWorkbench userId="31" />);
  await showDetails();
}
it('offers assigned-handler history and removes private controls immediately after transfer', async () => {
  await open(); fireEvent.click(await screen.findByRole('button', { name: '处理人历史' }));
  await screen.findByText(/HUMAN_TRANSFERRED/);
  await selectOption('转交处理人', /32/);
  fireEvent.click(screen.getByRole('button', { name: '确认转交' }));
  await waitFor(() => expect(screen.queryByText(/HUMAN_TRANSFERRED/)).toBeNull());
  expect(screen.queryByRole('textbox', { name: '人工回复正文' })).toBeNull();
});
it('retains exact human reply target, body and message key after unknown outcome', async () => {
  await open(); lost = true;
  await selectOption('回复输入', /输入/);
  fireEvent.change(screen.getByRole('textbox', { name: '人工回复正文' }), { target: { value: 'manual answer' } });
  fireEvent.click(screen.getByRole('button', { name: '发送人工回复' }));
  await screen.findByText('人工回复结果未知，保留原请求'); lost = false;
  fireEvent.click(screen.getByRole('button', { name: '重试原人工回复' }));
  await waitFor(() => expect(sent).toHaveLength(2));
  expect(sent[1]).toBe(sent[0]); expect(JSON.parse(sent[0])).toMatchObject({ forwardedProps: { saasforge: { recipientDispatchId: '71' } }, messages: [{ role: 'user', content: [{ type: 'text', text: 'manual answer' }] }] });
});

it('blocks a new human reply to a withdrawn input without dropping the edited text', async () => {
  const entry = parseDispatch({ ...fixtures.dispatch, id: '71', requestedBy: '32' });
  const panel = (present: boolean, active = true) => <ImHumanReply id="21" onChanged={vi.fn()} dispatches={present ? [entry] : []}
    members={new Map([['32', parseMember({ ...fixtures.member, principalId: '32', displayName: 'Bob', active })]])} />;
  const view = render(panel(true));
  await selectOption('回复输入', /输入/);
  const editor = screen.getByRole('textbox', { name: '人工回复正文' });
  fireEvent.change(editor, { target: { value: '保留编辑内容' } });
  const send = screen.getByRole('button', { name: '发送人工回复' });
  expect(send).toBeEnabled();
  view.rerender(panel(false));
  expect(send).toBeDisabled();
  expect(editor).toHaveValue('保留编辑内容');
  view.rerender(panel(true, false));
  expect(send).toBeDisabled();
  expect(screen.getByText(/接收人已不在会话中/)).toBeVisible();
  expect(sent).toEqual([]);
});

it('isolates invalid saved human content and lets the user review it without replaying a write', async () => {
  const part = { ...fixtures.message.content.parts[0], kind: 'ACTION', text: null, referenceId: '42' };
  rememberImControl('human:21', { recipientDispatchId: '71', messageKey: 'message-key', content: { parts: [part] } });
  render(<ImHumanReply id="21" dispatches={[]} members={new Map()} onChanged={vi.fn()} />);
  expect(screen.queryByRole('button', { name: '重试原人工回复' })).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: '检查核对记录' }));
  fireEvent.click(screen.getByRole('button', { name: '仅清除损坏记录' }));
  expect(await screen.findByRole('textbox', { name: '人工回复正文' })).toHaveValue('');
  expect(paths).toEqual([]);
});

it('keeps the same human reply key through a rejected replay of a lost response', async () => {
  const entry = parseDispatch({ ...fixtures.dispatch, id: '71', requestedBy: '32' });
  vi.stubGlobal('fetch', async (_url: string, init?: RequestInit) => {
    sent.push(String(init?.body));
    if (sent.length === 1) throw new TypeError('lost');
    return new Response(JSON.stringify({ success: false, code: 'IM_REQUEST_INVALID', message: '回复请求被拒绝' }), { status: 400 });
  });
  render(<ImHumanReply id="21" dispatches={[entry]} members={new Map()} onChanged={vi.fn()} />);
  await selectOption('回复输入', /输入/);
  fireEvent.change(screen.getByRole('textbox', { name: '人工回复正文' }), { target: { value: '原始文本' } });
  fireEvent.click(screen.getByRole('button', { name: '发送人工回复' }));
  fireEvent.click(await screen.findByRole('button', { name: '重试原人工回复' }));
  await screen.findByText(/回复请求被拒绝/);
  expect(screen.getByText('人工回复结果未知，保留原请求')).toBeVisible();
  expect(screen.getByRole('textbox', { name: '人工回复正文' })).toBeDisabled();
  expect(sent).toHaveLength(2);
  expect(sent[0]).toBe(sent[1]);
});
it('sends an attachment without reply text and keeps the original payload on retry', async () => {
  await open();
  await selectOption('回复输入', /输入/);
  fireEvent.change(screen.getByLabelText('添加回复附件'), {
    target: { files: [new File(['hello'], 'reply.txt', { type: 'text/plain' })] }
  });
  await waitFor(() => expect(paths).toContain('/files/direct-upload'));
  const send = screen.getByRole('button', { name: '发送人工回复' });
  await waitFor(() => expect((send as HTMLButtonElement).disabled).toBe(false));
  expect(paths).toContain('/im/conversations/21/reply-attachment-drafts');
  lost = true;
  fireEvent.click(send);
  await screen.findByText('人工回复结果未知，保留原请求');
  expect((screen.getByRole('button', { name: '放弃附件' }) as HTMLButtonElement).disabled).toBe(true);
  lost = false;
  fireEvent.click(screen.getByRole('button', { name: '重试原人工回复' }));
  await waitFor(() => expect(screen.queryByText('reply.txt')).toBeNull());
  expect(sent).toHaveLength(2);
  expect(sent[1]).toBe(sent[0]);
  expect(JSON.parse(sent[0])).toMatchObject({
    messages: [{ role: 'user', content: '' }],
    forwardedProps: { saasforge: { recipientDispatchId: '71', attachments: [
      { kind: 'ATTACHMENT', fileCode: 'reply-file', bizId: fixtures.draft.bizId }
    ] } }
  });
});
it('does not infer inactive identity from a missing name', async () => {
  const { memberLabel } = await import('./imUi');
  expect(memberLabel({ ...fixtures.member, displayName: null })).toBe('成员姓名暂不可用');
});
it('restores unknown human reply after leaving and reopening the conversation', async () => {
  await open(); lost = true;
  await selectOption('回复输入', /输入/);
  fireEvent.change(screen.getByRole('textbox', { name: '人工回复正文' }), { target: { value: 'durable manual answer' } });
  fireEvent.click(screen.getByRole('button', { name: '发送人工回复' })); await screen.findByText('人工回复结果未知，保留原请求');
  fireEvent.click(screen.getByRole('button', { name: '收起会话详情' }));
  fireEvent.click(screen.getByRole('button', { name: '返回会话列表' }));
  await showDetails();
  await screen.findByText('人工回复结果未知，保留原请求'); lost = false;
  fireEvent.click(screen.getByRole('button', { name: '重试原人工回复' }));
  await waitFor(() => expect(sent).toHaveLength(2)); expect(sent[1]).toBe(sent[0]);
});
it('uses the server BOT WAIT_HUMAN HUMAN transitions for request claim and resume', async () => {
  mode = 'BOT'; handlerId = '';
  const original = globalThis.fetch;
  const changes: { mode: string; version: string }[] = [];
  let version = '9007199254740993';
  let reads = 0;
  const detail = () => json({ ...fixtures.conversation, id: '21', mode, handlerId: handlerId || null, version });
  vi.stubGlobal('fetch', vi.fn(async (input: string, init?: RequestInit) => {
    if (input.endsWith('/im/conversations/21')) { reads++; return detail(); }
    if (input.endsWith('/mode')) {
      const request = JSON.parse(String(init?.body));
      changes.push(request);
      mode = request.mode;
      handlerId = mode === 'HUMAN' ? '31' : '';
      version = String(BigInt(version) + BigInt(1));
      return detail();
    }
    return original(input, init);
  }));
  await open();
  const sidebar = within(await screen.findByRole('complementary', { name: '会话管理与处理状态' }));
  for (const name of ['请求人工处理', '认领会话', '恢复 Agent 处理']) {
    const button = await sidebar.findByRole('button', { name });
    await act(async () => { fireEvent.click(button); });
  }
  await sidebar.findByRole('button', { name: '请求人工处理' });
  expect(sidebar.queryByRole('textbox', { name: '人工回复正文' })).toBeNull();
  expect(changes).toEqual([
    { mode: 'WAIT_HUMAN', version: '9007199254740993' },
    { mode: 'HUMAN', version: '9007199254740994' },
    { mode: 'BOT', version: '9007199254740995' }
  ]);
  expect(reads).toBe(4);
});
it('explains the waiting handoff when the current member is not configured as a handler', async () => {
  mode = 'WAIT_HUMAN'; handlerId = '';
  const original = globalThis.fetch;
  vi.stubGlobal('fetch', vi.fn(async (input: string, init?: RequestInit) => input.includes('/members?')
    ? json([{ ...fixtures.member, id: '41', principalId: '31', displayName: 'Alice', active: true, handler: false }])
    : original(input, init)));
  await open();
  expect(await screen.findByText(/请管理员在会话成员中配置处理人/)).toBeTruthy();
  expect(screen.queryByRole('button', { name: '认领会话' })).toBeNull();
});
