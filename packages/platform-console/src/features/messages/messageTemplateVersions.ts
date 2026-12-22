import type { MessageTemplate } from '../../shared/api/notificationApi';

export function withLatestVersionMeta(
  template: MessageTemplate,
  versions: MessageTemplate[]
): MessageTemplate {
  const latestVersion = versions.reduce(
    (max, item) => Math.max(max, item.version),
    template.version
  );
  const livePublishedVersion = versions
    .filter((item) => item.status === 'PUBLISHED')
    .reduce<
      number | undefined
    >((max, item) => (max == null ? item.version : Math.max(max, item.version)), undefined);
  return {
    ...template,
    latestVersion,
    livePublishedVersion,
    versionCount: versions.length
  };
}
