import type { PublicationAccess } from './intelligencePublication';
import type { createMessaging } from './messaging';
import { MockFailure, pageOf } from './runtime';

// The binding catalog uses ILIKE '%' || keyword || '%' on code and name.
// Match Unicode characters without compiling the user's input as a regular expression.
function targetFilter(keyword: string | null) {
  if (!keyword) return () => true;
  const query = keyword.toLowerCase();
  if (!/[%_\\]/.test(query)) return (value: string) => value.toLowerCase().includes(query);
  const pattern = ('%' + query + '%').match(/\\.|./gsu) ?? [];
  return (value: string) => {
    const chars = Array.from(value.toLowerCase());
    const matches = new Array<boolean>(chars.length + 1).fill(false);
    matches[0] = true;
    for (const token of pattern) {
      if (token === '%') {
        for (let i = 1; i <= chars.length; i++) matches[i] ||= matches[i - 1];
      } else {
        const literal = token.startsWith('\\') ? token.slice(1) : token;
        for (let i = chars.length; i > 0; i--) {
          matches[i] = matches[i - 1] && (token === '_' || literal === chars[i - 1]);
        }
        matches[0] = false;
      }
    }
    return matches[chars.length];
  };
}

// Bind permissions to the current session. The messaging catalog itself is shared by the application.
export function createNotificationMqTargets(
  messaging: ReturnType<typeof createMessaging>,
  canAccess: PublicationAccess
) {
  function canSelect() {
    if (!canAccess('notification:message:manage', false)) {
      throw new MockFailure('没有管理通知的权限', 403, 'NOTIFICATION_TARGET_FORBIDDEN');
    }
    return canAccess('messaging:binding:use', false);
  }

  function options(params: URLSearchParams) {
    const canSelectTarget = canSelect();
    const { targets, selectedTarget, ...defaults } = messaging.deliveryOptions(params.get('selectedCode'));
    const matches = targetFilter(params.get('keyword'));
    const available = canSelectTarget ? targets.filter((item) => matches(item.code) || matches(item.name)) : [];
    return {
      ...pageOf(available, params),
      ...defaults,
      canSelectTarget,
      selectedTarget: canSelectTarget ? selectedTarget : null
    };
  }

  function planDelivery(code?: unknown) {
    if (code != null && !canSelect()) {
      throw new MockFailure('没有指定 MQ 目标的使用权限', 403, 'NOTIFICATION_TARGET_FORBIDDEN');
    }
    return messaging.planDelivery(code);
  }

  return { options, planDelivery };
}
