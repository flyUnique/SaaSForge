import { describe, expect, it } from 'vitest';
import { fixtures, id, preview, textContent } from './fixtures.test-support';

describe('IM web contracts', () => {
  it('keeps citation evidence ID distinct from the reusable source marker', async () => {
    const { parseCitation } = await import('./messages');
    expect(parseCitation(fixtures.citation)).toEqual(fixtures.citation);
    expect(parseCitation(fixtures.citation).sourceReference).toBe('external:document/policy#revision-2');
    for (const field of ['id', 'runId', 'messageId', 'sourceReference']) {
      expect(() => parseCitation({ ...fixtures.citation, [field]: 9007199254740992 })).toThrow();
    }
  });
  it('retains every nullable field, string Long and exact text from the message wire contract', async () => {
    const { parseMessage } = await import('./messages');
    expect(parseMessage(JSON.parse(JSON.stringify(fixtures.message)))).toEqual(fixtures.message);
    expect(() => parseMessage({ ...fixtures.message, id: Number(id) })).toThrow();
    expect(() => parseMessage({ ...fixtures.message, draft: 'false' })).toThrow();
    expect(() => parseMessage({ ...fixtures.message, contentStatus: 'AVAILABLE', content: null })).toThrow();
    expect(() => parseMessage({ ...fixtures.message, contentStatus: 'UNAVAILABLE', content: textContent })).toThrow();
    expect(parseMessage({ ...fixtures.message, contentStatus: 'UNAVAILABLE', content: null }).content).toBeNull();
  });
  it('rejects cross-kind attachment and citation ambiguity without trimming original text', async () => {
    const { parseContent } = await import('./messages');
    expect(parseContent(textContent)).toEqual(textContent);
    expect(() => parseContent({ parts: [{ ...textContent.parts[0], referenceId: id }] })).toThrow();
    expect(() => parseContent({ parts: [{ ...textContent.parts[0], kind: 'CITATION', text: null, referenceId: Number(id) }] })).toThrow();
  });
  it('keeps Run outcomes separate from dispatch and UNKNOWN delivery and preserves missing metrics', async () => {
    const { parseOperations, parseDiagnostics } = await import('./operations');
    expect(parseOperations(fixtures.operations)).toEqual(fixtures.operations);
    expect(parseDiagnostics(fixtures.diagnostics)).toEqual(fixtures.diagnostics);
    expect(() => parseOperations({ ...fixtures.operations, runs: { ...fixtures.operations.runs, total: '3' } })).toThrow();
  });
  it('accepts the real redacted approval argument shape', async () => {
    const { parseActionPreview } = await import('./actions');
    expect(parseActionPreview({ ...preview, arguments: '[redacted]' }).arguments).toBe('[redacted]');
  });
  it('preserves grant requesters in approval previews', async () => {
    const { parseActionPreview } = await import('./actions');
    expect(parseActionPreview({ ...preview, requesterType: 'GRANT' }).requesterType).toBe('GRANT');
  });
  it('rejects a draft binding that does not belong to its returned draft', async () => {
    const { parseDraft } = await import('./messages');
    expect(() => parseDraft({ ...fixtures.draft, bizId: '1' })).toThrow();
  });
  it('rejects a withdrawn stream source that still claims readable text', async () => {
    const { parseEvent } = await import('./events');
    expect(() => parseEvent({ ...fixtures.event, lifecycle: 'SOURCE_UNAVAILABLE' })).toThrow();
  });
  it('requires explicit nulls, real enums and canonical string cursors', async () => {
    const { parseEvent } = await import('./events');
    expect(parseEvent(fixtures.event)).toEqual(fixtures.event);
    for (const patch of [{ cursor: Number(id) }, { attemptNo: '2' }, { lifecycle: 'SUCCESS' }, { state: undefined }, { sequence: '-1' }, { cursor: '9223372036854775808' }]) {
      expect(() => parseEvent({ ...fixtures.event, ...patch })).toThrow();
    }
  });
  it('rejects replay pages whose cursor would skip or reorder applied events', async () => {
    const { parseEventPage } = await import('./events');
    expect(() => parseEventPage({ items: [fixtures.event], nextCursor: '0', hasMore: false })).toThrow();
    expect(() => parseEventPage({ items: [fixtures.event, fixtures.event], nextCursor: id, hasMore: true })).toThrow();
  });

  it('retains actual resource units and refuses an invented merged token or money unit', async () => {
    const { parseDiagnostics } = await import('./operations');
    expect(parseDiagnostics(fixtures.diagnostics).settledUsage[0].unit).toBe('INPUT_TOKEN');
    expect(() => parseDiagnostics({ ...fixtures.diagnostics, settledUsage: [{ unit: 'TOKEN', amount: 1, entryCount: '1' }] })).toThrow();
  });

});
