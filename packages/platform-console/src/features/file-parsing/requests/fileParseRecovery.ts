import type { FileParseStageTimelineItem } from '../../../entities/file-parsing/types';
import { parseIsoInstant, parseLocalDateTime } from '../../../shared/utils/dateTime';

function receiptTimestamp(value: string) {
  const instant = parseIsoInstant(value) ?? parseLocalDateTime(value, 'YYYY-MM-DD HH:mm:ss');
  if (!instant) return undefined;
  const nanos = value.match(/\.(\d{1,9})/)?.[1] ?? '';
  return BigInt(Math.floor(instant.valueOf() / 1000)) * 1_000_000_000n + BigInt(nanos.padEnd(9, '0'));
}

/** Stage order is for display. The operation service selects the latest receipt across the whole request. */
export function retryableStageReceipt(items: readonly FileParseStageTimelineItem[]) {
  let latest = items[0];
  if (items.length > 1) {
    let maximum: bigint | undefined;
    for (const item of items) {
      const timestamp = receiptTimestamp(item.createdAt);
      if (timestamp === undefined) return undefined;
      if (maximum === undefined || timestamp > maximum
        || (timestamp === maximum && latest && BigInt(item.receiptId) > BigInt(latest.receiptId))) {
        latest = item;
        maximum = timestamp;
      }
    }
  }
  return latest?.status === 'FAILED' && latest.retryable ? latest : undefined;
}
