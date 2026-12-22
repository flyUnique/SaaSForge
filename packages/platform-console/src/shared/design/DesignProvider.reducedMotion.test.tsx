import { act, cleanup, render, screen } from '@testing-library/react';
import { theme } from 'antd';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { DesignProvider } from './DesignProvider';

function motionPreference(initial: boolean) {
  let matches = initial;
  const listeners = new Set<() => void>();
  const media = {
    get matches() { return matches; },
    media: '(prefers-reduced-motion: reduce)',
    onchange: null,
    addEventListener: vi.fn((_type: string, listener: () => void) => listeners.add(listener)),
    removeEventListener: vi.fn((_type: string, listener: () => void) => listeners.delete(listener)),
    addListener: vi.fn(), removeListener: vi.fn(), dispatchEvent: () => true
  };
  vi.spyOn(window, 'matchMedia').mockReturnValue(media as unknown as MediaQueryList);
  return { change(value: boolean) { matches = value; for (const listener of listeners) listener(); }, listeners };
}

function ActualAntdTokens() {
  const { token } = theme.useToken();
  return <output role="status">{token.motion ? 'motion' : 'reduced'}|{token.colorPrimary}|{token.controlHeight}</output>;
}

describe('DesignProvider system motion preference', () => {
  afterEach(() => { cleanup(); vi.restoreAllMocks(); });

  it('disables component motion through actual Antd configuration for reduced motion', () => {
    motionPreference(true);
    render(<DesignProvider><ActualAntdTokens /></DesignProvider>);
    expect(screen.getByRole('status')).toHaveTextContent('reduced|#87620a|32');
  });

  it('responds to system preference changes and removes its subscription on unmount', () => {
    const preference = motionPreference(false);
    const view = render(<DesignProvider><ActualAntdTokens /></DesignProvider>);
    expect(screen.getByRole('status')).toHaveTextContent('motion|#87620a|32');
    act(() => preference.change(true));
    expect(screen.getByRole('status')).toHaveTextContent('reduced|#87620a|32');
    act(() => preference.change(false));
    expect(screen.getByRole('status')).toHaveTextContent('motion|#87620a|32');
    view.unmount();
    expect(preference.listeners.size).toBe(0);
  });

  it('preserves caller theme and explicitly disabled motion after returning to no preference', () => {
    const preference = motionPreference(true);
    render(<DesignProvider theme={{ token: { motion: false, colorPrimary: '#123456', controlHeight: 40 } }}><ActualAntdTokens /></DesignProvider>);
    act(() => preference.change(false));
    expect(screen.getByRole('status')).toHaveTextContent('reduced|#123456|40');
  });
});
