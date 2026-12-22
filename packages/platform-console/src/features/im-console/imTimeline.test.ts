import { describe, expect, it } from 'vitest';
import { fixtures } from '../../entities/im/fixtures.test-support';
import { parseEvent } from '../../entities/im/events';
import { parseMessage } from '../../entities/im/messages';
import { applyImEvent, mergeImMessages, emptyImTimeline } from './imTimeline';

const event = (value: Record<string, unknown>) => parseEvent({ ...fixtures.event, ...value });
const message = (value: Record<string, unknown>) => parseMessage({ ...fixtures.message, ...value });
describe('authorized IM timeline', () => {
  it('orders interleaved pages by exact wire sequence across digit boundaries', () => {
    const sequences = ['0', '9', '10', '99', '100', '9007199254740992', '9007199254740993', '9223372036854775807'];
    const rows = sequences.map((sequenceNo, index) => message({ id: String(index + 1), sequenceNo }));
    const first = mergeImMessages(emptyImTimeline(), rows.slice(3).reverse());
    const history = mergeImMessages(first, rows.slice(0, 4).reverse());
    expect(history.messages.map(row => row.sequenceNo)).toEqual(sequences);
  });
  it('indexes visible messages once and holds back previews without treating drafts as published replies', () => {
    const run = '9007199254740993';
    const delta = event({ kind: 'STREAM_DELTA', runId: run, invocationId: '81', attemptNo: 1, text: 'partial', lifecycle: 'ACTIVE' });
    const input = message({ id: '41', role: 'USER', runId: run, sequenceNo: '9007199254740992' });
    const draft = message({ id: '42', role: 'BOT', runId: run, sequenceNo: run, draft: true });
    const other = message({ id: '43', role: 'HUMAN', runId: run, sequenceNo: '9007199254740994', draft: false });
    const first = mergeImMessages(emptyImTimeline(), [input]);
    expect(first.replyByRun.has(run)).toBe(false);
    const streaming = applyImEvent(first, delta);
    expect(streaming.byId).toBe(first.byId);
    expect(streaming.replyByRun).toBe(first.replyByRun);
    expect(streaming.provisional[run].text).toBe('partial');
    const held = mergeImMessages(streaming, [draft]);
    expect(held.byId.get('42')).toBe(draft);
    expect(held.replyByRun.get(run)).toBe('DRAFT');
    expect(held.provisional[run]).toBeUndefined();
    expect(applyImEvent(held, delta)).toBe(held);
    const published = mergeImMessages(held, [other, draft]);
    expect(published.replyByRun.get(run)).toBe('PUBLISHED');
    expect(published.messages.map(row => row.id)).toEqual(['41', '42', '43']);
    const corrected = mergeImMessages(published, [{ ...other, runId: '72' }]);
    expect(corrected.replyByRun.get(run)).toBe('DRAFT');
    expect(corrected.replyByRun.get('72')).toBe('PUBLISHED');
    expect(corrected.byId.get('43')?.runId).toBe('72');
    expect(published.byId.get('43')).toBe(other);
    expect(first.byId.size).toBe(1);
    expect(emptyImTimeline().replyByRun.size).toBe(0);
  });

  it('keeps a published reply authoritative when a later draft belongs to the same run', () => {
    const visible = message({ id: '101', role: 'BOT', runId: '72', sequenceNo: '2', draft: false });
    const draft = message({ id: '102', role: 'BOT', runId: '72', sequenceNo: '3', draft: true });
    const timeline = mergeImMessages(emptyImTimeline(), [draft, visible]);
    expect(timeline.replyByRun.get('72')).toBe('PUBLISHED');
    expect(mergeImMessages(timeline, [visible, draft])).toBe(timeline);
  });

  it('does not flash historical previews when a stream replay is already canonical or withdrawn', () => {
    const timeline = emptyImTimeline();
    for (const lifecycle of ['CANONICAL', 'EXPIRED', 'SOURCE_UNAVAILABLE', 'ABORTED']) {
      expect(applyImEvent(timeline, event({ kind: 'STREAM_STARTED', runId: '72', invocationId: '81', text: null, lifecycle }))).toBe(timeline);
    }
  });
  it('preserves message and timeline identity for unchanged history and event refetches', () => {
    const initial = mergeImMessages(emptyImTimeline(), [message({ id: '100', runId: '72', sequenceNo: '1', draft: false })]);
    const refreshed = mergeImMessages(initial, [message({ id: '100', runId: '72', sequenceNo: '1', draft: false })]);
    expect(refreshed).toBe(initial);
    expect(mergeImMessages(initial, [])).toBe(initial);
    const changed = mergeImMessages(initial, [message({ id: '100', runId: '72', sequenceNo: '1', draft: true })]);
    expect(changed).not.toBe(initial);
    expect(changed.messages[0].draft).toBe(true);
  });
  it('keeps validated text provisional through Run terminal until the actual canonical row arrives', () => {
    let timeline = applyImEvent(emptyImTimeline(), event({ kind: 'STREAM_DELTA', invocationId: '81', runId: '72', attemptNo: 1, text: 'draft', lifecycle: 'ACTIVE' }));
    timeline = applyImEvent(timeline, event({ kind: 'STREAM_VALIDATED', invocationId: '81', runId: '72', text: null, lifecycle: 'VALIDATED' }));
    timeline = applyImEvent(timeline, event({ kind: 'RUN_TERMINAL', runId: '72', text: null, lifecycle: null, state: 'SUCCEEDED' }));
    expect(timeline.messages).toEqual([]);
    expect(timeline.provisional['72'].text).toBe('draft');
    expect(timeline.provisional['72'].status).toBe('WAITING_MESSAGE');
    timeline = mergeImMessages(timeline, [message({ id: '100', runId: '72', sequenceNo: '15', draft: false })]);
    expect(timeline.messages.map((row) => row.id)).toEqual(['100']);
    expect(timeline.provisional['72']).toBeUndefined();
    // A delayed initial history request and buffered stream replay cannot restore provisional content.
    timeline = applyImEvent(timeline, event({ kind: 'STREAM_DELTA', runId: '72', invocationId: '81', text: 'late', lifecycle: 'ACTIVE' }));
    timeline = mergeImMessages(timeline, []);
    expect(timeline.provisional['72']).toBeUndefined();
    expect(timeline.messages).toHaveLength(1);
  });
  it('withdraws source-revoked text, ignores prior attempts and does not treat a held row as final publication', () => {
    let timeline = applyImEvent(emptyImTimeline(), event({ kind: 'STREAM_DELTA', runId: '72', invocationId: '81', attemptNo: 1, text: 'old', lifecycle: 'ACTIVE' }));
    timeline = applyImEvent(timeline, event({ kind: 'STREAM_STARTED', runId: '72', invocationId: '82', attemptNo: 2, text: null, lifecycle: 'ACTIVE' }));
    timeline = applyImEvent(timeline, event({ kind: 'STREAM_DELTA', runId: '72', invocationId: '81', attemptNo: 2, text: 'late old', lifecycle: 'ACTIVE' }));
    expect(timeline.provisional['72'].text).toBe('');
    timeline = applyImEvent(timeline, event({ kind: 'STREAM_DELTA', runId: '72', invocationId: '82', attemptNo: 2, text: 'new', lifecycle: 'ACTIVE' }));
    timeline = applyImEvent(timeline, event({ kind: 'STREAM_ABORTED', runId: '72', invocationId: '82', attemptNo: 2, text: null, lifecycle: 'SOURCE_UNAVAILABLE' }));
    expect(timeline.provisional['72'].text).toBe('');
    expect(timeline.provisional['72'].status).toBe('SOURCE_UNAVAILABLE');
    timeline = mergeImMessages(timeline, [message({ runId: '72', draft: true })]);
    expect(timeline.messages[0].draft).toBe(true);
  });
  it('orders by string sequence, deduplicates rows and replaces a held version only with current fetched data', () => {
    let timeline = mergeImMessages(emptyImTimeline(), [message({ id: '2', sequenceNo: '9007199254740994', draft: true }), message({ id: '1', sequenceNo: '9007199254740993' })]);
    timeline = mergeImMessages(timeline, [message({ id: '2', sequenceNo: '9007199254740994', draft: false })]);
    expect(timeline.messages.map((row) => row.id)).toEqual(['1', '2']);
    expect(timeline.messages[1].draft).toBe(false);
  });
});

it('never revives expired or source-withdrawn provisional content with later deltas or validation', () => {
  for (const lifecycle of ['EXPIRED', 'SOURCE_UNAVAILABLE'] as const) {
    let timeline = applyImEvent(emptyImTimeline(), event({ kind: 'STREAM_DELTA', invocationId: '81', runId: '72', attemptNo: 1, text: 'private draft', lifecycle: 'ACTIVE' }));
    timeline = applyImEvent(timeline, event({ kind: 'STREAM_ABORTED', invocationId: '81', runId: '72', attemptNo: 1, text: null, lifecycle }));
    timeline = applyImEvent(timeline, event({ kind: 'STREAM_DELTA', invocationId: '81', runId: '72', attemptNo: 1, text: 'late private draft', lifecycle: 'ACTIVE' }));
    timeline = applyImEvent(timeline, event({ kind: 'STREAM_VALIDATED', invocationId: '81', runId: '72', attemptNo: 1, text: null, lifecycle: 'VALIDATED' }));
    expect(timeline.provisional['72'].text).toBe('');
    expect(timeline.provisional['72'].status).toBe(lifecycle);
  }
});
