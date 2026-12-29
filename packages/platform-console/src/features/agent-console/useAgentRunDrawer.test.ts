import { act, cleanup, renderHook } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';

import { useAgentRunDrawer } from './useAgentRunDrawer';

const auth = vi.hoisted(() => ({ session: 'original' }));
vi.mock('../../shared/api/authSessionStorage', () => ({ getAuthSessionVersion: () => auth.session }));
afterEach(() => { cleanup(); document.body.replaceChildren(); auth.session = 'original'; });

it('restores the invoking control only for an explicit close in the original session', () => {
  const { result } = renderHook(useAgentRunDrawer);
  const row = document.createElement('button');
  const timeline = document.createElement('button');
  document.body.append(row, timeline);
  act(() => result.current.open('60', row));
  const fromRow = result.current.drawer;
  expect(fromRow.runId).toBe('60');
  expect(fromRow.returnFocusTo()).toBeUndefined();
  act(() => fromRow.onClose());
  expect(fromRow.returnFocusTo()).toBe(row);
  row.disabled = true;
  expect(fromRow.returnFocusTo()).toBeUndefined();
  row.disabled = false;
  row.remove();
  expect(fromRow.returnFocusTo()).toBeUndefined();
  document.body.append(row);
  act(() => result.current.open('61', timeline));
  expect(fromRow.returnFocusTo()).toBeUndefined();
  const fromTimeline = result.current.drawer;
  act(() => result.current.closeForConversation());
  expect(fromTimeline.returnFocusTo()).toBeUndefined();
  act(() => result.current.open('62', row));
  const duringSwitch = result.current.drawer;
  auth.session = 'replacement';
  act(() => duringSwitch.onClose());
  expect(duringSwitch.returnFocusTo()).toBeUndefined();
});
