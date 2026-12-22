import negativeOperations from '../../entities/im/negative-operations-fixture.json';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { expect, it, vi, afterEach } from 'vitest';
import { fixtures } from '../../entities/im/fixtures.test-support';
import { replaceAuthSession } from '../../shared/api/authSessionStorage';
import { ImConversationOperations } from './ImConversationOperations';
const json = (data: unknown) => new Response(JSON.stringify({ success: true, data }));
afterEach(() => { vi.unstubAllGlobals(); });
it('reads only selected currently assigned HUMAN operations and separates outcomes from dispatch completion', async () => {
  replaceAuthSession({ accessToken: 'fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); const paths: string[] = [];
  vi.stubGlobal('fetch', async (p: string) => { paths.push(p); return json(p.endsWith('/availability') ? fixtures.availability : p.endsWith('/operations') ? { ...fixtures.operations, conversationId: '21' } : { ...fixtures.conversation, id: '21', mode: 'HUMAN', handlerId: '9' }); });
  render(<ImConversationOperations id="21" userId="9" />); fireEvent.click(screen.getByRole('button', { name: '所选会话运营概览' })); await screen.findByText(/失败事件数/); expect(screen.getByText(/Agent 执行总数/)).toBeTruthy(); expect(screen.getAllByText(/接受结果未知/)[0]).toBeTruthy(); expect(paths.every(p => p === '/api/v1/im/availability' || p.startsWith('/api/v1/im/conversations/21'))).toBe(true);
});
it('purges late selected operations on close and denies former handlers before operations read', async () => {
  replaceAuthSession({ accessToken: 'fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); let resolve!: (r: Response) => void; const paths: string[] = [];
  vi.stubGlobal('fetch', async (p: string) => { paths.push(p); if (p.endsWith('/operations')) return new Promise<Response>(r => { resolve = r; }); return json(p.endsWith('/availability') ? fixtures.availability : { ...fixtures.conversation, id: '21', mode: 'HUMAN', handlerId: '9' }); });
  render(<ImConversationOperations id="21" userId="9" />); fireEvent.click(screen.getByRole('button', { name: '所选会话运营概览' })); await waitFor(() => expect(resolve).toBeDefined()); fireEvent.click(screen.getByRole('button', { name: '关闭运营概览' })); await act(async () => resolve(json({ ...fixtures.operations, conversationId: '21' }))); expect(screen.queryByText(/失败事件数/)).toBeNull();
});
it('does not request operational facts after current handler transfer', async () => {
  replaceAuthSession({ accessToken: 'fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); const paths: string[] = [];
  vi.stubGlobal('fetch', async (p: string) => { paths.push(p); return json(p.endsWith('/availability') ? fixtures.availability : { ...fixtures.conversation, id: '21', mode: 'HUMAN', handlerId: '10' }); });
  render(<ImConversationOperations id="21" userId="9" />); fireEvent.click(screen.getByRole('button', { name: '所选会话运营概览' })); await screen.findByText(/仅当前指派的人工处理人/); expect(paths.some(p => p.endsWith('/operations'))).toBe(false);
});

it('renders negative SQL latency from the actual server serializer through the HTTP parser', async () => {
  replaceAuthSession({ accessToken: 'fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  vi.stubGlobal('fetch', async (p: string) => json(p.endsWith('/availability') ? fixtures.availability : p.endsWith('/operations') ? negativeOperations : { ...fixtures.conversation, id: '31', mode: 'HUMAN', handlerId: '9' }));
  render(<ImConversationOperations id="31" userId="9" />);
  fireEvent.click(screen.getByRole('button', { name: '所选会话运营概览' }));
  await screen.findByText(/排队延迟：样本 2；平均 0；最小 -1；最大 0 ms/);
  expect(screen.getByText(/Agent 执行总数 2；成功 2/)).toBeTruthy();
  expect(screen.queryByRole('alert')).toBeNull();
});
