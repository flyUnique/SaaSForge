import { MockFailure, type DemoRequest, type Fields } from './runtime';

// A preview opened in a new tab can read the published mock version from its
// owning tab. Never persist drafts or credentials in shared browser storage.
export function createShareSession(prefix = 'demo-') {
  const channels = new Map<string, BroadcastChannel>();

  function publish(code: string, read: (query?: Fields) => unknown, submit?: (payload: Fields) => unknown) {
    const previous = channels.get(code);
    previous?.close();
    const token = prefix + crypto.randomUUID();
    const channel = new BroadcastChannel(token);
    channels.set(code, channel);
    channel.onmessage = ({ data }) => {
      if (data?.type !== 'read' && !(data?.type === 'submit' && submit)) return;
      try {
        const value = data.type === 'submit' ? submit!(data.query) : read(data.query);
        channel.postMessage({ type: 'result', id: data.id, value });
      } catch {
        channel.postMessage({ type: 'result', id: data.id, error: '该演示版本已失效，请重新分享' });
      }
    };
    return token;
  }

  function close() {
    channels.forEach((channel) => channel.close());
    channels.clear();
  }

  return { publish, close };
}

export function loadSharedPreview({ path, method, body }: DemoRequest) {
  const match = path.match(/^\/public\/share-links\/(demo-[0-9a-f-]{36})\/bi-dashboard(\/query)?$/);
  if (!match || method !== (match[2] ? 'POST' : 'GET')) return undefined;
  return readShare(match[1], match[2] ? body : undefined).catch((error) => {
    if (!(error instanceof MockFailure)) throw error;
    throw new MockFailure('分享已失效或当前授权已变更，请重新创建分享。', 404, 'SHARE_LINK_UNAVAILABLE');
  });
}

export function readShare(token: string, query?: Fields) {
  return send(token, 'read', query);
}

export function submitShare(token: string, payload: Fields) {
  return send(token, 'submit', payload);
}

function send(token: string, type: 'read' | 'submit', query?: Fields) {
  return new Promise((resolve, reject) => {
    const channel = new BroadcastChannel(token);
    const id = crypto.randomUUID();
    const timeout = window.setTimeout(() => {
      channel.close();
      reject(new MockFailure('请在原型演示会话中重新生成分享链接', 410));
    }, 2000);
    channel.onmessage = ({ data }) => {
      if (data.type !== 'result' || data.id !== id) return;
      clearTimeout(timeout);
      channel.close();
      if (data.error) reject(new MockFailure(data.error, 410));
      else resolve(data.value);
    };
    channel.postMessage({ type, id, query });
  });
}
