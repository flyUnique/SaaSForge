import { parseContent, type ImMember } from '../../entities/im/messages';
import { id, long } from '../../shared/api/wire';
import { agentContentText } from '../agent-console/agentMessageText';

/** Unwrap only the simple answer envelope; preserve user text and structured records. */
export function imMessageText(text: string, role: string): string {
  if (role !== 'BOT') return text;
  try {
    const value: unknown = JSON.parse(text);
    if (value && typeof value === 'object' && !Array.isArray(value) && Object.keys(value).length === 1
      && (('answer' in value && typeof value.answer === 'string') || ('text' in value && typeof value.text === 'string'))) return agentContentText(value);
  } catch { /* Ordinary prose is already display text. */ }
  return text;
}

/** Preserve the first match in the server's page order, even across overlapping pages. */
export function imFirstBy<T>(rows: readonly T[], key: (row: T) => string): ReadonlyMap<string, T> {
  const result = new Map<string, T>();
  for (const row of rows) {
    const id = key(row);
    if (!result.has(id)) result.set(id, row);
  }
  return result;
}

export function indexImMembers(members: readonly ImMember[]) {
  const nameCount = new Map<string | null, number>();
  for (const { displayName } of members) nameCount.set(displayName, (nameCount.get(displayName) ?? 0) + 1);
  return { byPrincipal: imFirstBy(members, member => member.principalId), nameCount };
}

function lastCursor<T>(rows: readonly T[], previous: string, select: (row: T) => string): string {
  return rows.length ? long(select(rows[rows.length - 1])) : long(previous);
}
/** APIs return bounded arrays, without hasMore. Keep loading from the actual last row's cursor;
 * an empty next page is authoritative exhaustion. Never raise the production limit to skip paging. */
export const imCursors = {
  // A one-row seek is not a lookup. Always verify the returned ID as well.
  target: (value: string) => ({ after: (BigInt(id(value)) - BigInt(1)).toString(), limit: 1 }),
  routes: (rows: readonly { aliasId: string }[], previous: string) => lastCursor(rows, previous, (r) => id(r.aliasId)),
  messages: (rows: readonly { sequenceNo: string }[], previous: string) => lastCursor(rows, previous, (r) => r.sequenceNo),
  actions: (rows: readonly { actionId: string }[], previous: string) => lastCursor(rows, previous, (r) => id(r.actionId)),
  ids: (rows: readonly { id: string }[], previous: string) => lastCursor(rows, previous, (r) => id(r.id))
};
/** Watermark distance, not the count of currently visible unread messages. */
export function unreadSequenceGap(sequenceNo: string, readSequence: string): string {
  const difference = BigInt(long(sequenceNo)) - BigInt(long(readSequence));
  return (difference > BigInt('0') ? difference : BigInt('0')).toString();
}
/** A saved composer request is narrower than historical messages, which can include actions and citations. */
export function parseImOutgoingContent(value: unknown) {
  const content = parseContent(value);
  if (content.parts.some(part => part.kind !== 'TEXT' && part.kind !== 'ATTACHMENT')) {
    throw new Error('原消息包含无法发送的内容');
  }
  return content;
}

export function imTextContent(text: string) {
  return parseContent({ parts: [{ kind: 'TEXT', text, fileCode: null, fileId: null, bizType: null, bizId: null, referenceId: null, filename: null }] });
}
