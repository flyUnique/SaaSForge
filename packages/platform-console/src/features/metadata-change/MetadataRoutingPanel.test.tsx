import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { MetadataRoutingPanel } from './MetadataRoutingPanel';
import { explainMetadataRoute, getMetadataRoute, observeMetadataRoute, saveMetadataRoute } from '../../shared/api/metadataRoutingApi';
import type { RouteState } from '../../entities/metadata-change/routingTypes';

vi.mock('../../shared/api/metadataRoutingApi', () => ({ getMetadataRoute: vi.fn(), saveMetadataRoute: vi.fn(),
  explainMetadataRoute: vi.fn(), changeMetadataRoute: vi.fn(), listMetadataRouteRevisions: vi.fn(),saveFullAudienceRoute:vi.fn(),observeMetadataRoute:vi.fn() }));
const identity = { scope: 'APP' as const, resourceType: 'CONFIG', resourceKey: 'one' };
const state: RouteState = { descriptor: { resourceType: 'CONFIG', label: '测试配置', fixedSupported: true,scopes:['APP'],
  dimensions: [{ key: 'tenantId', label: '租户', type: 'STRING', operators: ['EQ', 'IN'] }], bucketDimensions: ['tenantId'] }, policy: null };
const permissions = { write: true, activate: true, pause: true, rollback: true };
afterEach(() => { vi.clearAllMocks(); });

it('retries a failed initial route load in place', async () => {
  vi.mocked(getMetadataRoute).mockRejectedValueOnce(new Error('网络异常')).mockResolvedValueOnce(state);
  render(<MetadataRoutingPanel identity={identity} permissions={permissions} />);
  await screen.findByText('网络异常');
  fireEvent.click(screen.getByRole('button', { name: '重试加载发布规则' }));
  fireEvent.click(await screen.findByRole('button', { name: /配置灰度规则/ }));
  expect(await screen.findByLabelText('稳定版本')).toBeInTheDocument();
});

it('requires a saved validated policy before activation and reports a saved draft distinctly', async () => {
  vi.mocked(getMetadataRoute).mockResolvedValue(state);
  vi.mocked(saveMetadataRoute).mockImplementation(async (_, __, policy) => ({ ...state, policy: {
    id: '22', identity: { scope:'APP',tenantId:null,appId: '1', resourceType: 'CONFIG', resourceKey: 'one' }, environmentCode: 'local',
    currentRevision: '1', versionNo: '1',activeRevision:null, paused: false, active: null,
    current: { revision: '1', action: 'SAVE', policy, changedBy: '1', changedAt: '2026-09-27', reason: '试点',executionReference:null }
  } }));
  render(<MetadataRoutingPanel identity={identity} permissions={permissions} />);
  const configure = await screen.findByRole('button', { name: /配置灰度规则/ });
  expect(configure).toHaveAttribute('aria-expanded', 'false');
  fireEvent.click(configure);
  fireEvent.change(await screen.findByLabelText('稳定版本'), { target: { value: '9007199254740993' } });
  expect(screen.getByRole('button', { name: '激活已保存规则' })).toBeDisabled();
  fireEvent.click(configure);
  fireEvent.click(configure);
  expect(screen.getByLabelText('稳定版本')).toHaveValue('9007199254740993');
  fireEvent.change(screen.getByLabelText('变更说明'), { target: { value: '试点' } });
  fireEvent.click(screen.getByRole('button', { name: '保存草稿' }));
  expect(await screen.findByText('已保存修订 1')).toBeInTheDocument();
  expect(screen.getByText('尚未激活')).toBeInTheDocument();
  expect(screen.getByRole('button', { name: '激活已保存规则' })).toBeEnabled();
});

it('explains the current trusted context using an exact version without editable tenant inputs', async () => {
  vi.mocked(getMetadataRoute).mockResolvedValue(state);
  vi.mocked(explainMetadataRoute).mockResolvedValue({ identity: { scope:'APP',tenantId:null,appId: '1', resourceType: 'CONFIG', resourceKey: 'one' },
    version: { reference: {origin:'NATIVE',version:'9007199254740993',preparation:null}, contentRevision: '9', digest: 'd'.repeat(64), dependencies: [],admissionRevisions:{},expectedResourceStates:{} }, mode: 'FIXED', reason: 'FIXED',policyRevision:null,ruleKey:null,bucket:null });
  render(<MetadataRoutingPanel identity={identity} permissions={permissions} />);
  fireEvent.click(await screen.findByLabelText('指定版本'));
  fireEvent.change(screen.getByLabelText('指定版本引用'), { target: { value: '9007199254740993' } });
  fireEvent.click(screen.getByRole('button', { name: '解释当前上下文' }));
  expect(await screen.findByText('实际命中版本')).toBeInTheDocument();
  expect(screen.getByText('9007199254740993')).toBeInTheDocument();
  expect(screen.queryByLabelText('租户 ID')).not.toBeInTheDocument();
});

it('discards obsolete resource loads and keeps denied resources unavailable', async () => {
  let finish!: (state: RouteState) => void;
  vi.mocked(getMetadataRoute).mockReturnValueOnce(new Promise(resolve => { finish = resolve; }))
    .mockRejectedValueOnce(new Error('资源未启用发布路由'));
  const view = render(<MetadataRoutingPanel identity={identity} permissions={permissions} />);
  view.rerender(<MetadataRoutingPanel identity={{ ...identity, resourceKey: 'two' }} permissions={permissions} />);
  expect(await screen.findByText('资源未启用发布路由')).toBeInTheDocument();
  await act(async () => finish(state));
  await waitFor(() => expect(screen.queryByLabelText('稳定版本')).not.toBeInTheDocument());
});

it('ignores an old observation after switching resources, even if the old policy was paused', async () => {
  const active = {
    revision: '2', action: 'ACTIVATE' as const, changedBy: '1', changedAt: '2026-09-27', reason: '试点', executionReference: null,
    policy: { stableVersion: null, bucketDimension: 'tenantId', salt: 'test', excluded: null, rules: [],
      health: { windowSeconds: 300, minimumSamples: '10', maximumFailureBasisPoints: 100, automaticRollback: false } }
  };
  vi.mocked(getMetadataRoute).mockResolvedValueOnce({ ...state, policy: {
    id: '22', identity: { ...identity, tenantId: null, appId: '1' }, environmentCode: 'local',
    currentRevision: '2', versionNo: '2', activeRevision: '2', paused: false, current: active, active
  } }).mockResolvedValueOnce(state);
  let finish!: () => void;
  vi.mocked(observeMetadataRoute).mockReturnValueOnce(new Promise(resolve => {
    finish = () => resolve({ outcome: 'PAUSED', windowComplete: true, sampleCount: '48', failureCount: '1' });
  }));
  const changed = vi.fn();
  const view = render(<MetadataRoutingPanel identity={identity} permissions={permissions} onChanged={changed} />);
  fireEvent.click(await screen.findByRole('button', { name: /配置灰度规则/ }));
  fireEvent.click(await screen.findByRole('button', { name: '查看当前观测' }));
  expect(observeMetadataRoute).toHaveBeenCalledWith(identity, '2');
  view.rerender(<MetadataRoutingPanel identity={{ ...identity, resourceKey: 'two' }} permissions={permissions} onChanged={changed} />);
  await screen.findByText('尚未配置');
  await act(async () => finish());
  expect(changed).not.toHaveBeenCalled();
  expect(getMetadataRoute).toHaveBeenCalledTimes(2);
  expect(screen.queryByText(/样本 48/)).not.toBeInTheDocument();
});

it('does not offer native application revisions for activation or lock a new policy to the previous bucket', async () => {
  vi.mocked(getMetadataRoute).mockResolvedValueOnce({ ...state, policy: {
    id: '22', identity: { ...identity, tenantId: null, appId: '1' }, environmentCode: 'local',
    currentRevision: '4', versionNo: '4', activeRevision: null, paused: false, active: null,
    current: { revision: '4', action: 'NATIVE_CURRENT', policy: null, changedBy: '1', changedAt: '2026-09-27',
      reason: 'Native application', executionReference: 'metadata-application:1024' }
  } });
  render(<MetadataRoutingPanel identity={identity} permissions={permissions} />);
  fireEvent.click(await screen.findByRole('button', { name: /配置灰度规则/ }));
  expect(await screen.findByText('使用本地发布版本 · 修订 4')).toBeVisible();
  expect(screen.queryByText('已保存修订 4')).not.toBeInTheDocument();
  expect(screen.getByRole('button', { name: '激活已保存规则' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '暂停灰度' })).toBeDisabled();
  expect(screen.getByRole('button', { name: '策略修订' })).toBeEnabled();
  expect(screen.getByLabelText('分桶标识')).toBeEnabled();
  expect(screen.getByRole('combobox', { name: '分桶维度' })).toBeEnabled();
});
