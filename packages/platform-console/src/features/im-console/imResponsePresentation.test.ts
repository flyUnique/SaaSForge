import { expect, it } from 'vitest';
import { imProvisionalText, imResponseStatus } from './imResponsePresentation';
import { fixtures } from '../../entities/im/fixtures.test-support';
import { parseDispatch } from '../../entities/im/messages';

it.each([
  ['{"ans', ''],
  ['{"answer":"你好', '你好'],
  ['{"answer":"第一行\\n**第二行**\\', '第一行\n**第二行**'],
  ['{"text":"转义\\"引号\\"与\\u4f60\\u5', '转义"引号"与你'],
  ['{"answer":"**完整回复**"}', '**完整回复**'],
  ['普通 **Markdown** 回复', '普通 **Markdown** 回复'],
  ['{"answer":"正文","count":2}', '{"answer":"正文","count":2}']
])('presents partial answer envelopes without exposing JSON syntax: %s', (source, expected) => {
  expect(imProvisionalText(source)).toBe(expected);
});

it.each([
  ['QUEUED', null, 'BOT', false, '排队中'],
  ['QUEUED', null, 'HUMAN', false, '等待人工处理'],
  ['ACTIVE', 'RUNNING', 'BOT', false, 'Agent 正在回复'],
  ['ACTIVE', 'WAITING_APPROVAL', 'BOT', false, '等待审批'],
  ['ACTIVE', 'SUCCEEDED', 'BOT', false, '回复正在同步'],
  ['FAILED', 'FAILED', 'BOT', false, '处理失败，请查看会话详情'],
  ['CANCELLED', 'CANCELLED', 'BOT', false, '已取消'],
  ['COMPLETE', 'FAILED', 'BOT', false, '处理失败，请查看会话详情'],
  ['COMPLETE', 'EXPIRED', 'BOT', false, '处理失败，请查看会话详情'],
  ['COMPLETE', 'CANCELLED', 'BOT', false, '已取消'],
  ['COMPLETE', 'SUCCEEDED', 'BOT', false, ''],
  ['ACTIVE', 'RUNNING', 'BOT', true, '']
])('presents current response state and clears it after publication: %s/%s', (state, agentState, mode, published, expected) => {
  expect(imResponseStatus(parseDispatch({ ...fixtures.dispatch, state, agentState }), mode, published)).toBe(expected);
});
