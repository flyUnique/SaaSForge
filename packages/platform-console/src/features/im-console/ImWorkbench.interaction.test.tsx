import { StrictMode } from 'react';
import { replaceAuthSession, clearAuthSession } from '../../shared/api/authSessionStorage';
import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import { beforeEach, afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { ImWorkbench } from './ImWorkbench';
import { imApi } from '../../shared/api/im/imApi';
import { fixtures } from '../../entities/im/fixtures.test-support';
vi.mock('./ImConversationOperations', () => ({ ImConversationOperations: () => <p>Selected operations child</p> }));
vi.mock('./ImConversationPane', () => ({ ImConversationPane: () => <p>会话详情已载入</p> }));
beforeEach(() => { replaceAuthSession({ accessToken: 'fixture-token', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); });
afterEach(() => { vi.restoreAllMocks(); clearAuthSession(); });

it('keeps the conversation list visible while the selected chat code loads', async () => {
  const conversation = { ...fixtures.conversation, id: '21', mode: 'BOT' as const, handlerId: null, activeDispatchId: null, updatedByType: 'SYS_USER' as const };
  vi.spyOn(imApi, 'availability').mockResolvedValue({ ...fixtures.availability, enabled: true, canRead: true });
  vi.spyOn(imApi, 'conversations').mockResolvedValue([conversation]);
  vi.spyOn(imApi, 'readState').mockResolvedValue({ conversationId: '21', readSequence: '0', latestVisibleSequence: '1', unreadCount: '1' });
  renderWithDesign(<ImWorkbench userId="31" />);
  const choice = await screen.findByRole('button', { name: /打开会话/ });
  expect(screen.queryByText('会话详情已载入')).not.toBeInTheDocument();

  fireEvent.click(choice);
  expect(screen.getByText('正在加载会话…')).toHaveAttribute('aria-live', 'polite');
  expect(choice).toBeVisible();
  expect(await screen.findByText('会话详情已载入')).toBeInTheDocument();
});
it('settles conversation refresh after returning from selected operations', async () => {
 const conversation = {...fixtures.conversation, id:'21', mode:'HUMAN', handlerId:'31', activeDispatchId:null};
 vi.spyOn(imApi,'availability').mockResolvedValue({...fixtures.availability, enabled:true, canRead:true, canReadDiagnostics:true});
 vi.spyOn(imApi,'readState').mockResolvedValue({conversationId:'21',readSequence:'0',latestVisibleSequence:'1',unreadCount:'1'});
 let finish!: (v:unknown) => void;
 const list = vi.spyOn(imApi,'conversations').mockResolvedValueOnce([conversation] as never).mockImplementationOnce(() => new Promise(done=>{finish=done;}) as never).mockResolvedValue([]);
 renderWithDesign(<ImWorkbench userId="31" operationsOnly />);
 await screen.findByRole('button',{name:/打开会话/});
 fireEvent.click(screen.getByRole('button',{name:'刷新会话列表'}));
 await waitFor(()=>expect(list).toHaveBeenCalledTimes(2));
 fireEvent.click(screen.getByRole('button',{name:/打开会话/}));
 fireEvent.click(screen.getByRole('button',{name:'返回运营会话选择'}));
 await act(async()=>finish([conversation]));
 expect(screen.getByRole('button',{name:/刷新会话列表/})).not.toHaveClass('ant-btn-loading');
});
it('keeps one native-channel owner during same-tick duplicate opens and releases it', async () => {
 vi.restoreAllMocks();
 vi.spyOn(imApi, 'availability').mockResolvedValue({ ...fixtures.availability, enabled: true, canRead: true, canSend: true });
 vi.spyOn(imApi, 'conversations').mockResolvedValue([]);
 let finish!: (value: Awaited<ReturnType<typeof imApi.nativeChannels>>) => void;
 const channels = vi.spyOn(imApi, 'nativeChannels').mockImplementation(() => new Promise<Awaited<ReturnType<typeof imApi.nativeChannels>>>(resolve => { finish = resolve; }));
 renderWithDesign(<ImWorkbench userId="31" />);
 const create = await screen.findByRole('button', { name: /新建会话/ });
 await waitFor(() => expect(create).toBeEnabled());
 act(() => { fireEvent.click(create); fireEvent.click(create); });
 expect(channels).toHaveBeenCalledOnce();
 await act(async () => finish([]));
 expect(screen.getByRole('button', { name: '刷新渠道选项' })).toBeEnabled();
});

it('ignores a disposed StrictMode availability rejection after the new owner succeeds', async () => {
 let rejectOld!: (error: Error) => void;
 vi.spyOn(imApi, 'availability').mockImplementationOnce(() => new Promise<Awaited<ReturnType<typeof imApi.availability>>>((_, reject) => { rejectOld = reject; }))
   .mockResolvedValue({ ...fixtures.availability, enabled: true, canRead: true, canSend: true });
 vi.spyOn(imApi, 'conversations').mockResolvedValue([]);
 renderWithDesign(<StrictMode><ImWorkbench userId="31" /></StrictMode>);
 await screen.findByText('暂无会话');
 await act(async () => rejectOld(new Error('旧权限加载失败')));
 expect(screen.queryByText('旧权限加载失败')).not.toBeInTheDocument();
 expect(screen.getByRole('button', { name: /新建会话/ })).toBeEnabled();
});


it('can retry an initial conversation availability failure', async () => {
  const availability = vi.spyOn(imApi, 'availability').mockRejectedValueOnce(new Error('权限暂未读取'))
    .mockResolvedValue({ ...fixtures.availability, enabled: true, canRead: true });
  vi.spyOn(imApi, 'conversations').mockResolvedValue([]);
  renderWithDesign(<ImWorkbench userId="31" />);

  expect(await screen.findByRole('alert')).toHaveTextContent('权限暂未读取');
  expect(screen.getByRole('heading', { name: '会话' })).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '重新读取会话权限' }));
  expect(await screen.findByText('暂无会话')).toBeInTheDocument();
  expect(availability).toHaveBeenCalledTimes(2);
  expect(screen.getByRole('heading', { name: '会话' })).toBeInTheDocument();
});

it.each([true, false])('keeps a page heading and skips inaccessible conversation lists (operations=%s)', async operationsOnly => {
  vi.spyOn(imApi, 'availability').mockResolvedValue({
    ...fixtures.availability, enabled: true, canRead: operationsOnly, canReadDiagnostics: false
  });
  const conversations = vi.spyOn(imApi, 'conversations').mockResolvedValue([]);
  renderWithDesign(<ImWorkbench userId="31" operationsOnly={operationsOnly} />);
  expect(await screen.findByRole('alert')).toHaveTextContent(operationsOnly ? '运营读取权限' : '会话读取');
  expect(conversations).not.toHaveBeenCalled();
  expect(screen.getByRole('heading', { name: operationsOnly ? '会话运营' : '会话' })).toBeInTheDocument();
});

it('only reports an empty conversation list after a successful first page', async () => {
  vi.spyOn(imApi, 'availability').mockResolvedValue({ ...fixtures.availability, enabled: true, canRead: true });
  const list = vi.spyOn(imApi, 'conversations').mockRejectedValueOnce(new Error('会话列表读取失败')).mockResolvedValue([]);
  renderWithDesign(<ImWorkbench userId="31" />);

  await screen.findByText('会话列表读取失败');
  expect(screen.queryByText('暂无会话')).not.toBeInTheDocument();
  expect(screen.queryByRole('button', { name: '加载更多会话' })).not.toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '刷新会话列表' }));
  await screen.findByText('暂无会话');
  expect(list).toHaveBeenCalledTimes(2);
});
