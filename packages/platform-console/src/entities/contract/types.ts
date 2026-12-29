export const contractSigningIdentityStatuses = ['ACTIVE', 'DISABLED'] as const;
export type ContractSigningIdentityStatus = typeof contractSigningIdentityStatuses[number];

export const contractSigningCapacities = [
  'OPERATOR',
  'LEGAL_REPRESENTATIVE',
  'AUTHORIZED_REPRESENTATIVE'
] as const;
export type ContractSigningCapacity = typeof contractSigningCapacities[number];

export const esignProviders = ['ESIGNBAO'] as const;
export type EsignProvider = typeof esignProviders[number];

export const esignProviderSubjectTypes = ['SIGNING_ENTITY', 'SIGNER_PROFILE'] as const;
export type EsignProviderSubjectType = typeof esignProviderSubjectTypes[number];

export const esignProviderBindingStatuses = ['ACTIVE', 'DISABLED'] as const;
export type EsignProviderBindingStatus = typeof esignProviderBindingStatuses[number];

export const esignSubjectRefTypes = [
  'CONTRACT_SIGNING_ENTITY',
  'CONTRACT_SIGNER_PROFILE',
  'CONTRACT_SEAL_PROFILE'
] as const;
export type EsignSubjectRefType = typeof esignSubjectRefTypes[number];

export const contractTemplateStatuses = ['DRAFT', 'ACTIVE', 'DISABLED'] as const;
export type ContractTemplateStatus = typeof contractTemplateStatuses[number];

export const contractTemplateVersionStatuses = [
  'DRAFT',
  'VALIDATED',
  'PUBLISHED',
  'RETIRED',
  'REJECTED'
] as const;
export type ContractTemplateVersionStatus = typeof contractTemplateVersionStatuses[number];

export const contractSignModes = ['PARALLEL', 'SEQUENTIAL'] as const;
export type ContractSignMode = typeof contractSignModes[number];

export const contractSignerTypes = ['PERSON', 'ORGANIZATION', 'LEGAL_REPRESENTATIVE'] as const;
export type ContractSignerType = typeof contractSignerTypes[number];

export const contractSignActions = ['PERSON_SIGNATURE', 'ORG_SEAL', 'LEGAL_REP_SIGNATURE'] as const;
export type ContractSignAction = typeof contractSignActions[number];

export const contractSignFieldPositionTypes = ['COORDINATE', 'KEYWORD'] as const;
export type ContractSignFieldPositionType = typeof contractSignFieldPositionTypes[number];

export const contractSignFieldCoordinateOrigins = ['PDF_BOTTOM_LEFT'] as const;
export type ContractSignFieldCoordinateOrigin = typeof contractSignFieldCoordinateOrigins[number];

export const contractTemplatePreviewJobStatuses = ['PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED', 'EXPIRED'] as const;
export type ContractTemplatePreviewJobStatus = typeof contractTemplatePreviewJobStatuses[number];

export const contractTemplatePreviewErrorCodes = [
  'CONTRACT_TEMPLATE_PREVIEW_STALE',
  'CONTRACT_TEMPLATE_PREVIEW_EXPIRED',
  'CONTRACT_PDF_CONVERSION_UNAVAILABLE',
  'CONTRACT_PDF_CONVERSION_TIMEOUT',
  'CONTRACT_PDF_CONVERSION_FAILED',
  'CONTRACT_PDF_CONVERSION_RESULT_UNKNOWN',
  'CONTRACT_PREVIEW_PDF_INVALID',
  'CONTRACT_SIGN_KEYWORD_NOT_FOUND',
  'CONTRACT_SIGN_KEYWORD_AMBIGUOUS',
  'CONTRACT_SIGN_KEYWORD_OCCURRENCE_INVALID',
  'CONTRACT_SIGN_FIELD_OUT_OF_BOUNDS'
] as const;
export type ContractTemplatePreviewErrorCode = typeof contractTemplatePreviewErrorCodes[number];

export const contractInstanceStatuses = [
  'PREPARING',
  'GENERATED',
  'SIGNING',
  'SIGNED',
  'SIGN_REJECTED',
  'SIGN_EXPIRED',
  'CANCELLED',
  'FAILED'
] as const;
export type ContractInstanceStatus = typeof contractInstanceStatuses[number];

export const esignFlowStatuses = [
  'PREPARING',
  'SIGN_URL_READY',
  'SIGNING',
  'COMPLETED_PENDING_ARCHIVE',
  'COMPLETED',
  'REJECTED',
  'EXPIRED',
  'CANCELLED',
  'FAILED'
] as const;
export type EsignFlowStatus = typeof esignFlowStatuses[number];

export const esignSignerStatuses = [
  'PENDING',
  'SIGN_URL_READY',
  'SIGNING',
  'SIGNED',
  'REJECTED',
  'EXPIRED',
  'CANCELLED',
  'SKIPPED'
] as const;
export type EsignSignerStatus = typeof esignSignerStatuses[number];

export const esignProviderSmsNoticeStatuses = [
  'NOT_REQUESTED',
  'ACCEPTED',
  'FAILED',
  'UNKNOWN'
] as const;
export type EsignProviderSmsNoticeStatus = typeof esignProviderSmsNoticeStatuses[number];

export type JsonObject = Record<string, unknown>;

export type SigningEntity = {
  id: string;
  entityCode: string;
  entityName: string;
  registrationNoMasked?: string;
  jurisdiction?: string;
  registeredAddressMasked?: string;
  status: ContractSigningIdentityStatus;
  versionNo: string;
};

export type SignerProfile = {
  id: string;
  signerCode: string;
  signerName: string;
  mobileMasked?: string;
  emailMasked?: string;
  status: ContractSigningIdentityStatus;
  versionNo: string;
};

export type SigningAuthorization = {
  id: string;
  signingEntityId: string;
  signerProfileId: string;
  capacity: ContractSigningCapacity;
  authorizationStatus: ContractSigningIdentityStatus;
  effectiveFrom?: string;
  effectiveTo?: string;
  versionNo: string;
};

export type SealProfile = {
  id: string;
  signingEntityId: string;
  sealCode: string;
  sealName: string;
  purpose?: string;
  status: ContractSigningIdentityStatus;
  versionNo: string;
};

export type ContractSigningIdentityCatalog = {
  entities: SigningEntity[];
  signers: SignerProfile[];
  authorizations: SigningAuthorization[];
  seals: SealProfile[];
};

export type SigningEntityPayload = {
  id?: string;
  entityCode: string;
  entityName: string;
  registrationNo?: string;
  jurisdiction?: string;
  registeredAddress?: string;
  versionNo?: string;
};

export type SignerProfilePayload = {
  id?: string;
  signerCode: string;
  signerName: string;
  mobile?: string;
  email?: string;
  versionNo?: string;
};

export type SigningAuthorizationPayload = {
  id?: string;
  signingEntityId?: string;
  signerProfileId?: string;
  capacity: ContractSigningCapacity;
  effectiveFrom?: string;
  effectiveTo?: string;
  versionNo?: string;
};

export type SealProfilePayload = {
  id?: string;
  signingEntityId?: string;
  sealCode: string;
  sealName: string;
  purpose?: string;
  versionNo?: string;
};

export type EsignProviderSubjectBinding = {
  id: string;
  provider: EsignProvider;
  subjectType: EsignProviderSubjectType;
  subjectId: string;
  providerAccountIdMasked?: string;
  providerOrganizationIdMasked?: string;
  status: EsignProviderBindingStatus;
  versionNo: string;
};

export type EsignProviderSealBinding = {
  id: string;
  provider: EsignProvider;
  sealProfileId: string;
  providerSealIdMasked?: string;
  status: EsignProviderBindingStatus;
  versionNo: string;
};

export type EsignProviderSubjectBindingPayload = {
  id?: string;
  versionNo?: string;
  provider: EsignProvider;
  subjectType: EsignProviderSubjectType;
  subjectId: string;
  providerAccountId?: string;
  providerOrganizationId?: string;
  status: EsignProviderBindingStatus;
};

export type EsignProviderSealBindingPayload = {
  id?: string;
  versionNo?: string;
  provider: EsignProvider;
  sealProfileId: string;
  providerSealId?: string;
  status: EsignProviderBindingStatus;
};

export type EsignSubjectRef = { type: EsignSubjectRefType; id: string };

export type EsignProviderReadinessPayload = {
  provider: EsignProvider;
  accountSubjectRef: EsignSubjectRef;
  organizationSubjectRef: EsignSubjectRef;
  sealSubjectRef?: EsignSubjectRef;
};

export type EsignProviderReadiness = {
  ready: boolean;
  errors: Array<{ slot: string; subjectRef: EsignSubjectRef; message: string }>;
};

export type ContractTemplate = {
  id: string;
  templateCode: string;
  templateName: string;
  bizScene: string;
  status: ContractTemplateStatus;
  currentPublishedVersionId?: string;
  description?: string;
  createdAt: string;
  updatedAt: string;
  versionNo: string;
};

export type ContractSignerDefinition = {
  signerKey: string;
  allowedSignerTypes: ContractSignerType[];
  signerRole: string;
  source: 'OUR_SIDE' | 'BUSINESS_PARTY';
  signOrder: number;
  required: boolean;
};

export type ContractSignFieldDefinition = {
  fieldKey: string;
  signerKey: string;
  actionsBySignerType: Partial<Record<ContractSignerType, ContractSignAction>>;
  positionType: ContractSignFieldPositionType;
  pageNo?: number;
  x?: string;
  y?: string;
  width: string;
  height: string;
  keyword?: string;
  keywordOccurrence?: number;
  keywordOffsetX?: string;
  keywordOffsetY?: string;
  coordinateOrigin?: ContractSignFieldCoordinateOrigin;
  sealPurpose?: string;
};

export type ContractTemplateSigningPolicy = {
  id: string;
  signMode: ContractSignMode;
  signDeadlineDays: number;
  allowRuntimeSelection: boolean;
  versionNo: string;
};

export type ContractTemplateSigningOptions = {
  entities: Array<{ id: string; signingEntityId: string; defaultOption: boolean }>;
  signers: Array<{ id: string; signingAuthorizationId: string; defaultOption: boolean }>;
  seals: Array<{ id: string; sealProfileId: string; defaultOption: boolean }>;
};

export type ContractTemplateVersion = {
  id: string;
  templateId: string;
  versionNo: string;
  versionName: string;
  status: ContractTemplateVersionStatus;
  documentTemplateId: string;
  documentRevisionId: string;
  documentMappingId: string;
  variableSchema: JsonObject;
  signerSchema: ContractSignerDefinition[];
  signFieldSchema: ContractSignFieldDefinition[];
  sampleData: JsonObject;
  validationStatus: string;
  validationErrors: string[];
  changeSummary?: string;
  rowVersionNo: string;
  previewInputHash?: string;
  previewPdfChecksum?: string;
  previewPageCount?: number;
  previewedAt?: string;
  signingPolicy?: ContractTemplateSigningPolicy;
  signingOptions: ContractTemplateSigningOptions;
  createdAt: string;
  updatedAt: string;
  publishedAt?: string;
};

export type CreateContractTemplatePayload = {
  templateCode: string;
  templateName: string;
  bizScene: string;
  description?: string;
};

export type UpdateContractTemplatePayload = {
  templateName: string;
  bizScene: string;
  description?: string;
  versionNo: string;
};

export type CreateContractTemplateVersionPayload = {
  versionName: string;
  documentTemplateId?: string;
  documentRevisionId?: string;
  documentMappingId?: string;
  changeSummary?: string;
};

export type SaveContractTemplateVersionPayload = {
  versionName: string;
  documentTemplateId: string;
  documentRevisionId: string;
  documentMappingId: string;
  changeSummary?: string;
  versionNo: string;
  variableSchema: JsonObject;
  signerSchema: ContractSignerDefinition[];
  signFieldSchema: ContractSignFieldDefinition[];
  sampleData: JsonObject;
  signMode: ContractSignMode;
  signDeadlineDays: number;
  allowRuntimeSelection: boolean;
  entityOptions: Array<{ signingEntityId: string; defaultOption: boolean }>;
  signerOptions: Array<{ signingAuthorizationId: string; defaultOption: boolean }>;
  sealOptions: Array<{ sealProfileId: string; defaultOption: boolean }>;
  previewId?: string;
  previewPdfChecksum?: string;
};

export type ContractDocumentOptionCatalog = {
  documents: Array<{
    documentTemplateId: string;
    documentRevisionId: string;
    templateCode: string;
    templateVersion: string;
    templateName: string;
    templateType: string;
    placeholders: string[];
    mappings: Array<{
      documentMappingId: string;
      mappingCode: string;
      mappingName: string;
      definition?: ContractDocumentMappingDefinition;
    }>;
  }>;
};

export type ContractDocumentMappingDefinition = {
  fields: Array<{
    targetField: string;
    sourcePath: string;
    type: string;
    required: boolean;
    defaultValue?: string;
    onValue?: string;
    offValue?: string;
    invertBoolean?: boolean;
    transforms?: string[];
  }>;
};

export type ContractTemplateValidationResult = { valid: boolean; errors: string[] };

export type CreateContractTemplatePreviewJobPayload = {
  rowVersionNo: string;
  documentTemplateId: string;
  documentRevisionId: string;
  documentMappingId: string;
  sampleData: JsonObject;
  signFields: ContractSignFieldDefinition[];
};

export type ContractTemplatePreviewJobReference = {
  jobId: string;
};

export type ContractTemplatePreviewPage = {
  pageNo: number;
  width: string;
  height: string;
  rotation: 0 | 90 | 180 | 270;
};

export type ContractTemplatePreviewKeywordMatch = {
  fieldKey: string;
  occurrence: number;
  pageNo: number;
  x: string;
  y: string;
};

export type ContractTemplatePreviewResolvedField = {
  fieldKey: string;
  positionType: ContractSignFieldPositionType;
  pageNo: number;
  x: string;
  y: string;
  width: string;
  height: string;
};

export type ContractTemplatePreviewJob = {
  jobId: string;
  previewId?: string;
  status: ContractTemplatePreviewJobStatus;
  fileCode?: string;
  pdfChecksum?: string;
  pageCount?: number;
  pages: ContractTemplatePreviewPage[];
  keywordMatches: ContractTemplatePreviewKeywordMatch[];
  resolvedFields: ContractTemplatePreviewResolvedField[];
  inputHash?: string;
  errorCode?: ContractTemplatePreviewErrorCode;
  expiresAt?: string;
};

export type ContractBusinessSignerPayload = {
  signerKey: string;
  signerType: ContractSignerType;
  name?: string;
  mobile?: string;
  email?: string;
  organizationName?: string;
  organizationRegistrationNo?: string;
  legalRepresentativeName?: string;
  operatorName?: string;
  refType?: string;
  refId?: string;
};

export type CreateContractInstancePayload = {
  bizType: string;
  bizId: string;
  contractTemplateCode: string;
  variables?: JsonObject;
  businessSigners?: ContractBusinessSignerPayload[];
  signingEntityId?: string;
  signingAuthorizationId?: string;
  sealProfileId?: string;
  idempotencyKey: string;
};

export type ContractCreateResult = {
  contractInstanceId: string;
  contractNo: string;
  status: ContractInstanceStatus;
  jobId: string;
};

export type EsignFlow = {
  flowId: string;
  flowNo: string;
  provider?: EsignProvider;
  bizType: string;
  bizId: string;
  sourceFileCode?: string;
  signedFileCode?: string;
  status: EsignFlowStatus;
  signMode?: ContractSignMode;
  signers: EsignFlowSigner[];
  signFields: EsignFlowSignField[];
  expiresAt?: string;
  completedAt?: string;
  rejectedAt?: string;
  cancelledAt?: string;
  archivedAt?: string;
  lastError?: string;
};

export type EsignFlowSigner = {
  signerId: string;
  signerKey: string;
  signerType: ContractSignerType;
  signerRole: string;
  name?: string;
  organizationName?: string;
  legalRepresentativeName?: string;
  operatorName?: string;
  refType?: string;
  refId?: string;
  signOrder?: number;
  required: boolean;
  status: EsignSignerStatus;
  signUrl?: string;
  signUrlExpiresAt?: string;
  providerSmsNoticeStatus?: EsignProviderSmsNoticeStatus;
  providerSmsNoticeUpdatedAt?: string;
  providerSmsNoticeFailureReason?: string;
  signedAt?: string;
  rejectedAt?: string;
  rejectReason?: string;
};

export type EsignFlowSignField = {
  fieldId: string;
  signerId: string;
  fieldKey: string;
  action: ContractSignAction;
  positionType: ContractSignFieldPositionType;
  pageNo?: number;
  x?: string;
  y?: string;
  width?: string;
  height?: string;
  keyword?: string;
  keywordOffsetX?: string;
  keywordOffsetY?: string;
};

export type ContractInstance = {
  id: string;
  bizType: string;
  bizId: string;
  contractNo: string;
  templateId: string;
  templateVersionId: string;
  generatedFileCode?: string;
  signedFileCode?: string;
  status: ContractInstanceStatus;
  signingEntityId: string;
  signerProfileId: string;
  sealProfileId: string;
  variableSnapshot: JsonObject;
  signingEntitySnapshot: JsonObject;
  signerSnapshot: JsonObject[];
  signingPolicySnapshot: JsonObject;
  signFieldSnapshot: JsonObject[];
  latestSigningAttempt?: {
    status: EsignFlowStatus;
    failureReason?: string;
  };
  createdAt: string;
  updatedAt: string;
  versionNo: string;
};
