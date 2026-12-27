import { fireEvent, render, screen, within } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import type { ApplicationPreviewView } from '../../shared/api/metadataApplicationApi';
import { MetadataApplicationPreviewDrawer } from './MetadataApplicationPreviewDrawer';

const digest = 'a'.repeat(64);
const key = { resourceType: 'BI_DASHBOARD_VERSION', resourceCode: 'operations', owner: { scope: 'APP', appId: '2', tenantId: null } };
const head = { kind: 'EXISTING', key, resourceId: '100', rowRevision: { kind: 'COUNTER', value: '1' }, stateJson: '{"enabled":true,"isDefault":false}', stateDigest: digest };
const applyImpact = { status: 'KNOWN', effects: [
  { field: 'ENABLED', before: { kind: 'BOOLEAN', value: false }, proposed: { kind: 'BOOLEAN', value: true } },
  { field: 'DEFAULT_NAVIGATION', before: { kind: 'BOOLEAN', value: true }, proposed: { kind: 'BOOLEAN', value: false } }
] };
const item = { ...key, installedVersionId: '101', action: 'REPLACE', expectedHead: head, semanticDigest: digest,
  dependenciesDigest: digest, findings: [], runtimeImpact: applyImpact };
const preview = { schemaVersion: 2, previewId: '800', installationId: '700', operation: 'APPLY', digest,
  expiresAt: '2099-10-08T00:00:00Z', items: [item], reverts: [], routeVersions: [] };
function open(value: unknown = preview) {
  render(<MetadataApplicationPreviewDrawer preview={value as ApplicationPreviewView} pending={false} uncertain={false}
    onClose={vi.fn()} onConfirm={vi.fn()} onRefresh={vi.fn()} />);
}

describe('actual runtime impact confirmation', () => {
  it('blocks unavailable preview confirmation after reason and replacement consent but preserves uncertain result lookup', () => {
    const unavailable = { ...preview, items: [{ ...item, runtimeImpact: { status: 'UNAVAILABLE', effects: [] } }] } as ApplicationPreviewView;
    const confirm = vi.fn();
    const props = { preview: unavailable, pending: false, onClose: vi.fn(), onConfirm: confirm, onRefresh: vi.fn() };
    const view = render(<MetadataApplicationPreviewDrawer {...props} uncertain={false} />);
    fireEvent.change(screen.getByLabelText('操作原因'), { target: { value: '已经填写原因' } });
    fireEvent.click(screen.getByRole('checkbox', { name: '确认替换 operations' }));
    expect(screen.getByText('运行时影响暂不可用，请检查原生资源。')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: '应用为本地稳定版本' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: '应用为本地稳定版本' }));
    expect(confirm).not.toHaveBeenCalled();
    view.rerender(<MetadataApplicationPreviewDrawer {...props} uncertain />);
    expect(screen.getByRole('button', { name: '查询结果并重试' })).toBeEnabled();
    fireEvent.click(screen.getByRole('button', { name: '查询结果并重试' }));
    expect(confirm).toHaveBeenCalledWith('已经填写原因', [key]);
  });

  it('allows known alias preservation despite an unavailable alias before value', () => {
    const known = { ...preview, items: [{ ...item, runtimeImpact: { status: 'KNOWN', effects: [
      { field: 'AGENT_ALIASES', before: { kind: 'UNAVAILABLE' }, proposed: { kind: 'UNCHANGED' } }
    ] } }] } as ApplicationPreviewView;
    const confirm = vi.fn();
    render(<MetadataApplicationPreviewDrawer preview={known} pending={false} uncertain={false}
      onClose={vi.fn()} onConfirm={confirm} onRefresh={vi.fn()} />);
    fireEvent.change(screen.getByLabelText('操作原因'), { target: { value: '保留别名' } });
    fireEvent.click(screen.getByRole('checkbox', { name: '确认替换 operations' }));
    expect(screen.getByRole('button', { name: '应用为本地稳定版本' })).toBeEnabled();
    fireEvent.click(screen.getByRole('button', { name: '应用为本地稳定版本' }));
    expect(confirm).toHaveBeenCalledWith('保留别名', [key]);
  });

  it('allows an explicit not applicable impact after the normal replacement confirmation', () => {
    const notApplicable = { ...preview, items: [{ ...item, runtimeImpact: { status: 'NOT_APPLICABLE', effects: [] } }] } as ApplicationPreviewView;
    const confirm = vi.fn();
    render(<MetadataApplicationPreviewDrawer preview={notApplicable} pending={false} uncertain={false}
      onClose={vi.fn()} onConfirm={confirm} onRefresh={vi.fn()} />);
    fireEvent.change(screen.getByLabelText('操作原因'), { target: { value: '没有适用的运行时设置' } });
    fireEvent.click(screen.getByRole('checkbox', { name: '确认替换 operations' }));
    expect(screen.getByRole('button', { name: '应用为本地稳定版本' })).toBeEnabled();
    fireEvent.click(screen.getByRole('button', { name: '应用为本地稳定版本' }));
    expect(confirm).toHaveBeenCalledWith('没有适用的运行时设置', [key]);
  });

  it('shows server enable and default navigation changes even when head JSON says the reverse', () => {
    open();
    const runtime = within(screen.getByRole('region', { name: 'operations 的运行时影响' }));
    expect(runtime.getByText('启用状态')).toBeInTheDocument();
    expect(runtime.getByText('停用 → 启用')).toBeInTheDocument();
    expect(runtime.getByText('默认导航')).toBeInTheDocument();
    expect(runtime.getByText('是 → 否')).toBeInTheDocument();
  });

  it('shows this revert direction without reusing the apply effect', () => {
    const applied = { plan: item, before: head, after: head, nativeVersion: { key, resourceId: '100', versionId: '101',
      source: { key: { resourceType: key.resourceType, resourceCode: key.resourceCode, metadataScope: 'APP', appCode: 'source' }, originDomain: 'source', version: '1', portableDigest: digest },
      revision: { kind: 'COUNTER', value: '1' }, contentDigest: digest, dependenciesDigest: digest } };
    open({ ...preview, operation: 'REVERT', revertsApplicationId: '900', items: [], reverts: [{ applied, expectedCurrent: head, restoreTarget: head,
      restoredDependencies: [], withdrawsCurrent: true, restorationDigest: digest, findings: [], runtimeImpact: { status: 'KNOWN', effects: [
        { field: 'ENABLED', before: { kind: 'BOOLEAN', value: true }, proposed: { kind: 'BOOLEAN', value: false } }
      ] } }] });
    const runtime = within(screen.getByRole('region', { name: 'operations 的运行时影响' }));
    expect(runtime.getByText('启用 → 停用')).toBeInTheDocument();
    expect(runtime.queryByText('停用 → 启用')).not.toBeInTheDocument();
    expect(runtime.queryByText('默认导航')).not.toBeInTheDocument();
  });

  it('shows exact cache mode and TTL facts including zero and a large decimal string', () => {
    open({ ...preview, items: [{ ...item, runtimeImpact: { status: 'KNOWN', effects: [
      { field: 'CACHE_MODE', before: { kind: 'TEXT', value: 'OFF' }, proposed: { kind: 'TEXT', value: 'LOCAL' } },
      { field: 'CACHE_LOCAL_TTL_MILLIS', before: { kind: 'MILLISECONDS', value: '0' }, proposed: { kind: 'MILLISECONDS', value: '9007199254740993' } },
      { field: 'CACHE_REDIS_TTL_MILLIS', before: { kind: 'ABSENT' }, proposed: { kind: 'MILLISECONDS', value: '60000' } },
      { field: 'CACHE_NEGATIVE_TTL_MILLIS', before: { kind: 'MILLISECONDS', value: '500' }, proposed: { kind: 'MILLISECONDS', value: '0' } }
    ] } }] });
    const runtime = within(screen.getByRole('region', { name: 'operations 的运行时影响' }));
    expect(runtime.getByText('不缓存 → 本地缓存')).toBeInTheDocument();
    expect(runtime.getByText('0 毫秒 → 9007199254740993 毫秒')).toBeInTheDocument();
    expect(runtime.getByText('未配置 → 60000 毫秒')).toBeInTheDocument();
    expect(runtime.getByText('500 毫秒 → 0 毫秒')).toBeInTheDocument();
  });

  it('states the native alias preservation fact without inventing current alias names', () => {
    open({ ...preview, items: [{ ...item, runtimeImpact: { status: 'KNOWN', effects: [
      { field: 'AGENT_ALIASES', before: { kind: 'UNAVAILABLE' }, proposed: { kind: 'UNCHANGED' } }
    ] } }] });
    const runtime = within(screen.getByRole('region', { name: 'operations 的运行时影响' }));
    expect(runtime.getByText('Agent 别名')).toBeInTheDocument();
    expect(runtime.getByText('暂不可用 → 保持现有设置')).toBeInTheDocument();
    expect(runtime.queryByText(/切换别名|启用|停用/)).not.toBeInTheDocument();
  });

  it('shows the actual current initialization template that will be replaced', () => {
    open({ ...preview, items: [{ ...item, runtimeImpact: { status: 'KNOWN', effects: [
      { field: 'ENABLED', before: { kind: 'BOOLEAN', value: false }, proposed: { kind: 'BOOLEAN', value: true } },
      { field: 'ACTIVE_INITIALIZATION_TEMPLATE', before: { kind: 'TEXT', value: 'existing-access' }, proposed: { kind: 'TEXT', value: 'new-access' } }
    ] } }] });
    const runtime = within(screen.getByRole('region', { name: 'operations 的运行时影响' }));
    expect(runtime.getByText('激活的初始化模板')).toBeInTheDocument();
    expect(runtime.getByText('existing-access → new-access')).toBeInTheDocument();
    expect(runtime.getByText('停用 → 启用')).toBeInTheDocument();
  });

  it.each([
    ['NOT_APPLICABLE', '该资源没有适用的运行时设置变化。'],
    ['UNAVAILABLE', '运行时影响暂不可用，请检查原生资源。']
  ])('keeps %s explicit instead of claiming a state change', (status, message) => {
    open({ ...preview, items: [{ ...item, runtimeImpact: { status, effects: [] } }] });
    const runtime = within(screen.getByRole('region', { name: 'operations 的运行时影响' }));
    expect(runtime.getByText(message)).toBeInTheDocument();
    expect(runtime.queryByText(/→/)).not.toBeInTheDocument();
  });

  it('keeps separate impacts for current and pinned versions of the same parent', () => {
    open({ ...preview, items: [item, { ...item, action: 'PUBLISH_PINNED', installedVersionId: '102', runtimeImpact: { status: 'KNOWN', effects: [
      { field: 'ENABLED', before: { kind: 'BOOLEAN', value: false }, proposed: { kind: 'BOOLEAN', value: false } }
    ] } }] });
    const current = screen.getByRole('region', { name: 'operations 的运行时影响' });
    const pinned = screen.getByRole('region', { name: 'operations（依赖版本 102） 的运行时影响' });
    expect(within(current).getByText('停用 → 启用')).toBeInTheDocument();
    expect(within(pinned).getByText('停用 → 停用')).toBeInTheDocument();
  });
});
