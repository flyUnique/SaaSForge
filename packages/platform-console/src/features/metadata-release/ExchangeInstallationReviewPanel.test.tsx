import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as api from '../../shared/api/exchangeInstallationReviewApi';
import { ExchangeInstallationReviewPanel } from './ExchangeInstallationReviewPanel';

vi.mock('../../shared/api/exchangeInstallationReviewApi');
const id = '2104453725610373123';
const versionId = '2104453725610373133';
const digest = 'a'.repeat(64);
const candidate: api.ExchangeInstallationCandidate = { versionId, resourceId: '2104453725610373132', resourceType: 'EXCHANGE_QUERY_VERSION', resourceCode: '目标查询',
  owner: { scope: 'TENANT', appId: '11', tenantId: '9' }, subjectDigest: digest, contentDigest: digest, bindingDigest: digest,
  inputJson: '{"sql":"select id from sample","binding":{"startingId":9007199254740993}}', createdBy: '701', lastEditedBy: '702', createdAt: '2026-10-07T04:00:00Z',
  review: { state: 'NOT_SUBMITTED' }, validationState: 'VALID', validationExpiresAt: '2099-10-07T04:10:00Z',
  canSubmit: true, canReview: false, canOverride: false };
const pending: api.ExchangeInstallationCandidate = { ...candidate, review: { state: 'PENDING', submittedBy: '703', submittedAt: '2026-10-07T04:01:00Z' },
  canSubmit: false, canReview: true };
const page = (item: api.ExchangeInstallationCandidate, installationId = id) => ({ installationId, items: [item], total: '1', pageNo: 1, pageSize: 10 });
beforeEach(() => {
  vi.resetAllMocks();
  vi.mocked(api.listExchangeInstallationCandidates).mockResolvedValue(page(candidate));
  vi.mocked(api.submitExchangeInstallationCandidate).mockResolvedValue(pending);
  vi.mocked(api.decideExchangeInstallationCandidate).mockResolvedValue({ ...pending, review: { ...pending.review, state: 'APPROVED', reviewedBy: '704' }, canReview: false });
});

describe('Exchange installation review panel', () => {
  it('provides a named review exit and blocks keyboard dismissal while exact submission is pending', async () => {
    let finish!: (value: api.ExchangeInstallationCandidate) => void;
    vi.mocked(api.submitExchangeInstallationCandidate).mockReturnValueOnce(new Promise(resolve => { finish = resolve; }));
    render(<ExchangeInstallationReviewPanel installationId={id} contextKey="app11" />);
    fireEvent.click(await screen.findByRole('button', { name: '查看并审核' }));
    let drawer = screen.getByRole('dialog', { name: '审核 目标查询' });
    fireEvent.click(within(drawer).getAllByRole('button', { name: /关\s*闭/ }).at(-1)!);
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '审核 目标查询' })).not.toBeInTheDocument());
    fireEvent.click(screen.getByRole('button', { name: '查看并审核' }));
    drawer = screen.getByRole('dialog', { name: '审核 目标查询' });
    fireEvent.click(within(drawer).getByRole('button', { name: '提交独立审核' }));
    await waitFor(() => expect(api.submitExchangeInstallationCandidate).toHaveBeenCalledOnce());
    expect(within(drawer).getByRole('button', { name: /关\s*闭/ })).toBeDisabled();
    fireEvent.keyDown(drawer, { key: 'Escape', keyCode: 27, which: 27 });
    expect(drawer).toBeInTheDocument();
    await act(async () => finish(pending));
    fireEvent.keyDown(drawer, { key: 'Escape', keyCode: 27, which: 27 });
    await waitFor(() => expect(screen.queryByRole('dialog', { name: '审核 目标查询' })).not.toBeInTheDocument());
  });
  it('shows actual native candidate and immutable input before exact submission', async () => {
    render(<ExchangeInstallationReviewPanel installationId={id} contextKey="app11" />);
    await screen.findByText('目标查询');
    fireEvent.click(screen.getByRole('button', { name: '查看并审核' }));
    expect(await screen.findByText(candidate.inputJson)).toBeInTheDocument();
    expect(screen.getByText(versionId)).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: '提交独立审核' }));
    await waitFor(() => expect(api.submitExchangeInstallationCandidate).toHaveBeenCalledWith(id, versionId, digest));
    expect((await screen.findAllByText('待审核')).length).toBeGreaterThan(0);
  });

  it('records independent approval and preserves reason after server failure', async () => {
    vi.mocked(api.listExchangeInstallationCandidates).mockResolvedValue(page(pending));
    vi.mocked(api.decideExchangeInstallationCandidate).mockRejectedValueOnce(new Error('目标校验已过期'));
    render(<ExchangeInstallationReviewPanel installationId={id} contextKey="app11" />);
    await screen.findByText('目标查询');
    fireEvent.click(screen.getByRole('button', { name: '查看并审核' }));
    fireEvent.change(await screen.findByRole('textbox', { name: '审核意见' }), { target: { value: '已核对目标 SQL 与绑定' } });
    fireEvent.click(screen.getByRole('button', { name: '审核通过' }));
    await screen.findByText('目标校验已过期');
    expect(screen.getByRole('textbox', { name: '审核意见' })).toHaveValue('已核对目标 SQL 与绑定');
    expect(api.decideExchangeInstallationCandidate).toHaveBeenCalledWith(id, versionId, {
      subjectDigest: digest, outcome: 'APPROVED', superAdministratorOverride: false, reason: '已核对目标 SQL 与绑定'
    });
  });

  it('requires explicit privileged exception and reason for a participating reviewer', async () => {
    vi.mocked(api.listExchangeInstallationCandidates).mockResolvedValue(page({ ...pending, canReview: false, canOverride: true }));
    render(<ExchangeInstallationReviewPanel installationId={id} contextKey="app11" />);
    await screen.findByText('目标查询');
    fireEvent.click(screen.getByRole('button', { name: '查看并审核' }));
    const approve = await screen.findByRole('button', { name: '审核通过' });
    expect(approve).toBeDisabled();
    fireEvent.click(screen.getByRole('checkbox', { name: '使用超级管理员审核例外' }));
    expect(approve).toBeDisabled();
    fireEvent.change(screen.getByRole('textbox', { name: '审核意见' }), { target: { value: '已独立核实绑定与风险，记录受控例外' } });
    fireEvent.click(approve);
    await waitFor(() => expect(api.decideExchangeInstallationCandidate).toHaveBeenCalledWith(id, versionId, expect.objectContaining({ superAdministratorOverride: true })));
  });

  it('prevents approval with expired proof while retaining rejection for an independent reviewer', async () => {
    vi.mocked(api.listExchangeInstallationCandidates).mockResolvedValue(page({ ...pending, validationState: 'EXPIRED' }));
    render(<ExchangeInstallationReviewPanel installationId={id} contextKey="app11" />);
    await screen.findByText('目标查询');
    fireEvent.click(screen.getByRole('button', { name: '查看并审核' }));
    expect(await screen.findByRole('button', { name: '审核通过' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '驳回候选' })).toBeEnabled();
  });

  it('discards late candidates when the trusted App context changes', async () => {
    let resolve!: (value: ReturnType<typeof page>) => void;
    vi.mocked(api.listExchangeInstallationCandidates).mockReturnValueOnce(new Promise((done) => { resolve = done; }))
      .mockResolvedValueOnce({ installationId: id, items: [], total: '0', pageNo: 1, pageSize: 10 });
    const view = render(<ExchangeInstallationReviewPanel installationId={id} contextKey="app11" />);
    view.rerender(<ExchangeInstallationReviewPanel installationId={id} contextKey="app22" />);
    await act(async () => { resolve(page(candidate)); });
    await waitFor(() => expect(api.listExchangeInstallationCandidates).toHaveBeenCalledTimes(2));
    expect(screen.queryByText('目标查询')).not.toBeInTheDocument();
  });

  it('does not offer a native write when the fresh server permission is read-only', async () => {
    vi.mocked(api.listExchangeInstallationCandidates).mockResolvedValue(page({ ...pending, canReview: false, canOverride: false }));
    render(<ExchangeInstallationReviewPanel installationId={id} contextKey="readonly" />);
    await screen.findByText('目标查询');
    fireEvent.click(screen.getByRole('button', { name: '查看并审核' }));
    expect(await screen.findByRole('button', { name: '审核通过' })).toBeDisabled();
    expect(screen.getByRole('button', { name: '驳回候选' })).toBeDisabled();
    expect(screen.queryByRole('checkbox', { name: '使用超级管理员审核例外' })).not.toBeInTheDocument();
    expect(api.decideExchangeInstallationCandidate).not.toHaveBeenCalled();
  });
});
