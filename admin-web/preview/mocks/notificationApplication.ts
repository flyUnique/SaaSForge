import type { DescribeUpload } from './notificationEmail';
import type { StaticFiles } from './notificationReleaseContent';
import { notificationSamples } from './notificationSamples';
import { createNotificationTemplates } from './notificationTemplates';
import { type Fields, MockFailure } from './runtime';

export function createNotificationApplication(appId: string) {
  let seq = 11900;
  const next = () => String(++seq);
  function scope(owner: string | null) {
    const { templates, rules } = notificationSamples(appId, owner, next);
    const ruleHistory = new Map<string, Fields[]>(rules.map((row) => [String(row.id), [{ ...row }]]));
    const publishedRules = new Set(rules.map((rule) => String(rule.publishedRevisionId)));
    return { templates, rules, ruleHistory, publishedRules, installedFiles: new Map<string, StaticFiles>() };
  }

  const shared = scope(null);
  const tenants = new Map<string, ReturnType<typeof scope>>();
  const uploads = new Map<string, DescribeUpload>();
  function forTenant(tenantId: string, upload: DescribeUpload) {
    const local = tenants.get(tenantId) ?? scope(tenantId);
    tenants.set(tenantId, local);
    uploads.set(tenantId, upload);
    const installedFile =
      (source: typeof shared): DescribeUpload =>
      (code, binding) => {
        if (binding.bizType === 'message_template')
          return source.installedFiles.get(binding.bizId)?.get(binding.bizRole + ':' + code);
      };
    const installedLocal = installedFile(local);
    const installedShared = installedFile(shared);
    const describe: DescribeUpload = (code, binding) => installedLocal(code, binding) ?? upload(code, binding);
    function metadata(owner: string | null) {
      if (owner === null) return shared;
      if (owner !== tenantId) throw new MockFailure('当前租户不可访问该消息配置', 404);
      return local;
    }
    const catalog = createNotificationTemplates(appId, (owner) => metadata(owner).templates, next);

    // Only static images and attachments bound to a shared template may use its uploader's storage.
    const sharedFile: DescribeUpload = (code, binding) => {
      if (binding.bizType !== 'message_template' || !shared.templates.some((row) => row.id === binding.bizId)) return;
      const imported = installedShared(code, binding);
      if (imported) return imported;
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
