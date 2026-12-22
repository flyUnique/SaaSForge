import { App } from 'antd';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { NotificationHttpDeliveryDetail } from './NotificationHttpDeliveryDetail';
import * as api from '../../shared/api/notificationHttpApi';
vi.mock('../../shared/api/notificationHttpApi', () => ({ getNotificationHttpDetail:vi.fn(), reconcileNotificationHttp:vi.fn() }));
const detail = { binding:{id:'60',deliveryId:'30',activeJobId:'99',accountId:'40',profileId:'50',generation:1,versionNo:'1',
  generationDeadline:'2026-11-07T01:05:00Z',generationAcceptedAt:'2026-11-07T01:00:00Z',secret:false,origin:'https://example.com:443',finalPath:'/notify',
  bodyDigest:'a'.repeat(64),targetDigest:'b'.repeat(64),idempotencyKey:'notification:30'},
  attempts:[{id:'70',jobId:'99',generation:1,physicalAttempt:1,phase:'UNKNOWN' as const,statusCode:undefined,resultDigest:undefined,returnedAt:undefined,preparedAt:'2026-11-07T01:00:00Z',callToken:'call-1'}],actions:[],safeResumeAvailable:false };
describe('HTTP delivery facts', () => {
  it('keeps UNKNOWN separate from Job failure and offers no ordinary replay', async () => {
    vi.mocked(api.getNotificationHttpDetail).mockResolvedValue(detail);
    render(<App><NotificationHttpDeliveryDetail deliveryId="30" status="UNKNOWN" canReconcile={false} onChanged={() => {}} /></App>);
    expect(await screen.findByText('自动重试已停止，远端效果待核对')).toBeInTheDocument();
    expect(screen.getByRole('link',{name:'异步任务 99'})).toHaveAttribute('href','/platform/async-jobs?jobId=99');
    expect(screen.queryByRole('button',{name:/重发|恢复发送|记录核对/})).not.toBeInTheDocument();
  });
  it('submits an owner reconciliation with the displayed version and an idempotent action key', async () => {
    vi.mocked(api.getNotificationHttpDetail).mockResolvedValue(detail);
    vi.mocked(api.reconcileNotificationHttp).mockResolvedValue(detail);
    const changed=vi.fn();
    render(<App><NotificationHttpDeliveryDetail deliveryId="30" status="UNKNOWN" canReconcile onChanged={changed} /></App>);
    const record = await screen.findByRole('button',{name:/记录核对/});
    expect(record).toHaveAttribute('aria-expanded', 'false');
    fireEvent.click(record);
    fireEvent.change(await screen.findByLabelText('核对依据'),{target:{value:'ticket:notification:30:call-1'}});
    fireEvent.click(record);
    fireEvent.click(record);
    expect(screen.getByLabelText('核对依据')).toHaveValue('ticket:notification:30:call-1');
    fireEvent.click(screen.getByRole('button',{name:'提交核对'}));
    await waitFor(() => expect(api.reconcileNotificationHttp).toHaveBeenCalledWith('30',expect.objectContaining({expectedVersion:'1',decision:'CONFIRM_ACCEPTED',evidenceReference:'ticket:notification:30:call-1',actionKey:expect.any(String)})));
    expect(changed).toHaveBeenCalledTimes(1);
  });
});
