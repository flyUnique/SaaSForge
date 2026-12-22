import { expect, it } from 'vitest';
import { fixtures, id } from '../../entities/im/fixtures.test-support';
import { imCursors, imFirstBy, imTextContent, indexImMembers, unreadSequenceGap } from './imHelpers';

it('preserves the first authorized match, exact IDs and repeated display names', () => {
  const first = { ...fixtures.member, principalId: '9007199254740992', displayName: '重复名' };
  const other = { ...first, principalId: '9007199254740993' };
  const { byPrincipal, nameCount } = indexImMembers([first, other, { ...first, displayName: null }]);
  expect(byPrincipal.get(first.principalId)).toBe(first);
  expect(byPrincipal.get(other.principalId)).toBe(other);
  expect(nameCount.get(first.displayName)).toBe(2);
  expect(nameCount.get(null)).toBe(1);
  const dispatch = { messageId: other.principalId, state: 'ACTIVE' };
  expect(imFirstBy([dispatch, { ...dispatch, state: 'COMPLETE' }], row => row.messageId).get(other.principalId)).toBe(dispatch);
});
it('uses actual alias/message-sequence/action cursors and never coerces a Snowflake ID', () => {
  expect(imCursors.routes([fixtures.route], '0')).toBe(id);
  expect(imCursors.messages([fixtures.message], '0')).toBe('2');
  expect(imCursors.actions([fixtures.card], '0')).toBe(id);
  expect(imCursors.ids([fixtures.member], '0')).toBe(id);
  expect(imCursors.target('1')).toEqual({ after: '0', limit: 1 });
  expect(imCursors.target('9223372036854775807')).toEqual({ after: '9223372036854775806', limit: 1 });
  expect(() => imCursors.target('0')).toThrow();
  expect(imCursors.messages([], '9223372036854775806')).toBe('9223372036854775806');
  expect(unreadSequenceGap('9007199254740995', '9007199254740993')).toBe('2');
  expect(unreadSequenceGap('2', '3')).toBe('0');
  expect(imTextContent('  原文\n')).toEqual(fixtures.message.content);
});
