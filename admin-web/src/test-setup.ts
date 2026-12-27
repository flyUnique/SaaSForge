import '@testing-library/jest-dom/vitest';
import { cleanup } from '@testing-library/react';
import { afterEach, vi } from 'vitest';

// Explicit cleanup is needed with Vitest globals disabled, including serial suites.
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

function createStorage() {
  const values = new Map<string, string>();

  return {
    get length() {
      return values.size;
    },
    clear: () => values.clear(),
    getItem: (key: string) => values.get(key) ?? null,
    key: (index: number) => Array.from(values.keys())[index] ?? null,
    removeItem: (key: string) => values.delete(key),
    setItem: (key: string, value: string) => values.set(key, value)
  };
}

Object.defineProperty(window, 'localStorage', {
  configurable: true,
  value: createStorage()
});

Object.defineProperty(window, 'sessionStorage', {
  configurable: true,
  value: createStorage()
});

// Node 24's undici Request rejects an AbortSignal created by another DOM realm.
// React Router creates that signal during memory-router navigation in JSDOM. Keep
// the native signal when it is compatible and retry without it for this test-only
// navigation request boundary.
const NativeRequest = globalThis.Request;
class TestRequest extends NativeRequest {
  constructor(input: RequestInfo | URL, init?: RequestInit) {
    try {
      super(input, init);
    } catch (error) {
      if (init?.signal && error instanceof TypeError && String(error).includes('Expected signal')) {
        super(input, { ...init, signal: undefined });
        return;
      }
      throw error;
    }
  }
}
Object.defineProperty(globalThis, 'Request', { configurable: true, value: TestRequest });
Object.defineProperty(window, 'Request', { configurable: true, value: TestRequest });

class TestBroadcastChannel {
  private static channels = new Map<string, Set<TestBroadcastChannel>>();
  private readonly listeners = new Set<(event: MessageEvent) => void>();
  onmessage: ((event: MessageEvent) => void) | null = null;
  readonly name: string;

  constructor(name: string) {
    this.name = name;
    const channels = TestBroadcastChannel.channels.get(name) ?? new Set<TestBroadcastChannel>();
    channels.add(this);
    TestBroadcastChannel.channels.set(name, channels);
  }

  postMessage(message: unknown) {
    const event = new MessageEvent('message', { data: message });
    TestBroadcastChannel.channels.get(this.name)?.forEach((channel) => {
      if (channel === this) {
        return;
      }
      channel.onmessage?.(event);
      channel.listeners.forEach((listener) => listener(event));
    });
  }

  addEventListener(type: string, listener: (event: MessageEvent) => void) {
    if (type === 'message') {
      this.listeners.add(listener);
    }
  }

  removeEventListener(type: string, listener: (event: MessageEvent) => void) {
    if (type === 'message') {
      this.listeners.delete(listener);
    }
  }

  close() {
    TestBroadcastChannel.channels.get(this.name)?.delete(this);
    this.listeners.clear();
  }
}

Object.defineProperty(globalThis, 'BroadcastChannel', {
  configurable: true,
  value: TestBroadcastChannel
});

Object.defineProperty(window, 'BroadcastChannel', {
  configurable: true,
  value: TestBroadcastChannel
});

Object.defineProperty(window, 'matchMedia', {
  writable: true,
  value: (query: string) => ({
    matches: false,
    media: query,
    onchange: null,
    addListener: () => undefined,
    removeListener: () => undefined,
    addEventListener: () => undefined,
    removeEventListener: () => undefined,
    dispatchEvent: () => false
  })
});

// jsdom omits the scrolling primitive used when Ant Design centers invalid form controls.
if (!Element.prototype.scroll) Element.prototype.scroll = () => {};

const getComputedStyle = window.getComputedStyle.bind(window);
Object.defineProperty(window, 'getComputedStyle', {
  writable: true,
  value: (element: Element) => getComputedStyle(element)
});

class ResizeObserverStub {
  observe() {
    return undefined;
  }

  unobserve() {
    return undefined;
  }

  disconnect() {
    return undefined;
  }
}

window.ResizeObserver = ResizeObserverStub;

Object.defineProperty(globalThis, 'ResizeObserver', {
  configurable: true,
  value: ResizeObserverStub
});
