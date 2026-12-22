import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';
import { useRecoveryFocus } from './useRecoveryFocus';

const auth = vi.hoisted(() => ({ session: 'active' }));
vi.mock('../api/authSessionStorage', () => ({ getAuthSessionVersion: () => auth.session }));
afterEach(() => { cleanup(); auth.session = 'active'; });

function View({ failed, region = true }: { failed: boolean; region?: boolean }) {
  const recover = useRecoveryFocus();
  return (
    <main tabIndex={-1} onClickCapture={recover}>
      <input aria-label="搜索" />
      {region && <div role="region" aria-label="记录" tabIndex={-1}>
        {failed ? <div role="alert"><button type="button">重试</button></div> : '加载完成'}
      </div>}
    </main>
  );
}

function activate(detail = 0) {
  const view = render(<View failed />);
  const retry = screen.getByRole('button');
  retry.focus();
  fireEvent.click(retry, { detail });
  return view;
}

it('resumes a keyboard retry in its own list', async () => {
  activate().rerender(<View failed={false} />);
  await waitFor(() => expect(screen.getByRole('region')).toHaveFocus());
});

it('uses the current main if the whole failed view is replaced', async () => {
  activate().rerender(<View failed={false} region={false} />);
  await waitFor(() => expect(screen.getByRole('main')).toHaveFocus());
});

it.each(['pointer', 'session', 'input'])('does not take over focus after a %s change', async kind => {
  const view = activate(kind === 'pointer' ? 1 : 0);
  if (kind === 'session') auth.session = 'next';
  if (kind === 'input') screen.getByRole('textbox').focus();
  view.rerender(<View failed={false} />);
  await Promise.resolve();
  if (kind === 'input') expect(screen.getByRole('textbox')).toHaveFocus();
  else expect(document.body).toHaveFocus();
});
