import { renderWithDesign as render } from '../../../test-support/renderWithDesign';
import { act, cleanup, screen, waitFor, within} from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';

import { getManagedFunctionRoute } from '../../../shared/api/managedFunctionApi';
import type { ManagedFunctionRoute } from '../../../entities/managed-function/types';
import { ManagedFunctionRoutePublishDrawer } from './ManagedFunctionRoutePublishDrawer';

vi.mock('../../../shared/api/managedFunctionApi', async () => {
  const actual = await vi.importActual<typeof import('../../../shared/api/managedFunctionApi')>(
    '../../../shared/api/managedFunctionApi'
  );
  return {
    ...actual,
    getManagedFunctionRoute: vi.fn()
  };
});

describe('ManagedFunctionRoutePublishDrawer', () => {
  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();
  });

  it('uses the Ant Design App context for the publish confirmation', async () => {
    const user = userEvent.setup();

    render(
      <ManagedFunctionRoutePublishDrawer
        open
        mode="create"
        functionCode={null}
        canPublish
        onClose={vi.fn()}
        onPublished={vi.fn()}
        onPublish={vi.fn().mockResolvedValue(undefined)}
      />
    );

    await user.type(screen.getByRole('textbox', { name: 'functionCode' }), 'codex.test');
    await user.type(screen.getByRole('textbox', { name: 'code' }), 'direct-http');
    await user.type(screen.getByRole('textbox', { name: 'endpoint' }), 'https://1.1.1.1/invoke');
    await user.click(screen.getByRole('button', { name: /新\s*建/ }));

    await waitFor(() => expect(screen.getAllByText('确认新建路由？').length).toBeGreaterThan(0));
  });
});

const actualRoute: ManagedFunctionRoute = { functionCode: 'actual.route', metadataScope: 'APP', routeConfigVersion: 'v9', versionNo: '9007199254740993', updatedAt: '2026-11-08T00:00:00Z', targets: [{ code: 'actual-target', platform: 'TENCENT_SCF', transport: 'DIRECT_HTTP', invocationMode: 'ASYNC', weight: 7, enabled: false, controlPlaneProfileCode: 'registered-control', region: 'ap-shanghai', functionName: 'actual-function', qualifier: 'release', endpoint: 'https://example.test/invoke', sessionRouting: { type: 'HEADER', keyName: 'X-SCF-Instance-Key' }, timeout: 'PT90S' }] };
it('shows every actual readonly route and target field without authoring or suggested-next values', async () => {
  vi.mocked(getManagedFunctionRoute).mockResolvedValue(actualRoute);
  const publish = vi.fn();
  render(<ManagedFunctionRoutePublishDrawer open mode="edit" functionCode="actual.route" canPublish={false} onClose={vi.fn()} onPublished={vi.fn()} onPublish={publish} />);
  const drawer = await screen.findByRole('dialog', { name: /查看受控函数路由/ });
  await within(drawer).findByText('actual-target');
  for (const value of ['actual.route', 'v9', '9007199254740993', 'actual-target', 'TENCENT_SCF', 'DIRECT_HTTP', 'ASYNC', 'registered-control', 'ap-shanghai', 'actual-function', 'release', 'https://example.test/invoke', 'HEADER', 'X-SCF-Instance-Key', 'PT90S']) expect(within(drawer).getAllByText(value).length).toBeGreaterThan(0);
  expect(within(drawer).queryByText('v10')).not.toBeInTheDocument();
  expect(within(drawer).queryByRole('textbox')).not.toBeInTheDocument();
  expect(within(drawer).queryByRole('combobox')).not.toBeInTheDocument();
  expect(within(drawer).queryByRole('switch')).not.toBeInTheDocument();
  expect(within(drawer).queryByRole('button', { name: '发布' })).not.toBeInTheDocument();
  expect(publish).not.toHaveBeenCalled();
});
it('keeps footer closure locked while the original publish callback is pending', async () => {
  let finish!: () => void;
  const publish = vi.fn(() => new Promise<void>(resolve => { finish = resolve; }));
  const close = vi.fn();
  const user = userEvent.setup();
  render(<ManagedFunctionRoutePublishDrawer open mode="create" functionCode={null} canPublish onClose={close} onPublished={vi.fn()} onPublish={publish} />);
  await user.type(screen.getByRole('textbox', { name: 'functionCode' }), 'codex.test');
  await user.type(screen.getByRole('textbox', { name: 'code' }), 'direct-http');
  await user.type(screen.getByRole('textbox', { name: 'endpoint' }), 'https://1.1.1.1/invoke');
  await user.click(screen.getByRole('button', { name: /新\s*建/ }));
  const confirm = await screen.findByRole('dialog', { name: '确认新建路由？' });
  await user.click(within(confirm).getByRole('button', { name: /新\s*建/ }));
  await waitFor(() => expect(publish).toHaveBeenCalledOnce());
  expect(screen.getByRole('button', { name: '取消发布' })).toBeDisabled();
  expect(close).not.toHaveBeenCalled();
  await act(async () => finish());
  await waitFor(() => expect(close).toHaveBeenCalledOnce());
});
it('discards a late old-route read after the drawer changes to a new route owner', async () => {
  let finish!: (route: ManagedFunctionRoute) => void;
  vi.mocked(getManagedFunctionRoute).mockImplementation(() => new Promise<Awaited<ReturnType<typeof getManagedFunctionRoute>>>(resolve => { finish = resolve; }));
  const props = { open: true, canPublish: true, onClose: vi.fn(), onPublished: vi.fn(), onPublish: vi.fn() };
  const result = render(<ManagedFunctionRoutePublishDrawer {...props} mode="edit" functionCode="actual.route" />);
  await waitFor(() => expect(getManagedFunctionRoute).toHaveBeenCalledWith('actual.route'));
  result.rerender(<ManagedFunctionRoutePublishDrawer {...props} mode="create" functionCode={null} />);
  await act(async () => finish(actualRoute));
  expect(screen.getByRole('textbox', { name: 'functionCode' })).toHaveValue('');
  expect(screen.getByRole('textbox', { name: 'routeConfigVersion' })).toHaveValue('v1');
  expect(screen.queryByText('actual-target')).not.toBeInTheDocument();
  expect(props.onPublish).not.toHaveBeenCalled();
});
