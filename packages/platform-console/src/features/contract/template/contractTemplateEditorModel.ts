import type {
  ContractDocumentOptionCatalog,
  ContractSignMode,
  ContractSignAction,
  ContractSignFieldDefinition,
  ContractSignerDefinition,
  ContractSignerType,
  ContractTemplateVersion,
  SaveContractTemplateVersionPayload,
  JsonObject
} from '../../../entities/contract/types';

import { canSerializeJsonNumber } from '../../../shared/utils/jsonNumber';
import { canonicalJsonSource } from '../../../shared/utils/canonicalJsonValue';

// A later edit by another operator is not a receipt for this save. Compare the
// editable data and defaults, excluding the generated policy and relation IDs.
export function matchesSavedContractDraft(saved: ContractTemplateVersion, request: SaveContractTemplateVersionPayload) {
  const policy = saved.signingPolicy;
  if (saved.status !== 'DRAFT' || saved.validationStatus !== 'NOT_VALIDATED' || !policy ||
    BigInt(saved.rowVersionNo) !== BigInt(request.versionNo) + 1n ||
    (request.previewPdfChecksum && request.previewPdfChecksum !== saved.previewPdfChecksum)) return false;

  const identity = (value: SaveContractTemplateVersionPayload) => canonicalJsonSource(JSON.stringify({
    versionName: value.versionName.trim(),
    changeSummary: value.changeSummary?.trim() || '',
    documentTemplateId: value.documentTemplateId,
    documentRevisionId: value.documentRevisionId,
    documentMappingId: value.documentMappingId,
    variableSchema: value.variableSchema,
    signerSchema: value.signerSchema,
    signFieldSchema: value.signFieldSchema,
    sampleData: value.sampleData,
    signMode: value.signMode,
    signDeadlineDays: value.signDeadlineDays,
    allowRuntimeSelection: value.allowRuntimeSelection,
    entities: value.entityOptions.map(row => [row.signingEntityId, row.defaultOption]).sort(),
    signers: value.signerOptions.map(row => [row.signingAuthorizationId, row.defaultOption]).sort(),
    seals: value.sealOptions.map(row => [row.sealProfileId, row.defaultOption]).sort()
  }));
  return identity(request) === identity({
    ...saved, ...policy,
    entityOptions: saved.signingOptions.entities,
    signerOptions: saved.signingOptions.signers,
    sealOptions: saved.signingOptions.seals
  });
}

export type ContractVariableDefinition = {
  key: string;
  type: string;
  title?: string;
  description?: string;
  required: boolean;
  propertyExtensions: JsonObject;
};

export type InitialContractDraftConfiguration = {
  variableSchema: JsonObject;
  signerSchema: ContractSignerDefinition[];
  signFieldSchema: ContractSignFieldDefinition[];
  sampleData: JsonObject;
  signMode: ContractSignMode;
  signDeadlineDays: number;
  allowRuntimeSelection: boolean;
};

type ContractDocumentOption = ContractDocumentOptionCatalog['documents'][number];
type ContractDocumentMappingOption = ContractDocumentOption['mappings'][number];

const PROPERTY_FIELDS = new Set(['type', 'title', 'description']);
const VARIABLE_TYPES = new Set(['string', 'number', 'integer', 'boolean', 'object', 'array']);
const VARIABLE_KEY_PATTERN = /^[A-Za-z_][A-Za-z0-9_]{0,127}$/;

export function readVariableDefinitions(schema: JsonObject): ContractVariableDefinition[] {
  const properties = isJsonObject(schema.properties) ? schema.properties : {};
  const required = new Set(
    Array.isArray(schema.required)
      ? schema.required.filter((item): item is string => typeof item === 'string')
      : []
  );
  return Object.entries(properties).map(([key, rawDefinition]) => {
    const definition = isJsonObject(rawDefinition) ? rawDefinition : {};
    return {
      key,
      type: typeof definition.type === 'string' ? definition.type : 'string',
      title: optionalText(definition.title),
      description: optionalText(definition.description),
      required: required.has(key),
      propertyExtensions: Object.fromEntries(
        Object.entries(definition).filter(([field]) => !PROPERTY_FIELDS.has(field))
      )
    };
  });
}

export function buildDefaultContractSignerSchema(): ContractSignerDefinition[] {
  return [
    {
      signerKey: 'OUR_COMPANY',
      signerRole: '我方',
      source: 'OUR_SIDE',
      signOrder: 1,
      allowedSignerTypes: ['ORGANIZATION'],
      required: true
    },
    {
      signerKey: 'CUSTOMER',
      signerRole: '客户方',
      source: 'BUSINESS_PARTY',
      signOrder: 2,
      allowedSignerTypes: ['PERSON', 'ORGANIZATION'],
      required: true
    }
  ];
}

export function buildInitialContractDraftConfiguration(
  document?: ContractDocumentOption,
  mapping?: ContractDocumentMappingOption
): InitialContractDraftConfiguration {
  const definitions = new Map<string, ContractVariableDefinition>();
  const sampleData: JsonObject = {};
  const mappingFields = mapping?.definition?.fields ?? [];

  mappingFields.forEach((field) => {
    const key = businessVariableKey(field.sourcePath) ?? businessVariableKey(field.targetField);
    if (!key || isServerOwnedVariableKey(key)) {
      return;
    }
    const type = field.type === 'CHECKBOX' ? 'boolean' : 'string';
    definitions.set(key, {
      key,
      type,
      title: key,
      required: field.required,
      propertyExtensions: {}
    });
    sampleData[key] = type === 'boolean' ? false : field.defaultValue ?? '';
  });

  (document?.placeholders ?? []).forEach((placeholder) => {
    const key = businessVariableKey(placeholder);
    if (!key || isServerOwnedVariableKey(key) || definitions.has(key)) {
      return;
    }
    definitions.set(key, {
      key,
      type: 'string',
      title: key,
      required: mappingFields.length === 0,
      propertyExtensions: {}
    });
    sampleData[key] = '';
  });

  return {
    variableSchema: buildVariableSchema([...definitions.values()]),
    signerSchema: buildDefaultContractSignerSchema(),
    signFieldSchema: [],
    sampleData,
    signMode: 'SEQUENTIAL',
    signDeadlineDays: 7,
    allowRuntimeSelection: false
  };
}

export function buildVariableSchema(
  definitions: ContractVariableDefinition[],
  baseSchema: JsonObject = {}
): JsonObject {
  const properties = Object.fromEntries(definitions
    .map((definition) => [definition.key.trim(), compact({
      ...definition.propertyExtensions,
      type: definition.type,
      // The structured editor writes every keystroke. Trim display text only on blur.
      title: definition.title || undefined,
      description: definition.description || undefined
    })]));
  const required = definitions
    .filter((definition) => definition.required)
    .map((definition) => definition.key.trim());
  return compact({
    ...baseSchema,
    type: typeof baseSchema.type === 'string' ? baseSchema.type : 'object',
    required: required.length ? required : undefined,
    properties
  });
}

export function normalizeSignerOrder(
  signers: ContractSignerDefinition[]
): ContractSignerDefinition[] {
  return signers.map((signer, index) => ({ ...signer, signOrder: index + 1 }));
}

export function compatibleSignAction(signerType: ContractSignerType): ContractSignAction {
  if (signerType === 'ORGANIZATION') return 'ORG_SEAL';
  if (signerType === 'LEGAL_REPRESENTATIVE') return 'LEGAL_REP_SIGNATURE';
  return 'PERSON_SIGNATURE';
}

export function synchronizeSignFieldActions(
  field: ContractSignFieldDefinition,
  signerTypes: ContractSignerType[]
): ContractSignFieldDefinition {
  return {
    ...field,
    actionsBySignerType: Object.fromEntries(
      signerTypes.map((signerType) => [signerType, compatibleSignAction(signerType)])
    )
  };
}

export function validateContractTemplateDraftStructure({
  variableSchema,
  signerSchema,
  signFieldSchema,
  sampleData
}: {
  variableSchema: JsonObject;
  signerSchema: ContractSignerDefinition[];
  signFieldSchema: ContractSignFieldDefinition[];
  sampleData: JsonObject;
}): string[] {
  return [
    ...validateVariableSchema(variableSchema),
    ...sampleDataIssues(variableSchema, sampleData).values(),
    ...validateSignerSchema(signerSchema, signFieldSchema),
    ...validateSignFieldSchema(signFieldSchema, signerSchema)
  ];
}

export function synchronizeSignFieldForSigner(
  field: ContractSignFieldDefinition,
  signer: ContractSignerDefinition
): ContractSignFieldDefinition {
  return {
    ...synchronizeSignFieldActions({ ...field, signerKey: signer.signerKey }, signer.allowedSignerTypes),
    sealPurpose: defaultSealPurposeForSigner(signer)
  };
}

export function synchronizeSignFieldPosition(
  field: ContractSignFieldDefinition,
  positionType: ContractSignFieldDefinition['positionType'],
  currentPage: number
): ContractSignFieldDefinition {
  if (positionType === 'COORDINATE') {
    return {
      ...field,
      positionType,
      pageNo: field.pageNo ?? Math.max(1, currentPage),
      x: field.x ?? '0',
      y: field.y ?? '0',
      coordinateOrigin: 'PDF_BOTTOM_LEFT',
      keyword: undefined,
      keywordOccurrence: undefined,
      keywordOffsetX: undefined,
      keywordOffsetY: undefined
    };
  }
  return {
    ...field,
    positionType,
    pageNo: undefined,
    x: undefined,
    y: undefined,
    coordinateOrigin: undefined,
    keyword: field.keyword ?? `{{${field.fieldKey}}}`,
    keywordOccurrence: field.keywordOccurrence ?? 1,
    keywordOffsetX: field.keywordOffsetX ?? '0',
    keywordOffsetY: field.keywordOffsetY ?? '0'
  };
}

export function reconcileSignFields(
  fields: ContractSignFieldDefinition[],
  previousSigners: ContractSignerDefinition[],
  nextSigners: ContractSignerDefinition[]
): ContractSignFieldDefinition[] {
  const previousIndex = new Map(previousSigners.map((signer, index) => [signer.signerKey, index]));
  const previousKeys = new Set(previousSigners.map((signer) => signer.signerKey));
  const nextByKey = new Map(nextSigners.map((signer) => [signer.signerKey, signer]));
  return fields.map((field) => {
    const sameSigner = nextByKey.get(field.signerKey);
    const index = previousIndex.get(field.signerKey);
    const renamedSigner = index === undefined ? undefined : nextSigners[index];
    const nextSigner = sameSigner ?? (
      renamedSigner && !previousKeys.has(renamedSigner.signerKey) ? renamedSigner : undefined
    );
    if (!nextSigner) return field;
    const previous = index === undefined ? undefined : previousSigners[index];
    if (previous?.source === nextSigner.source
      && previous.allowedSignerTypes.length === nextSigner.allowedSignerTypes.length
      && previous.allowedSignerTypes.every(type => nextSigner.allowedSignerTypes.includes(type))) {
      return field.signerKey === nextSigner.signerKey ? field : { ...field, signerKey: nextSigner.signerKey };
    }
    return synchronizeSignFieldForSigner(field, nextSigner);
  });
}

function defaultSealPurposeForSigner(signer: ContractSignerDefinition): string | undefined {
  if (signer.source === 'BUSINESS_PARTY') {
    return 'COUNTERPARTY_SIGNATURE';
  }
  if (signer.allowedSignerTypes.includes('ORGANIZATION')) {
    return 'COMPANY_SEAL';
  }
  return undefined;
}

function businessVariableKey(value: string | undefined) {
  const key = value?.trim();
  if (!key || !VARIABLE_KEY_PATTERN.test(key)) {
    return undefined;
  }
  return key;
}

function isServerOwnedVariableKey(key: string) {
  const normalized = key.replace(/[^A-Za-z0-9]/g, '').toLowerCase();
  return normalized.startsWith('provider')
    || normalized.includes('esign')
    || normalized.startsWith('storage')
    || normalized.startsWith('object')
    || normalized.startsWith('presigned')
    || normalized.endsWith('url')
    || normalized.includes('downloadurl')
    || normalized.includes('uploadurl');
}

const numericSample = /^[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?$/;

// Keep incomplete or lossy input editable. A string cannot pass a numeric sample check.
export function parseSampleNumber(input: string) {
  const text = input.trim();
  if (!text) return undefined;
  const value = Number(text);
  return numericSample.test(text) && canSerializeJsonNumber(text, value) ? value : input;
}

export function sampleDataIssues(schema: JsonObject, sampleData: JsonObject) {
  const issues = new Map<string, string>();
  for (const { key, type, required } of readVariableDefinitions(schema)) {
    if (!Object.prototype.hasOwnProperty.call(sampleData, key)) {
      if (required) issues.set(key, `业务变量 ${key}：必填变量缺少样例数据`);
      continue;
    }
    const value = sampleData[key];
    if (matchesVariableType(value, type)) continue;
    const precision = (type === 'number' || type === 'integer') && typeof value === 'string'
      && numericSample.test(value.trim()) && typeof parseSampleNumber(value) === 'string';
    const reason = precision ? '样例数据超出可保证的数值精度，请调整数字' : `样例数据必须是${variableTypeLabel(type)}`;
    issues.set(key, `业务变量 ${key}：${reason}`);
  }
  return issues;
}

function validateVariableSchema(schema: JsonObject): string[] {
  const errors: string[] = [];
  const rootType = schema.type;
  if (rootType !== undefined && rootType !== 'object') {
    errors.push('业务变量：根类型必须是 object');
  }
  const properties = isJsonObject(schema.properties) ? schema.properties : {};
  if (schema.properties !== undefined && !isJsonObject(schema.properties)) {
    errors.push('业务变量：properties 必须是对象');
    return errors;
  }
  Object.entries(properties).forEach(([key, rawDefinition], index) => {
    if (!key.trim()) {
      errors.push(`业务变量第 ${index + 1} 行：变量标识不能为空`);
      return;
    }
    if (!isJsonObject(rawDefinition)) {
      errors.push(`业务变量 ${key}：定义必须是对象`);
      return;
    }
    const type = rawDefinition.type;
    if (type !== undefined && (typeof type !== 'string' || !VARIABLE_TYPES.has(type))) {
      errors.push(`业务变量 ${key}：暂不支持类型 ${String(type)}`);
    }
  });
  if (schema.required !== undefined && !Array.isArray(schema.required)) {
    errors.push('业务变量：required 必须是数组');
    return errors;
  }
  const required = Array.isArray(schema.required) ? schema.required : [];
  required.forEach((value) => {
    if (typeof value !== 'string' || !value.trim()) {
      errors.push('业务变量：必填项必须是非空变量标识');
      return;
    }
    if (!Object.prototype.hasOwnProperty.call(properties, value)) {
      errors.push(`业务变量 ${value}：已设为必填，但未在变量列表中定义`);
      return;
    }
  });
  return errors;
}

function validateSignerSchema(
  signers: ContractSignerDefinition[],
  fields: ContractSignFieldDefinition[]
): string[] {
  const errors: string[] = [];
  if (signers.length === 0) {
    errors.push('签署角色：至少需要配置一个签署角色');
  }
  const signerKeys = new Set<string>();
  signers.forEach((signer, index) => {
    const label = signerLabel(signer, index);
    if (!signer.signerKey?.trim()) {
      errors.push(`签署角色第 ${index + 1} 行：角色标识不能为空`);
    } else if (signerKeys.has(signer.signerKey)) {
      errors.push(`签署角色 ${signer.signerKey}：角色标识重复`);
    }
    signerKeys.add(signer.signerKey);
    if (!signer.allowedSignerTypes?.length) {
      errors.push(`${label}：至少选择一个允许签署人类型`);
    }
    const compatibleFields = fields.filter((field) => (
      field.signerKey === signer.signerKey && supportsAllSignerTypes(field, signer)
    ));
    if (signer.required && compatibleFields.length === 0) {
      errors.push(`${label}：必须签署角色需要至少一个兼容的签署区`);
    }
  });
  return errors;
}

export function signFieldKeyErrors(fields: Pick<ContractSignFieldDefinition, 'fieldKey'>[]) {
  const errors = new Map<number, string>();
  const seen = new Set<string>();
  fields.forEach((field, index) => {
    const key = field.fieldKey?.trim();
    if (!key) errors.set(index, `签署区第 ${index + 1} 行：区域标识不能为空`);
    else if (seen.has(key)) errors.set(index, `签署区 ${key}：区域标识重复`);
    else seen.add(key);
  });
  return errors;
}

function validateSignFieldSchema(
  fields: ContractSignFieldDefinition[],
  signers: ContractSignerDefinition[]
): string[] {
  const errors: string[] = [];
  const keyErrors = signFieldKeyErrors(fields);
  const signerKeys = new Set(signers.map((signer) => signer.signerKey));
  fields.forEach((field, index) => {
    const label = fieldLabel(field, index);
    const keyError = keyErrors.get(index);
    if (keyError) errors.push(keyError);
    if (!field.signerKey?.trim()) {
      errors.push(`${label}：请选择签署角色`);
    } else if (!signerKeys.has(field.signerKey)) {
      errors.push(`${label}：引用了不存在的签署角色 ${field.signerKey}`);
    }
    validatePositiveDecimal(`${label}：宽度`, field.width, errors);
    validatePositiveDecimal(`${label}：高度`, field.height, errors);
    if (field.positionType === 'KEYWORD') {
      if (!field.keyword?.trim()) {
        errors.push(`${label}：定位关键字不能为空`);
      }
      if (field.keywordOccurrence == null || field.keywordOccurrence < 1) {
        errors.push(`${label}：关键字匹配序号必须大于等于 1`);
      }
    } else {
      if (!field.pageNo || field.pageNo < 1) {
        errors.push(`${label}：签署页必须大于等于 1`);
      }
      validateDecimal(`${label}：X 坐标`, field.x, errors);
      validateDecimal(`${label}：Y 坐标`, field.y, errors);
      if (field.coordinateOrigin !== 'PDF_BOTTOM_LEFT') {
        errors.push(`${label}：坐标原点必须是 PDF_BOTTOM_LEFT`);
      }
    }
    Object.entries(field.actionsBySignerType ?? {}).forEach(([signerType, action]) => {
      if (action && compatibleSignAction(signerType as ContractSignerType) !== action) {
        errors.push(`${label}：${signerTypeLabel(signerType as ContractSignerType)}不能使用${actionLabel(action)}`);
      }
    });
  });
  return errors;
}

function supportsAllSignerTypes(field: ContractSignFieldDefinition, signer: ContractSignerDefinition): boolean {
  return signer.allowedSignerTypes.every((signerType) => (
    field.actionsBySignerType?.[signerType] === compatibleSignAction(signerType)
  ));
}

function validatePositiveDecimal(label: string, value: string | undefined, errors: string[]) {
  if (!isFiniteDecimal(value) || Number(value) <= 0) {
    errors.push(`${label}必须大于 0`);
  }
}

function validateDecimal(label: string, value: string | undefined, errors: string[]) {
  if (!isFiniteDecimal(value)) {
    errors.push(`${label}必须是数字`);
  }
}

function isFiniteDecimal(value: string | undefined): boolean {
  if (typeof value !== 'string' || !value.trim()) {
    return false;
  }
  return Number.isFinite(Number(value));
}

function matchesVariableType(value: unknown, type: string): boolean {
  if (value == null) {
    return false;
  }
  switch (type) {
    case 'string':
      return typeof value === 'string';
    case 'number':
      return typeof value === 'number' && Number.isFinite(value);
    case 'integer':
      return typeof value === 'number' && Number.isInteger(value);
    case 'boolean':
      return typeof value === 'boolean';
    case 'object':
      return isJsonObject(value);
    case 'array':
      return Array.isArray(value);
    default:
      return false;
  }
}

function variableTypeLabel(type: string): string {
  return variableTypeNames[type] ?? type;
}

const variableTypeNames: Record<string, string> = {
  string: '文本',
  number: '数字',
  integer: '整数',
  boolean: '是/否',
  object: '对象',
  array: '数组'
};

function signerLabel(signer: ContractSignerDefinition, index: number): string {
  if (signer.source === 'OUR_SIDE') {
    return '签署角色 我方';
  }
  if (signer.source === 'BUSINESS_PARTY') {
    return '签署角色 业务相对方';
  }
  return `签署角色 ${signer.signerRole || signer.signerKey || index + 1}`;
}

function fieldLabel(field: ContractSignFieldDefinition, index: number): string {
  return field.fieldKey?.trim() ? `签署区 ${field.fieldKey}` : `签署区第 ${index + 1} 行`;
}

function signerTypeLabel(type: ContractSignerType): string {
  if (type === 'ORGANIZATION') return '机构';
  if (type === 'LEGAL_REPRESENTATIVE') return '法定代表人';
  return '个人';
}

function actionLabel(action: ContractSignAction): string {
  if (action === 'ORG_SEAL') return '机构盖章';
  if (action === 'LEGAL_REP_SIGNATURE') return '法定代表人签名';
  return '个人签名';
}

export function reconcileSampleData(
  sampleData: JsonObject,
  previousDefinitions: Array<{ key: string }>,
  nextDefinitions: Array<{ key: string }>
): JsonObject {
  const previousKeys = new Set(previousDefinitions.map((definition) => definition.key));
  const nextKeys = new Set(nextDefinitions.map((definition) => definition.key));
  const renames = previousDefinitions.flatMap((previous, index) => {
    const nextKey = nextDefinitions[index]?.key;
    return nextKey !== undefined && nextKey !== previous.key
      && !nextKeys.has(previous.key) && !previousKeys.has(nextKey)
      ? [[previous.key, nextKey] as const]
      : [];
  });
  const removedKeys = new Set(
    previousDefinitions
      .map((definition) => definition.key)
      .filter((key) => !nextKeys.has(key))
  );
  const result: JsonObject = Object.fromEntries(
    Object.entries(sampleData).filter(([key]) => !removedKeys.has(key))
  );
  renames.forEach(([previousKey, nextKey]) => {
    if (Object.prototype.hasOwnProperty.call(sampleData, previousKey)) {
      result[nextKey] = sampleData[previousKey];
    }
  });
  return result;
}

export function isJsonObject(value: unknown): value is JsonObject {
  return Boolean(value) && typeof value === 'object' && !Array.isArray(value);
}

function optionalText(value: unknown) {
  return typeof value === 'string' ? value : undefined;
}

function compact<T extends JsonObject>(value: T): T {
  return Object.fromEntries(Object.entries(value).filter(([, item]) => item !== undefined)) as T;
}

/** Keep existing defaults within their entity. If several alternatives remain, require a choice. */
export function reconcileSigningOptions(
  entities: string[],
  ids: string[],
  defaults: Record<string, string> | undefined,
  available: { id: string; signingEntityId: string }[]
) {
  const selected = available.filter(option => ids.includes(option.id) && entities.includes(option.signingEntityId));
  const next: Record<string, string> = {};
  for (const entity of entities) {
    const choices = selected.filter(option => option.signingEntityId === entity);
    const previous = defaults?.[entity];
    if (previous && choices.some(option => option.id === previous)) next[entity] = previous;
    else if (choices.length === 1) next[entity] = choices[0].id;
  }
  return { ids: selected.map(option => option.id), defaults: next };
}
