import { releaseTestUser } from '../../test-support/releaseDataScopes';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { MetadataReleaseDetailPage } from './MetadataReleaseDetailPage';

const api = vi.hoisted(() => ({ getInstallation: vi.fn(), getActivationContext: vi.fn(), installRelease: vi.fn() }));
vi.mock('../../shared/api/metadataReleaseApi', () => api);
vi.mock('../../features/auth/AuthProvider', () => ({
  useAuth: () => ({ me: releaseTestUser(), sessionVersion: 'session', rolesSet: new Set<string>() })
}));
vi.mock('../../features/permissions/usePermission', () => ({ usePermission: () => true }));
vi.mock('../../features/metadata-release/InstallationTaskNotice', () => ({ InstallationTaskNotice: () => null, useInstallationTask: () => ({ failed: false, job: undefined, error: undefined }) }));
vi.mock('../../features/metadata-release/EnvironmentBindingEditor', () => ({ EnvironmentBindingEditor: () => <div>环境绑定</div> }));
vi.mock('../../features/metadata-release/MetadataApplicationPanel', () => ({ MetadataApplicationPanel: () => null }));
vi.mock('../../features/metadata-release/ExchangeInstallationReviewPanel', () => ({
  ExchangeInstallationReviewPanel: ({ installationId, onContinueInstallation }: { installationId: string; onContinueInstallation: () => Promise<void> }) =>
    <div>真实候选审核 {installationId}<button onClick={() => void onContinueInstallation()}>重新校验并继续安装</button></div>
}));

beforeEach(() => {
  vi.resetAllMocks();
  api.getInstallation.mockResolvedValue({ installationId: '701', bundleId: '601', state: 'APPROVAL_REQUIRED', planRevision: '3', contentDigest: 'a'.repeat(64) });
  api.getActivationContext.mockResolvedValue({ roots: [{ resourceType: 'EXCHANGE_QUERY_VERSION', resourceCode: 'query', version: '1' }], environmentRequirements: [], routes: [] });
  api.installRelease.mockResolvedValue({ jobId: '801' });
});
describe('installation approval preparation entry', () => {
  it('shows pending native approval and resumes via the normal installation service with a fresh attempt key', async () => {
    render(<MemoryRouter initialEntries={['/701']}><Routes><Route path="/:installationId" element={<MetadataReleaseDetailPage />} /></Routes></MemoryRouter>);
    expect(await screen.findByText('真实候选审核 701')).toBeInTheDocument();
    expect(screen.getByText('等待独立审核')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '重新校验并继续安装' }));
    await waitFor(() => expect(api.installRelease).toHaveBeenCalledWith('701', '3', expect.stringMatching(/^metadata-install-review:701:3:/)));
  });
});
