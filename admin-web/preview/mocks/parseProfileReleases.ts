import { canonicalJsonValue } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import type { PublicationAccess } from './intelligencePublication';
import { profileContent, type createParseProfiles, type Profile } from './parseProfiles';
import type { ReleasePort } from './portableResources';
import { canonicalChecksum, MockFailure, parseExactCommand, record } from './runtime';

const type = 'FILE_PARSE_PROFILE';

function portable(item: Profile, version: Profile['versions'][number]) {
  return canonicalJsonValue(profileContent(item, version));
}

export function createParseProfileReleases(
  catalog: ReturnType<typeof createParseProfiles>,
  canPublish: PublicationAccess
): ReleasePort {
  const canRead = (scope: string) => scope === 'APP' && canPublish('file-parsing:profile:read', true);
  const lookup = (scope: string, code: string) => {
    if (!canRead(scope)) throw new MockFailure('缺少文件解析配置读取权限', 403);
    return record(catalog.profiles, (item) => item.profileCode === code);
  };
  return {
    types: [type],
    canRead,
    sources(_, scope) {
      if (!canRead(scope)) return [];
      return catalog.profiles.map((item) => ({
        id: item.profileId,
        code: item.profileCode,
        label: item.displayName,
        versions: item.versions
          .filter((v) => v.status === 'PUBLISHED' || v.status === 'RETIRED')
          .map((v) => ({ id: v.profileVersionId, revision: String(v.versionNo), lifecycle: v.status }))
      }));
    },
    async exportVersion({ metadataScope, resourceCode, localVersionId }) {
      const item = await catalog.detail(lookup(metadataScope, resourceCode));
      const version = record(item.versions, (v) => v.profileVersionId === localVersionId && v.status !== 'DRAFT');
      return {
        version: String(version.versionNo),
        payloadJson: portable(item, version),
        capabilities: [
          {
            kind: 'FILE_PARSE_RUNTIME',
            code: 'PROFILE',
            contractVersion: '1',
            contractDigest: await canonicalChecksum({
              schemaVersion: 1,
              validation: 'PURE_DEFINITION',
              routes: 'ALL_DECLARED_TARGETS',
              publication: 'NATIVE_APP'
            })
          }
        ]
      };
    },
    local({ key }) {
      const item = lookup(key.metadataScope, key.resourceCode);
      return {
        id: item.profileId,
        versionId: item.currentVersionId,
        state: JSON.stringify({
          enabled: item.status === 'ACTIVE' && !!item.currentVersionId,
          revision: item.rowVersionNo,
          selected: item.currentVersionId,
          rows: item.versions.map(({ profileVersionId, status, rowVersionNo }) => ({
            profileVersionId,
            status,
            rowVersionNo
          }))
        })
      };
    },
    publication({ key }, input) {
      const item = lookup(key.metadataScope, key.resourceCode);
      if (!canPublish('file-parsing:profile:publish', true)) throw new MockFailure('缺少文件解析配置发布权限', 403);
      if (item.status === 'ACTIVE' && item.currentVersion && portable(item, item.currentVersion) === input) return;
      const { stages, ...definition } = parseExactCommand(input);
      return catalog.preparePublication(item, { ...definition, stageConfig: stages });
    }
  };
}
