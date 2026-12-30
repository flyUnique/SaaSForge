import type {
  ArtifactRef,
  EnvironmentBindingCandidate,
  ReleaseRootInput
} from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import type { TemplateBinding } from '../../../packages/platform-console/src/shared/api/notificationApi';
import { canonicalJsonSource } from '../../../packages/platform-console/src/shared/utils/canonicalJsonValue';
import type { PublicationAccess } from './intelligencePublication';
import type { createNotificationAccounts } from './notificationAccounts';
import type { NotificationCatalog } from './notificationApplication';
import {
  ruleContracts,
  ruleSnapshot,
  templateCodes,
  templateContracts,
  templateFiles,
  type StaticFiles
} from './notificationReleaseContent';
import { templateSnapshot } from './notificationTemplates';
import { validateTemplatePublication } from './notificationValidation';
import type { ReleasePort, Publication } from './portableResources';
import { canonicalChecksum, MockFailure, nextRevision, record, type Fields } from './runtime';

const templateType = 'MESSAGE_TEMPLATE';
const ruleType = 'MESSAGE_EVENT_RULE';
const revisionId = (row: Fields) => String(row.draftRevisionId ?? row.publishedRevisionId);
const canonical = (value: unknown) => canonicalJsonSource(JSON.stringify(value));
const now = () => new Date().toISOString();
type Material = {
  code: string;
  type: string;
  owner: string | null;
  row: Fields;
  enabled: boolean;
  files?: StaticFiles;
};

export function createNotificationReleases(
  resources: NotificationCatalog,
  accounts: ReturnType<typeof createNotificationAccounts>,
  canAccess: PublicationAccess,
  validateRule: (rule: Fields, owner: string | null) => void
): ReleasePort {
  const { metadata, catalog, next, appId, tenantId } = resources;
  // The local source and target share this session. File codes, delivery addresses and provider data
  // stay in the sealed copy, never in the portable JSON displayed or downloaded by the console.
  const materials = new Map<string, Material>();
  function ownerOf(scope: string) {
    if (scope === 'APP') return null;
    if (scope === 'TENANT') return tenantId;
    throw new MockFailure('消息资源仅支持当前应用或当前租户', 400);
  }
  function requireManagement() {
    if (!canAccess('notification:message:manage', false)) throw new MockFailure('缺少消息管理权限', 403);
  }
  function ruleOf(owner: string | null, code: string) {
    return record(metadata(owner).rules, (row) => row.ruleCode === code);
  }
  function published(owner: string | null, rule: Fields) {
    const { ruleHistory, publishedRules } = metadata(owner);
    return (ruleHistory.get(String(rule.id)) ?? [])
      .map((row, index) => ({ row, id: revisionId(row), version: index + 1 }))
      .filter((item) => publishedRules.has(item.id))
      .reverse();
  }
  function sources(type: string, scope: string) {
    if (!canAccess('notification:message:manage', false)) return [];
    const owner = ownerOf(scope);
    const grouped = new Map<string, Fields[]>();
    if (type === templateType) {
      for (const row of catalog.scoped(owner)) {
        const code = String(row.templateCode);
        const group = grouped.get(code) ?? [];
        group.push(row);
        grouped.set(code, group);
      }
    } else {
      for (const row of metadata(owner).rules) grouped.set(String(row.ruleCode), [row]);
    }
    return Array.from(grouped, ([code, rows]) => {
      const row = rows.reduce((latest, item) => (BigInt(String(item.id)) > BigInt(String(latest.id)) ? item : latest));
      const versions =
        type === templateType
          ? rows.map((item) => ({
              id: String(item.id),
              revision: String(item.version),
              lifecycle: item.publishedAt ? String(item.status) : 'DRAFT'
            }))
          : published(owner, row).map((item) => ({
              id: item.id,
              revision: String(item.version),
              lifecycle: item.id === row.publishedRevisionId ? 'PUBLISHED' : 'ARCHIVED'
            }));
      return { id: String(row.id), code, label: String(row.templateName ?? row.ruleName), versions };
    });
  }

  async function seal(material: Material) {
    const digest = await canonicalChecksum({ ...material, files: [...(material.files ?? [])] });
    materials.set(digest, structuredClone(material));
    return JSON.stringify({ code: material.code, enabled: material.enabled, digest });
  }
  async function exportVersion(root: ReleaseRootInput) {
    requireManagement();
    const { resourceType: type, resourceCode: code, localVersionId: id } = root;
    const owner = ownerOf(root.metadataScope);
    if (type === templateType) {
      const row = record(
        catalog.scoped(owner),
        (item) => item.templateCode === code && item.id === id && !!item.publishedAt && item.status !== 'DRAFT'
      );
      validateTemplatePublication(row);
      const files = templateFiles(resources, row);
      return {
        version: String(row.version),
        payloadJson: await seal({ type, code, owner, row, enabled: true, files }),
        ...(await templateContracts(row))
      };
    }
    const rule = ruleOf(owner, code);
    const { row, version } = record(published(owner, rule), (item) => item.id === id);
    validateRule(row, owner);
    const bindings: TemplateBinding[] = JSON.parse(String(row.templateBindings));
    const dependencies: ReleaseRootInput[] = [];
    for (const binding of bindings)
      for (const templateCode of templateCodes(binding)) {
        const template = catalog.requirePublished(owner, binding.channel, templateCode);
        if (dependencies.some((dep) => dep.localVersionId === template.id)) continue;
        const shared = template.tenantId === null;
        dependencies.push({
          ...root,
          resourceType: templateType,
          resourceCode: templateCode,
          metadataScope: shared ? 'APP' : 'TENANT',
          tenantCode: shared ? undefined : root.tenantCode,
          localVersionId: String(template.id)
        });
      }
    return {
      version: String(version),
      payloadJson: await seal({ type, code, owner, row, enabled: rule.status === 'ENABLED' }),
      dependencies,
      ...(await ruleContracts(row, bindings))
    };
  }
  const bindingCandidates: NonNullable<ReleasePort['bindingCandidates']> = ({ kind, contractJson }) => {
    if (kind !== 'MESSAGE_PROVIDER') return;
    if (!canAccess('notification:message:manage', false)) return [];
    const { channel, contentFormat } = JSON.parse(contractJson);
    function candidate(
      code: string,
      version: string,
      revision = version,
      shared = true
    ): EnvironmentBindingCandidate[] {
      const owner = shared
        ? { scope: 'GLOBAL' as const, appId: null, tenantId: null }
        : { scope: 'APP' as const, appId, tenantId: null };
      return [
        { value: { kind: 'MESSAGE_PROVIDER', owner, code, version }, label: code, targetConfigRevision: revision }
      ];
    }
    if (channel === 'EMAIL') {
      const smtp = accounts.smtpProvider();
      if (smtp) return candidate(smtp.code, smtp.version, smtp.revision, false);
    }
    if (channel === 'INBOX' && contentFormat !== 'HTML') return candidate('local-inbox', '1');
    if (channel === 'DINGTALK' && contentFormat !== 'HTML') return candidate('dingtalk-robot', 'runtime:1');
    return [];
  };

  function templates(owner: string | null, code: string) {
    const rows = catalog.scoped(owner).filter((row) => row.templateCode === code);
    const selected = ['INBOX', 'EMAIL', 'SMS', 'DINGTALK', 'HTTP_CALLBACK'].map((channel) =>
      catalog.selected(owner, channel, code)
    );
    return { rows, selected };
  }
  function local({ key, version }: ArtifactRef) {
    const owner = ownerOf(key.metadataScope);
    const code = key.resourceCode;
    if (key.resourceType === templateType) {
      const { rows, selected } = templates(owner, code);
      if (!rows.length) return;
      const source = rows.find((row) => String(row.version) === version);
      const current =
        (source && catalog.selected(owner, (source.channels as string[])[0], code)) || selected.find(Boolean);
      return {
        id: String(rows[rows.length - 1].id),
        versionId: current && String(current.id),
        state: JSON.stringify({
          selected: selected.map((row) => row?.id),
          versions: rows.map((row) => [row.id, row.status, row.versionNo])
        })
      };
    }
    const row = ruleOf(owner, code);
    const { publicationVersion, draftRevisionId, publishedRevisionId, versionNo } = row;
    return {
      id: String(row.id),
      versionId: publishedRevisionId ? String(publishedRevisionId) : undefined,
      state: JSON.stringify({
        enabled: row.status === 'ENABLED',
        publicationVersion,
        draftRevisionId,
        publishedRevisionId,
        versionNo
      })
    };
  }
  function publishTemplate({ row, owner, code, files }: Material, bindings: Fields[]): Publication | undefined {
    const { rows } = templates(owner, code);
    const selected = new Set<Fields | undefined>();
    for (const channel of row.channels as string[]) {
      const provider = bindings.find(
        (item) =>
          item.kind === 'MESSAGE_PROVIDER' &&
          item.code ===
            ({ INBOX: 'local-inbox', EMAIL: 'SMTP', DINGTALK: 'dingtalk-robot' } as Record<string, string>)[channel]
      );
      if (!provider) throw new MockFailure('缺少可用的消息通道绑定', 409);
      selected.add(catalog.selected(owner, channel, code));
    }
    const [current] = selected;
    if (
      selected.size === 1 &&
      current?.tenantId === owner &&
      canonical(templateSnapshot(current)) === canonical(templateSnapshot(row))
    )
      return;
    const version = Number(rows[0]?.version ?? 0) + 1;
    if (version > 2147483647) throw new MockFailure('模板版本号已达到上限', 409);
    validateTemplatePublication(row);
    return () => {
      const id = next(),
        at = now();
      const installed: Fields = {
        ...structuredClone(row),
        id,
        appId,
        tenantId: owner,
        version,
        status: 'PUBLISHED',
        versionNo: '0',
        createdAt: at,
        updatedAt: at,
        publishedAt: at,
        createdBy: '1001',
        updatedBy: '1001',
        publishedBy: '1001'
      };
      metadata(owner).templates.unshift(installed);
      if (files?.size) metadata(owner).installedFiles.set(id, files);
      return {
        versionId: id,
        verifyRestore: requireManagement,
        restore() {
          catalog.changeStatus(installed, 'ARCHIVED');
        }
      };
    };
  }
  function publishRule({ row, owner, code, enabled }: Material): Publication | undefined {
    const current = ruleOf(owner, code);
    const active = published(owner, current).find((item) => item.id === current.publishedRevisionId)?.row;
    if (enabled && current.status === 'DISABLED') throw new MockFailure('规则已停用，请先在消息管理中启用', 409);
    if (
      active &&
      (current.status === 'ENABLED') === enabled &&
      canonical(ruleSnapshot(active)) === canonical(ruleSnapshot(row))
    )
      return;
    const before = { ...current };
    const { ruleHistory, publishedRules } = metadata(owner);
    const key = String(current.id);
    function select(fields: Fields) {
      Object.assign(current, fields, {
        publicationVersion: nextRevision(String(current.publicationVersion)),
        versionNo: nextRevision(String(current.versionNo)),
        updatedAt: now(),
        updatedBy: '1001'
      });
    }
    return () => {
      const id = next();
      const installed = {
        ...structuredClone(row),
        id: key,
        status: enabled ? 'ENABLED' : 'DISABLED',
        draftRevisionId: null,
        publishedRevisionId: id,
        updatedAt: now()
      };
      ruleHistory.set(key, [...(ruleHistory.get(key) ?? []), installed]);
      publishedRules.add(id);
      // Keep the authored draft visible in the editor while changing the selected runtime revision.
      select({ ...(current.draftRevisionId ? current : installed), publishedRevisionId: id, status: installed.status });
      return {
        versionId: id,
        verifyRestore() {
          requireManagement();
          if (active) validateRule(active, owner);
        },
        restore() {
          select(before);
        }
      };
    };
  }
  const publication: ReleasePort['publication'] = ({ key }, input, bindings) => {
    requireManagement();
    const { digest, enabled, code } = JSON.parse(input);
    const material = materials.get(digest);
    if (
      !material ||
      material.type !== key.resourceType ||
      material.code !== key.resourceCode ||
      material.code !== code ||
      material.owner !== ownerOf(key.metadataScope) ||
      enabled !== material.enabled
    )
      throw new MockFailure('消息发布内容已变化，请重新生成发布包', 409);
    return material.type === templateType ? publishTemplate(material, bindings) : publishRule(material);
  };
  return { types: [templateType, ruleType], sources, exportVersion, bindingCandidates, local, publication };
}
