import { internalId as validateInternalId } from './strictValues';
import { internalId as id, optionalInternalId as optionalId, versionString } from './strictValues';
import type {
  ContractCreateResult,
  ContractDocumentMappingDefinition,
  ContractDocumentOptionCatalog,
  ContractInstance,
  ContractInstanceStatus,
  ContractSignFieldCoordinateOrigin,
  ContractSignAction,
  ContractSignFieldDefinition,
  ContractSignerDefinition,
  ContractSignerType,
  ContractSigningIdentityCatalog,
  ContractTemplate,
  ContractTemplatePreviewErrorCode,
  ContractTemplatePreviewJob,
  ContractTemplatePreviewKeywordMatch,
  ContractTemplatePreviewJobReference,
  ContractTemplatePreviewPage,
  ContractTemplatePreviewResolvedField,
  ContractTemplateSigningOptions,
  ContractTemplateValidationResult,
  ContractTemplateVersion,
  CreateContractTemplatePreviewJobPayload,
  CreateContractInstancePayload,
  CreateContractTemplatePayload,
  CreateContractTemplateVersionPayload,
  EsignFlow,
  EsignProvider,
  EsignProviderReadiness,
  EsignProviderReadinessPayload,
  EsignProviderSealBinding,
  EsignProviderSealBindingPayload,
  EsignProviderSubjectBinding,
  EsignProviderSubjectBindingPayload,
  EsignSubjectRef,
  JsonObject,
  SaveContractTemplateVersionPayload,
  SealProfile,
  SealProfilePayload,
  SignerProfile,
  SignerProfilePayload,
  SigningAuthorization,
  SigningAuthorizationPayload,
  SigningEntity,
  SigningEntityPayload,
  UpdateContractTemplatePayload
} from '../../entities/contract/types';
import {
  contractSignFieldCoordinateOrigins,
  contractInstanceStatuses,
  contractSignActions,
  contractSignFieldPositionTypes,
  contractSignModes,
  contractSignerTypes,
  contractSigningCapacities,
  contractSigningIdentityStatuses,
  contractTemplateStatuses,
  contractTemplatePreviewErrorCodes,
  contractTemplatePreviewJobStatuses,
  contractTemplateVersionStatuses,
  esignProviderSmsNoticeStatuses,
  esignProviderBindingStatuses,
  esignFlowStatuses,
  esignProviders,
  esignSignerStatuses,
  esignProviderSubjectTypes,
  esignSubjectRefTypes
} from '../../entities/contract/types';
import { requestJson } from './httpClient';
import { parsePageResult, toPageQuerySearchParams } from './pageResult';
import type { PageQuery, PageResult } from './pageTypes';

export type ContractIdentityPageQuery = PageQuery & { includeDisabled?: boolean };
export type ProviderBindingPageQuery = PageQuery & { provider: EsignProvider };
export type ContractInstancePageQuery = PageQuery & {
  contractNo?: string;
  bizType?: string;
  bizId?: string;
  status?: ContractInstanceStatus;
};

export async function listSigningIdentities(
  includeDisabled = false
): Promise<ContractSigningIdentityCatalog> {
  const params = new URLSearchParams({ includeDisabled: String(includeDisabled) });
  return parseSigningIdentityCatalog(await requestJson<unknown>(
    `/contracts/signing-identities?${params}`
  ));
}

export async function listSigningEntities(
  query: ContractIdentityPageQuery
): Promise<PageResult<SigningEntity>> {
  return parsePageResult(await requestJson<unknown>(identityPagePath('entities', query)), parseSigningEntity);
}

export async function listSignerProfiles(
  query: ContractIdentityPageQuery
): Promise<PageResult<SignerProfile>> {
  return parsePageResult(await requestJson<unknown>(identityPagePath('signers', query)), parseSignerProfile);
}

export async function listSealProfiles(
  query: ContractIdentityPageQuery
): Promise<PageResult<SealProfile>> {
  return parsePageResult(await requestJson<unknown>(identityPagePath('seals', query)), parseSealProfile);
}

export async function createSigningEntity(payload: SigningEntityPayload): Promise<SigningEntity> {
  return parseSigningEntity(await requestJson<unknown>('/contracts/signing-identities/entities', {
    method: 'POST',
    body: JSON.stringify(compact({
      entityCode: payload.entityCode,
      entityName: payload.entityName,
      registrationNo: payload.registrationNo,
      jurisdiction: payload.jurisdiction,
      registeredAddress: payload.registeredAddress
    }))
  }));
}

export async function updateSigningEntity(payload: SigningEntityPayload): Promise<SigningEntity> {
  return parseSigningEntity(await requestJson<unknown>('/contracts/signing-identities/entities', {
    method: 'PUT',
    body: JSON.stringify(compact({
      id: payload.id,
      entityCode: payload.entityCode,
      entityName: payload.entityName,
      registrationNo: payload.registrationNo,
      jurisdiction: payload.jurisdiction,
      registeredAddress: payload.registeredAddress,
      versionNo: payload.versionNo
    }))
  }));
}

export async function createSignerProfile(payload: SignerProfilePayload): Promise<SignerProfile> {
  return parseSignerProfile(await requestJson<unknown>('/contracts/signing-identities/signers', {
    method: 'POST',
    body: JSON.stringify(compact({
      signerCode: payload.signerCode,
      signerName: payload.signerName,
      mobile: payload.mobile,
      email: payload.email
    }))
  }));
}

export async function updateSignerProfile(payload: SignerProfilePayload): Promise<SignerProfile> {
  return parseSignerProfile(await requestJson<unknown>('/contracts/signing-identities/signers', {
    method: 'PUT',
    body: JSON.stringify(compact({
      id: payload.id,
      signerCode: payload.signerCode,
      signerName: payload.signerName,
      mobile: payload.mobile,
      email: payload.email,
      versionNo: payload.versionNo
    }))
  }));
}

export async function createSigningAuthorization(
  payload: SigningAuthorizationPayload
): Promise<SigningAuthorization> {
  return parseSigningAuthorization(await requestJson<unknown>('/contracts/signing-identities/authorizations', {
    method: 'POST',
    body: JSON.stringify(compact({
      signingEntityId: payload.signingEntityId,
      signerProfileId: payload.signerProfileId,
      capacity: payload.capacity,
      effectiveFrom: payload.effectiveFrom,
      effectiveTo: payload.effectiveTo
    }))
  }));
}

export async function updateSigningAuthorization(
  payload: SigningAuthorizationPayload
): Promise<SigningAuthorization> {
  return parseSigningAuthorization(await requestJson<unknown>('/contracts/signing-identities/authorizations', {
    method: 'PUT',
    body: JSON.stringify(compact({
      id: payload.id,
      capacity: payload.capacity,
      effectiveFrom: payload.effectiveFrom,
      effectiveTo: payload.effectiveTo,
      versionNo: payload.versionNo
    }))
  }));
}

export async function createSealProfile(payload: SealProfilePayload): Promise<SealProfile> {
  return parseSealProfile(await requestJson<unknown>('/contracts/signing-identities/seals', {
    method: 'POST',
    body: JSON.stringify(compact({
      signingEntityId: payload.signingEntityId,
      sealCode: payload.sealCode,
      sealName: payload.sealName,
      purpose: payload.purpose
    }))
  }));
}

export async function updateSealProfile(payload: SealProfilePayload): Promise<SealProfile> {
  return parseSealProfile(await requestJson<unknown>('/contracts/signing-identities/seals', {
    method: 'PUT',
    body: JSON.stringify(compact({
      id: payload.id,
      sealCode: payload.sealCode,
      sealName: payload.sealName,
      purpose: payload.purpose,
      versionNo: payload.versionNo
    }))
  }));
}

export async function disableSigningEntity(id: string, versionNo: string): Promise<SigningEntity> {
  return parseSigningEntity(await disableSigningIdentity('entities', id, versionNo));
}

export async function disableSignerProfile(id: string, versionNo: string): Promise<SignerProfile> {
  return parseSignerProfile(await disableSigningIdentity('signers', id, versionNo));
}

export async function disableSigningAuthorization(
  id: string,
  versionNo: string
): Promise<SigningAuthorization> {
  return parseSigningAuthorization(await disableSigningIdentity('authorizations', id, versionNo));
}

export async function disableSealProfile(id: string, versionNo: string): Promise<SealProfile> {
  return parseSealProfile(await disableSigningIdentity('seals', id, versionNo));
}

export async function listProviderSubjectBindings(
  query: ProviderBindingPageQuery
): Promise<PageResult<EsignProviderSubjectBinding>> {
  return parsePageResult(
    await requestJson<unknown>(providerPagePath('subjects', query)),
    parseProviderSubjectBinding
  );
}

export async function upsertProviderSubjectBinding(
  payload: EsignProviderSubjectBindingPayload
): Promise<EsignProviderSubjectBinding> {
  return parseProviderSubjectBinding(await requestJson<unknown>('/esign/provider-bindings/subjects', {
    method: 'PUT',
    body: JSON.stringify(compact({
      id: payload.id,
      versionNo: payload.versionNo,
      provider: payload.provider,
      subjectType: payload.subjectType,
      subjectId: payload.subjectId,
      providerAccountId: payload.providerAccountId,
      providerOrganizationId: payload.providerOrganizationId,
      status: payload.status
    }))
  }));
}

export async function listProviderSealBindings(
  query: ProviderBindingPageQuery
): Promise<PageResult<EsignProviderSealBinding>> {
  return parsePageResult(
    await requestJson<unknown>(providerPagePath('seals', query)),
    parseProviderSealBinding
  );
}

export async function upsertProviderSealBinding(
  payload: EsignProviderSealBindingPayload
): Promise<EsignProviderSealBinding> {
  return parseProviderSealBinding(await requestJson<unknown>('/esign/provider-bindings/seals', {
    method: 'PUT',
    body: JSON.stringify(compact({
      id: payload.id,
      versionNo: payload.versionNo,
      provider: payload.provider,
      sealProfileId: payload.sealProfileId,
      providerSealId: payload.providerSealId,
      status: payload.status
    }))
  }));
}

export async function checkProviderReadiness(
  payload: EsignProviderReadinessPayload
): Promise<EsignProviderReadiness> {
  return parseProviderReadiness(await requestJson<unknown>('/esign/provider-bindings/readiness', {
    method: 'POST',
    body: JSON.stringify({
      provider: payload.provider,
      accountSubjectRef: subjectRefPayload(payload.accountSubjectRef),
      organizationSubjectRef: subjectRefPayload(payload.organizationSubjectRef),
      sealSubjectRef: payload.sealSubjectRef && subjectRefPayload(payload.sealSubjectRef)
    })
  }));
}

export async function listContractTemplates(query: PageQuery): Promise<PageResult<ContractTemplate>> {
  return parsePageResult(
    await requestJson<unknown>(`/contracts/templates?${toPageQuerySearchParams(query)}`),
    parseContractTemplate
  );
}

export async function createContractTemplate(
  payload: CreateContractTemplatePayload
): Promise<ContractTemplate> {
  return parseContractTemplate(await requestJson<unknown>('/contracts/templates', {
    method: 'POST',
    body: JSON.stringify(compact({
      templateCode: payload.templateCode,
      templateName: payload.templateName,
      bizScene: payload.bizScene,
      description: payload.description
    }))
  }));
}

export async function updateContractTemplate(
  templateId: string,
  payload: UpdateContractTemplatePayload
): Promise<ContractTemplate> {
  return parseContractTemplate(await requestJson<unknown>(`/contracts/templates/${encodeURIComponent(validateInternalId(templateId))}`, {
    method: 'PUT',
    body: JSON.stringify(compact({
      templateName: payload.templateName,
      bizScene: payload.bizScene,
      description: payload.description,
      versionNo: payload.versionNo
    }))
  }));
}

export async function disableContractTemplate(
  templateId: string,
  versionNo: string,
  reason?: string
): Promise<ContractTemplate> {
  return templateAction(templateId, 'disable', versionNo, reason);
}

export async function enableContractTemplate(
  templateId: string,
  versionNo: string,
  reason?: string
): Promise<ContractTemplate> {
  return templateAction(templateId, 'enable', versionNo, reason);
}

export async function deleteContractTemplate(
  templateId: string,
  versionNo: string,
  reason?: string
): Promise<void> {
  await requestJson<unknown>(`/contracts/templates/${encodeURIComponent(validateInternalId(templateId))}`, {
    method: 'DELETE',
    body: JSON.stringify(compact({ versionNo, reason }))
  });
}

export async function listContractTemplateVersions(
  templateId: string,
  query: PageQuery
): Promise<PageResult<ContractTemplateVersion>> {
  return parsePageResult(
    await requestJson<unknown>(`${templateVersionsPath(templateId)}?${toPageQuerySearchParams(query)}`),
    parseContractTemplateVersion
  );
}

export async function createContractTemplateVersion(
  templateId: string,
  payload: CreateContractTemplateVersionPayload
): Promise<ContractTemplateVersion> {
  return parseContractTemplateVersion(await requestJson<unknown>(templateVersionsPath(templateId), {
    method: 'POST',
    body: JSON.stringify(compact({
      versionName: payload.versionName,
      documentTemplateId: payload.documentTemplateId,
      documentRevisionId: payload.documentRevisionId,
      documentMappingId: payload.documentMappingId,
      changeSummary: payload.changeSummary
    }))
  }));
}

export async function deleteContractTemplateDraftVersion(
  templateId: string,
  versionId: string,
  versionNo: string,
  reason?: string
): Promise<void> {
  await requestJson<unknown>(templateVersionPath(templateId, versionId), {
    method: 'DELETE',
    body: JSON.stringify(compact({ versionNo, reason }))
  });
}

export async function saveContractTemplateVersion(
  templateId: string,
  versionId: string,
  payload: SaveContractTemplateVersionPayload
): Promise<ContractTemplateVersion> {
  return parseContractTemplateVersion(await requestJson<unknown>(templateVersionPath(templateId, versionId), {
    method: 'PUT',
    body: JSON.stringify(compact({
      versionName: payload.versionName,
      versionNo: payload.versionNo,
      documentTemplateId: payload.documentTemplateId,
      documentRevisionId: payload.documentRevisionId,
      documentMappingId: payload.documentMappingId,
      variableSchema: payload.variableSchema,
      signerSchema: payload.signerSchema.map(signerDefinitionPayload),
      signFieldSchema: payload.signFieldSchema.map(signFieldDefinitionPayload),
      sampleData: payload.sampleData,
      signMode: payload.signMode,
      signDeadlineDays: payload.signDeadlineDays,
      allowRuntimeSelection: payload.allowRuntimeSelection,
      entityOptions: payload.entityOptions.map((option) => ({
        signingEntityId: option.signingEntityId,
        defaultOption: option.defaultOption
      })),
      signerOptions: payload.signerOptions.map((option) => ({
        signingAuthorizationId: option.signingAuthorizationId,
        defaultOption: option.defaultOption
      })),
      sealOptions: payload.sealOptions.map((option) => ({
        sealProfileId: option.sealProfileId,
        defaultOption: option.defaultOption
      })),
      changeSummary: payload.changeSummary,
      previewId: payload.previewId,
      previewPdfChecksum: payload.previewPdfChecksum
    }))
  }));
}

export async function validateContractTemplateVersion(
  templateId: string,
  versionId: string,
  versionNo: string,
  reason?: string
): Promise<ContractTemplateValidationResult> {
  return parseTemplateValidationResult(await requestJson<unknown>(
    `${templateVersionPath(templateId, versionId)}/validate`,
    { method: 'POST', body: JSON.stringify(compact({ versionNo, reason })) }
  ));
}

export async function publishContractTemplateVersion(
  templateId: string,
  versionId: string,
  versionNo: string,
  reason?: string
): Promise<ContractTemplateVersion> {
  return parseContractTemplateVersion(await requestJson<unknown>(
    `${templateVersionPath(templateId, versionId)}/publish`,
    { method: 'POST', body: JSON.stringify(compact({ versionNo, reason })) }
  ));
}

export async function restoreContractTemplateVersion(
  templateId: string,
  versionId: string,
  versionNo: string,
  reason?: string
): Promise<ContractTemplateVersion> {
  return parseContractTemplateVersion(await requestJson<unknown>(
    `${templateVersionPath(templateId, versionId)}/restore`,
    { method: 'POST', body: JSON.stringify(compact({ versionNo, reason })) }
  ));
}

export async function createContractTemplatePreviewJob(
  templateId: string,
  versionId: string,
  payload: CreateContractTemplatePreviewJobPayload,
  signal?: AbortSignal
): Promise<ContractTemplatePreviewJobReference> {
  const raw = object(await requestJson<unknown>(
    `${templateVersionPath(templateId, versionId)}/preview-jobs`,
    {
      method: 'POST',
      body: JSON.stringify({
        versionNo: payload.rowVersionNo,
        documentTemplateId: payload.documentTemplateId,
        documentRevisionId: payload.documentRevisionId,
        documentMappingId: payload.documentMappingId,
        sampleData: payload.sampleData,
        signFields: payload.signFields.map(signFieldDefinitionPayload)
      }),
      signal
    }
  ), 'Invalid contract template preview job reference');
  return {
    jobId: id(raw.jobId, 'Invalid contract template preview job reference')
  };
}

export async function getContractTemplatePreviewJob(
  templateId: string,
  versionId: string,
  jobId: string,
  signal?: AbortSignal
): Promise<ContractTemplatePreviewJob> {
  return parseContractTemplatePreviewJob(await requestJson<unknown>(
    `${templateVersionPath(templateId, versionId)}/preview-jobs/${encodeURIComponent(validateInternalId(jobId))}`,
    { method: 'GET', signal }
  ));
}

export async function listContractDocumentOptions(): Promise<ContractDocumentOptionCatalog> {
  return parseDocumentOptionCatalog(await requestJson<unknown>('/contracts/templates/document-options'));
}

export async function listContractInstances(
  query: ContractInstancePageQuery
): Promise<PageResult<ContractInstance>> {
  const params = toPageQuerySearchParams(query);
  append(params, 'contractNo', query.contractNo);
  append(params, 'bizType', query.bizType);
  append(params, 'bizId', query.bizId);
  append(params, 'status', query.status);
  return parsePageResult(
    await requestJson<unknown>(`/contracts/instances?${params}`),
    parseContractInstance
  );
}

export async function createContractInstance(
  payload: CreateContractInstancePayload
): Promise<ContractCreateResult> {
  return parseContractCreateResult(await requestJson<unknown>('/contracts/instances', {
    method: 'POST',
    body: JSON.stringify(compact({
      bizType: payload.bizType,
      bizId: payload.bizId,
      contractTemplateCode: payload.contractTemplateCode,
      variables: payload.variables,
      businessSigners: payload.businessSigners?.map((signer) => compact({
        signerKey: signer.signerKey,
        signerType: signer.signerType,
        name: signer.name,
        mobile: signer.mobile,
        email: signer.email,
        organizationName: signer.organizationName,
        organizationRegistrationNo: signer.organizationRegistrationNo,
        legalRepresentativeName: signer.legalRepresentativeName,
        operatorName: signer.operatorName,
        refType: signer.refType,
        refId: signer.refId
      })),
      signingEntityId: payload.signingEntityId,
      signingAuthorizationId: payload.signingAuthorizationId,
      sealProfileId: payload.sealProfileId,
      idempotencyKey: payload.idempotencyKey
    }))
  }));
}

export async function getContractInstance(instanceId: string): Promise<ContractInstance> {
  return parseContractInstance(await requestJson<unknown>(contractInstancePath(instanceId)));
}

export async function getLatestEsignFlowByBusinessRef(
  bizType: string,
  bizId: string
): Promise<EsignFlow> {
  const params = new URLSearchParams({ bizType, bizId });
  return parseEsignFlow(await requestJson<unknown>(`/esign/flows/latest?${params}`));
}

async function templateAction(
  templateId: string,
  action: 'disable' | 'enable',
  versionNo: string,
  reason?: string
): Promise<ContractTemplate> {
  return parseContractTemplate(await requestJson<unknown>(
    `/contracts/templates/${encodeURIComponent(validateInternalId(templateId))}/${action}`,
    { method: 'POST', body: JSON.stringify(compact({ versionNo, reason })) }
  ));
}

export async function startContractSigning(
  instanceId: string,
  versionNo: string
): Promise<ContractInstance> {
  return contractInstanceAction(instanceId, 'start-signing', versionNo);
}

export async function cancelContractInstance(
  instanceId: string,
  versionNo: string
): Promise<ContractInstance> {
  return contractInstanceAction(instanceId, 'cancel', versionNo);
}

export async function retryContractGeneration(
  instanceId: string,
  versionNo: string
): Promise<ContractInstance> {
  return contractInstanceAction(instanceId, 'retry-generation', versionNo);
}

async function contractInstanceAction(
  instanceId: string,
  action: 'start-signing' | 'cancel' | 'retry-generation',
  versionNo: string
) {
  return parseContractInstance(await requestJson<unknown>(`${contractInstancePath(instanceId)}/${action}`, {
    method: 'POST',
    body: JSON.stringify({ versionNo })
  }));
}

function parseSigningIdentityCatalog(value: unknown): ContractSigningIdentityCatalog {
  const raw = object(value, 'Invalid signing identity catalog');
  return {
    entities: array(raw.entities, 'Invalid signing identity catalog').map(parseSigningEntity),
    signers: array(raw.signers, 'Invalid signing identity catalog').map(parseSignerProfile),
    authorizations: array(raw.authorizations, 'Invalid signing identity catalog').map(parseSigningAuthorization),
    seals: array(raw.seals, 'Invalid signing identity catalog').map(parseSealProfile)
  };
}

function parseSigningEntity(value: unknown): SigningEntity {
  const message = 'Invalid signing entity';
  const raw = object(value, message);
  return {
    id: id(raw.id, message),
    entityCode: text(raw.entityCode, message),
    entityName: text(raw.entityName, message),
    registrationNoMasked: optionalText(raw.registrationNoMasked, message),
    jurisdiction: optionalText(raw.jurisdiction, message),
    registeredAddressMasked: optionalText(raw.registeredAddressMasked, message),
    status: enumValue(raw.status, contractSigningIdentityStatuses, message),
    versionNo: versionString(raw.versionNo, message)
  };
}

function parseSignerProfile(value: unknown): SignerProfile {
  const message = 'Invalid signer profile';
  const raw = object(value, message);
  return {
    id: id(raw.id, message),
    signerCode: text(raw.signerCode, message),
    signerName: text(raw.signerName, message),
    mobileMasked: optionalText(raw.mobileMasked, message),
    emailMasked: optionalText(raw.emailMasked, message),
    status: enumValue(raw.status, contractSigningIdentityStatuses, message),
    versionNo: versionString(raw.versionNo, message)
  };
}

function parseSigningAuthorization(value: unknown): SigningAuthorization {
  const message = 'Invalid signing authorization';
  const raw = object(value, message);
  return {
    id: id(raw.id, message),
    signingEntityId: id(raw.signingEntityId, message),
    signerProfileId: id(raw.signerProfileId, message),
    capacity: enumValue(raw.capacity, contractSigningCapacities, message),
    authorizationStatus: enumValue(raw.authorizationStatus, contractSigningIdentityStatuses, message),
    effectiveFrom: optionalText(raw.effectiveFrom, message),
    effectiveTo: optionalText(raw.effectiveTo, message),
    versionNo: versionString(raw.versionNo, message)
  };
}

function parseSealProfile(value: unknown): SealProfile {
  const message = 'Invalid seal profile';
  const raw = object(value, message);
  return {
    id: id(raw.id, message),
    signingEntityId: id(raw.signingEntityId, message),
    sealCode: text(raw.sealCode, message),
    sealName: text(raw.sealName, message),
    purpose: optionalText(raw.purpose, message),
    status: enumValue(raw.status, contractSigningIdentityStatuses, message),
    versionNo: versionString(raw.versionNo, message)
  };
}

function parseProviderSubjectBinding(value: unknown): EsignProviderSubjectBinding {
  const message = 'Invalid provider subject binding';
  const raw = object(value, message);
  return {
    id: id(raw.id, message),
    provider: enumValue(raw.provider, esignProviders, message),
    subjectType: enumValue(raw.subjectType, esignProviderSubjectTypes, message),
    subjectId: id(raw.subjectId, message),
    providerAccountIdMasked: optionalText(raw.providerAccountIdMasked, message),
    providerOrganizationIdMasked: optionalText(raw.providerOrganizationIdMasked, message),
    status: enumValue(raw.status, esignProviderBindingStatuses, message),
    versionNo: versionString(raw.versionNo, message)
  };
}

function parseProviderSealBinding(value: unknown): EsignProviderSealBinding {
  const message = 'Invalid provider seal binding';
  const raw = object(value, message);
  return {
    id: id(raw.id, message),
    provider: enumValue(raw.provider, esignProviders, message),
    sealProfileId: id(raw.sealProfileId, message),
    providerSealIdMasked: optionalText(raw.providerSealIdMasked, message),
    status: enumValue(raw.status, esignProviderBindingStatuses, message),
    versionNo: versionString(raw.versionNo, message)
  };
}

function parseProviderReadiness(value: unknown): EsignProviderReadiness {
  const message = 'Invalid provider readiness';
  const raw = object(value, message);
  return {
    ready: booleanValue(raw.ready, message),
    errors: array(raw.errors, message).map((item) => {
      const error = object(item, message);
      return {
        slot: text(error.slot, message),
        subjectRef: parseSubjectRef(error.subjectRef, message),
        message: text(error.message, message)
      };
    })
  };
}

function parseContractTemplate(value: unknown): ContractTemplate {
  const message = 'Invalid contract template';
  const raw = object(value, message);
  return {
    id: id(raw.id, message),
    templateCode: text(raw.templateCode, message),
    templateName: text(raw.templateName, message),
    bizScene: text(raw.bizScene, message),
    status: enumValue(raw.status, contractTemplateStatuses, message),
    currentPublishedVersionId: optionalId(raw.currentPublishedVersionId, message),
    description: optionalText(raw.description, message),
    createdAt: text(raw.createdAt, message),
    updatedAt: text(raw.updatedAt, message),
    versionNo: versionString(raw.versionNo, message)
  };
}

function parseContractTemplateVersion(value: unknown): ContractTemplateVersion {
  const message = 'Invalid contract template version';
  const raw = object(value, message);
  return {
    id: id(raw.id, message),
    templateId: id(raw.templateId, message),
    versionNo: versionString(raw.versionNo, message),
    versionName: text(raw.versionName, message),
    status: enumValue(raw.status, contractTemplateVersionStatuses, message),
    documentTemplateId: id(raw.documentTemplateId, message),
    documentRevisionId: id(raw.documentRevisionId, message),
    documentMappingId: id(raw.documentMappingId, message),
    variableSchema: jsonObject(raw.variableSchema, message),
    signerSchema: array(raw.signerSchema, message).map(parseSignerDefinition),
    signFieldSchema: array(raw.signFieldSchema, message).map(parseSignFieldDefinition),
    sampleData: jsonObject(raw.sampleData, message),
    validationStatus: text(raw.validationStatus, message),
    validationErrors: textArray(raw.validationErrors, message),
    changeSummary: optionalText(raw.changeSummary, message),
    rowVersionNo: versionString(raw.rowVersionNo, message),
    previewInputHash: optionalText(raw.previewInputHash, message),
    previewPdfChecksum: optionalText(raw.previewPdfChecksum, message),
    previewPageCount: optionalInteger(raw.previewPageCount, message, 1),
    previewedAt: optionalText(raw.previewedAt, message),
    signingPolicy: raw.signingPolicy == null ? undefined : parseSigningPolicy(raw.signingPolicy),
    signingOptions: parseSigningOptions(raw.signingOptions),
    createdAt: text(raw.createdAt, message),
    updatedAt: text(raw.updatedAt, message),
    publishedAt: optionalText(raw.publishedAt, message)
  };
}

export function parseSignerDefinition(value: unknown): ContractSignerDefinition {
  const message = 'Invalid contract signer definition';
  const raw = object(value, message);
  return {
    signerKey: text(raw.signerKey, message),
    allowedSignerTypes: array(raw.allowedSignerTypes, message).map((type) => (
      enumValue(type, contractSignerTypes, message)
    )),
    signerRole: text(raw.signerRole, message),
    source: enumValue(raw.source, ['OUR_SIDE', 'BUSINESS_PARTY'] as const, message),
    signOrder: integer(raw.signOrder, message, 1),
    required: booleanValue(raw.required, message)
  };
}

export function parseSignFieldDefinition(value: unknown): ContractSignFieldDefinition {
  const message = 'Invalid contract sign field definition';
  const raw = object(value, message);
  return {
    fieldKey: text(raw.fieldKey, message),
    signerKey: text(raw.signerKey, message),
    actionsBySignerType: parseSignerActions(raw.actionsBySignerType, message),
    positionType: enumValue(raw.positionType, contractSignFieldPositionTypes, message),
    pageNo: optionalInteger(raw.pageNo, message, 1),
    x: optionalText(raw.x, message),
    y: optionalText(raw.y, message),
    width: text(raw.width, message),
    height: text(raw.height, message),
    keyword: optionalText(raw.keyword, message),
    keywordOccurrence: raw.positionType === 'KEYWORD'
      ? integer(raw.keywordOccurrence, message, 1) : optionalInteger(raw.keywordOccurrence, message, 1),
    keywordOffsetX: optionalText(raw.keywordOffsetX, message),
    keywordOffsetY: optionalText(raw.keywordOffsetY, message),
    coordinateOrigin: raw.positionType === 'COORDINATE'
      ? enumValue(raw.coordinateOrigin, contractSignFieldCoordinateOrigins, message)
      : optionalCoordinateOrigin(raw.coordinateOrigin, message),
    sealPurpose: optionalText(raw.sealPurpose, message)
  };
}

function parseContractTemplatePreviewJob(value: unknown): ContractTemplatePreviewJob {
  const message = 'Invalid contract template preview job';
  const raw = object(value, message);
  const status = enumValue(raw.status, contractTemplatePreviewJobStatuses, message);
  return {
    jobId: id(raw.jobId, message),
    previewId: optionalText(raw.previewId, message),
    status,
    fileCode: optionalText(raw.fileCode, message),
    pdfChecksum: optionalText(raw.pdfChecksum, message),
    pageCount: optionalInteger(raw.pageCount, message, 1),
    pages: array(raw.pages, message).map(parsePreviewPage),
    keywordMatches: array(raw.keywordMatches, message).map(parsePreviewKeywordMatch),
    resolvedFields: array(raw.resolvedFields, message).map(parsePreviewResolvedField),
    inputHash: optionalText(raw.inputHash, message),
    errorCode: optionalPreviewErrorCode(raw.errorCode, message),
    expiresAt: optionalText(raw.expiresAt, message)
  };
}

function parsePreviewPage(value: unknown): ContractTemplatePreviewPage {
  const message = 'Invalid contract template preview job';
  const raw = object(value, message);
  return {
    pageNo: integer(raw.pageNo, message, 1),
    width: text(raw.width, message),
    height: text(raw.height, message),
    rotation: rotation(raw.rotation, message)
  };
}

function parsePreviewKeywordMatch(value: unknown): ContractTemplatePreviewKeywordMatch {
  const message = 'Invalid contract template preview job';
  const raw = object(value, message);
  return {
    fieldKey: text(raw.fieldKey, message),
    occurrence: integer(raw.occurrence, message, 1),
    pageNo: integer(raw.pageNo, message, 1),
    x: text(raw.x, message),
    y: text(raw.y, message)
  };
}

function parsePreviewResolvedField(value: unknown): ContractTemplatePreviewResolvedField {
  const message = 'Invalid contract template preview job';
  const raw = object(value, message);
  return {
    fieldKey: text(raw.fieldKey, message),
    positionType: enumValue(raw.positionType, contractSignFieldPositionTypes, message),
    pageNo: integer(raw.pageNo, message, 1),
    x: text(raw.x, message),
    y: text(raw.y, message),
    width: text(raw.width, message),
    height: text(raw.height, message)
  };
}

function parseSignerActions(
  value: unknown,
  message: string
): Partial<Record<ContractSignerType, ContractSignAction>> {
  const raw = object(value, message);
  const result: Partial<Record<ContractSignerType, ContractSignAction>> = {};
  Object.entries(raw).forEach(([key, action]) => {
    const signerType = enumValue(key, contractSignerTypes, message);
    result[signerType] = enumValue(action, contractSignActions, message);
  });
  return result;
}

function parseSigningPolicy(value: unknown) {
  const message = 'Invalid contract signing policy';
  const raw = object(value, message);
  return {
    id: id(raw.id, message),
    signMode: enumValue(raw.signMode, contractSignModes, message),
    signDeadlineDays: integer(raw.signDeadlineDays, message, 1),
    allowRuntimeSelection: booleanValue(raw.allowRuntimeSelection, message),
    versionNo: versionString(raw.versionNo, message)
  };
}

function parseSigningOptions(value: unknown): ContractTemplateSigningOptions {
  const message = 'Invalid contract signing options';
  const raw = object(value, message);
  return {
    entities: array(raw.entities, message).map((item) => {
      const option = object(item, message);
      return {
        id: id(option.id, message),
        signingEntityId: id(option.signingEntityId, message),
        defaultOption: booleanValue(option.defaultOption, message)
      };
    }),
    signers: array(raw.signers, message).map((item) => {
      const option = object(item, message);
      return {
        id: id(option.id, message),
        signingAuthorizationId: id(option.signingAuthorizationId, message),
        defaultOption: booleanValue(option.defaultOption, message)
      };
    }),
    seals: array(raw.seals, message).map((item) => {
      const option = object(item, message);
      return {
        id: id(option.id, message),
        sealProfileId: id(option.sealProfileId, message),
        defaultOption: booleanValue(option.defaultOption, message)
      };
    })
  };
}

function parseTemplateValidationResult(value: unknown): ContractTemplateValidationResult {
  const message = 'Invalid contract template validation result';
  const raw = object(value, message);
  return { valid: booleanValue(raw.valid, message), errors: textArray(raw.errors, message) };
}

function parseDocumentOptionCatalog(value: unknown): ContractDocumentOptionCatalog {
  const message = 'Invalid contract document options';
  const raw = object(value, message);
  return {
    documents: array(raw.documents, message).map((item) => {
      const document = object(item, message);
      return {
        documentTemplateId: id(document.documentTemplateId, message),
        documentRevisionId: id(document.documentRevisionId, message),
        templateCode: text(document.templateCode, message),
        templateVersion: text(document.templateVersion, message),
        templateName: text(document.templateName, message),
        templateType: text(document.templateType, message),
        placeholders: Array.isArray(document.placeholders)
          ? textArray(document.placeholders, message)
          : [],
        mappings: array(document.mappings, message).map((mappingValue) => {
          const mapping = object(mappingValue, message);
          return {
            documentMappingId: id(mapping.documentMappingId, message),
            mappingCode: text(mapping.mappingCode, message),
            mappingName: text(mapping.mappingName, message),
            definition: parseDocumentMappingDefinition(mapping.definition, message)
          };
        })
      };
    })
  };
}

function parseDocumentMappingDefinition(
  value: unknown,
  message: string
): ContractDocumentMappingDefinition | undefined {
  if (value == null) {
    return undefined;
  }
  const definition = object(value, message);
  return {
    fields: array(definition.fields, message).map((item) => {
      const field = object(item, message);
      const parsed: ContractDocumentMappingDefinition['fields'][number] = {
        targetField: text(field.targetField, message),
        sourcePath: text(field.sourcePath, message),
        type: text(field.type, message),
        required: booleanValue(field.required, message)
      };
      const defaultValue = optionalText(field.defaultValue, message);
      const onValue = optionalText(field.onValue, message);
      const offValue = optionalText(field.offValue, message);
      if (defaultValue !== undefined) parsed.defaultValue = defaultValue;
      if (onValue !== undefined) parsed.onValue = onValue;
      if (offValue !== undefined) parsed.offValue = offValue;
      if (field.invertBoolean != null) {
        parsed.invertBoolean = booleanValue(field.invertBoolean, message);
      }
      if (Array.isArray(field.transforms)) {
        parsed.transforms = textArray(field.transforms, message);
      }
      return parsed;
    })
  };
}

function parseContractInstance(value: unknown): ContractInstance {
  const message = 'Invalid contract instance';
  const raw = object(value, message);
  return {
    id: id(raw.id, message),
    bizType: text(raw.bizType, message),
    bizId: text(raw.bizId, message),
    contractNo: text(raw.contractNo, message),
    templateId: id(raw.templateId, message),
    templateVersionId: id(raw.templateVersionId, message),
    generatedFileCode: optionalText(raw.generatedFileCode, message),
    signedFileCode: optionalText(raw.signedFileCode, message),
    status: enumValue(raw.status, contractInstanceStatuses, message),
    signingEntityId: id(raw.signingEntityId, message),
    signerProfileId: id(raw.signerProfileId, message),
    sealProfileId: id(raw.sealProfileId, message),
    variableSnapshot: jsonObject(raw.variableSnapshot, message),
    signingEntitySnapshot: jsonObject(raw.signingEntitySnapshot, message),
    signerSnapshot: jsonObjectArray(raw.signerSnapshot, message),
    signingPolicySnapshot: jsonObject(raw.signingPolicySnapshot, message),
    signFieldSnapshot: jsonObjectArray(raw.signFieldSnapshot, message),
    latestSigningAttempt: raw.latestSigningAttempt == null
      ? undefined
      : parseLatestSigningAttempt(raw.latestSigningAttempt),
    createdAt: text(raw.createdAt, message),
    updatedAt: text(raw.updatedAt, message),
    versionNo: versionString(raw.versionNo, message)
  };
}

function parseLatestSigningAttempt(value: unknown): NonNullable<ContractInstance['latestSigningAttempt']> {
  const message = 'Invalid latest signing attempt';
  const raw = object(value, message);
  return {
    status: enumValue(raw.status, esignFlowStatuses, message),
    failureReason: optionalText(raw.failureReason, message)
  };
}

function parseEsignFlow(value: unknown): EsignFlow {
  const message = 'Invalid esign flow';
  const raw = object(value, message);
  return {
    flowId: id(raw.flowId, message),
    flowNo: text(raw.flowNo, message),
    provider: raw.provider == null ? undefined : enumValue(raw.provider, esignProviders, message),
    bizType: text(raw.bizType, message),
    bizId: text(raw.bizId, message),
    sourceFileCode: optionalText(raw.sourceFileCode, message),
    signedFileCode: optionalText(raw.signedFileCode, message),
    status: enumValue(raw.status, esignFlowStatuses, message),
    signMode: raw.signMode == null ? undefined : enumValue(raw.signMode, contractSignModes, message),
    signers: array(raw.signers, message).map(parseEsignFlowSigner),
    signFields: array(raw.signFields, message).map(parseEsignFlowSignField),
    expiresAt: optionalText(raw.expiresAt, message),
    completedAt: optionalText(raw.completedAt, message),
    rejectedAt: optionalText(raw.rejectedAt, message),
    cancelledAt: optionalText(raw.cancelledAt, message),
    archivedAt: optionalText(raw.archivedAt, message),
    lastError: optionalText(raw.lastError, message)
  };
}

function parseEsignFlowSigner(value: unknown): EsignFlow['signers'][number] {
  const message = 'Invalid esign flow signer';
  const raw = object(value, message);
  return {
    signerId: id(raw.signerId, message),
    signerKey: text(raw.signerKey, message),
    signerType: enumValue(raw.signerType, contractSignerTypes, message),
    signerRole: text(raw.signerRole, message),
    name: optionalText(raw.name, message),
    organizationName: optionalText(raw.organizationName, message),
    legalRepresentativeName: optionalText(raw.legalRepresentativeName, message),
    operatorName: optionalText(raw.operatorName, message),
    refType: optionalText(raw.refType, message),
    refId: optionalText(raw.refId, message),
    signOrder: optionalInteger(raw.signOrder, message, 1),
    required: booleanValue(raw.required, message),
    status: enumValue(raw.status, esignSignerStatuses, message),
    signUrl: optionalText(raw.signUrl, message),
    signUrlExpiresAt: optionalText(raw.signUrlExpiresAt, message),
    providerSmsNoticeStatus: raw.providerSmsNoticeStatus == null
      ? undefined
      : enumValue(raw.providerSmsNoticeStatus, esignProviderSmsNoticeStatuses, message),
    providerSmsNoticeUpdatedAt: optionalText(raw.providerSmsNoticeUpdatedAt, message),
    providerSmsNoticeFailureReason: optionalText(raw.providerSmsNoticeFailureReason, message),
    signedAt: optionalText(raw.signedAt, message),
    rejectedAt: optionalText(raw.rejectedAt, message),
    rejectReason: optionalText(raw.rejectReason, message)
  };
}

function parseEsignFlowSignField(value: unknown): EsignFlow['signFields'][number] {
  const message = 'Invalid esign flow sign field';
  const raw = object(value, message);
  return {
    fieldId: id(raw.fieldId, message),
    signerId: id(raw.signerId, message),
    fieldKey: text(raw.fieldKey, message),
    action: enumValue(raw.action, contractSignActions, message),
    positionType: enumValue(raw.positionType, contractSignFieldPositionTypes, message),
    pageNo: optionalInteger(raw.pageNo, message, 1),
    x: optionalText(raw.x, message),
    y: optionalText(raw.y, message),
    width: optionalText(raw.width, message),
    height: optionalText(raw.height, message),
    keyword: optionalText(raw.keyword, message),
    keywordOffsetX: optionalText(raw.keywordOffsetX, message),
    keywordOffsetY: optionalText(raw.keywordOffsetY, message)
  };
}

function parseContractCreateResult(value: unknown): ContractCreateResult {
  const message = 'Invalid contract create result';
  const raw = object(value, message);
  return {
    contractInstanceId: id(raw.contractInstanceId, message),
    contractNo: text(raw.contractNo, message),
    status: enumValue(raw.status, contractInstanceStatuses, message),
    jobId: id(raw.jobId, message)
  };
}

function identityPagePath(segment: 'entities' | 'signers' | 'seals', query: ContractIdentityPageQuery) {
  const params = toPageQuerySearchParams(query);
  params.set('includeDisabled', String(query.includeDisabled ?? false));
  return `/contracts/signing-identities/${segment}?${params}`;
}

function disableSigningIdentity(
  segment: 'entities' | 'signers' | 'authorizations' | 'seals',
  id: string,
  versionNo: string
) {
  return requestJson<unknown>(
    `/contracts/signing-identities/${segment}/${encodeURIComponent(validateInternalId(id))}/disable`,
    { method: 'POST', body: JSON.stringify({ versionNo }) }
  );
}

function providerPagePath(segment: 'subjects' | 'seals', query: ProviderBindingPageQuery) {
  const params = toPageQuerySearchParams(query);
  params.set('provider', query.provider);
  return `/esign/provider-bindings/${segment}?${params}`;
}

function templateVersionsPath(templateId: string) {
  return `/contracts/templates/${encodeURIComponent(validateInternalId(templateId))}/versions`;
}

function templateVersionPath(templateId: string, versionId: string) {
  return `${templateVersionsPath(templateId)}/${encodeURIComponent(validateInternalId(versionId))}`;
}

function contractInstancePath(instanceId: string) {
  return `/contracts/instances/${encodeURIComponent(validateInternalId(instanceId))}`;
}

function signerDefinitionPayload(value: ContractSignerDefinition) {
  return {
    signerKey: value.signerKey,
    allowedSignerTypes: [...value.allowedSignerTypes],
    signerRole: value.signerRole,
    source: value.source,
    signOrder: value.signOrder,
    required: value.required
  };
}

function signFieldDefinitionPayload(value: ContractSignFieldDefinition) {
  return compact({
    fieldKey: value.fieldKey,
    signerKey: value.signerKey,
    actionsBySignerType: { ...value.actionsBySignerType },
    positionType: value.positionType,
    pageNo: value.pageNo,
    x: value.x,
    y: value.y,
    width: value.width,
    height: value.height,
    keyword: value.keyword,
    keywordOccurrence: value.keywordOccurrence,
    keywordOffsetX: value.keywordOffsetX,
    keywordOffsetY: value.keywordOffsetY,
    coordinateOrigin: value.coordinateOrigin,
    sealPurpose: value.sealPurpose
  });
}

function subjectRefPayload(value: EsignSubjectRef) {
  return { type: value.type, id: value.id };
}

function parseSubjectRef(value: unknown, message: string): EsignSubjectRef {
  const raw = object(value, message);
  return {
    type: enumValue(raw.type, esignSubjectRefTypes, message),
    id: id(raw.id, message)
  };
}

function compact(value: Record<string, unknown>) {
  return Object.fromEntries(Object.entries(value).filter(([, item]) => item !== undefined));
}

function append(params: URLSearchParams, key: string, value?: string) {
  if (value) {
    params.set(key, value);
  }
}

function object(value: unknown, message: string): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error(message);
  }
  return value as Record<string, unknown>;
}

function jsonObject(value: unknown, message: string): JsonObject {
  return object(value, message);
}

function jsonObjectArray(value: unknown, message: string): JsonObject[] {
  return array(value, message).map((item) => jsonObject(item, message));
}

function array(value: unknown, message: string): unknown[] {
  if (!Array.isArray(value)) {
    throw new Error(message);
  }
  return value;
}

function text(value: unknown, message: string): string {
  if (typeof value !== 'string' || !value.trim()) {
    throw new Error(message);
  }
  return value;
}

function optionalText(value: unknown, message: string): string | undefined {
  if (value == null || value === '') {
    return undefined;
  }
  return text(value, message);
}





function optionalCoordinateOrigin(
  value: unknown,
  message: string
): ContractSignFieldCoordinateOrigin | undefined {
  return value == null ? undefined : enumValue(value, contractSignFieldCoordinateOrigins, message);
}

function optionalPreviewErrorCode(
  value: unknown,
  message: string
): ContractTemplatePreviewErrorCode | undefined {
  return value == null ? undefined : enumValue(value, contractTemplatePreviewErrorCodes, message);
}

function integer(value: unknown, message: string, minimum: number): number {
  const parsed = typeof value === 'string' && value.trim() ? Number(value) : value;
  if (typeof parsed !== 'number' || !Number.isSafeInteger(parsed) || parsed < minimum) {
    throw new Error(message);
  }
  return parsed;
}

function rotation(value: unknown, message: string): 0 | 90 | 180 | 270 {
  const parsed = integer(value, message, 0);
  if (parsed !== 0 && parsed !== 90 && parsed !== 180 && parsed !== 270) {
    throw new Error(message);
  }
  return parsed;
}

function optionalInteger(value: unknown, message: string, minimum: number): number | undefined {
  return value == null ? undefined : integer(value, message, minimum);
}

function booleanValue(value: unknown, message: string): boolean {
  if (typeof value !== 'boolean') {
    throw new Error(message);
  }
  return value;
}

function textArray(value: unknown, message: string): string[] {
  return array(value, message).map((item) => text(item, message));
}

function enumValue<T extends string>(value: unknown, candidates: readonly T[], message: string): T {
  if (typeof value !== 'string' || !candidates.includes(value as T)) {
    throw new Error(message);
  }
  return value as T;
}
