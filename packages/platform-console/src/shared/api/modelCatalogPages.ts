import { getAuthSessionVersion } from './authSessionStorage';
import { requestJson, StaleAuthSessionError } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import { DEFAULT_PAGE_QUERY } from './pageTypes';

/** Model pickers combine the paginated catalog; management tables keep their own server page. */
export async function loadModelCatalogPages<T extends { code: string }>(path: string, parseItem: (value: unknown) => T): Promise<T[]> {
  const items: T[] = [];
  const codes = new Set<string>();
  const sessionVersion = getAuthSessionVersion();
  for (let pageNo = 1; ; pageNo += 1) {
    if (sessionVersion !== getAuthSessionVersion()) throw new StaleAuthSessionError();
    const query = { ...DEFAULT_PAGE_QUERY, pageNo };
    const page = parsePageResult(await requestJson<unknown>(`${path}?${toPageQuerySearchParams(query)}`), parseItem);
    if (sessionVersion !== getAuthSessionVersion()) throw new StaleAuthSessionError();
    if (page.pageNo !== pageNo || page.pageSize !== query.pageSize || (page.hasNext && (page.items.length === 0 || pageNo >= page.totalPages))) {
      throw new Error('Invalid model catalog page');
    }
    for (const item of page.items) {
      if (codes.has(item.code)) throw new Error('Invalid model catalog page');
      codes.add(item.code); items.push(item);
    }
    if (!page.hasNext) return items;
  }
}
