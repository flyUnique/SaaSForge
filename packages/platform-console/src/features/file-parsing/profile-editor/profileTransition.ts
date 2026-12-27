import type { CreateFileParseProfilePayload, FileParseProfileDetail, FileParseProfileVersion } from '../../../entities/file-parsing/types';
import { canonicalProfileDefinition } from '../../../shared/api/fileParsingApi';

export type ProfileTransition = 'create-draft' | 'publish-draft' | 'enable' | 'disable';

function sameVersion(left?: FileParseProfileVersion, right?: FileParseProfileVersion) {
  if (!left || !right) return left === right;
  return left.profileVersionId === right.profileVersionId && left.rowVersionNo === right.rowVersionNo
    && left.versionNo === right.versionNo && left.status === right.status && left.contentHash === right.contentHash;
}

/** After an interrupted write, distinguish an unchanged profile from the exact expected successor. */
export function checkProfileTransition(action: ProfileTransition, before: FileParseProfileDetail, after: FileParseProfileDetail) {
  if (before.profileId !== after.profileId || before.profileCode !== after.profileCode ||
      before.businessHandlerCode !== after.businessHandlerCode) return 'conflict';
  const sameCurrent = before.currentVersionId === after.currentVersionId
    && sameVersion(before.currentVersion, after.currentVersion);
  const sameDraft = sameVersion(before.draftVersion, after.draftVersion);
  const sameProfile = before.rowVersionNo === after.rowVersionNo && before.status === after.status;
  if (sameProfile && sameCurrent && sameDraft) return 'unchanged';

  try {
    if (action === 'create-draft') {
      const created = after.draftVersion;
      const source = before.currentVersion;
      const next = Math.max(...before.versions.map(version => version.versionNo)) + 1;
      return sameProfile && sameCurrent && !before.draftVersion && source && created && created.status === 'DRAFT'
        && created.profileId === before.profileId && created.profileCode === before.profileCode
        && created.versionNo === next && created.rowVersionNo === '0'
        && !before.versions.some(version => version.profileVersionId === created.profileVersionId)
        && canonicalProfileDefinition(created) === canonicalProfileDefinition(source) ? 'verified' : 'conflict';
    }

    if (BigInt(after.rowVersionNo) !== BigInt(before.rowVersionNo) + 1n) return 'conflict';
    if (action === 'publish-draft') {
      const draft = before.draftVersion;
      const current = after.currentVersion;
      return draft && current && after.status === 'ACTIVE' && !after.draftVersion && current.status === 'PUBLISHED'
        && current.profileId === before.profileId && current.profileCode === before.profileCode
        && current.profileVersionId === draft.profileVersionId && after.currentVersionId === draft.profileVersionId
        && current.versionNo === draft.versionNo && BigInt(current.rowVersionNo) === BigInt(draft.rowVersionNo) + 1n
        && canonicalProfileDefinition(current) === canonicalProfileDefinition(draft) ? 'verified' : 'conflict';
    }

    return sameCurrent && sameDraft && after.status === (action === 'enable' ? 'ACTIVE' : 'DISABLED')
      ? 'verified' : 'conflict';
  } catch {
    return 'conflict';
  }
}

export function matchesInitialProfile(profile: FileParseProfileDetail, payload: CreateFileParseProfilePayload) {
  const draft = profile.draftVersion;
  if (!draft || profile.profileCode !== payload.profileCode || profile.displayName !== payload.displayName
    || profile.businessHandlerCode !== payload.businessHandlerCode || profile.status !== 'DRAFT'
    || profile.rowVersionNo !== '0' || profile.currentVersionId || profile.currentVersion || profile.versions.length !== 1
    || draft.profileId !== profile.profileId || draft.profileCode !== profile.profileCode || draft.status !== 'DRAFT'
    || draft.rowVersionNo !== '0' || draft.versionNo !== 1 || !sameVersion(draft, profile.versions[0])) return false;
  try {
    return canonicalProfileDefinition(draft) === canonicalProfileDefinition(payload);
  } catch {
    return false;
  }
}
