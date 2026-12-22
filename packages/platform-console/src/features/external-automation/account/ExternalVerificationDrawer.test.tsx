import { act, fireEvent, screen, waitFor } from '@testing-library/react';
import { beforeEach, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../../test-support/renderWithDesign';
import { ApiError } from '../../../shared/api/httpClient';
import { ExternalVerificationDrawer } from './ExternalVerificationDrawer';

const api = vi.hoisted(() => ({ getAsyncJob: vi.fn(), getExternalAuthChallenge: vi.fn(), answerExternalAuthChallenge: vi.fn() }));
vi.mock('../../../shared/api/asyncJobApi', () => ({ getAsyncJob: api.getAsyncJob }));
vi.mock('../../../shared/api/externalAutomationApi', () => ({ getExternalAuthChallenge: api.getExternalAuthChallenge, answerExternalAuthChallenge: api.answerExternalAuthChallenge }));
const challenge = { challengeId: '9007199254740995', externalSiteAccountId: '201', jobId: '9007199254740993', type: 'SMS', status: 'PENDING', expiresAt: '2099-01-01T00:00:00Z', attemptCount: 0 };
const job = { jobId: challenge.jobId, jobType: 'external-account-verify', payload: { externalSiteAccountId: '201' }, status: 'WAITING_INPUT', resultPayload: { outcome: 'MFA_REQUIRED', challengeId: challenge.challengeId } };
const props = { jobId: challenge.jobId, accountId: '201', accountAlias: 'Test account', canAnswer: true, onClose: vi.fn(), onUpdated: vi.fn() };
beforeEach(() => { vi.clearAllMocks(); api.getAsyncJob.mockResolvedValue(job); api.getExternalAuthChallenge.mockResolvedValue(challenge); api.answerExternalAuthChallenge.mockResolvedValue({ ...challenge, status: 'ANSWERED' }); });

it('resolves the durable task challenge and submits one explicit answer while blocking close', async () => {
  let resolve!: (value: unknown) => void;
  api.answerExternalAuthChallenge.mockImplementation(() => new Promise(done => { resolve = done; }));
  renderWithDesign(<ExternalVerificationDrawer {...props} />);
  fireEvent.change(await screen.findByLabelText('验证码'), { target: { value: '123456' } });
  const submit = screen.getByRole('button', { name: '确认并提交验证码' });
  fireEvent.click(submit);
  fireEvent.click(submit);
  expect(screen.getByRole('button', { name: /关\s*闭/ })).toBeDisabled();
  expect(api.answerExternalAuthChallenge).toHaveBeenCalledTimes(1);
  expect(api.answerExternalAuthChallenge).toHaveBeenCalledWith(challenge.challengeId, '123456');
  await act(async () => resolve({ ...challenge, status: 'ANSWERED' }));
  await waitFor(() => expect(screen.queryByLabelText('验证码')).toBeNull());
  expect(props.onUpdated).toHaveBeenCalledOnce();
});
it('does not replay an uncertain answer and clears the sensitive code', async () => {
  api.answerExternalAuthChallenge.mockRejectedValue(new TypeError('lost response'));
  renderWithDesign(<ExternalVerificationDrawer {...props} />);
  fireEvent.change(await screen.findByLabelText('验证码'), { target: { value: '123456' } });
  fireEvent.click(screen.getByRole('button', { name: '确认并提交验证码' }));
  await screen.findByText('验证码提交结果尚未确认，请刷新状态。原验证码不会自动重发。');
  expect(screen.queryByLabelText('验证码')).toBeNull();
  api.getExternalAuthChallenge.mockResolvedValue({ ...challenge, status: 'ANSWERED' });
  fireEvent.click(screen.getByRole('button', { name: '刷新验证状态' }));
  await waitFor(() => expect(screen.queryByText(/提交结果尚未确认/)).toBeNull());
  expect(api.answerExternalAuthChallenge).toHaveBeenCalledOnce();
});
it.each([{ canAnswer: false, expiresAt: challenge.expiresAt }, { canAnswer: true, expiresAt: '2020-01-01T00:00:00Z' }])('blocks missing permission or expired challenge (%j)', async restriction => {
  api.getExternalAuthChallenge.mockResolvedValue({ ...challenge, expiresAt: restriction.expiresAt });
  renderWithDesign(<ExternalVerificationDrawer {...props} canAnswer={restriction.canAnswer} />);
  expect(await screen.findByLabelText('验证码')).toBeDisabled();
  expect(screen.getByRole('button', { name: '确认并提交验证码' })).toBeDisabled();
  expect(api.answerExternalAuthChallenge).not.toHaveBeenCalled();
});
it('rejects a challenge referring to another account', async () => {
  api.getExternalAuthChallenge.mockResolvedValue({ ...challenge, externalSiteAccountId: '999' });
  renderWithDesign(<ExternalVerificationDrawer {...props} />);
  await screen.findByText('验证码请求与当前任务不一致');
  expect(screen.queryByLabelText('验证码')).toBeNull();
});
it('keeps input after a definitive validation rejection', async () => {
  api.answerExternalAuthChallenge.mockRejectedValue(new ApiError('validation', 'Invalid code', 422, 'INVALID_CODE'));
  renderWithDesign(<ExternalVerificationDrawer {...props} />);
  fireEvent.change(await screen.findByLabelText('验证码'), { target: { value: '123456' } });
  fireEvent.click(screen.getByRole('button', { name: '确认并提交验证码' }));
  await screen.findByText('Invalid code');
  expect(screen.getByLabelText('验证码')).toHaveValue('123456');
});
it('does not fetch a challenge after the drawer was closed', async () => {
  let resolve!: (value: unknown) => void;
  api.getAsyncJob.mockImplementation(() => new Promise(done => { resolve = done; }));
  const view = renderWithDesign(<ExternalVerificationDrawer {...props} />);
  view.unmount();
  await act(async () => resolve(job));
  expect(api.getExternalAuthChallenge).not.toHaveBeenCalled();
});
it('refreshes account facts when the verification task reaches its terminal result', async () => {
  api.getAsyncJob.mockResolvedValue({ ...job, status: 'SUCCEEDED', resultPayload: { outcome: 'VERIFIED' } });
  renderWithDesign(<ExternalVerificationDrawer {...props} />);
  await screen.findByText('账号验证已通过');
  expect(props.onUpdated).toHaveBeenCalledOnce();
  expect(api.getExternalAuthChallenge).not.toHaveBeenCalled();
});
