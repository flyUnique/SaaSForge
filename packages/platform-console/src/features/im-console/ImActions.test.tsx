import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { fixtures, preview } from '../../entities/im/fixtures.test-support';
import { replaceAuthSession } from '../../shared/api/authSessionStorage';
import { ImActions } from './ImActions';
const json = (data: unknown) => new Response(JSON.stringify({ success: true, data }), { headers: { 'Content-Type': 'application/json' } });
afterEach(() => { vi.unstubAllGlobals(); });
it('rechecks server eligibility at decision time and withdraws expired preview', async () => {
  replaceAuthSession({ accessToken: 'approval-test', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); let expired = false; let writes = 0;
  vi.stubGlobal('fetch', vi.fn(async (input: string) => {
    if (input.includes('/preview')) return expired ? new Response(JSON.stringify({ success: false, message: 'expired', code: 'IM_ACTION_REFERENCE_DENIED' }), { status: 403 }) : json({ ...preview, canDecide: true });
    if (input.includes('/decision')) { writes++; return json({}); }
    return json([fixtures.card]);
  }));
  render(<ImActions id="21" canDecide onChanged={() => {}} />);
  fireEvent.click(screen.getByRole('button', { name: '审批事项' }));
  fireEvent.click(await screen.findByRole('button', { name: /查看审批/ }));
  await screen.findByText(preview.capabilityCode); expired = true;
  fireEvent.change(screen.getByRole('textbox', { name: '审批理由' }), { target: { value: 'agree' } });
  fireEvent.click(screen.getByRole('button', { name: '批准' }));
  await screen.findAllByText(/expired/); expect(writes).toBe(0);
  expect(screen.queryByText(preview.capabilityCode)).toBeNull();
});
it('keeps unknown decision unchanged and reconciles used card without a replacement write', async () => {
  replaceAuthSession({ accessToken: 'approval-test2', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); let used = false; const bodies: string[] = [];
  vi.stubGlobal('fetch', vi.fn(async (input: string, init?: RequestInit) => {
    if (input.includes('/preview')) return json({ ...preview, canDecide: true });
    if (input.includes('/decision')) { bodies.push(String(init?.body)); used = true; throw new TypeError('lost'); }
    return json([{ ...fixtures.card, used }]);
  }));
  render(<ImActions id="21" canDecide onChanged={() => {}} />);
  fireEvent.click(screen.getByRole('button', { name: '审批事项' })); fireEvent.click(await screen.findByRole('button', { name: /查看审批/ }));
  await screen.findByText(preview.capabilityCode);
  fireEvent.change(screen.getByRole('textbox', { name: '审批理由' }), { target: { value: 'original reason' } });
  fireEvent.click(screen.getByRole('button', { name: '批准' })); await screen.findByText('审批结果未知，保留原决定');
  fireEvent.click(screen.getByRole('button', { name: '核对原审批' }));
  await screen.findByText('原审批卡已使用；无法从此卡恢复决定详情'); await waitFor(() => expect(bodies).toHaveLength(1));
});
it('restores a lost decision across page recreation without editing its saved payload', async () => {
  replaceAuthSession({ accessToken: 'approval-reopen', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); let used = false; const bodies: string[] = [];
  vi.stubGlobal('fetch', vi.fn(async (input: string, init?: RequestInit) => {
    if (input.includes('/preview')) return json({ ...preview, canDecide: true });
    if (input.includes('/decision')) { bodies.push(String(init?.body)); used = true; throw new TypeError('lost'); }
    return json([{ ...fixtures.card, used }]);
  }));
  const first = render(<ImActions id="21" canDecide onChanged={() => {}} />);
  fireEvent.click(screen.getByRole('button', { name: '审批事项' })); fireEvent.click(await screen.findByRole('button', { name: /查看审批/ }));
  await screen.findByText(preview.capabilityCode); fireEvent.change(screen.getByRole('textbox', { name: '审批理由' }), { target: { value: 'persisted rejection' } });
  fireEvent.click(screen.getByRole('button', { name: '拒绝' })); await screen.findByText('审批结果未知，保留原决定'); first.unmount();
  render(<ImActions id="21" canDecide onChanged={() => {}} />); await screen.findByText('审批结果未知，保留原决定');
  expect(screen.queryByRole('textbox', { name: '审批理由' })).toBeNull(); fireEvent.click(screen.getByRole('button', { name: '核对原审批' }));
  await screen.findByText('原审批卡已使用；无法从此卡恢复决定详情'); expect(bodies).toHaveLength(1); expect(JSON.parse(bodies[0]).decision).toBe('REJECT');
});
