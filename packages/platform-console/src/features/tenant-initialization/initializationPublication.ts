import {
  listTenantAppInitializationTemplateVersions,
  publishTenantAppInitializationVersion,
  type IamTenantAppInitializationTemplate,
  type IamTenantAppInitializationTemplateVersion,
  type PublishTenantAppInitializationVersionPayload
} from '../../shared/api/iamApi';
import { isMutationRejected } from '../../shared/api/mutationOutcome';
import { canonicalJsonValue } from '../../shared/utils/canonicalJsonValue';
import { initializationErrorMessage, sortVersions } from './initializationModel';

type Template = Pick<IamTenantAppInitializationTemplate, 'templateId' | 'appId'>;

export async function readInitializationVersions({ templateId, appId }: Template) {
  const rows = await listTenantAppInitializationTemplateVersions(templateId);
  if (rows.some(row => row.templateId !== templateId || row.appId !== appId)) {
    throw new Error('版本归属与所选配置不一致');
  }
  return sortVersions(rows);
}

// Assignment order is not part of the authorization. Optional fields can be omitted on the wire.
function snapshotKey(snapshot: PublishTenantAppInitializationVersionPayload) {
  const rows = (items: object[]) => items.map(item => canonicalJsonValue(
    Object.fromEntries(Object.entries(item).filter(([, value]) => value != null))
  )).sort();
  return JSON.stringify([
    snapshot.description ?? null,
    rows(snapshot.roles),
    rows(snapshot.dataScopes),
    rows(snapshot.rolePermissionGrants),
    rows(snapshot.roleDataScopeGrants)
  ]);
}

type PublicationResult = { message: string } | { error: string; verifyOnly: boolean };

/** Publishing always creates a version. An uncertain receipt can only trigger a read. */
export async function publishOrVerifyInitialization(
  template: Template,
  previous: IamTenantAppInitializationTemplateVersion[],
  payload: PublishTenantAppInitializationVersionPayload,
  verifyOnly: boolean
): Promise<PublicationResult> {
  let failure = '未确认发布结果';
  if (!verifyOnly) {
    try {
      await publishTenantAppInitializationVersion(template.templateId, payload);
      return { message: '初始化配置版本已发布' };
    } catch (error) {
      failure = initializationErrorMessage(error, '配置版本发布失败');
      if (isMutationRejected(error)) {
        return { error: failure, verifyOnly: false };
      }
    }
  }

  try {
    const rows = await readInitializationVersions(template);
    const known = new Set(previous.map(version => version.versionId));
    const key = snapshotKey(payload);
    const match = rows.find(row => row.status === 'PUBLISHED' && !known.has(row.versionId) && snapshotKey(row) === key);
    if (match) return { message: `已核对到与本次配置一致的新版本 ${match.versionNo}，请确认当前生效版本。` };
    return { error: `${failure}。未查到与本次配置一致的新版本，输入已保留，请核对后再发布。`, verifyOnly: false };
  } catch {
    return { error: '发布结果尚未确认。版本读取失败，请重新核对，核对时不会重复发布。', verifyOnly: true };
  }
}
