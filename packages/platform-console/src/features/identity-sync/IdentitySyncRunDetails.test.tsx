import { fireEvent, render, screen } from '@testing-library/react';
import { expect, it, vi } from 'vitest';
import * as api from '../../shared/api/identitySyncApi';
import { IdentitySyncRunDetails } from './IdentitySyncRunDetails';
vi.mock('../../shared/api/identitySyncApi', () => ({ getDirectorySyncRun: vi.fn(), pageDirectorySyncItems: vi.fn() }));
it('distinguishes completed with issues and returns without resetting the parent list', async () => {
  vi.mocked(api.getDirectorySyncRun).mockResolvedValue({ runId: '91', sourceCode: 'company', jobId: '92', status: 'COMPLETED_WITH_ISSUES', attempt: 1, scanComplete: true, sourceTotal: '1', processedCount: '1', createdCount: '0', updatedCount: '0', unchangedCount: '0', departedCount: '0', conflictCount: '1', failedCount: '0', errorCode: null, requestedAt: '2026-10-14', completedAt: '2026-10-14' });
  vi.mocked(api.pageDirectorySyncItems).mockResolvedValue({ items: [{ itemId: '93', runId: '91', attempt: 1, pageNo: 1, itemPosition: 1, externalUuid: '-673201005', externalIdentityId: '94', userId: null, outcome: 'CONFLICT', errorCode: 'IAM_IDENTITY_CONFLICT', occurredAt: '2026-10-14' }], pageNo: 1, pageSize: 20, total: 1, totalPages: 1, hasNext: false });
  const onBack = vi.fn(); render(<IdentitySyncRunDetails runId="91" onBack={onBack} />);
  expect(await screen.findByText('同步详情 · 完成，存在待处理项')).toBeInTheDocument();
  expect(screen.getByText('-673201005')).toBeInTheDocument();
  fireEvent.click(screen.getByRole('button', { name: '返回同步列表' })); expect(onBack).toHaveBeenCalledOnce();
});
