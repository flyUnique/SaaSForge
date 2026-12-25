import type {
  ContractSignFieldDefinition,
  ContractTemplatePreviewErrorCode,
  ContractTemplatePreviewJob
} from '../../../../entities/contract/types';

export type ContractTemplatePreviewFingerprintInput = {
  templateId: string;
  versionId: string;
  documentTemplateId: string;
  documentRevisionId: string;
  documentMappingId: string;
  sampleData: Record<string, unknown>;
  signFields: ContractSignFieldDefinition[];
};

export function contractTemplatePreviewFingerprint(input: ContractTemplatePreviewFingerprintInput): string {
  return stableJson({
    templateId: input.templateId,
    versionId: input.versionId,
    documentTemplateId: input.documentTemplateId,
    documentRevisionId: input.documentRevisionId,
    documentMappingId: input.documentMappingId,
    sampleData: input.sampleData,
    keywordPlacements: input.signFields
      .filter((field) => field.positionType === 'KEYWORD')
      .map((field) => ({
        fieldKey: field.fieldKey,
        keyword: field.keyword ?? '',
        keywordOffsetX: canonicalOptionalDecimal(field.keywordOffsetX),
        keywordOffsetY: canonicalOptionalDecimal(field.keywordOffsetY),
        keywordOccurrence: field.keywordOccurrence ?? 1
      })),
    layoutProjection: input.signFields.map((field) => (
      field.positionType === 'COORDINATE'
        ? {
          fieldKey: field.fieldKey,
          positionType: field.positionType,
          pageNo: field.pageNo ?? null,
          x: canonicalOptionalDecimal(field.x),
          y: canonicalOptionalDecimal(field.y),
          width: canonicalOptionalDecimal(field.width),
          height: canonicalOptionalDecimal(field.height),
          coordinateOrigin: field.coordinateOrigin ?? null
        }
        : {
          fieldKey: field.fieldKey,
          positionType: field.positionType,
          width: canonicalOptionalDecimal(field.width),
          height: canonicalOptionalDecimal(field.height),
          keyword: field.keyword ?? '',
          keywordOffsetX: canonicalOptionalDecimal(field.keywordOffsetX),
          keywordOffsetY: canonicalOptionalDecimal(field.keywordOffsetY),
          keywordOccurrence: field.keywordOccurrence ?? 1
        }
    ))
  });
}

export function isPreviewJobTerminal(job: ContractTemplatePreviewJob): boolean {
  return job.status === 'SUCCEEDED' || job.status === 'FAILED' || job.status === 'EXPIRED';
}

export function isUsablePreviewResult(job: ContractTemplatePreviewJob): boolean {
  return job.status === 'SUCCEEDED'
    && Boolean(job.previewId)
    && Boolean(job.fileCode)
    && Boolean(job.pdfChecksum)
    && typeof job.pageCount === 'number'
    && job.pages.length > 0;
}

export function previewJobErrorMessage(job: ContractTemplatePreviewJob): string | undefined {
  if (job.status === 'EXPIRED') {
    return '预览已过期，请重新生成';
  }
  if (job.status !== 'FAILED') {
    return undefined;
  }
  return previewErrorCodeMessage(job.errorCode ?? 'CONTRACT_PDF_CONVERSION_FAILED');
}

export function previewErrorCodeMessage(code?: string): string | undefined {
  if (!code) {
    return undefined;
  }
  return errorMessages[code as ContractTemplatePreviewErrorCode];
}

const errorMessages: Record<ContractTemplatePreviewErrorCode, string> = {
  CONTRACT_TEMPLATE_PREVIEW_STALE: '模板内容已变化，请重新生成预览',
  CONTRACT_TEMPLATE_PREVIEW_EXPIRED: '预览已过期，请重新生成',
  CONTRACT_PDF_CONVERSION_UNAVAILABLE: 'PDF 转换服务暂不可用，请稍后重试',
  CONTRACT_PDF_CONVERSION_TIMEOUT: 'PDF 转换超时，请稍后重试',
  CONTRACT_PDF_CONVERSION_FAILED: 'PDF 转换失败，请检查模板配置',
  CONTRACT_PDF_CONVERSION_RESULT_UNKNOWN: 'PDF 转换结果未知，请核对原请求',
  CONTRACT_PREVIEW_PDF_INVALID: 'PDF 预览文件无效，请检查模板文档',
  CONTRACT_SIGN_KEYWORD_NOT_FOUND: '未找到签署关键字，请检查关键字配置',
  CONTRACT_SIGN_KEYWORD_AMBIGUOUS: '关键字匹配到多个位置，请选择签署区出现次数',
  CONTRACT_SIGN_KEYWORD_OCCURRENCE_INVALID: '匹配序号超出范围，请修改“匹配第几处”',
  CONTRACT_SIGN_FIELD_OUT_OF_BOUNDS: '签署区超出页面范围，请调整位置或尺寸'
};

function stableJson(value: unknown): string {
  if (value === null) {
    return 'null';
  }
  if (typeof value === 'string') {
    return JSON.stringify(value);
  }
  if (typeof value === 'number') {
    return canonicalNumber(value);
  }
  if (typeof value === 'boolean') {
    return String(value);
  }
  if (Array.isArray(value)) {
    return `[${value.map(stableJson).join(',')}]`;
  }
  if (typeof value === 'object') {
    const record = value as Record<string, unknown>;
    return `{${Object.keys(record).sort().map((key) => (
      `${JSON.stringify(key)}:${stableJson(record[key])}`
    )).join(',')}}`;
  }
  throw new Error('Invalid preview fingerprint input');
}

function canonicalOptionalDecimal(value?: string): string | null {
  if (value == null || value.trim() === '') {
    return null;
  }
  return canonicalNumber(Number(value));
}

function canonicalNumber(value: number): string {
  if (!Number.isFinite(value)) {
    throw new Error('Invalid preview fingerprint input');
  }
  if (Object.is(value, -0) || value === 0) {
    return '0';
  }
  const fixed = value.toFixed(12).replace(/0+$/, '').replace(/\.$/, '');
  return fixed;
}
