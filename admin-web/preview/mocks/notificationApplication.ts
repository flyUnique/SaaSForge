import type { DescribeUpload } from './notificationEmail';
import { notificationSamples } from './notificationSamples';
import { createNotificationTemplates } from './notificationTemplates';
import { type Fields, MockFailure } from './runtime';

export function createNotificationApplication(appId: string) {
  let seq = 11900;
  const next = () => String(++seq);
  function scope(owner: string | null) {
    const { templates, rules } = notificationSamples(appId, owner, next);
    const ruleHistory = new Map<string, Fields[]>(rules.map((row) => [String(row.id), [{ ...row }]]));
    return { templates, rules, ruleHistory };
  }

  const shared = scope(null);
  const tenants = new Map<string, ReturnType<typeof scope>>();
  const uploads = new Map<string, DescribeUpload>();
  function forTenant(tenantId: string, describe: DescribeUpload) {
    const local = tenants.get(tenantId) ?? scope(tenantId);
    tenants.set(tenantId, local);
    uploads.set(tenantId, describe);
    function metadata(owner: string | null) {
      if (owner === null) return shared;
      if (owner !== tenantId) throw new MockFailure('当前租户不可访问该消息配置', 404);
      return local;
    }
    const catalog = createNotificationTemplates(appId, (owner) => metadata(owner).templates, next);

    // Only static images and attachments bound to a shared template may use its uploader's storage.
    const sharedFile: DescribeUpload = (code, binding) => {
      if (binding.bizType !== 'message_template' || !shared.templates.some((row) => row.id === binding.bizId)) return;
      for (const lookup of uploads.values()) {
        const file = lookup(code, binding);
        if (file) return file;
      }
    };

    return { appId, next, metadata, catalog, sharedFile, describe, tenantId };
  }
  return { forTenant };
}

export type NotificationCatalog = ReturnType<ReturnType<typeof createNotificationApplication>['forTenant']>;
