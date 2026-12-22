import { listExchangeDataSources } from '../../shared/api/dataExchangeApi';
import type { ExchangeDataSource } from '../../shared/api/dataExchangeApi';

export function isPublishedPlatformDataSource(source: ExchangeDataSource) {
  return source.metadataScope === 'APP' && source.enabled && Boolean(source.currentPublishedVersionId);
}

export async function findTargetDataSource(resourceCode: string, isCurrent: () => boolean) {
  let pageNo = 1;
  while (isCurrent()) {
    const page = await listExchangeDataSources({ pageNo, pageSize: 50, keyword: resourceCode, enabled: true });
    if (!isCurrent()) return undefined;
    const match = page.items.find((source) => source.dataSourceCode === resourceCode && isPublishedPlatformDataSource(source));
    if (match || !page.hasNext) return match;
    pageNo += 1;
  }
  return undefined;
}
