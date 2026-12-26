import { expect, it } from 'vitest';
import { providerConfigurationIssue } from './providerConfiguration';

it('matches the optional DingTalk card template ID limits', () => {
  const check = (card_template_id: string) => providerConfigurationIssue('dingtalk', { card_template_id }, []);
  expect(providerConfigurationIssue('dingtalk', {}, [])).toBeUndefined();
  expect(check('!'.repeat(127) + '~')).toBeUndefined();
  for (const value of ['card template', '审批', 'c'.repeat(129)]) {
    expect(check(value)?.field).toBe('card_template_id');
  }
});

it('restricts Yunzhijia to its chat and applies the group limits independently of credential changes', () => {
  const check = (groups: string[]) => providerConfigurationIssue('yunzhijia', { chat_id: 'chat' }, groups);
  expect(check(['chat'])).toBeUndefined();
  for (const groups of [[], ['other'], ['chat', 'other']]) expect(check(groups)?.field).toBe('allowedGroups');
  expect(providerConfigurationIssue('mattermost', {}, [])?.field).toBe('allowedGroups');
  expect(providerConfigurationIssue('telegram', {}, [])).toBeUndefined();
  const groups = Array.from({ length: 100 }, (_, i) => String(i).padEnd(256, 'x'));
  expect(providerConfigurationIssue('telegram', {}, groups)).toBeUndefined();
  expect(providerConfigurationIssue('telegram', {}, [...groups, '101'])?.field).toBe('allowedGroups');
  expect(providerConfigurationIssue('telegram', {}, ['a'.repeat(257)])?.field).toBe('allowedGroups');
});
