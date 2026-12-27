import type { Page } from '@playwright/test';

// Fail exactly once, before the local handler sees the request or after it has accepted it.
// Keep receipt reads and retries on the original prototype transport.
export async function interrupt(page: Page, endpoint: RegExp, phase: 'send' | 'response', method = 'POST') {
  await page.evaluate(
    ({ pattern, phase, method }) => {
      const local = window.fetch;
      const match = new RegExp(pattern);
      window.fetch = async (input, init) => {
        const path = new URL(input instanceof Request ? input.url : input, location.href).pathname;
        const verb = init?.method ?? (input instanceof Request ? input.method : 'GET');
        if (verb !== method || !match.test(path)) return local(input, init);
        window.fetch = local;
        if (phase === 'response') await local(input, init);
        throw new TypeError('Failed to fetch');
      };
    },
    { pattern: endpoint.source, phase, method }
  );
}

export function holdRead(page: Page, endpoint: RegExp) {
  return holdRequest(page, endpoint, 'GET');
}

// Pause one local request so a test can interact with the pending screen without a fixed delay.
export async function holdRequest(page: Page, endpoint: RegExp, method: string) {
  const gate = await page.evaluateHandle(
    ({ pattern, method }) => {
      const local = window.fetch;
      const match = new RegExp(pattern);
      let resume!: () => void;
      const pending = new Promise<void>((resolve) => {
        resume = resolve;
      });
      window.fetch = async (input, init) => {
        const path = new URL(input instanceof Request ? input.url : input, location.href).pathname;
        const verb = init?.method ?? (input instanceof Request ? input.method : 'GET');
        if (verb === method && match.test(path)) {
          window.fetch = local;
          await pending;
        }
        return local(input, init);
      };
      return () => resume();
    },
    { pattern: endpoint.source, method }
  );
  return async () => {
    await gate.evaluate((resume) => resume());
    await gate.dispose();
  };
}
