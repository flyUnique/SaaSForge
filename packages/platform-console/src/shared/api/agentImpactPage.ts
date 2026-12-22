import { DEFAULT_PAGE_SIZE } from './pageTypes';
import * as wire from './wire';

// The page parameter is a Java int. Counts remain Long strings, including in the pager.
export const maxImpactPage = 2_147_483_647;

export function checkedImpactPage(pageNo: number) {
  if (wire.positiveInteger(pageNo) > maxImpactPage) throw new Error('页码超出可查询范围');
  return pageNo;
}

export function impactPageCount(total: string, size: number) {
  return String((BigInt(total) + BigInt(size - 1)) / BigInt(size));
}

export function readImpactPage(raw: Record<string, unknown>, pageNo: number,
  rows: ReadonlyArray<{ blocking: boolean; inFlight: boolean }>) {
  const total = wire.long(raw.total);
  const blockingTotal = wire.long(raw.blockingTotal);
  const inFlightTotal = wire.long(raw.inFlightTotal);
  const hasNext = wire.boolean(raw.hasNext);
  const pageSize = DEFAULT_PAGE_SIZE;
  const remaining = BigInt(total) - BigInt(pageNo - 1) * BigInt(pageSize);
  // A count includes all visible pages. It must agree with both flagged and unflagged rows on this page.
  function consistent(count: string, flag: 'blocking' | 'inFlight') {
    const offPage = BigInt(count) - BigInt(rows.filter(row => row[flag]).length);
    return offPage >= 0n && offPage <= BigInt(total) - BigInt(rows.length);
  }
  if (raw.pageNo !== pageNo || raw.pageSize !== pageSize || (pageNo > 1 && remaining <= 0n)
    || hasNext !== (remaining > pageSize) || rows.length !== (hasNext ? pageSize : Number(remaining))
    || !consistent(blockingTotal, 'blocking') || !consistent(inFlightTotal, 'inFlight')) {
    throw new Error('引用信息已变化，请重新检查影响');
  }
  return { pageNo, pageSize, total, blockingTotal, inFlightTotal, hasNext };
}
