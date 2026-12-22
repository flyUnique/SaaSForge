import { act, screen } from '@testing-library/react';
import { describe, expect, it, vi } from 'vitest';
import { renderWithDesign } from '../../test-support/renderWithDesign';
import { lazyPage } from './lazyPage';

describe('lazy page loading', () => {
  it('does not import an unvisited page and shows a named loading region until resolved', async () => {
    let resolve!: (value: { default: () => JSX.Element }) => void;
    const load = vi.fn(() => new Promise<{ default: () => JSX.Element }>(done => { resolve = done; }));
    const Page = lazyPage<object>(load);
    expect(load).not.toHaveBeenCalled();
    renderWithDesign(<Page />);
    expect(screen.getByRole('status')).toHaveTextContent('正在加载页面');
    await act(async () => resolve({ default: () => <div>工作台已加载</div> }));
    expect(screen.getByText('工作台已加载')).toBeInTheDocument();
    expect(screen.queryByRole('status')).not.toBeInTheDocument();
  });
  it('provides persistent recovery and a navigation exit after an import failure', async () => {
    const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    const Page = lazyPage<object>(() => Promise.reject(new Error('network failed')));
    renderWithDesign(<Page />);
    expect(await screen.findByRole('alert')).toHaveTextContent('页面加载失败');
    expect(screen.getByRole('button', { name: '重新加载页面' })).toBeInTheDocument();
    expect(screen.getByRole('link', { name: '返回首页' })).toHaveAttribute('href', '/');
    error.mockRestore();
  });

  it('renders a preloaded page on its first visit without suspending', async () => {
    const load = vi.fn(async () => ({ default: () => <div>页面已预加载</div> }));
    const Page = lazyPage(load);
    await act(async () => { Page.preload(); Page.preload(); });
    expect(load).toHaveBeenCalledOnce();
    expect(screen.queryByText('页面已预加载')).not.toBeInTheDocument();

    renderWithDesign(<Page />);
    expect(screen.getByText('页面已预加载')).toBeInTheDocument();
    expect(screen.queryByRole('status')).not.toBeInTheDocument();
  });

  it('shares an in-flight preload with navigation and retries a failed speculative load', async () => {
    let resolve!: (value: { default: () => JSX.Element }) => void;
    const load = vi.fn(() => new Promise<{ default: () => JSX.Element }>(done => { resolve = done; }))
      .mockRejectedValueOnce(new Error('speculative network failure'));
    const Page = lazyPage(load);
    await act(async () => Page.preload());
    Page.preload();
    renderWithDesign(<Page />);
    expect(screen.getByRole('status')).toHaveTextContent('正在加载页面');
    expect(load).toHaveBeenCalledTimes(2);

    await act(async () => resolve({ default: () => <div>重试完成</div> }));
    expect(screen.getByText('重试完成')).toBeInTheDocument();
  });

  it('keeps the reload exit when Vite cannot preload a stylesheet', async () => {
    const error = vi.spyOn(console, 'error').mockImplementation(() => undefined);
    try {
      const load = vi.fn(async () => ({ default: () => <div>页面内容</div> }))
        .mockRejectedValueOnce(new Error('Unable to preload CSS for /assets/page.css'));
      const Page = lazyPage(load);
      await act(async () => Page.preload());

      renderWithDesign(<Page />);
      expect(await screen.findByRole('alert')).toHaveTextContent('页面加载失败');
      expect(screen.getByRole('button', { name: '重新加载页面' })).toBeInTheDocument();
      expect(load).toHaveBeenCalledOnce();
    } finally {
      error.mockRestore();
    }
  });
});
