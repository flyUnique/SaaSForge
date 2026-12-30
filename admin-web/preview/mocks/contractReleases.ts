import type { ArtifactKey, ArtifactRef } from '../../../packages/platform-console/src/shared/api/metadataReleaseApi';
import { contractHeading, type ContractApplication, type createContracts } from './contracts';
import { signingCandidates, signingRequirements, resolveSigningOptions } from './contractReleaseBindings';
import { contractValidationErrors } from './contractValidation';
import type { createDocumentReleases } from './documentReleases';
import type { PublicationAccess } from './intelligencePublication';
import { snapshotReference, type ReleasePort } from './portableResources';
import { canonicalChecksum, MockFailure, nextRevision, record, type Fields } from './runtime';

const type = 'CONTRACT_TEMPLATE';
type Content = ReturnType<typeof contractHeading> & {
  document: { reference: ArtifactRef; mappingCode: string };
  policy: Fields | null;
  options: Parameters<typeof signingRequirements>[0];
  versionName: string;
  variableSchema: Fields;
  signerSchema: Fields[];
  signFieldSchema: Fields[];
  sampleData: Fields;
  changeSummary?: string;
};
function requireValid(version: Fields, app: ContractApplication) {
  const errors = contractValidationErrors(version, app.signing.directory);
  if (errors.length) throw new MockFailure(errors.join('；'), 409);
}

export function createContractReleases(
  app: ContractApplication,
  contracts: ReturnType<typeof createContracts>,
  documents: ReturnType<typeof createDocumentReleases>,
  canPublish: PublicationAccess,
  appCode: string
): ReleasePort {
  const { templates, versions, signing, headings, next } = app;
  const sealed = new Map<
    string,
    { source: string; baseline: string; input: string; candidate: Fields; title: ReturnType<typeof contractHeading> }
  >();
  const canRead = (scope: string) => scope === 'APP' && canPublish('contract:template:manage', true);
  function find(key: ArtifactKey) {
    if (key.resourceType !== type || key.appCode !== appCode || key.tenantCode || !canRead(key.metadataScope))
      throw new MockFailure('合同模板不属于当前应用或没有管理权限', 403);
    return record(templates, (t) => t.templateCode === key.resourceCode);
  }
  const owned = (template: Fields) => versions.filter((v) => v.templateId === template.id);
  function sources(_: string, scope: string) {
    if (!canRead(scope)) return [];
    return templates.map((item) => ({
      id: String(item.id),
      code: String(item.templateCode),
      label: String(item.templateName),
      versions: owned(item)
        .filter((v) => headings.has(String(v.id)))
        .map((v) => ({ id: String(v.id), revision: String(v.versionNo), lifecycle: String(v.status) }))
    }));
  }
  const exportVersion: ReleasePort['exportVersion'] = async (root) => {
    const template = find(root);
    const version = record(owned(template), (v) => v.id === root.localVersionId);
    const title = headings.get(root.localVersionId);
    if (!title) throw new MockFailure('合同必须先发布才能打包', 409);
    const { snapshot, resourceCode } = documents.publicationById(
      String(version.documentTemplateId),
      String(version.documentRevisionId)
    );
    const mapping = record(snapshot.mappings, (m) => m.id === version.documentMappingId);
    const key = { resourceType: 'DOCUMENT_TEMPLATE', metadataScope: 'APP' as const, appCode, resourceCode };
    const dependency = { ...key, originDomain: root.originDomain, localVersionId: String(version.documentRevisionId) };
    const reference = await snapshotReference(key, root.originDomain, await documents.exportVersion(dependency));
    const { options, requirements } = signingRequirements(
      version.signingOptions as Content['options'],
      signing.directory
    );
    const { versionName, variableSchema, signerSchema, signFieldSchema, sampleData, changeSummary } = version;
    const policy = version.signingPolicy as Fields | undefined;
    const documentType = String(snapshot.templateType);
    return {
      version: String(version.versionNo),
      dependencies: [dependency],
      requirements,
      capabilities: [
        {
          kind: 'CONTRACT_PREVIEW',
          code: documentType,
          contractVersion: '1',
          contractDigest: await canonicalChecksum({
            documentType,
            validation: 'TARGET_NATIVE',
            proof: 'ACTUAL_JOB_FILE_LEASE'
          })
        }
      ],
      payloadJson: JSON.stringify({
        ...title,
        versionName,
        document: { reference, mappingCode: mapping.mappingCode },
        variableSchema,
        signerSchema,
        signFieldSchema,
        sampleData,
        changeSummary,
        policy: policy
          ? {
              signMode: policy.signMode,
              signDeadlineDays: policy.signDeadlineDays,
              allowRuntimeSelection: policy.allowRuntimeSelection
            }
          : null,
        options
      })
    };
  };
  function local({ key }: ArtifactRef) {
    const template = find(key);
    const { currentPublishedVersionId: current, status, versionNo } = template;
    return {
      id: String(template.id),
      versionId: current ? String(current) : undefined,
      state: JSON.stringify({
        enabled: !!current && status === 'ACTIVE',
        status,
        versionNo,
        current,
        ...contractHeading(template),
        versions: owned(template).map(({ id, rowVersionNo, status }) => ({ id, rowVersionNo, status }))
      })
    };
  }
  const sealCandidate: NonNullable<ReleasePort['sealCandidate']> = async (ref, input, { dependencies, bindings }) => {
    const template = find(ref.key);
    const content = JSON.parse(input) as Content;
    const {
      document,
      policy,
      options,
      versionName,
      variableSchema,
      signerSchema,
      signFieldSchema,
      sampleData,
      changeSummary
    } = content;
    if (
      content.templateCode !== template.templateCode ||
      dependencies.length !== 1 ||
      dependencies[0].source.portableDigest !== document.reference.portableDigest
    )
      throw new MockFailure('合同依赖与安装包不一致', 409);
    const child = dependencies[0];
    const pin = documents.candidatePin(child.source, child.versionId, document.mappingCode);
    const title = contractHeading(content);
    const id = next(),
      templateId = String(template.id),
      versionNo = app.nextBusinessVersion(templateId);
    const at = new Date().toISOString();
    const candidate: Fields = {
      id,
      templateId,
      versionNo,
      versionName,
      ...pin,
      variableSchema,
      signerSchema,
      signFieldSchema,
      sampleData,
      changeSummary,
      signingPolicy: policy ? { ...policy, id: next(), versionNo: '0' } : undefined,
      signingOptions: resolveSigningOptions(options, bindings, next),
      createdAt: at,
      updatedAt: at,
      status: 'VALIDATED',
      rowVersionNo: '2',
      validationStatus: 'VALID',
      validationErrors: []
    };
    requireValid(candidate, app);
    const before = local(ref).state;
    const preview = await contracts.publishedSnapshot(candidate, String(title.templateName));
    if (before !== local(ref).state) throw new MockFailure('预览期间合同已变化，请重新检查', 409);
    Object.assign(candidate, preview, { previewedAt: at });
    app.reserved.set(templateId, Number(versionNo));
    Object.assign(template, { versionNo: nextRevision(String(template.versionNo)), updatedAt: at });
    sealed.set(id, { source: ref.portableDigest, baseline: local(ref).state, input, candidate, title });
    return id;
  };
  const publication: ReleasePort['publication'] = (ref, input, _bindings, _reuse, id) => {
    const template = find(ref.key);
    const staged = id && sealed.get(id);
    if (
      !id ||
      !staged ||
      staged.source !== ref.portableDigest ||
      staged.input !== input ||
      staged.baseline !== local(ref).state
    )
      throw new MockFailure('合同在安装后已变化，请重新安装', 409, 'CONTRACT_INSTALLATION_CHANGED');
    const { candidate, title } = staged;
    const old = record(owned(template), (v) => v.id === template.currentPublishedVersionId);
    const before = { ...contractHeading(template), status: template.status };
    requireValid(candidate, app);
    return () => {
      Object.assign(template, title);
      versions.unshift(candidate);
      contracts.publish(template, candidate);
      sealed.delete(id);
      let proof: Fields | undefined;
      return {
        versionId: id,
        async verifyRestore() {
          find(ref.key);
          requireValid(old, app);
          documents.publicationById(String(old.documentTemplateId), String(old.documentRevisionId));
          const baseline = local(ref).state;
          proof = await contracts.publishedSnapshot(old, String(before.templateName));
          if (local(ref).state !== baseline) throw new MockFailure('撤回预览期间合同已变化', 409);
          requireValid(old, app);
        },
        restore() {
          Object.assign(old, proof, { previewedAt: new Date().toISOString() });
          Object.assign(template, before);
          contracts.publish(template, old);
          template.status = before.status;
        }
      };
    };
  };
  return {
    types: [type],
    canRead,
    sources,
    exportVersion,
    bindingCandidates: (requirement) => signingCandidates(signing.directory, canPublish, requirement),
    local,
    sealCandidate,
    publication
  };
}
