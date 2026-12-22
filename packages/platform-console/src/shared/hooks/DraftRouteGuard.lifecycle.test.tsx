import { act, cleanup, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { useState } from 'react';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { DraftRouteGuard, useDraftNavigationGuard } from './useDraftNavigationGuard';

describe('DraftRouteGuard lifecycle', () => {
  afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

  it('does not let a closed or clean sibling guard overwrite the active editor', async () => {
    const NativeRequest = Request;
    vi.stubGlobal('Request', class extends NativeRequest {
      constructor(input: RequestInfo | URL, init?: RequestInit) { super(input, { ...init, signal: undefined }); }
    });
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
    const NativeRequest = Request;
    vi.stubGlobal('Request', class extends NativeRequest {
      constructor(input: RequestInfo | URL, init?: RequestInit) { super(input, { ...init, signal: undefined }); }
    });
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
