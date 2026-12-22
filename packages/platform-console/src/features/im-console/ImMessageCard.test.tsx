import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { fixtures } from '../../entities/im/fixtures.test-support';
import { parseMessage } from '../../entities/im/messages';
import { replaceAuthSession } from '../../shared/api/authSessionStorage';
import type { FileAccessUrl } from '../../shared/api/fileApi';
import * as fileApi from '../../shared/api/fileApi';
import { ImMessageCard } from './ImMessageCard';
beforeEach(() => { replaceAuthSession({ accessToken: 'test', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); });
afterEach(() => { vi.unstubAllGlobals(); vi.restoreAllMocks(); });
it('opens only a structured citation lazily and retains historical text when its source is revoked', async () => {
  const request = vi.fn(async (url: string) => { expect(url).toContain('/citations/55'); return new Response(JSON.stringify({ success: false, code: 'IM_CITATION_UNAVAILABLE', message: 'gone' }), { status: 404 }); });
  vi.stubGlobal('fetch', request);
  const message = parseMessage({ ...fixtures.message, content: { parts: [
    { kind: 'TEXT', text: 'Historical answer [untrusted marker 999]', fileCode: null, fileId: null, bizType: null, bizId: null, referenceId: null, filename: null },
    { kind: 'CITATION', text: null, fileCode: null, fileId: null, bizType: null, bizId: null, referenceId: '55', filename: null }
  ] } });
  render(<ImMessageCard message={message} members={new Map()} canReply={false} onReply={() => {}} />);
  expect(request).not.toHaveBeenCalled();
  fireEvent.click(screen.getByRole('button', { name: '查看引用 2' }));
  await screen.findByText('来源已不可访问，历史消息正文仍保留');
  expect(screen.getByText('Historical answer [untrusted marker 999]')).toBeTruthy();
  expect(request.mock.calls[0][0]).toBe(`/api/v1/im/conversations/${message.conversationId}/citations/55`);
  fireEvent.click(screen.getByRole('button', { name: '关闭引用' }));
});
it('uses the accepted evidence ID for a citation while source markers remain plain text', async () => {
  const request = vi.fn(async (url: string) => { expect(url).toContain(`/citations/${fixtures.citation.id}`); return new Response(JSON.stringify({ success: true, data: fixtures.citation }), { status: 200 }); });
  vi.stubGlobal('fetch', request);
  const message = parseMessage({ ...fixtures.message, content: { parts: [
    { kind: 'TEXT', text: `Answer [[source:${fixtures.citation.sourceReference}]]`, fileCode: null, fileId: null, bizType: null, bizId: null, referenceId: null, filename: null },
    { kind: 'CITATION', text: null, fileCode: null, fileId: null, bizType: null, bizId: null, referenceId: fixtures.citation.id, filename: null }
  ] } });
  render(<ImMessageCard message={message} members={new Map()} canReply={false} onReply={() => {}} />);
  expect(request).not.toHaveBeenCalled();
  expect(screen.getByText(`Answer [[source:${fixtures.citation.sourceReference}]]`)).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '查看引用 2' }));
  await screen.findByText(fixtures.citation.text);
  expect(fixtures.citation.id).not.toBe(fixtures.citation.sourceReference);
  expect(request.mock.calls[0][0]).toBe(`/api/v1/im/conversations/${message.conversationId}/citations/${fixtures.citation.id}`);
  fireEvent.click(screen.getByRole('button', { name: '关闭引用' }));
});

it('renders a sole structured answer as chat text while preserving user input and multi-field output', () => {
  const content = (text: string) => ({ parts: [{ ...fixtures.message.content.parts[0], text }] });
  const view = render(<ImMessageCard message={parseMessage({ ...fixtures.message, role: 'BOT', content: content('{"answer":"你好，今天有什么需要帮忙？"}') })} members={new Map()} canReply={false} onReply={() => {}} />);
  expect(screen.getByText('你好，今天有什么需要帮忙？')).toBeTruthy();
  view.rerender(<ImMessageCard message={parseMessage({ ...fixtures.message, role: 'USER', content: content('{"answer":"用户原文"}') })} members={new Map()} canReply={false} onReply={() => {}} />);
  expect(screen.getByText('{"answer":"用户原文"}')).toBeTruthy();
  view.rerender(<ImMessageCard message={parseMessage({ ...fixtures.message, role: 'BOT', content: content('{"answer":"结论","amount":23}') })} members={new Map()} canReply={false} onReply={() => {}} />);
  expect(screen.getByText('{"answer":"结论","amount":23}')).toBeTruthy();
});

it('renders message Markdown with headings, emphasis, lists, tables and fenced code', () => {
  const text = ['## 检查结果', '', '**通过**，`status` 正常。', '', '- 项目一', '- 项目二', '', '> 引用内容', '', '| 项目 | 结果 |', '| --- | --- |', '| 渲染 | 正常 |', '', '```java', 'int total = 1 < 2 ? 1 : 0;', '```', '', '[文档](https://example.com/docs)'].join('\n');
  render(<ImMessageCard message={parseMessage({ ...fixtures.message, content: { parts: [{ ...fixtures.message.content.parts[0], text }] } })} members={new Map()} canReply={false} onReply={() => {}} />);
  expect(screen.getByRole('heading', { name: '检查结果' })).toBeTruthy();
  expect(screen.getByText('通过').tagName).toBe('STRONG');
  expect(screen.getAllByRole('listitem')).toHaveLength(2);
  expect(screen.getByRole('table')).toBeTruthy();
  expect(screen.getByText('int total = 1 < 2 ? 1 : 0;').closest('pre')).toBeTruthy();
  expect(screen.getByRole('link', { name: '文档' })).toHaveAttribute('rel', 'noopener noreferrer');
});
it('does not turn raw HTML, unsafe URLs or Markdown images into executable or automatic requests', () => {
  const text = ['<script>alert(1)</script><iframe src="https://example.com/track"></iframe>', '', '[危险](javascript:alert%281%29)', '', '[本地](file:///etc/passwd)', '', '![图片说明](https://example.com/tracker.png)', '', '[安全](https://example.com)'].join('\n');
  const { container } = render(<ImMessageCard message={parseMessage({ ...fixtures.message, content: { parts: [{ ...fixtures.message.content.parts[0], text }] } })} members={new Map()} canReply={false} onReply={() => {}} />);
  expect(container.querySelector('script, iframe, img[src], a[href^="javascript:"], a[href^="file:"]')).toBeNull();
  expect(screen.getAllByRole('link')).toHaveLength(1);
  expect(screen.getByRole('link', { name: '安全' })).toHaveAttribute('href', 'https://example.com');
});

const attachment = (code: string) => ({
  ...fixtures.message.content.parts[0], kind: 'ATTACHMENT', fileCode: code, text: null, filename: code + '.txt',
  bizType: 'IM_ATTACHMENT_DRAFT', bizId: '31'
});
const citation = { ...fixtures.message.content.parts[0], kind: 'CITATION', text: null, referenceId: fixtures.citation.id };
const grant = (code: string): FileAccessUrl => ({
  fileCode: code, action: 'PREVIEW', method: 'GET', headers: {}, url: 'https://downloads.example.test/' + code,
  expiresAt: '2099-01-01 00:00:00', contentType: 'text/plain', filename: code + '.txt'
});
function card(parts: unknown[] | null, id = fixtures.message.id) {
  const message = parseMessage({ ...fixtures.message, id, content: parts ? { parts } : null, contentStatus: parts ? 'AVAILABLE' : 'UNAVAILABLE' });
  return <ImMessageCard message={message} members={new Map()} canReply={false} onReply={() => {}} />;
}
const openFile = (code: string) => fireEvent.click(screen.getByRole('button', { name: '预览附件 ' + code + '.txt' }));

it('keeps two out-of-order attachment grants under the correct files and drops them on withdrawal', async () => {
  let finish!: (result: FileAccessUrl) => void;
  const preview = vi.spyOn(fileApi, 'createFileAccessUrl')
    .mockImplementationOnce(() => new Promise<FileAccessUrl>(resolve => { finish = resolve; }))
    .mockResolvedValueOnce(grant('second'));
  const view = render(card([attachment('first'), attachment('second')]));
  expect(preview).not.toHaveBeenCalled();
  openFile('first');
  openFile('second');
  await screen.findByRole('link');
  await act(async () => finish(grant('first')));
  for (const code of ['first', 'second']) {
    const link = screen.getByRole('link', { name: '打开授权附件 ' + code + '.txt' });
    expect(link).toHaveAttribute('href', grant(code).url);
    expect(link).toHaveAttribute('rel', 'noopener noreferrer');
  }
  view.rerender(card(null));
  expect(screen.queryByRole('link')).toBeNull();
  view.rerender(card([attachment('first')]));
  expect(screen.queryByRole('link')).toBeNull();
});

it('cancels a pending attachment when the message or business binding changes', async () => {
  const signals: AbortSignal[] = [];
  const finish: ((result: FileAccessUrl) => void)[] = [];
  vi.spyOn(fileApi, 'createFileAccessUrl').mockImplementation((_code, _options, signal) =>
    new Promise<FileAccessUrl>(resolve => { signals.push(signal!); finish.push(resolve); }));
  const view = render(card([attachment('first')]));
  openFile('first');
  const rebound = { ...attachment('first'), bizId: '32' };
  view.rerender(card([rebound]));
  expect(signals[0].aborted).toBe(true);
  openFile('first');
  view.rerender(card([rebound], '62'));
  expect(signals[1].aborted).toBe(true);
  await act(async () => finish.forEach(resolve => resolve(grant('first'))));
  expect(screen.queryByRole('link')).toBeNull();
});

it.each([
  { fileCode: 'wrong' }, { action: 'DOWNLOAD' as const }, { url: 'file:///unknown' }, { method: 'POST' },
  { headers: { 'X-Needs-Header': 'required' } }
])('rejects attachment responses that cannot be used for this preview (%o)', async change => {
  vi.spyOn(fileApi, 'createFileAccessUrl').mockResolvedValue({ ...grant('first'), ...change });
  render(card([attachment('first')]));
  openFile('first');
  await screen.findByText(/附件预览授权无效/);
  expect(screen.queryByRole('link')).toBeNull();
});

it('withdraws citations and cancels their pending read when content becomes unavailable', async () => {
  let finish!: (result: Response) => void;
  let signal!: AbortSignal;
  vi.stubGlobal('fetch', async (_url: string, init: RequestInit) =>
    new Promise(resolve => { signal = init.signal!; finish = resolve; }));
  const view = render(card([citation]));
  fireEvent.click(screen.getByRole('button', { name: '查看引用 1' }));
  await waitFor(() => expect(finish).toBeDefined());
  view.rerender(card(null));
  expect(signal.aborted).toBe(true);
  await act(async () => finish(new Response(JSON.stringify({ success: true, data: fixtures.citation }))));
  expect(screen.queryByRole('dialog')).toBeNull();
  expect(screen.queryByText(fixtures.citation.text)).toBeNull();
});

it('only accepts the selected structured reference and restores focus on close', async () => {
  vi.stubGlobal('fetch', async () => new Response(JSON.stringify({ success: true, data: { ...fixtures.citation, id: '58' } })));
  render(card([citation]));
  const button = screen.getByRole('button', { name: '查看引用 1' });
  fireEvent.click(button);
  await screen.findByText(/引用与当前来源不匹配/);
  expect(screen.queryByText(fixtures.citation.text)).toBeNull();
  fireEvent.click(screen.getByRole('button', { name: '关闭引用' }));
  await waitFor(() => expect(button).toHaveFocus());
});
