import type {
  BiDatasetQueryColumn,
  BiPublishedQuery,
  CreateDatasetPayload,
  DatasetParameterBinding
} from '../../../entities/bi/catalogTypes';
import { BiFieldError } from '../resource-editor/biEditorFields';
import { signedLong } from '../../../shared/api/wire';
import type { BiScalar, BiScalarPayload, BiScalarPayloadType } from '../../../entities/bi/commonTypes';

export type DatasetParameterDefinition = {
  name: string;
  type: string;
  format?: string;
  required: boolean;
};

export type DatasetDraftFormValues = {
  code: string;
  name: string;
  description?: string;
  queryVersionId: string;
  maxRows: number | null;
  queryTimeoutSeconds: number | null;
  cacheTtlSeconds: number | null;
  bindings: DatasetParameterBinding[];
  parameters?: DatasetParameterDefinition[];
};

export type QueryCatalogOption = {
  label: string;
  value: string;
  description: string;
};

export function queryCatalogOption(query: BiPublishedQuery & Record<string, unknown>): QueryCatalogOption {
  return {
    label: query.queryCode,
    value: query.queryVersionId,
    description: `${query.dataScopeResourceCode} · ${query.dataScopeEnforcement}`
  };
}

export function datasetParametersFromSchema(schema?: string): DatasetParameterDefinition[] {
  if (!schema) {
    return [];
  }
  const root = parseJsonObject(schema, '参数 Schema 无效');
  const properties = isRecord(root.properties) ? root.properties : {};
  const required = Array.isArray(root.required)
    ? new Set(root.required.filter((item): item is string => typeof item === 'string'))
    : new Set<string>();
  return Object.entries(properties).map(([name, value]) => {
    const raw = isRecord(value) ? value : {};
    return {
      name,
      type: typeof raw.type === 'string' ? raw.type : 'string',
      format: typeof raw.format === 'string' ? raw.format : undefined,
      required: required.has(name)
    };
  });
}

export function datasetColumnsFromOutputSchema(schema?: string): BiDatasetQueryColumn[] {
  if (!schema) {
    return [];
  }
  const value = JSON.parse(schema) as unknown;
  if (!Array.isArray(value)) {
    throw new Error('输出 Schema 无效');
  }
  return value.map((item) => {
    if (!isRecord(item) || typeof item.name !== 'string' || typeof item.type !== 'string') {
      throw new Error('输出 Schema 无效');
    }
    return {
      name: item.name,
      type: item.type as BiDatasetQueryColumn['type'],
      sensitive: item.sensitive === true
    };
  });
}

type QueryLimits = Pick<BiPublishedQuery, 'maxRows' | 'queryTimeoutSeconds'>;
export function datasetLimitRules(query?: QueryLimits) {
  return {
    maxRows: { label: '最大行数', min: 1, max: Math.min(query?.maxRows ?? 10000, 10000) },
    queryTimeoutSeconds: { label: '查询超时', min: 1, max: Math.min(query?.queryTimeoutSeconds ?? 60, 60) },
    cacheTtlSeconds: { label: '缓存 TTL', min: 60, max: 300 }
  };
}

export function datasetLimits(values: Pick<DatasetDraftFormValues, 'maxRows' | 'queryTimeoutSeconds' | 'cacheTtlSeconds'>, query?: QueryLimits) {
  const rules = datasetLimitRules(query);
  function parse(field: keyof typeof rules) {
    const value = values[field];
    const { label, min, max } = rules[field];
    if (value === null || !Number.isInteger(value) || value < min || value > max) {
      const subject = field === 'cacheTtlSeconds' ? `${label} ` : label;
      throw new BiFieldError(field, `${subject}必须是 ${min} 到 ${max} 之间的整数`);
    }
    return value;
  }
  return { maxRows: parse('maxRows'), queryTimeoutSeconds: parse('queryTimeoutSeconds'), cacheTtlSeconds: parse('cacheTtlSeconds') };
}

export function buildCreateDatasetPayload(values: DatasetDraftFormValues, query?: QueryLimits): CreateDatasetPayload {
  return {
    code: values.code.trim(),
    name: values.name.trim(),
    description: values.description?.trim() || undefined,
    queryVersionId: values.queryVersionId,
    ...datasetLimits(values, query),
    bindings: values.bindings.map(binding => normalizeBinding(binding, values.parameters?.find(parameter => parameter.name === binding.name)))
  };
}

export function buildPreviewValues(
  bindings: DatasetParameterBinding[],
  parameters: DatasetParameterDefinition[] = []
): Record<string, BiScalarPayload> {
  const parameterByName = new Map(parameters.map((parameter) => [parameter.name, parameter]));
  return Object.fromEntries(
    bindings.flatMap((binding) => {
      if (binding.type !== 'VIEWER_FILTER') {
        return [];
      }
      const value = previewScalar(binding.name, binding.value, parameterByName.get(binding.name));
      return value ? [[binding.viewerFilterKey ?? binding.name, value]] : [];
    })
  );
}

function normalizeBinding(binding: DatasetParameterBinding, parameter?: DatasetParameterDefinition): DatasetParameterBinding {
  if (binding.type !== 'FIXED' && binding.type !== 'VIEWER_FILTER') {
    throw new Error('仅支持 FIXED / VIEWER_FILTER 参数绑定');
  }
  return {
    name: binding.name.trim(),
    type: binding.type,
    value: binding.value === null ? null : parameter ? previewScalarValue(binding.name, binding.value, parameterScalarType(parameter)) : binding.value,
    required: binding.required,
    scalarType: parameter ? parameterScalarType(parameter) : binding.scalarType,
    ...(binding.type === 'VIEWER_FILTER'
      ? { viewerFilterKey: binding.viewerFilterKey?.trim() || binding.name.trim() }
      : {})
  };
}

function previewScalar(
  name: string,
  value: BiScalar,
  parameter?: DatasetParameterDefinition
): BiScalarPayload | undefined {
  if (value === null || value === undefined) {
    return undefined;
  }
  if (typeof value === 'string' && value.trim() === '') {
    return undefined;
  }
  const type = parameterScalarType(parameter);
  return {
    type,
    value: previewScalarValue(name, value, type)
  };
}

function previewScalarValue(name: string, value: BiScalar, type: BiScalarPayloadType): BiScalar {
  if (type === 'STRING') return typeof value === 'string' ? value : String(value);
  if (type === 'DATE' || type === 'DATETIME' || type === 'INSTANT') {
    return typeof value === 'string' ? value.trim() : String(value);
  }
  if (type === 'BOOLEAN') {
    if (typeof value === 'boolean') {
      return value;
    }
    const normalized = String(value).trim().toLowerCase();
    if (normalized === 'true') {
      return true;
    }
    if (normalized === 'false') {
      return false;
    }
    throw new Error(`参数 ${name} 必须是 true 或 false`);
  }
  if (type === 'INTEGER') {
    if (typeof value === 'number' && !Number.isSafeInteger(value)) throw new Error(`参数 ${name} 必须是整数`);
    return signedLong(String(value).trim());
  }
  if (type === 'DECIMAL') {
    const normalized = typeof value === 'string' ? value.trim() : String(value);
    if (!/^-?\d+(?:\.\d+)?(?:[eE][+-]?\d+)?$/.test(normalized)) {
      throw new Error(`参数 ${name} 必须是数字`);
    }
    return normalized;
  }
  return null;
}

export function parameterScalarType(parameter?: DatasetParameterDefinition): BiScalarPayloadType {
  if (!parameter) {
    return 'STRING';
  }
  const type = parameter.type.toLowerCase();
  const format = parameter.format?.toLowerCase();
  if (type === 'boolean') {
    return 'BOOLEAN';
  }
  if (type === 'integer') {
    return 'INTEGER';
  }
  if (type === 'number') {
    return 'DECIMAL';
  }
  if (type === 'string' && format === 'date') {
    return 'DATE';
  }
  if (type === 'string' && format === 'date-time') {
    return 'INSTANT';
  }
  return 'STRING';
}

function parseJsonObject(source: string, message: string) {
  const value = JSON.parse(source) as unknown;
  if (!isRecord(value)) {
    throw new Error(message);
  }
  return value;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === 'object' && !Array.isArray(value);
}
