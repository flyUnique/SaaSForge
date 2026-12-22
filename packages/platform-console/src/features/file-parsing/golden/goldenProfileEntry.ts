import type { FileParseProfileDetail, FileParseProfileVersion } from '../../../entities/file-parsing/types';
import type { FileParseDebugTargetSelection } from '../../../entities/file-parsing/debugTypes';
import { longString } from '../../../shared/api/strictValues';
export type GoldenProfileEntry = { profileCode: string; versionId: string; rowVersion: string; contentHash: string };
export type GoldenProfileEntryRequest = { entry?: GoldenProfileEntry; error?: string };
export const goldenProfileEntryKeys = ['profileCode','profileVersionId','profileRowVersion','profileContentHash'] as const;
function validateEntry(entry: GoldenProfileEntry): GoldenProfileEntry {
  if (!entry.profileCode || entry.profileCode !== entry.profileCode.trim() || entry.profileCode.length > 128 || [...entry.profileCode].some(character => character.charCodeAt(0) < 32)) throw new Error('Invalid profile code');
  longString(entry.versionId); longString(entry.rowVersion, true);
  if (!/^[a-f0-9]{64}$/i.test(entry.contentHash)) throw new Error('Invalid profile digest');
  return entry;
}
export function buildGoldenProfileEntryHref(profileCode: string, version: FileParseProfileVersion): string {
  const entry=validateEntry({profileCode,versionId:version.profileVersionId,rowVersion:version.rowVersionNo,contentHash:version.contentHash});
  const params=new URLSearchParams({profileCode:entry.profileCode,profileVersionId:entry.versionId,profileRowVersion:entry.rowVersion,profileContentHash:entry.contentHash});
  return `/platform/file-parsing/debug?${params}`;
}
export function parseGoldenProfileEntry(params: URLSearchParams): GoldenProfileEntryRequest {
  if (!goldenProfileEntryKeys.some(key=>params.has(key))) return {};
  try {
    if (goldenProfileEntryKeys.some(key=>params.getAll(key).length!==1)) throw new Error('Incomplete or repeated profile entry');
    return {entry:validateEntry({profileCode:params.get('profileCode')!,versionId:params.get('profileVersionId')!,rowVersion:params.get('profileRowVersion')!,contentHash:params.get('profileContentHash')!})};
  } catch { return {error:'Golden 入口版本参数不完整或无效，请从配置详情重新进入。'}; }
}
export function resolveGoldenProfileEntry(detail: FileParseProfileDetail, entry: GoldenProfileEntry): FileParseDebugTargetSelection {
  validateEntry(entry);
  const version=detail.versions.find(item=>item.profileVersionId===entry.versionId);
  if (detail.profileCode!==entry.profileCode || !version || !['DRAFT','PUBLISHED'].includes(version.status) || version.rowVersionNo!==entry.rowVersion || version.contentHash!==entry.contentHash) throw new Error('入口配置版本已变化、不可用或不属于当前可见配置，请从配置详情重新进入。');
  return {side:'CANDIDATE',kind:version.status==='DRAFT'?'DRAFT_SNAPSHOT':'PUBLISHED',versionId:version.profileVersionId,rowVersion:version.rowVersionNo,contentHash:version.contentHash,templates:[]};
}
