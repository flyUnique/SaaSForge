import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { useRef } from 'react';
import { Link, MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, expect, it } from 'vitest';
import { useListReturnFocus } from './useListReturnFocus';

afterEach(cleanup);

const list = '/list?pageNo=2';
const detail = '/item/26?scope=APP';

function View({ session, target, restore }: { session: string; target?: string; restore: boolean }) {
  const root = useRef<HTMLElement>(null);
  const { pathname } = useLocation();
  useListReturnFocus(root, session);
  return <main tabIndex={-1} ref={root}>
    {pathname === '/list' ? <>
      <input aria-label="筛选" />
      {target && <>
        <Link to={target} data-list-entry={target}>查看</Link>
        <Link to={target} data-list-entry={target} data-list-entry-key="metric-1">第一项</Link>
        <Link to={target} data-list-entry={target} data-list-entry-key="metric-2">第二项</Link>
      </>}
    </> : <Link to={list} state={{ restoreListLink: restore }}>返回</Link>}
  </main>;
}

function open(restore = true, returnTo = list, returnEntryKey?: string, returnByPath = false) {
  const view = (session: string, target?: string) =>
    <MemoryRouter initialEntries={[{ pathname: '/item/26', search: '?scope=APP', state: { returnTo, returnEntryKey, returnByPath } }]}>
      <View session={session} target={target} restore={restore} />
    </MemoryRouter>;
  const { rerender } = render(view('first'));
  screen.getByRole('main').focus();
  fireEvent.click(screen.getByText('返回'));
  return (session = 'first', target = detail) => rerender(view(session, target));
}

it('locates the exact entry only after the requested page renders', async () => {
  const load = open();
  load();
  await waitFor(() => expect(screen.getByText('查看')).toHaveFocus());
  screen.getByRole('textbox').focus();
  load();
  expect(screen.getByRole('textbox')).toHaveFocus();
});

it.each(['session', 'query', 'menu', 'missing', 'pointer', 'keyboard', 'moved'])(
  'does not move focus when a pending return is no longer applicable (%s)', async reason => {
    const load = open(reason !== 'menu', reason === 'query' ? '/list?pageNo=1' : list);
    const input = screen.getByRole('textbox');
    if (reason === 'pointer') fireEvent.pointerDown(input);
    if (reason === 'keyboard') fireEvent.keyDown(input, { key: 'Tab' });
    if (reason === 'moved') input.focus();
    load(reason === 'session' ? 'next' : 'first', reason === 'missing' ? '/item/26?scope=TENANT' : detail);
    await screen.findByText('查看');
    expect(screen.getByText('查看')).not.toHaveFocus();
  }
);

it('restores the actual row when several links share a management route', async () => {
  const load = open(true, list, 'metric-2');
  load();
  await waitFor(() => expect(screen.getByText('第二项')).toHaveFocus());
});

it('does not focus another resource when the original row no longer exists', async () => {
  const load = open(true, list, 'removed');
  load();
  await screen.findByText('第二项');
  expect(screen.getByRole('main')).toHaveFocus();
});

it('matches a keyed workspace by path only when it opts in to variable search parameters', async () => {
  const load = open(true, list, 'metric-2', true);
  load('first', '/item/26');
  await waitFor(() => expect(screen.getByText('第二项')).toHaveFocus());
});

it('requires the original search parameters for other keyed entries', async () => {
  const load = open(true, list, 'metric-2');
  load('first', '/item/26');
  await screen.findByText('第二项');
  expect(screen.getByRole('main')).toHaveFocus();
});
