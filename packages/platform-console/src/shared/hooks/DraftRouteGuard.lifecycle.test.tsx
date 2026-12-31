import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { flushSync } from 'react-dom';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { DraftNavigationProvider, DraftRouteGuard, useDraftNavigationGuard, useGuardedLogout } from './useDraftNavigationGuard';

describe('DraftRouteGuard lifecycle', () => {
  afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

  beforeEach(() => {
    const NativeRequest = Request;
    vi.stubGlobal('Request', class extends NativeRequest {
      constructor(input: RequestInfo | URL, init?: RequestInit) { super(input, { ...init, signal: undefined }); }
    });
  });

  it('protects the first edit even when Back immediately follows the input commit', async () => {
    function Editor() {
      const [value, setValue] = useState('');
      return <><DraftRouteGuard blocked={!!value} /><input value={value} onChange={e => setValue(e.target.value)} /></>;
    }
    const router = createMemoryRouter([
      { path: '/', element: <p>List</p> },
      { path: '/create', element: <Editor /> }
    ], { initialEntries: ['/', '/create'] });
    renderWithDesign(<RouterProvider router={router} />);
    await act(async () => {
      flushSync(() => fireEvent.change(screen.getByRole('textbox'), { target: { value: 'request-review' } }));
      await router.navigate(-1);
    });
    expect(router.state.location.pathname).toBe('/create');
    await userEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(screen.getByRole('textbox')).toHaveValue('request-review');
    await act(async () => { await router.navigate(-1); });
    await userEvent.click(await screen.findByRole('button', { name: '离开' }));
    expect(await screen.findByText('List')).toBeInTheDocument();
    router.dispose();
  });

  it('does not let a closed or clean sibling guard overwrite the active editor', async () => {
    const router = createMemoryRouter([
      { path: '/', element: <><DraftRouteGuard blocked /><DraftRouteGuard blocked={false} /><p>Active editor</p></> },
      { path: '/next', element: <p>Next</p> }
    ]);
    renderWithDesign(<RouterProvider router={router} />);
    await act(async () => { await router.navigate('/next'); });
    await userEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(router.state.location.pathname).toBe('/');
    expect(screen.queryByText('Next')).not.toBeInTheDocument();
    router.dispose();
  });

  it('holds pending transitions without offering to discard an in-flight operation', async () => {
    let finish: () => void = () => {};
    function Editor() {
      const [pending, setPending] = useState(true);
      finish = () => setPending(false);
      return <><DraftRouteGuard blocked={pending} pending={pending} /><p>Pending editor</p></>;
    }
    const router = createMemoryRouter([{ path: '/', element: <Editor /> }, { path: '/next', element: <p>Next</p> }]);
    renderWithDesign(<RouterProvider router={router} />);
    await act(async () => { await router.navigate('/next'); });
    await waitFor(() => expect([...router.state.blockers.values()].every(b => b.state === 'unblocked')).toBe(true));
    expect(router.state.location.pathname).toBe('/');
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await act(async () => finish());
    await act(async () => { await router.navigate('/next'); });
    expect(await screen.findByText('Next')).toBeInTheDocument();
    router.dispose();
  });

  it('cancels an old dirty confirmation when an operation begins and requires a fresh decision', async () => {
    let setBusy: (value: boolean) => void = () => {};
    function Editor() {
      const [pending, update] = useState(false);
      setBusy = update;
      return <><DraftRouteGuard blocked pending={pending} /><p>Dirty editor</p></>;
    }
    const router = createMemoryRouter([{ path: '/', element: <Editor /> }, { path: '/next', element: <p>Next</p> }]);
    renderWithDesign(<RouterProvider router={router} />);
    await act(async () => { await router.navigate('/next'); });
    await screen.findByRole('dialog');
    await act(async () => setBusy(true));
    await waitFor(() => expect(screen.queryByRole('dialog')).not.toBeInTheDocument());
    expect(router.state.location.pathname).toBe('/');
    await act(async () => setBusy(false));
    await act(async () => { await router.navigate('/next'); });
    await userEvent.click(await screen.findByRole('button', { name: '继续编辑' }));
    expect(router.state.location.pathname).toBe('/');
    expect(screen.queryByText('Next')).not.toBeInTheDocument();
    router.dispose();
  });

  it('keeps the non-router back action locked while pending', async () => {
    const back = vi.fn();
    function Editor() {
      const guard = useDraftNavigationGuard(true, back, { pending: true });
      return <button onClick={() => void guard.onBack()}>Back</button>;
    }
    renderWithDesign(<Editor />);
    await userEvent.click(screen.getByRole('button', { name: 'Back' }));
    expect(back).not.toHaveBeenCalled();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('does not resurrect a removed router blocker when its confirmation owner unmounts', async () => {
    let removeGuard: () => void = () => {};
    function Editor() {
      const [show, setShow] = useState(true);
      removeGuard = () => setShow(false);
      return <>{show && <DraftRouteGuard blocked />}<p>Draft editor</p></>;
    }
    const router = createMemoryRouter([{ path: '/', element: <Editor /> }, { path: '/next', element: <p>Next</p> }]);
    const rendered = renderWithDesign(<RouterProvider router={router} />);
    await act(async () => { await router.navigate('/next'); });
    await screen.findAllByText('离开当前页面？');
    expect(router.state.blockers.size).toBe(1);
    await act(async () => removeGuard());
    await waitFor(() => expect(router.state.blockers.size).toBe(0));
    expect(router.state.location.pathname).toBe('/');
    rendered.unmount();
    router.dispose();
  });
});

describe('logout from a draft editor', () => {
  afterEach(cleanup);

  function Editor({ pending = false }: { pending?: boolean }) {
    useDraftNavigationGuard(true, undefined, { pending });
    return null;
  }

  function Exit({ logout, session }: { logout: () => void; session: string }) {
    const { requestLogout, logoutBlocked } = useGuardedLogout(logout, session);
    return <button onClick={requestLogout} disabled={logoutBlocked}>退出</button>;
  }

  it('invalidates a logout prompt when any sibling starts saving or the authenticated session changes', async () => {
    const logout = vi.fn();
    const app = (session: string, pending = false, otherPending = false) => (
      <DraftNavigationProvider>
        <Exit logout={logout} session={session} />
        <Editor pending={pending} /><Editor pending={otherPending} />
      </DraftNavigationProvider>
    );
    const view = renderWithDesign(app('first'));
    const exit = screen.getByRole('button', { name: '退出' });
    const dismiss = () => screen.queryByRole('button', { name: '放弃并退出' });
    await userEvent.click(exit);
    expect(await screen.findByRole('button', { name: '放弃并退出' })).toBeVisible();
    view.rerender(app('first', true));
    await waitFor(() => expect(dismiss()).not.toBeInTheDocument());
    expect(exit).toBeDisabled();
    view.rerender(app('first', true, true));
    view.rerender(app('first', false, true));
    expect(exit).toBeDisabled();
    view.rerender(app('first'));
    await userEvent.click(exit);
    expect(await screen.findByRole('button', { name: '放弃并退出' })).toBeVisible();
    view.rerender(app('second'));
    await waitFor(() => expect(dismiss()).not.toBeInTheDocument());
    expect(logout).not.toHaveBeenCalled();
    await userEvent.click(exit);
    await userEvent.click(await screen.findByRole('button', { name: '放弃并退出' }));
    expect(logout).toHaveBeenCalledOnce();
  });
});
