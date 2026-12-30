import { documentResourceCode } from '../../../packages/platform-console/src/features/document-template/documentCode';
import type { ArtifactKey, ArtifactRef } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import type { createDocumentApplication } from './documents';
import type { createFilesDemo } from './files';
import type { PublicationAccess } from './intelligencePublication';
import type { ReleasePort } from './portableResources';
import { canonicalChecksum, type Fields, MockFailure, nextRevision, record } from './runtime';

const type = 'DOCUMENT_TEMPLATE';
type Library = ReturnType<typeof createDocumentApplication>;
type Template = Library['list'][number];

function code(item: Template) {
  return documentResourceCode(String(item.templateCode), String(item.templateVersion));
}

function payload(item: Template) {
  const {
    templateCode,
    templateVersion,
    templateName,
    templateType,
    contentType,
    checksumSha256,
    status,
    configPayload,
    mappings
  } = item;
  return JSON.stringify({
    identity: { templateCode, templateVersion },
    templateName,
    templateType,
    contentType,
    checksumSha256,
    status,
    configPayload,
    mappings: mappings.map(({ mappingCode, mappingName, status, definition }) => ({
      mappingCode,
      mappingName,
      status,
      definition
    }))
  });
}

export function createDocumentReleases(
  library: Library,
  canPublish: PublicationAccess,
  files: ReturnType<typeof createFilesDemo>,
  tenantId: string,
  appCode: string
) {
  const { list, snapshots, publications, revisions, next, sourceFor } = library;
  const sealed = new Map<string, { baseline: string; source: string }>();
  const canRead = (scope: string) => scope === 'APP' && canPublish('document:template:manage', true);
  function find(key: ArtifactKey) {
    if (key.resourceType !== type || key.appCode !== appCode || key.tenantCode || !canRead(key.metadataScope))
      throw new MockFailure('文档模板不属于当前应用或没有管理权限', 403);
    return record(list, (item) => item.appId === library.appId && code(item) === key.resourceCode);
  }
  function publicationById(templateId: string, id: string) {
    const snapshot = snapshots.get(id);
    if (!snapshot || snapshot.id !== templateId || snapshot.appId !== library.appId || !publications.has(id))
      throw new MockFailure('所选文档版本没有发布记录', 409);
    const revision = String(revisions(templateId).findIndex(([key]) => key === id) + 1);
    return { snapshot, revision, resourceCode: code(snapshot) };
  }
  function sources(_: string, scope: string) {
    if (!canRead(scope)) return [];
    return list.map((item) => {
      const id = item.publishedRevisionId;
      const versions = id ? [{ id, revision: publicationById(item.id, id).revision, lifecycle: 'PUBLISHED' }] : [];
      return { id: item.id, code: code(item), label: String(item.templateName), versions };
    });
  }
  const exportVersion: ReleasePort['exportVersion'] = async (root) => {
    await library.ready();
    const template = find(root);
    const { snapshot, revision, resourceCode } = publicationById(template.id, root.localVersionId);
    if (resourceCode !== root.resourceCode || snapshot.sourceType !== 'FILE_ASSET' || !snapshot.checksumSha256)
      throw new MockFailure('文档模板身份或源文件已变化', 409);
    sourceFor(snapshot);
    return {
      version: revision,
      payloadJson: payload(snapshot),
      capabilities: [
        {
          kind: 'DOCUMENT_RENDERER',
          code: String(snapshot.templateType),
          contractVersion: '1',
          contractDigest: await canonicalChecksum({
            type: snapshot.templateType,
            mapping: 'ATOMIC',
            validation: 'TARGET_NATIVE'
          })
        }
      ]
    };
  };
  function local({ key }: ArtifactRef) {
    const { id, versionNo, publishedRevisionId, draftRevisionId } = find(key);
    return {
      id,
      versionId: publishedRevisionId ?? undefined,
      state: JSON.stringify({ enabled: !!publishedRevisionId, versionNo, publishedRevisionId, draftRevisionId })
    };
  }
  function advance(item: Template) {
    item.versionNo = nextRevision(item.versionNo);
    item.updatedAt = new Date().toISOString();
  }
  // The local sender and receiver share an App. Copy the pinned source into the receiving
  // tenant, never the editable template's latest upload. Reserve a revision without selecting it.
  function sealCandidate(ref: ArtifactRef, input: string) {
    const item = find(ref.key);
    const original = revisions(item.id)[Number(ref.version) - 1];
    if (!original || !publications.has(original[0]) || payload(original[1]) !== input)
      throw new MockFailure('文档模板修订和安装包不一致', 409);
    const snapshot = structuredClone(original[1]);
    const source = sourceFor(snapshot);
    if (snapshot.status === 'ACTIVE' && source.publicationError) throw new MockFailure(source.publicationError, 409);
    const fileCode = 'template-' + next();
    library.sources.set(fileCode, { ...source, tenantId });
    files.add(fileCode, source.file.name, async () => source.file);
    snapshot.currentFile = { ...(snapshot.currentFile as Fields), fileCode };
    snapshot.mappings = snapshot.mappings.map((mapping) => ({ ...mapping, id: next(), versionNo: '0' }));
    advance(item);
    snapshot.versionNo = item.versionNo;
    snapshot.updatedAt = item.updatedAt;
    const id = next();
    snapshots.set(id, snapshot);
    sealed.set(id, { baseline: local(ref).state, source: ref.portableDigest });
    return id;
  }
  const publication: ReleasePort['publication'] = (ref, input, _bindings, _reuse, id) => {
    const item = find(ref.key);
    const entry = id && sealed.get(id);
    const candidate = id && snapshots.get(id);
    if (
      !id ||
      !entry ||
      !candidate ||
      entry.source !== ref.portableDigest ||
      entry.baseline !== local(ref).state ||
      payload(candidate) !== input
    )
      throw new MockFailure('文档模板在安装后已变化，请重新安装', 409, 'DOCUMENT_INSTALLATION_CHANGED');
    const select = (version: string | null) => {
      item.publishedRevisionId = version;
      advance(item);
    };
    return () => {
      const previous = item.publishedRevisionId;
      select(id);
      publications.add(id);
      sealed.delete(id);
      return {
        versionId: id,
        verifyRestore() {
          find(ref.key);
          if (previous) sourceFor(publicationById(item.id, previous).snapshot);
        },
        restore: () => select(previous)
      };
    };
  };
  function candidatePin(ref: ArtifactRef, id: string, mappingCode: string) {
    const candidate = snapshots.get(id),
      entry = sealed.get(id);
    if (
      !candidate ||
      !entry ||
      entry.source !== ref.portableDigest ||
      entry.baseline !== local(ref).state ||
      candidate.status !== 'ACTIVE'
    )
      throw new MockFailure('合同依赖的文档候选不可用', 409);
    const mapping = record(candidate.mappings, (m) => m.mappingCode === mappingCode && m.status === 'ACTIVE');
    return { documentTemplateId: candidate.id, documentRevisionId: id, documentMappingId: String(mapping.id) };
  }
  return {
    types: [type],
    canRead,
    sources,
    exportVersion,
    local,
    sealCandidate,
    publication,
    publicationById,
    candidatePin
  };
}
