import { createRef } from 'react';
import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

import { clearAuthSession, replaceAuthSession } from '../../shared/api/authSessionStorage';
import { saveSessionRecovery } from '../../shared/api/sessionRecoveryStorage';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import ResourceDirectory from './directory/ResourceDirectory';
import { SkillPendingOperations } from './SkillPendingOperations';

vi.mock('../auth/AuthProvider', () => ({
  useAuth: () => ({
    isAuthenticated: true, rolesSet: new Set(), permissionsSet: new Set(['agent:skill:read', 'agent:skill:publish', 'agent:skill:delete']),
    me: { authMethod: 'BEARER', principal: { principalType: 'SYS_USER' }, tenant: { tenantType: 'ADMIN' },
      dataScopes: [{ resourceCode: 'agent:skill', scopeType: 'ALL' }] }
  })
}));

const get = vi.fn();
const intent = { metadataScope: 'TENANT', expectedVersionNo: '3', idempotencyKey: 'pending-action' };

beforeEach(() => {
  replaceAuthSession({ accessToken: 'fixture', accessTokenExpiresAt: '2099-01-01T00:00:00Z',
    refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '91' });
  vi.stubGlobal('fetch', get.mockResolvedValue({ ok: true, json: async () => ({ success: true, data: { items: [] } }) }));
});
afterEach(() => { cleanup(); clearAuthSession(); vi.unstubAllGlobals(); get.mockReset(); });

it('keeps both directory actions and the focused opener when the available space changes', async () => {
  get.mockResolvedValue({ ok: true, json: async () => ({ success: true, data: { items: [{
    resourceType: 'DEFINITION', metadataScope: 'TENANT', resourceId: '1011', code: 'agent-sample',
    name: '测试目录', status: 'ACTIVE', versionNo: '2'
  }] } }) });
  const { container } = renderWithDesign(<div data-testid="directory-region">
    <ResourceDirectory access={{ identity: 'test', kinds: ['DEFINITION'], shared: false,
      canChange: () => true, canAct: () => true }} invalidate={vi.fn()} />
  </div>);
  const region = screen.getByTestId('directory-region').firstElementChild!;
  const measure = vi.spyOn(region, 'getBoundingClientRect');
  const fit = (width: number) => {
    measure.mockReturnValue({ ...container.getBoundingClientRect(), width });
    fireEvent(window, new Event('resize'));
  };
  await screen.findByText('测试目录');
  fit(654);
  expect(screen.getByRole('columnheader', { name: '资源信息与操作' })).toBeInTheDocument();
  const toggle = screen.getByRole('button', { name: '检查停用 agent-sample ID 1011' });
  const versions = screen.getByRole('button', { name: '版本管理 agent-sample ID 1011' });
  expect(toggle).toBeEnabled();
  expect(versions).toBeEnabled();
  toggle.focus();
  fit(820);
  expect(screen.getByRole('columnheader', { name: '名称与编码' })).toBeInTheDocument();
  expect(toggle).toHaveFocus();
  expect(versions).toBeInTheDocument();
  versions.focus();
  fit(640);
  expect(screen.getByRole('columnheader', { name: '资源信息与操作' })).toBeInTheDocument();
  expect(versions).toHaveFocus();
  expect(toggle).toBeInTheDocument();
  expect(get).toHaveBeenCalledOnce();
  measure.mockRestore();
});

async function repair() {
  fireEvent.click(await screen.findByRole('button', { name: '检查核对记录' }));
  fireEvent.click(screen.getByRole('button', { name: '仅清除损坏记录' }));
}

it('reopens permitted directory and lifecycle lookups after repairing each list without posting', async () => {
  const entry = { ...intent, resourceType: 'DEFINITION', resourceId: '25' };
  saveSessionRecovery('agent-directory-operations', 'pending', [null, { ...entry, action: 'DISABLE' }]);
  saveSessionRecovery('agent-lifecycle-operations', 'pending', [{ ...entry, action: 'DELETE' }, {}]);
  renderWithDesign(<ResourceDirectory access={{ identity: 'test', kinds: ['DEFINITION'], shared: false,
    canChange: () => true, canAct: () => true }} invalidate={vi.fn()} />);
  await repair();
  await repair();
  expect(await screen.findByText(/ID 25 的停用结果待核对/)).toBeVisible();
  expect(screen.getByText(/ID 25 的删除结果待核对/)).toBeVisible();
  expect(screen.getAllByRole('button', { name: '查询操作结果' })).toHaveLength(2);
  expect(get).toHaveBeenCalledOnce();
  expect(get.mock.calls[0][1].method ?? 'GET').toBe('GET');
});

it('tracks the selected lookup when directory and lifecycle receipts share a request key', async () => {
  const entry = { ...intent, resourceType: 'DEFINITION', resourceId: '25' };
  saveSessionRecovery('agent-directory-operations', 'pending', [{ ...entry, action: 'DISABLE' }]);
  saveSessionRecovery('agent-lifecycle-operations', 'pending', [{ ...entry, action: 'DELETE' }]);
  renderWithDesign(<ResourceDirectory access={{ identity: 'test', kinds: ['DEFINITION'], shared: false,
    canChange: () => true, canAct: () => true }} invalidate={vi.fn()} />);
  const remove = await screen.findByRole('button', { name: '查询操作结果', description: /ID 25 的删除结果待核对/ });
  const disable = screen.getByRole('button', { name: '查询操作结果', description: /ID 25 的停用结果待核对/ });
  get.mockResolvedValueOnce({ ok: false, status: 404, json: async () => ({
    success: false, code: 'AGENT_LIFECYCLE_OPERATION_NOT_FOUND', message: '暂未查到回执'
  }) });
  fireEvent.click(remove);
  expect(remove).toHaveAttribute('aria-busy', 'true');
  expect(disable).toHaveAttribute('aria-busy', 'false');
  expect(disable).toBeDisabled();
  expect(await screen.findByRole('button', { name: '结束本地核对' })).toBeVisible();
  expect(disable).toBeEnabled();
  expect(get.mock.calls.every(([, init]) => (init.method ?? 'GET') === 'GET')).toBe(true);
});

it('preserves Skill entries while only showing actions allowed by the current session', async () => {
  const entry = { ...intent, definitionId: '12', releaseId: '16', action: 'RETIRE' };
  saveSessionRecovery('agent-skill-operations', 'pending', [entry, false,
    { ...entry, action: 'ABANDON', idempotencyKey: 'not-permitted' }]);
  renderWithDesign(<SkillPendingOperations refresh={vi.fn()} result={createRef<HTMLDivElement>()} />);
  await repair();
  expect(await screen.findByText(/版本 ID 16 的停用结果待核对/)).toBeVisible();
  expect(screen.queryByText(/废弃结果待核对/)).toBeNull();
  expect(get).not.toHaveBeenCalled();
});

it('queries the original Skill operation without repeating a delete and restores the results on confirmation', async () => {
  const entry = { ...intent, definitionId: '12', action: 'DELETE_EMPTY' };
  saveSessionRecovery('agent-skill-operations', 'pending', [entry]);
  const result = createRef<HTMLDivElement>();
  const refresh = vi.fn().mockResolvedValue(undefined);
  get.mockRejectedValueOnce(new Error('offline')).mockResolvedValueOnce({
    ok: true, json: async () => ({ success: true, data: {
      ...entry, status: 'DELETED', operationId: '17', versionNo: '4', occurredAt: '2026-12-24T09:12:00Z'
    } })
  });
  renderWithDesign(<>
    <SkillPendingOperations refresh={refresh} result={result} />
    <div ref={result} tabIndex={-1}>Skill 列表</div>
  </>);
  const retry = screen.getByRole('button', { name: '查询操作结果' });
  retry.focus();
  fireEvent.click(retry);
  await waitFor(() => expect(retry).toHaveFocus());
  expect(refresh).not.toHaveBeenCalled();
  fireEvent.click(retry);
  await waitFor(() => expect(result.current).toHaveFocus());
  expect(refresh).toHaveBeenCalledWith({ deletedKey: '12' });
  expect(get).toHaveBeenCalledTimes(2);
  for (const [url, options] of get.mock.calls) {
    expect(url).toContain('/agent-skills/operations/pending-action');
    expect(options.method ?? 'GET').toBe('GET');
  }
});
