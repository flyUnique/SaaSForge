import { MemoryRouter, Outlet, Route, Routes, useLocation, useBlocker, useNavigate, createMemoryRouter, RouterProvider } from 'react-router-dom';
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import type { ComponentType } from 'react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const permissionState = vi.hoisted(() => ({
  permissions: new Set<string>()
}));

vi.mock('../../features/permissions/usePermission', () => ({
  usePermission: (permissions?: string[]) =>
    Boolean(permissions?.some((permission) => permissionState.permissions.has(permission)))
}));

vi.mock('../../features/contract/template/ContractTemplatePanel', () => ({
  ContractTemplatePanel: () => <div>合同模板配置面板</div>
}));

vi.mock('../../features/contract/signing-identity/SigningIdentityPanel', () => ({
  SigningIdentityPanel: () => <div>签署身份配置面板</div>
}));

vi.mock('../../features/contract/instance/ContractInstancePanel', () => ({
  ContractInstancePanel: () => <div>合同实例运行面板</div>
}));

import { ContractsPage } from './ContractsPage';
import * as contractPageExports from './ContractsPage';

describe('ContractsPage', () => {
  afterEach(() => {
    cleanup();
  });

  beforeEach(() => {
    permissionState.permissions = new Set();
  });

  it('shows every permitted contract tab on the admin configuration page', () => {
    permissionState.permissions = new Set([
      'contract:template:read',
      'contract:signing-identity:read',
      'contract:instance:read'
    ]);

    render(<ContractsPage />);

    expect(screen.getByRole('tab', { name: '合同模板' })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: '签署身份' })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: '合同实例' })).toBeInTheDocument();
  });

  it('shows only contract instances on the runtime page even when configuration permissions are present', () => {
    permissionState.permissions = new Set([
      'contract:template:read',
      'contract:signing-identity:read',
      'contract:instance:read'
    ]);
    const ContractInstancesPage =
      (contractPageExports as Record<string, unknown>).ContractInstancesPage as ComponentType;

    expect(ContractInstancesPage).toBeTypeOf('function');

    render(<ContractInstancesPage />);

    expect(screen.queryByRole('tab', { name: '合同模板' })).not.toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: '签署身份' })).not.toBeInTheDocument();
    expect(screen.getByRole('tab', { name: '合同实例' })).toBeInTheDocument();
    expect(screen.getByText('合同实例运行面板')).toBeInTheDocument();
  });
});

it.each([['identity', '签署身份'], ['instance', '合同模板'], ['other', '合同模板']])(
  'opens only an available contract tab for the requested destination %s', (tab, expected) => {
    permissionState.permissions = new Set(['contract:template:read', 'contract:signing-identity:read']);
    function Layout() { return <Outlet context={useLocation()} />; }
    render(<MemoryRouter initialEntries={['/contracts?tab=' + tab]}>
      <Routes><Route element={<Layout />}><Route path="/contracts" element={<ContractsPage />} /></Route></Routes>
    </MemoryRouter>);
    expect(screen.getByRole('tab', { name: expected })).toHaveAttribute('aria-selected', 'true');
    expect(screen.queryByText('合同实例运行面板')).not.toBeInTheDocument();
  });

it('writes approved tab changes to history without dropping filters, hash or blocked edits', async () => {
  permissionState.permissions = new Set(['contract:template:read', 'contract:signing-identity:read']);
  let guard = true;
  function Layout() {
    const blocker = useBlocker(() => guard);
    const navigate = useNavigate();
    return <>
      {blocker.state === 'blocked' && <button onClick={blocker.reset}>留在此页</button>}
      <Outlet context={{ ...useLocation(), navigate }} />
    </>;
  }
  const router = createMemoryRouter([{ path: '/', element: <Layout />, children: [
    { path: 'contracts', element: <ContractsPage /> }
  ] }], { initialEntries: ['/contracts?tab=identity&name=abc#location'] });
  render(<RouterProvider router={router} />);
  const template = screen.getByRole('tab', { name: '合同模板' });
  const identity = screen.getByRole('tab', { name: '签署身份' });
  fireEvent.click(template);
  fireEvent.click(await screen.findByText('留在此页'));
  expect(identity).toHaveAttribute('aria-selected', 'true');
  expect(router.state.location.search).toBe('?tab=identity&name=abc');
  guard = false;
  fireEvent.click(template);
  await waitFor(() => expect(router.state.location.search).toBe('?tab=template&name=abc'));
  expect(router.state.location.hash).toBe('#location');
  await act(() => router.navigate(-1));
  expect(identity).toHaveAttribute('aria-selected', 'true');
  await act(() => router.navigate(1));
  expect(template).toHaveAttribute('aria-selected', 'true');
  router.dispose();
});
