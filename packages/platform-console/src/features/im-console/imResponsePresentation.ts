import type { ImDispatch } from '../../entities/im/messages';
import { imMessageText } from './imHelpers';

/** Decode only the known answer string while its envelope is still arriving. */
export function imProvisionalText(source: string): string {
  if (!source.trimStart().startsWith('{')) return source;
  try { JSON.parse(source); return imMessageText(source, 'BOT'); } catch { /* Partial envelope. */ }
  const prefix = /^\s*\{\s*"(?:answer|text)"\s*:\s*"/.exec(source);
  if (!prefix) return '';
  let text = '';
  for (let i = prefix[0].length; i < source.length; i++) {
    const char = source[i];
    if (char === '"') break;
    if (char !== '\\') { text += char; continue; }
    const length = source[i + 1] === 'u' ? 6 : 2;
    if (i + length > source.length) break;
    try { text += JSON.parse(`"${source.slice(i, i + length)}"`) as string; }
    catch { break; }
    i += length - 1;
  }
  return text;
}

/** Durable queue/run facts; a visible published reply supersedes stale queue metadata. */
export function imResponseStatus(dispatch: ImDispatch | undefined, mode: string | undefined, published: boolean): string {
  if (!dispatch) return '';
  if (dispatch.state === 'CANCELLED' || dispatch.agentState === 'CANCELLED') return '已取消';
  if (dispatch.state === 'FAILED' || dispatch.agentState === 'FAILED' || dispatch.agentState === 'EXPIRED') return '处理失败，请查看会话详情';
  if (published || dispatch.state === 'COMPLETE') return '';
  if (dispatch.cancelRequested || dispatch.agentState === 'CANCEL_REQUESTED') return '正在取消';
  if (dispatch.agentState === 'WAITING_APPROVAL') return '等待审批';
  if (dispatch.agentState === 'SUCCEEDED') return '回复正在同步';
  if (mode && mode !== 'BOT') return '等待人工处理';
  if (dispatch.state === 'QUEUED') return '排队中';
  return 'Agent 正在回复';
}
