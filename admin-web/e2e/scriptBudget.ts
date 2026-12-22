import { expect, type Page } from '@playwright/test';

/** Check what the browser actually decoded, including module preloads. */
export async function expectScriptBudget(page: Page, requestedUrls?: string[]) {
  const scripts = await page.evaluate(urls => {
    const entryUrl = document.querySelector<HTMLScriptElement>('script[type="module"][src]')?.src;
    return performance.getEntriesByType('resource')
      .filter((entry): entry is PerformanceResourceTiming =>
        new URL(entry.name).pathname.endsWith('.js') && (!urls || urls.includes(entry.name)))
      .map(entry => ({ name: entry.name, bytes: entry.decodedBodySize, isEntry: entry.name === entryUrl }));
  }, requestedUrls);
  expect(scripts.length).toBeGreaterThan(0);
  if (!requestedUrls) expect(scripts.some(script => script.isEntry)).toBe(true);
  for (const script of scripts) {
    expect(script.bytes, script.name).toBeGreaterThan(0);
    // The entry changes with the app and includes the e2e fixtures. Keep shared UI code cacheable.
    expect(script.bytes, script.name).toBeLessThanOrEqual((script.isEntry ? 600 : 1000) * 1024);
  }
  return scripts.map(script => new URL(script.name).pathname);
}
