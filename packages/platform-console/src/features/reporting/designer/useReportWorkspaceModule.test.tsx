import { act, cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { shareReportModuleLoad } from './reportWorkspaceModules';
import { useReportWorkspaceModule } from './useReportWorkspaceModule';

function TestWorkspace({ load, owner }: { load: () => Promise<string>; owner: string }) {
  const workspace = useReportWorkspaceModule(load, '工作簿画布', owner);
  return <section>{workspace.value ?? workspace.fallback}</section>;
}

describe('report workspace loading', () => {
  afterEach(cleanup);

  it.each(['resolve', 'reject'])('discards an old report’s late %s after switching owners', async outcome => {
    let finish!: () => void;
    const load = vi.fn().mockImplementationOnce(() => new Promise<string>((resolve, reject) => {
      finish = () => outcome === 'resolve' ? resolve('previous') : reject(new Error('unavailable'));
    })).mockResolvedValue('current');
    const view = render(<TestWorkspace load={load} owner="101:201" />);
    await waitFor(() => expect(load).toHaveBeenCalledOnce());
    view.rerender(<TestWorkspace load={load} owner="102:202" />);
    await screen.findByText('current');
    await act(async () => { finish(); });
    expect(screen.getByText('current')).toBeVisible();
    expect(load).toHaveBeenCalledTimes(2);
  });

  it('keeps a second workbook behind the same pending CSS preload when owners switch', async () => {
    let fail!: (reason: Error) => void;
    const importer = vi.fn().mockImplementationOnce(() => new Promise<string>((_, reject) => { fail = reject; }))
      .mockResolvedValue('unstyled');
    const load = shareReportModuleLoad<string>(importer);
    const view = render(<TestWorkspace load={load} owner="101:201" />);
    await waitFor(() => expect(importer).toHaveBeenCalledOnce());
    view.rerender(<TestWorkspace load={load} owner="102:202" />);
    await act(async () => { fail(new Error('Unable to preload CSS for /assets/canvas.css')); });
    expect(screen.queryByText('unstyled')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: '重新加载页面' })).toBeVisible();
    expect(importer).toHaveBeenCalledOnce();
  });

  it('does not pin a failed script import for later workbooks', async () => {
    const importer = vi.fn().mockRejectedValueOnce(new Error('network')).mockResolvedValue('loaded');
    const load = shareReportModuleLoad<string>(importer);
    await expect(load()).rejects.toThrow('network');
    await expect(load()).resolves.toBe('loaded');
    expect(importer).toHaveBeenCalledTimes(2);
  });

  it('does not re-enter the editor without styles after a Vite stylesheet failure', async () => {
    const load = vi.fn().mockRejectedValueOnce(new Error('Unable to preload CSS for /assets/canvas.css')).mockResolvedValue('unstyled');
    const view = render(<TestWorkspace load={load} owner="101:201" />);
    await screen.findByRole('button', { name: '重新加载页面' });
    expect(screen.getByText(/先保存草稿/)).toBeVisible();
    view.unmount();
    render(<TestWorkspace load={load} owner="102:202" />);
    expect(screen.getByRole('button', { name: '重新加载页面' })).toBeVisible();
    expect(screen.queryByText('unstyled')).not.toBeInTheDocument();
    expect(load).toHaveBeenCalledOnce();
  });
});
