import { cleanup, screen, waitFor } from '@testing-library/react';
import { act } from 'react-dom/test-utils';
import userEvent from '@testing-library/user-event';
import { afterEach, expect, it, vi } from 'vitest';
import { renderWithDesign as render } from '../../test-support/renderWithDesign';
import { clearAuthSession, setAuthSession } from '../../shared/api/authSessionStorage';
import { ReleaseTypeCatalog } from './ReleaseTypeCatalog';

const api = vi.hoisted(() => ({ listReleaseResourceTypes: vi.fn() }));
vi.mock('../../shared/api/metadataReleaseApi', () => api);
const descriptor = {
  resourceType: 'WORKFLOW_TEMPLATE', localResourceType: 'WORKFLOW_TEMPLATE', scopes: ['APP'],
  portableSchemaVersion: 2, contractVersion: 'workflow-v2', preparationMode: 'NATIVE_CANDIDATE', rollbackMode: 'NATIVE_GUARDED'
};
afterEach(() => { cleanup(); clearAuthSession(); vi.resetAllMocks(); });

it('shows actual registered types and native preparation and rollback limits', async () => {
  api.listReleaseResourceTypes.mockResolvedValue([descriptor, {
    ...descriptor, resourceType: 'CUSTOM_TEMPLATE', preparationMode: 'PORTABLE_MATERIAL', rollbackMode: 'NOT_SUPPORTED'
  }]);
  render(<ReleaseTypeCatalog appId="21" />);
  await userEvent.click(await screen.findByText('查看能力与撤销限制'));
  expect(await screen.findByText('工作流模板')).toBeInTheDocument();
  expect(screen.getByText('CUSTOM_TEMPLATE')).toBeInTheDocument();
  expect(screen.getByText('原生候选版本')).toBeInTheDocument();
  expect(screen.getByText('不支持撤销')).toBeInTheDocument();
});

it('keeps an empty catalog explicit', async () => {
  api.listReleaseResourceTypes.mockResolvedValue([]);
  render(<ReleaseTypeCatalog appId="21" />);
  expect(await screen.findByText('当前环境尚未启用发布能力')).toBeInTheDocument();
});

it('reports failure and retries without keeping failed data', async () => {
  api.listReleaseResourceTypes.mockRejectedValueOnce(new Error('目录读取失败')).mockResolvedValueOnce([descriptor]);
  render(<ReleaseTypeCatalog appId="21" />);
  expect(await screen.findByText('目录读取失败')).toBeInTheDocument();
  await userEvent.click(screen.getByRole('button', { name: /重\s*试/ }));
  await userEvent.click(await screen.findByText('查看能力与撤销限制'));
  expect(await screen.findByText('工作流模板')).toBeInTheDocument();
  expect(api.listReleaseResourceTypes).toHaveBeenCalledTimes(2);
});

it('ignores responses for a previous App and hides its catalog immediately', async () => {
  let complete!: (value: unknown) => void;
  api.listReleaseResourceTypes.mockImplementationOnce(() => new Promise((resolve) => { complete = resolve; }))
    .mockResolvedValueOnce([{ ...descriptor, resourceType: 'APP_B_ONLY' }]);
  const view = render(<ReleaseTypeCatalog appId="21" />);
  view.rerender(<ReleaseTypeCatalog appId="22" />);
  await userEvent.click(await screen.findByText('查看能力与撤销限制'));
  expect(await screen.findByText('APP_B_ONLY')).toBeInTheDocument();
  await act(async () => complete([descriptor]));
  expect(screen.queryByText('工作流模板')).not.toBeInTheDocument();
});

it('ignores a response from a replaced authentication session', async () => {
  setAuthSession({ accessToken: 'catalog-session-a', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' });
  let complete!: (value: unknown) => void;
  api.listReleaseResourceTypes.mockImplementationOnce(() => new Promise((resolve) => { complete = resolve; }))
    .mockResolvedValueOnce([{ ...descriptor, resourceType: 'SESSION_B_ONLY' }]);
  render(<ReleaseTypeCatalog appId="21" />);
  await act(async () => { setAuthSession({ accessToken: 'catalog-session-b', accessTokenExpiresAt: '2099-01-01T00:00:00Z', refreshToken: 'fixture-refresh', refreshTokenExpiresAt: '2099-02-01T00:00:00Z', sessionId: '9001' }); });
  await waitFor(() => expect(api.listReleaseResourceTypes).toHaveBeenCalledTimes(2));
  await userEvent.click(await screen.findByText('查看能力与撤销限制'));
  expect(await screen.findByText('SESSION_B_ONLY')).toBeInTheDocument();
  await act(async () => complete([descriptor]));
  expect(screen.queryByText('工作流模板')).not.toBeInTheDocument();
});
