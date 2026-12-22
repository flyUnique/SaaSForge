import { act, cleanup, renderHook } from '@testing-library/react';
import { afterEach, expect, it, vi } from 'vitest';

import { useAgentRunDrawer } from './useAgentRunDrawer';

const auth = vi.hoisted(() => ({ session: 'original' }));
vi.mock('../../shared/api/authSessionStorage', () => ({ getAuthSessionVersion: () => auth.session }));
afterEach(() => { cleanup(); auth.session = 'original'; });

it('restores the invoking control only for an explicit close in the original session', () => {
  const { result } = renderHook(useAgentRunDrawer);
  const row = document.createElement('button');
  const timeline = document.createElement('button');
  act(() => result.current.open('60', row));
  const fromRow = result.current.drawer;
  expect(fromRow.runId).toBe('60');
  expect(fromRow.returnFocusTo()).toBeUndefined();
  act(() => fromRow.onClose());
  expect(fromRow.returnFocusTo()).toBe(row);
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
