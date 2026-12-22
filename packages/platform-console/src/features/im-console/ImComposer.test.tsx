import { AssistantRuntimeProvider, ThreadPrimitive, useExternalStoreRuntime, type ThreadMessage } from '@assistant-ui/react';
import userEvent from '@testing-library/user-event';
import { useRef, useState } from 'react';
import { agUiAccepted } from '../../shared/api/im/imAgUi.test-support';
import { fireEvent, screen, waitFor } from '@testing-library/react';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { fixtures } from '../../entities/im/fixtures.test-support';
import { getAuthSessionVersion, refreshAuthSessionToken, replaceAuthSession } from '../../shared/api/authSessionStorage';
import { imApi } from '../../shared/api/im/imApi';
import { createImPending, loadImPending } from './imOutbox';
import { imTextContent } from './imHelpers';
import { ImComposer } from './ImComposer';

function TestComposer({ reply }: { reply?: string }) {
  const [replyToId, setReplyToId] = useState<string | null>(reply ?? null);
  const submit = useRef<() => void>();
  const runtime = useExternalStoreRuntime<ThreadMessage>({
    messages: [], onNew: async () => { submit.current?.(); }
  });
  return <AssistantRuntimeProvider runtime={runtime}><ThreadPrimitive.Root>
    <ImComposer conversationId="21" onAccepted={() => {}} submitFromRuntime={submit} replyToId={replyToId}
      onClearReply={() => setReplyToId(null)} onRestoreReply={setReplyToId} />
  </ThreadPrimitive.Root></AssistantRuntimeProvider>;
}
const file = { fileCode: 'file-one', originalFilename: 'note.txt', contentType: 'text/plain', extension: 'txt', sizeBytes: '5', checksumSha256: null, uploadMode: 'DIRECT', status: 'AVAILABLE', sensitivityLevel: 'INTERNAL', uploadExpiresAt: null, createdAt: '2026-09-09 09:02:03', updatedAt: '2026-09-09 09:02:03' };
let requests: Array<{ url: string; body: unknown }>;
let loseUpload: boolean; let loseSend: boolean; let cleanup: boolean;
beforeEach(() => {
  sessionStorage.clear(); replaceAuthSession({ accessToken: 'test', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); requests = []; loseUpload = true; loseSend = false; cleanup = false;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    requests.push({ url, body: init?.body });
    let data: unknown;
    if (url.endsWith('/attachment-drafts')) data = { ...fixtures.draft, conversationId: '21' };
    else if (url.endsWith('/direct-upload')) { if (loseUpload) throw new TypeError('lost upload response'); data = file; }
    else if (url.includes('/files?')) data = [file];
    else if (url.endsWith('/discard')) data = { ...fixtures.discard, fileCode: 'file-one', cleanupComplete: cleanup };
    else if (url.endsWith('/ag-ui/runs?follow=false')) { if (loseSend) throw new TypeError('lost send response'); return agUiAccepted(init?.body, fixtures.acceptance); }
    else throw new Error(url);
    return new Response(JSON.stringify({ success: true, data }), { status: 200 });
  }));
});
afterEach(() => { vi.unstubAllGlobals(); vi.restoreAllMocks(); });
it('recovers an upload by its saved draft and reports logical discard with pending physical cleanup', async () => {
  render(<TestComposer />);
  fireEvent.change(screen.getByLabelText('添加附件'), { target: { files: [new File(['hello'], 'note.txt', { type: 'text/plain' })] } });
  await screen.findByText('上传结果未知');
  fireEvent.click(screen.getByRole('button', { name: '查找已上传文件' }));
  await screen.findByRole('button', { name: '放弃附件 note.txt' });
  expect(requests.filter((r) => r.url.includes('direct-upload'))).toHaveLength(1);
  expect(requests.some((r) => r.url.includes(`bizId=${fixtures.draft.id}`))).toBe(true);
  fireEvent.click(screen.getByRole('button', { name: '放弃附件 note.txt' }));
  await screen.findByText('附件已不可发送，物理清理待完成');
  cleanup = true;
  fireEvent.click(screen.getByRole('button', { name: '重试附件清理' }));
  await waitFor(() => expect(screen.queryByText('附件已不可发送，物理清理待完成')).toBeNull());
  expect(requests.filter((r) => r.url.endsWith('/discard')).map((r) => r.body)).toEqual(['{"fileCode":"file-one"}', '{"fileCode":"file-one"}']);
});
it('retains an unknown accepted attachment across remount and never offers discard of that pending send', async () => {
  loseUpload = false; loseSend = true;
  const page = render(<TestComposer />);
  fireEvent.change(screen.getByLabelText('添加附件'), { target: { files: [new File(['hello'], 'note.txt', { type: 'text/plain' })] } });
  await screen.findByRole('button', { name: '放弃附件 note.txt' });
  fireEvent.click(screen.getByRole('button', { name: '发送' }));
  await screen.findByText('发送结果未知');
  page.unmount();
  render(<TestComposer />);
  await screen.findByText('发送结果未知');
  expect(screen.queryByRole('button', { name: '放弃附件 note.txt' })).toBeNull();
  expect(requests.some((r) => r.url.endsWith('/discard'))).toBe(false);
});

it('keeps uncertainty and attachments frozen when replay is refused after a possibly accepted send', async () => {
  loseUpload = false; loseSend = true;
  render(<TestComposer />);
  fireEvent.change(screen.getByLabelText('添加附件'), { target: { files: [new File(['hello'], 'note.txt', { type: 'text/plain' })] } });
  await screen.findByRole('button', { name: '放弃附件 note.txt' });
  fireEvent.click(screen.getByRole('button', { name: '发送' }));
  await screen.findByText('发送结果未知');
  vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ success: false, code: 'IM_PERMISSION_DENIED', message: 'permission withdrawn' }), { status: 403 })));
  fireEvent.click(screen.getByRole('button', { name: '重试原请求' }));
  await screen.findByText(/permission withdrawn/);
  expect(screen.queryByRole('button', { name: '返回草稿修改' })).toBeNull();
  expect(screen.getByText('发送结果未知')).toBeTruthy();
});

it('preserves local recovery on token refresh and removes old sensitive data on logout even after leaving the composer', async () => {
  loseSend = true;
  const page = render(<TestComposer />);
  fireEvent.change(screen.getByRole('textbox', { name: '消息' }), { target: { value: 'private recovery text' } });
  fireEvent.click(screen.getByRole('button', { name: '发送' }));
  await screen.findByText('发送结果未知');
  refreshAuthSessionToken({ accessToken: 'same-session-rotation', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  expect(loadImPending('21')[0].request.content.parts[0].text).toBe('private recovery text');
  page.unmount();
  replaceAuthSession({ accessToken: 'other-session', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  expect(sessionStorage.length).toBe(0);
  expect(requests.some((r) => /discard|cancel/.test(r.url))).toBe(false);
});

it('freezes an attachment after an unknown discard and retries the same disposal request', async () => {
  loseUpload = false;
  render(<TestComposer />);
  fireEvent.change(screen.getByLabelText('添加附件'), { target: { files: [new File(['hello'], 'note.txt', { type: 'text/plain' })] } });
  await screen.findByRole('button', { name: '放弃附件 note.txt' });
  const fetch = vi.mocked(globalThis.fetch).getMockImplementation()!;
  vi.stubGlobal('fetch', vi.fn((input, init) => String(input).endsWith('/discard') ? Promise.reject(new TypeError('lost discard')) : fetch(input, init)));
  fireEvent.click(screen.getByRole('button', { name: '放弃附件 note.txt' }));
  await screen.findByRole('alert');
  expect(screen.queryByRole('button', { name: '放弃附件 note.txt' })).toBeNull();
  expect(screen.getByText('附件丢弃结果未知，暂不可发送')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: '发送' }));
  expect(requests.some((r) => r.url.endsWith('/ag-ui/runs?follow=false'))).toBe(false);
  vi.stubGlobal('fetch', fetch); cleanup = true;
  fireEvent.click(screen.getByRole('button', { name: '重试原附件丢弃' }));
  await waitFor(() => expect(screen.queryByText('附件丢弃结果未知，暂不可发送')).toBeNull());
});

it('does not overwrite unreadable recovery records or send a fresh request over them', async () => {
  const key = `saasforge.im.pending:${getAuthSessionVersion()}:21`;
  sessionStorage.setItem(key, 'damaged recovery snapshot');
  render(<TestComposer />);
  await screen.findByRole('alert');
  fireEvent.change(screen.getByRole('textbox', { name: '消息' }), { target: { value: 'new input' } });
  fireEvent.click(screen.getByRole('button', { name: '发送' }));
  fireEvent.keyDown(screen.getByRole('textbox', { name: '消息' }), { key: 'Enter', ctrlKey: true });
  const open = screen.getByRole('button', { name: '检查核对记录' });
  open.focus();
  fireEvent.click(open);
  const keep = screen.getByRole('button', { name: '保留并关闭' });
  keep.focus();
  fireEvent.click(keep);
  expect(open).toHaveFocus();
  expect(requests).toEqual([]);
  expect(sessionStorage.getItem(key)).toBe('damaged recovery snapshot');
});

it('recovers readable pending messages and preserves the open draft without replaying any writes', async () => {
  const key = `saasforge.im.pending:${getAuthSessionVersion()}:21`;
  const message = createImPending('21', { messageKey: 'pending', content: imTextContent('待核对的内容'), replyToId: '34', visibility: 'RECIPIENT' });
  const saved = JSON.stringify([message.body, 'corrupted']);
  sessionStorage.setItem(key, saved);
  render(<TestComposer />);
  const editor = screen.getByRole('textbox', { name: '消息' });
  fireEvent.change(editor, { target: { value: '正在编辑的新内容' } });
  expect(screen.getByRole('button', { name: '发送' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '添加附件' })).toBeDisabled();
  fireEvent.click(screen.getByRole('button', { name: '检查核对记录' }));
  expect(sessionStorage.getItem(key)).toBe(saved);
  fireEvent.click(screen.getByRole('button', { name: '仅清除损坏记录' }));
  expect(await screen.findByText('待核对的内容')).toBeVisible();
  expect(sessionStorage.getItem(key)).toBe(JSON.stringify([message.body]));
  expect(screen.getByRole('button', { name: '重试原请求' })).toBeEnabled();
  expect(editor).toHaveValue('正在编辑的新内容');
  expect(editor).toHaveFocus();
  expect(requests).toHaveLength(0);
});

it('does not persist identical pending bodies again for purely visual status transitions', async () => {
  loseSend = true;
  const writes = vi.spyOn(sessionStorage, 'setItem');
  render(<TestComposer />);
  fireEvent.change(screen.getByRole('textbox', { name: '消息' }), { target: { value: '发送后断线' } });
  fireEvent.click(screen.getByRole('button', { name: '发送' }));
  const retry = await screen.findByRole('button', { name: '重试原请求' });
  retry.focus();
  fireEvent.click(retry);
  await waitFor(() => expect(requests).toHaveLength(2));
  await screen.findByText('发送结果未知');
  expect(screen.getByRole('button', { name: '重试原请求' })).toHaveFocus();
  expect(writes.mock.calls.filter(([name]) => name.startsWith('saasforge.im.pending:'))).toHaveLength(1);
  expect(requests[1].body).toBe(requests[0].body);
});

it.each([false, true])('returns focus after a confirmed retry only if it stayed on that action (moved: %s)', async moved => {
  loseSend = true;
  render(<TestComposer />);
  const editor = screen.getByRole('textbox', { name: '消息' });
  fireEvent.change(editor, { target: { value: '断线后核对' } });
  fireEvent.click(screen.getByRole('button', { name: '发送' }));
  const retry = await screen.findByRole('button', { name: '重试原请求' });
  const attachment = screen.getByRole('button', { name: '添加附件' });
  let resolve!: () => void;
  const reply = new Promise<void>(done => { resolve = done; });
  const replay = vi.fn(async (_url: string, init: RequestInit) => {
    await reply;
    return agUiAccepted(init.body, fixtures.acceptance);
  });
  vi.stubGlobal('fetch', replay);
  retry.focus();
  fireEvent.click(retry);
  expect(retry).toHaveAttribute('aria-busy', 'true');
  fireEvent.click(retry);
  if (moved) attachment.focus();
  resolve();
  await waitFor(() => expect(screen.queryByRole('button', { name: '重试原请求' })).toBeNull());
  expect(replay).toHaveBeenCalledTimes(1);
  expect(moved ? attachment : editor).toHaveFocus();
});

it('keeps a damaged attachment list untouched and retains valid draft bindings after review', async () => {
  const key = `saasforge.im.attachments:${getAuthSessionVersion()}:21`;
  const current = { draft: { ...fixtures.draft, conversationId: '21' }, filename: 'here.txt', part: null, state: 'UNKNOWN' };
  const saved = JSON.stringify([current, { ...current, filename: 'elsewhere.txt', draft: { ...current.draft, conversationId: '99' } }]);
  sessionStorage.setItem(key, saved);
  render(<TestComposer />);
  expect(screen.queryByText('elsewhere.txt')).toBeNull();
  expect(screen.getByRole('button', { name: '添加附件' })).toBeDisabled();
  fireEvent.click(screen.getByRole('button', { name: '检查核对记录' }));
  expect(sessionStorage.getItem(key)).toBe(saved);
  fireEvent.click(screen.getByRole('button', { name: '仅清除损坏记录' }));
  expect(await screen.findByText('here.txt')).toBeVisible();
  expect(JSON.parse(sessionStorage.getItem(key)!)).toEqual([current]);
  expect(screen.getByRole('button', { name: '添加附件' })).toBeEnabled();
  expect(requests).toHaveLength(0);
});

it('never uploads a file into a draft from another conversation', async () => {
  vi.spyOn(imApi, 'attachmentDraft').mockResolvedValue({ ...fixtures.draft, conversationId: '99' } as Awaited<ReturnType<typeof imApi.attachmentDraft>>);
  render(<TestComposer />);
  fireEvent.change(screen.getByLabelText('添加附件'), { target: { files: [new File(['test'], 'local.txt')] } });
  await screen.findByText(/附件草稿与当前会话不匹配/);
  expect(requests).toHaveLength(0);
  expect(sessionStorage.length).toBe(0);
});

it('does not clear a draft on another file’s discard receipt', async () => {
  loseUpload = false;
  vi.spyOn(imApi, 'discardAttachment').mockResolvedValue({ draftId: fixtures.draft.id, fileCode: 'other', state: 'DELETED', cleanupComplete: true });
  render(<TestComposer />);
  fireEvent.change(screen.getByLabelText('添加附件'), { target: { files: [new File(['test'], 'note.txt')] } });
  fireEvent.click(await screen.findByRole('button', { name: '放弃附件 note.txt' }));
  await screen.findByText(/清理回执与当前附件不匹配/);
  expect(screen.getByRole('button', { name: '重试原附件丢弃' })).toBeEnabled();
  expect(screen.getByRole('button', { name: '发送' })).toBeDisabled();
});

it('restores the exact reply target with a rejected draft before editing and resubmitting', async () => {
  const replies: string[] = [];
  vi.stubGlobal('fetch', async (_url: string, init: RequestInit) => {
    replies.push(JSON.parse(String(init.body)).forwardedProps.saasforge.replyToId);
    return new Response(JSON.stringify({ success: false, code: 'IM_INPUT_INVALID', message: '内容已被拒绝' }), { status: 400 });
  });
  render(<TestComposer reply="9007199254740993" />);
  const editor = screen.getByRole('textbox', { name: '消息' });
  fireEvent.change(editor, { target: { value: '回复内容' } });
  fireEvent.click(screen.getByRole('button', { name: '发送' }));
  fireEvent.click(await screen.findByRole('button', { name: '返回草稿修改' }));
  expect(editor).toHaveValue('回复内容');
  expect(editor).toHaveFocus();
  expect(screen.getByText('回复消息 · 740993')).toBeVisible();
  expect(screen.getByRole('button', { name: '取消回复' })).toBeEnabled();
  fireEvent.change(editor, { target: { value: '修改回复内容' } });
  fireEvent.click(screen.getByRole('button', { name: '发送' }));
  await screen.findByText('发送已被拒绝');
  expect(replies).toEqual(['9007199254740993', '9007199254740993']);
});

it('keeps an unresolved upload separate while allowing an independent text message', async () => {
  render(<TestComposer />);
  fireEvent.change(screen.getByLabelText('添加附件'), { target: { files: [new File(['hello'], 'note.txt', { type: 'text/plain' })] } });
  await screen.findByText('上传结果未知');
  fireEvent.change(screen.getByRole('textbox', { name: '消息' }), { target: { value: 'independent followup' } });
  fireEvent.click(screen.getByRole('button', { name: '发送' }));
  await waitFor(() => expect(requests.some((request) => request.url.endsWith('/ag-ui/runs?follow=false'))).toBe(true));
  const sent = JSON.parse(String(requests.find((request) => request.url.endsWith('/ag-ui/runs?follow=false'))?.body));
  expect(sent.messages[0].content).toEqual([{ type: 'text', text: 'independent followup' }]);
  expect(screen.getByText('上传结果未知')).toBeTruthy();
});

it.each(['ctrlKey', 'metaKey'])('sends with %s + Enter once while keeping normal Enter for multiline text', async modifier => {
  render(<TestComposer />);
  const input = screen.getByRole('textbox', { name: '消息' });
  fireEvent.change(input, { target: { value: '**第一行**\n第二行' } });
  expect(fireEvent.keyDown(input, { key: 'Enter' })).toBe(true);
  expect(fireEvent.keyDown(input, { key: 'Enter', shiftKey: true })).toBe(true);
  expect(requests).toEqual([]);
  fireEvent.keyDown(input, { key: 'Enter', [modifier]: true });
  fireEvent.keyDown(input, { key: 'Enter', [modifier]: true, repeat: true });
  await waitFor(() => expect(requests.filter(request => request.url.endsWith('/ag-ui/runs?follow=false'))).toHaveLength(1));
  const request = JSON.parse(String(requests.find(request => request.url.endsWith('/ag-ui/runs?follow=false'))?.body));
  expect(request.messages[0].content[0].text).toBe('**第一行**\n第二行');
  expect(screen.getByRole('textbox', { name: '消息' })).toHaveValue('');
});
it('does not submit while composing Chinese, for keycode 229, repeated keys or blank input', () => {
  render(<TestComposer />);
  const input = screen.getByRole('textbox', { name: '消息' });
  fireEvent.keyDown(input, { key: 'Enter', ctrlKey: true });
  fireEvent.change(input, { target: { value: '正在选词' } });
  fireEvent.keyDown(input, { key: 'Enter', ctrlKey: true, isComposing: true });
  fireEvent.keyDown(input, { key: 'Enter', metaKey: true, keyCode: 229 });
  fireEvent.keyDown(input, { key: 'Enter', metaKey: true, repeat: true });
  expect(requests).toEqual([]);
  expect(input).toHaveValue('正在选词');
});
it('opens the hidden file protocol input from a standard attachment button without a duplicate tab stop', () => {
  render(<TestComposer />);
  const input = screen.getByLabelText('添加附件') as HTMLInputElement;
  const click = vi.spyOn(input, 'click');
  expect(input).toHaveAttribute('hidden'); expect(input).toHaveAttribute('tabindex', '-1');
  fireEvent.click(screen.getByRole('button', { name: '添加附件' }));
  expect(click).toHaveBeenCalledOnce(); expect(requests).toHaveLength(0);
});


it('returns focus to the composer after submitting by the send button', async () => {
  render(<TestComposer />);
  const user = userEvent.setup();
  const input = screen.getByRole('textbox', { name: '消息' });
  await user.type(input, '发送后继续输入');
  await user.click(screen.getByRole('button', { name: '发送' }));
  await waitFor(() => expect(requests.filter(request => request.url.endsWith('/ag-ui/runs?follow=false'))).toHaveLength(1));
  expect(input).toHaveFocus();
  expect(input).toHaveValue('');
});

it('keeps a rejected message separate while a new draft is present', async () => {
  vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify({ success: false, code: 'IM_INPUT_INVALID', message: '请修改原消息' }), { status: 422 })));
  render(<TestComposer />);
  const input = screen.getByRole('textbox', { name: '消息' });
  fireEvent.change(input, { target: { value: '被拒绝的原消息' } });
  fireEvent.click(screen.getByRole('button', { name: '发送' }));
  await screen.findByText('发送已被拒绝');
  fireEvent.change(input, { target: { value: '另一条草稿' } });

  const restore = screen.getByRole('button', { name: '返回草稿修改' });
  expect(restore).toBeDisabled();
  fireEvent.click(restore);
  expect(input).toHaveValue('另一条草稿');
  expect(screen.getByText('被拒绝的原消息')).toBeVisible();

  fireEvent.change(input, { target: { value: '' } });
  await userEvent.click(restore);
  expect(input).toHaveValue('被拒绝的原消息');
  expect(input).toHaveFocus();
});
