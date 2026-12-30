import type {
  ImContent,
  ImConversation,
  ImDelivery,
  ImDispatch,
  ImMember,
  ImMessage
} from '../../../packages/platform-console/src/entities/im/messages';
import { pendingApproval } from './agentApproval';
import { oneEvent } from './events';
import { imPage, type createImChannels } from './imChannels';
import { conversationEvents } from './imEvents';
import { imOperations } from './imOperations';
import { advance, MockFailure, record, type DemoRequest, type Fields } from './runtime';
import { demoAdminUserId as actor } from './tenants';

const now = () => new Date().toISOString();
const fields = { fileCode: null, fileId: null, bizType: null, bizId: null, filename: null };
const textPart = (text: string) => ({ ...fields, referenceId: null, kind: 'TEXT' as const, text });
const note = (text: string) => ({ parts: [textPart(text)] });
export type ConversationSample = 'review' | 'handoff' | 'archive' | 'team';
type Options = {
  sample?: ConversationSample;
  id: string;
  channelId: string;
  next: () => string;
  directory: ReturnType<typeof createImChannels>;
};

export function imConversation({ id, channelId, next, directory, sample }: Options) {
  const events = conversationEvents();
  const { scope } = directory;
  const conversation: ImConversation = {
    id,
    ...scope,
    channelId,
    externalKey: sample === 'handoff' ? null : 'native:' + crypto.randomUUID(),
    mode: 'BOT',
    handlerId: null,
    sequenceNo: '0',
    activeDispatchId: null,
    createdBy: actor,
    updatedByType: 'SYS_USER',
    updatedBy: actor,
    createdAt: now(),
    updatedAt: now(),
    version: '0'
  };
  const members: ImMember[] = [],
    messages: ImMessage[] = [],
    dispatches: ImDispatch[] = [],
    deliveries: ImDelivery[] = [];
  const history: Fields[] = [],
    citations: Fields[] = [];
  const cards: { actionId: string; messageId: string; approval: ReturnType<typeof pendingApproval> }[] = [];
  const operations = imOperations(next, dispatches, deliveries, cards);
  const accepted = new Map<string, Fields>();
  const timers = new Map<string, number>();
  function audit(action: string, targetId: unknown = null) {
    history.push({ id: next(), ...scope, conversationId: id, action, actorId: actor, targetId, occurredAt: now() });
  }
  function bind(principalId: string, handler: boolean, active: boolean) {
    const previous = members.find((m) => m.principalId === principalId);
    if (!active) {
      if (!previous) throw new MockFailure('当前成员不存在', 400, 'IM_PARTICIPANT_NOT_FOUND');
      Object.assign(previous, { active, handler, unboundBy: actor, unboundAt: now() });
    } else {
      const displayName = String(record(directory.users(), (u) => u.id === principalId).displayName);
      const member = {
        ...scope,
        conversationId: id,
        principalId,
        active,
        handler,
        displayName,
        boundBy: previous?.active ? previous.boundBy : actor,
        unboundBy: null,
        unboundAt: null,
        boundAt: previous?.active ? previous.boundAt : now()
      };
      if (previous) Object.assign(previous, member);
      else members.push({ ...member, id: next(), readAt: null, readBy: null, readSequence: '0' });
    }
    if (principalId !== actor || previous || handler) audit(active ? 'MEMBER_BOUND' : 'MEMBER_REMOVED', principalId);
  }

  const membership = () => members.find((m) => m.principalId === actor && m.active);
  const isMember = () => Boolean(membership());
  const assigned = () =>
    conversation.mode === 'HUMAN' && conversation.handlerId === actor && membership()?.handler === true;
  function visibleMessage(m: ImMessage) {
    return assigned() || (!m.draft && (m.visibility === 'PUBLIC' || m.senderId === actor || m.recipientId === actor));
  }
  const visibleDispatch = (dispatch: ImDispatch) => assigned() || dispatch.requestedBy === actor;
  function requireHandler() {
    if (!assigned()) throw new MockFailure('请先认领会话', 403, 'IM_ASSIGNED_HANDLER_REQUIRED');
  }
  function message(role: ImMessage['role'], content: ImContent, extra: Partial<ImMessage> = {}) {
    const createdAt = now(),
      sequenceNo = String(messages.length + 1);
    const item: ImMessage = {
      id: next(),
      conversationId: id,
      sequenceNo,
      role,
      senderId: role === 'BOT' ? null : actor,
      recipientId: actor,
      visibility: 'RECIPIENT',
      draft: false,
      replyToId: null,
      runId: null,
      content,
      createdAt,
      contentStatus: 'AVAILABLE',
      ...extra
    };
    messages.push(item);
    Object.assign(conversation, { sequenceNo, updatedAt: createdAt });
    events.emit('MESSAGE', { referenceId: item.id, sequence: sequenceNo, runId: item.runId });
    return item;
  }
  function admit(item: ImMessage, running: boolean) {
    const dispatch: ImDispatch = {
      id: next(),
      messageId: item.id,
      requestedBy: item.senderId!,
      state: running ? 'ACTIVE' : 'QUEUED',
      threadId: running ? id : null,
      runId: running ? next() : null,
      cancelRequested: false,
      failureCode: null,
      createdAt: item.createdAt,
      agentState: running ? 'RUNNING' : null
    };
    dispatches.push(dispatch);
    if (running) conversation.activeDispatchId = dispatch.id;
    events.emit('QUEUE', { referenceId: dispatch.id, runId: dispatch.runId, state: dispatch.state });
    return dispatch;
  }
  function deliver(item: ImMessage, dispatch: ImDispatch, state: ImDelivery['state']) {
    const row: ImDelivery = {
      id: next(),
      messageId: item.id,
      dispatchId: dispatch.id,
      state,
      attempts: state === 'HELD' ? 0 : 1,
      unresolvedAcceptance: state === 'UNKNOWN',
      failureCode: state === 'RETRYABLE' ? 'CHANNEL_TIMEOUT' : null,
      nextAttemptAt: null,
      receipt: state === 'ACCEPTED' ? 'demo-' + item.id : null
    };
    deliveries.push(row);
    events.emit('DELIVERY', { referenceId: row.id, state });
    return row;
  }
  function finish(dispatch: ImDispatch, state: ImDispatch['agentState']) {
    window.clearTimeout(timers.get(dispatch.id));
    timers.delete(dispatch.id);
    dispatch.agentState = state;
    dispatch.state = state === 'CANCELLED' ? 'CANCELLED' : 'COMPLETE';
    if (conversation.activeDispatchId === dispatch.id) conversation.activeDispatchId = null;
    events.emit('QUEUE', { referenceId: dispatch.id, state: dispatch.state, runId: dispatch.runId });
    if (state && dispatch.runId) events.emit('RUN_TERMINAL', { runId: dispatch.runId, state });
  }
  function respond(dispatch: ImDispatch, content: ImContent, state: ImDelivery['state'] = 'ACCEPTED') {
    const source = record(messages, (m) => m.id === dispatch.messageId);
    const answer = message('BOT', content, {
      replyToId: source.id,
      recipientId: dispatch.requestedBy,
      runId: dispatch.runId,
      draft: state === 'HELD'
    });
    deliver(answer, dispatch, state);
    finish(dispatch, 'SUCCEEDED');
    return answer;
  }
  function activate(dispatch: ImDispatch) {
    if (!dispatch.runId)
      Object.assign(dispatch, { state: 'ACTIVE', threadId: id, runId: next(), agentState: 'RUNNING' });
    conversation.activeDispatchId = dispatch.id;
    events.emit('QUEUE', { referenceId: dispatch.id, state: 'ACTIVE', runId: dispatch.runId });
    timers.set(
      dispatch.id,
      window.setTimeout(() => {
        const parts = record(messages, (m) => m.id === dispatch.messageId).content!.parts;
        const files = parts.filter((p) => p.filename).map((p) => p.filename);
        const reply = files.length
          ? '已收到附件 ' + files.join('、') + '。演示会话中可以预览文件。'
          : '已收到你的问题。请补充需要核对的资料名称和版本，我会列出需要确认的事项。';
        respond(dispatch, note(reply), conversation.mode === 'BOT' ? 'ACCEPTED' : 'HELD');
        resume();
      }, 2300)
    );
  }
  function resume() {
    const waiting = dispatches.find((d) => d.state === 'QUEUED');
    if (!conversation.activeDispatchId && waiting && conversation.mode === 'BOT') activate(waiting);
  }
  function changeMode(mode: ImConversation['mode'], target?: string) {
    const handlerId = mode === 'HUMAN' ? (target ?? actor) : null;
    if (target) {
      if (
        conversation.mode !== 'HUMAN' ||
        !membership()?.handler ||
        !members.some((m) => m.handler && m.active && m.principalId === target)
      )
        throw new MockFailure('只能转交给有效处理人', 409, 'IM_HANDLER_TRANSFER_DENIED');
    } else {
      const transitions = { BOT: 'WAIT_HUMAN', WAIT_HUMAN: 'HUMAN', HUMAN: 'BOT' };
      if (transitions[conversation.mode] !== mode)
        throw new MockFailure('会话状态已变化，请刷新后重试', 409, 'IM_INVALID_MODE_TRANSITION');
      if (mode === 'HUMAN' && !membership()?.handler)
        throw new MockFailure('当前成员未配置为处理人', 403, 'IM_HANDLER_REQUIRED');
      if (mode === 'BOT') requireHandler();
    }
    Object.assign(conversation, {
      mode,
      handlerId,
      updatedAt: now(),
      version: String(Number(conversation.version) + 1)
    });
    audit(target ? 'HUMAN_TRANSFERRED' : 'MODE_' + mode, target);
    events.emit('MODE', { state: mode, referenceId: handlerId });
    resume();
    return conversation;
  }
  function send(body: Fields, human: boolean) {
    if (human) requireHandler();
    else directory.requireNative(channelId);
    const key = String(body.messageKey);
    const saved = accepted.get(key);
    if (saved) return { ...saved, replayed: true };
    const content = body.content as ImContent;
    if (!content?.parts.length) throw new MockFailure('消息不能为空');
    if (human) {
      const dispatch = record(dispatches, (d) => d.id === body.recipientDispatchId);
      const reply = message('HUMAN', content, { recipientId: dispatch.requestedBy, replyToId: dispatch.messageId });
      const delivery = deliver(reply, dispatch, 'ACCEPTED');
      if (dispatch.state === 'QUEUED') finish(dispatch, null);
      audit('HUMAN_REPLIED', reply.id);
      accepted.set(key, {
        messageId: reply.id,
        deliveryId: delivery.id,
        sequenceNo: reply.sequenceNo,
        state: delivery.state,
        replayed: false
      });
    } else {
      const source = message('USER', content, {
        replyToId: body.replyToId as string | null,
        visibility: body.visibility as ImMessage['visibility'],
        recipientId: body.visibility === 'PUBLIC' ? null : actor
      });
      const dispatch = admit(source, conversation.mode === 'BOT' && !conversation.activeDispatchId);
      if (dispatch.runId) activate(dispatch);
      accepted.set(key, {
        messageId: source.id,
        dispatchId: dispatch.id,
        sequenceNo: source.sequenceNo,
        state: dispatch.state,
        mode: conversation.mode,
        automaticExecutionPaused: conversation.mode !== 'BOT',
        replayed: false
      });
    }
    return accepted.get(key)!;
  }
  function run(body: Fields, human: boolean) {
    const props = (body.forwardedProps as Fields).saasforge as Fields;
    const content = (body.messages as Fields[])[0].content;
    const parts = Array.isArray(content) ? content.map((part) => textPart(part.text)) : [];
    const receipt = send(
      { ...props, messageKey: body.runId, content: { parts: [...parts, ...((props.attachments as Fields[]) ?? [])] } },
      human
    );
    return oneEvent({
      type: 'RUN_STARTED',
      threadId: id,
      runId: body.runId,
      metadata: { 'saasforge.im': { accepted: receipt } }
    });
  }

  function readState() {
    const member = record(members, (m) => m.principalId === actor);
    const visible = messages.filter(visibleMessage);
    return {
      conversationId: id,
      readSequence: member.readSequence,
      latestVisibleSequence: visible.at(-1)?.sequenceNo ?? '0',
      unreadCount: String(
        visible.filter((m) => Number(m.sequenceNo) > Number(member.readSequence) && m.senderId !== actor).length
      )
    };
  }
  function windowOfMessages(params: URLSearchParams, lookup?: string) {
    const list = messages.filter(visibleMessage);
    if (lookup) return [record(list, (m) => m.id === lookup)];
    const limit = Number(params.get('limit') || 20);
    const before = Number(params.get('before'));
    if (params.has('before')) return list.filter((m) => !before || Number(m.sequenceNo) < before).slice(-limit);
    return imPage(list, params, 'sequenceNo');
  }
  function snapshot(entries: ImMessage[]) {
    return {
      type: 'MESSAGES_SNAPSHOT',
      messages: entries.map((m) => ({
        id: m.id,
        role: m.role === 'USER' ? 'user' : 'assistant',
        content: '',
        metadata: { 'saasforge.im': m }
      }))
    };
  }
  function approve(target: string, action: string, body: Fields) {
    requireHandler();
    const card = record(cards, (c) => c.actionId === target);
    if (action === 'preview') return card.approval.preview();
    if (action !== 'decision') return;
    const result = card.approval.decide(body.decision, body.reason);
    if (result.changed) {
      audit('ACTION_CLAIMED', target);
      events.emit('ACTION', { referenceId: target, state: result.detail.approval.status });
      const dispatch = record(dispatches, (d) => d.runId === result.detail.approval.runId);
      respond(
        dispatch,
        note(body.decision === 'APPROVE' ? '审批已通过，已在演示会话中登记待办。' : '审批已拒绝，没有登记待办。')
      );
      resume();
    }
    return result;
  }
  function retry(target: string) {
    requireHandler();
    const entry = record(deliveries, (d) => d.id === target);
    if (!['RETRYABLE', 'UNKNOWN'].includes(entry.state) || entry.attempts >= 5)
      throw new MockFailure('当前投递不可重试', 409);
    Object.assign(entry, {
      state: 'ACCEPTED',
      attempts: entry.attempts + 1,
      failureCode: null,
      unresolvedAcceptance: false,
      receipt: 'demo-' + target
    });
    events.emit('DELIVERY', { referenceId: target, state: entry.state });
    return null;
  }
  function handle(request: DemoRequest) {
    const { path, body, params, method } = request;
    const [, , resource, target, action, operation, reference] = path.split('/');
    if (resource === 'messages') {
      const m = record(messages, (m) => m.id === target && visibleMessage(m));
      if (action === 'feedback') return operations.feedback(m, request);
      if (action === 'diagnostics') return operations.diagnostics(m, params);
      return m;
    }
    if (resource === 'actions') return approve(target, action, body);
    if (resource === 'deliveries' && action === 'retry') return retry(target);
    if (resource !== 'conversations') return;
    if (!action) return conversation;
    if (action === 'ag-ui') {
      if (operation === 'stream') return events.stream(request);
      if (operation === 'events') return events.page(params);
      if (operation === 'messages') return snapshot(windowOfMessages(params, reference));
      if (operation === 'runs' || operation === 'human-replies') return run(body, operation === 'human-replies');
      return;
    }
    if (action === 'history') {
      requireHandler();
      return imPage(history, params);
    }
    if (action === 'read-state') return readState();
    if (action === 'read') {
      const member = record(members, (m) => m.principalId === actor);
      member.readSequence = String(
        Math.max(
          Number(member.readSequence),
          Math.min(Number(body.sequence), Number(readState().latestVisibleSequence))
        )
      );
      member.readBy = actor;
      member.readAt = now();
      return member.readSequence;
    }
    if (action === 'members') {
      if (method === 'GET') return imPage(members, params);
      bind(String(body.principalId), !!body.handler, !!body.active);
      return null;
    }
    if (action === 'mode' || action === 'transfer') {
      advance(conversation.version, body.version);
      return action === 'mode'
        ? changeMode(body.mode as ImConversation['mode'])
        : changeMode('HUMAN', String(body.handlerId));
    }
    if (action === 'dispatches') {
      if (!operation) return imPage(dispatches.filter(visibleDispatch), params);
      const dispatch = record(dispatches, (d) => d.id === operation && visibleDispatch(d));
      if (reference === 'cancel') {
        if (!['ACTIVE', 'QUEUED', 'CLAIMED'].includes(dispatch.state)) throw new MockFailure('该调度已经结束', 409);
        dispatch.cancelRequested = true;
        finish(dispatch, 'CANCELLED');
        for (const card of cards.filter((c) => c.approval.detail.approval.runId === dispatch.runId))
          card.approval.detail.approval.status = 'CANCELLED';
        audit('CANCEL_REQUESTED', operation);
        resume();
        return null;
      }
    }
    if (action === 'messages' && reference === 'publish') {
      requireHandler();
      const m = record(messages, (m) => m.id === operation && m.draft);
      m.draft = false;
      Object.assign(
        record(deliveries, (d) => d.messageId === operation),
        { state: 'ACCEPTED', receipt: 'demo-' + operation, attempts: 1 }
      );
      audit('DRAFT_PUBLISHED', operation);
      events.emit('MESSAGE', { referenceId: operation, sequence: m.sequenceNo });
      return null;
    }
    if (action === 'messages' && method === 'GET') return windowOfMessages(params);
    if (action === 'messages' || action === 'human-replies') return send(body, action === 'human-replies');
    if (action === 'delivery-diagnostics') {
      requireHandler();
      return imPage(deliveries, params);
    }
    if (action === 'deliveries') {
      const visible = new Set(dispatches.filter(visibleDispatch).map((d) => d.id));
      return imPage(
        deliveries.filter((d) => visible.has(d.dispatchId)),
        params
      );
    }
    if (action === 'operations') {
      requireHandler();
      return operations.overview(id, history);
    }
    if (action === 'actions') {
      const rows = cards.map(
        ({
          actionId,
          messageId,
          approval: {
            detail: { approval: a }
          }
        }) => ({
          actionId,
          messageId,
          runId: a.runId,
          approvalId: a.approvalId,
          expiresAt: a.expiresAt,
          used: a.status !== 'PENDING'
        })
      );
      return imPage(operation === 'discover' ? rows.filter((r) => !r.used) : rows, params, 'actionId');
    }
    if (action === 'citations') return record(citations, (c) => c.id === operation);
    if (action === 'events') return events.facts(params);
  }

  audit('CREATED', id);
  bind(actor, sample === 'review' || sample === 'handoff' || sample === 'team', true);
  if (sample === 'archive') {
    respond(
      admit(message('USER', note('请确认第 ' + id + ' 号资料的归档进度。')), true),
      note('资料已复核，归档清单已更新。')
    );
    members[0].readSequence = conversation.sequenceNo;
  }
  if (sample === 'team') {
    for (const user of directory.users().slice(1, 22)) bind(user.id, user.id === '1002', true);
    for (const [i, member] of members.entries()) {
      const question = '请复核第 ' + (i + 1) + ' 页资料的提交人和日期。';
      const response = '第 ' + (i + 1) + ' 页已核对，提交人和提交日期齐全。';
      const input = message('USER', note(question), {
        visibility: 'PUBLIC',
        recipientId: null,
        senderId: member.principalId
      });
      respond(admit(input, true), note(response));
    }
    changeMode('WAIT_HUMAN');
    changeMode('HUMAN');
  }
  if (sample === 'review' || sample === 'handoff') {
    bind('1002', true, true);
    if (sample === 'review') {
      for (const [question, answer] of [
        ['请帮我核对本周的资料。', '好的，先确认资料清单。'],
        ['要检查哪些内容？', '请核对标题、来源、版本和更新时间。'],
        ['这次需要检查两个版本。', '建议保留两个版本的原文，标注差异。'],
        ['日期应该怎么写？', '使用年、月、日标记生效日期。'],
        ['来源可以是内部文档吗？', '可以，请确认团队具有阅读权限。'],
        ['附件也需要单独记录吗？', '需要，请在清单里列出文件名。'],
        ['图片里有重复的内容。', '请保留清晰的原图并备注重复页。'],
        ['记录差异时需要什么信息？', '建议记录页码、变更前后内容、复核人。'],
        ['还需要谁确认？', '可以请资料负责人和复核人一起确认。'],
        ['核对完了怎么归档？', '将清单和最终版本放在同一目录。']
      ])
        respond(admit(message('USER', note(question)), true), note(answer));
      const sourceId = next();
      const answer = respond(admit(message('USER', note('帮我整理一下提交前的检查项。')), true), {
        parts: [
          textPart('请检查资料版本、复核人和提交日期，确认附件与清单一致。'),
          { ...fields, kind: 'CITATION', text: null, referenceId: sourceId }
        ]
      });
      operations.recordReview(answer);
      citations.push({
        id: sourceId,
        runId: answer.runId,
        messageId: answer.id,
        sourceReference: 'demo:checklist/v2',
        kind: 'EXTERNAL_DOCUMENT',
        title: '资料提交清单',
        text: '提交前核对版本号和复核人，填写提交日期，并逐一核验附件。'
      });
      members[0].readSequence = '20';
    } else {
      const fromTeam = (text: string) => message('USER', note(text), { senderId: '1002', recipientId: '1002' });
      respond(admit(fromTeam('请核对材料状态。'), true), note('已完成清单核对。'), 'RETRYABLE');
      respond(admit(fromTeam('提交时需要填写日期吗？'), true), note('需要填写资料的实际提交日期。'), 'HELD');
      const job = admit(fromTeam('请给资料负责人登记一条复核待办。'), true);
      job.agentState = 'WAITING_APPROVAL';
      const actionId = next();
      const request = message(
        'BOT',
        {
          parts: [
            textPart('登记复核待办前需要审批。'),
            { ...fields, kind: 'ACTION', text: null, referenceId: actionId }
          ]
        },
        { runId: job.runId, replyToId: job.messageId }
      );
      const approval = pendingApproval(next(), job.runId!, 'task.create', { title: '复核资料清单', assignee: '周宁' });
      cards.push({ actionId, messageId: request.id, approval });
      events.emit('ACTION', { referenceId: actionId, runId: job.runId, state: 'PENDING' });
      changeMode('WAIT_HUMAN');
      changeMode('HUMAN');
    }
  }
  return {
    conversation,
    messages,
    deliveries,
    cards,
    isMember,
    requireHandler,
    handle,
    close() {
      timers.forEach((t) => window.clearTimeout(t));
      timers.clear();
    }
  };
}
