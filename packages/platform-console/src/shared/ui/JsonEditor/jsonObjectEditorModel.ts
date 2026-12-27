import { canSerializeJsonNumber, JsonNumberPrecisionError } from '../../utils/jsonNumber';

export type JsonEntryType = 'STRING' | 'NUMBER' | 'BOOLEAN' | 'OBJECT' | 'ARRAY' | 'NULL';

export type JsonEntry = {
  key?: string;
  type?: JsonEntryType;
  value?: string;
  children?: JsonEntry[];
  arrayItemType?: JsonEntryType;
  /** Incomplete source is retained only for editing. It cannot be serialized as a JSON value. */
  sourceDraft?: { source: string; error: string };
};

export function normalizeEntryForType(entry: JsonEntry, type: JsonEntryType): JsonEntry {
  if (type === 'OBJECT') {
    return {
      key: entry.key,
      type,
      children: entry.children ?? []
    };
  }
  if (type === 'ARRAY') {
    const arrayItemType = entry.arrayItemType ?? 'STRING';
    return {
      key: entry.key,
      type,
      arrayItemType,
      children: normalizeEntriesForType(entry.children, arrayItemType)
    };
  }
  if (type === 'NULL') {
    return {
      key: entry.key,
      type
    };
  }
  return {
    key: entry.key,
    type,
    value: type === 'BOOLEAN' && entry.value !== 'true' && entry.value !== 'false'
      ? undefined
      : entry.value ?? ''
  };
}

export function normalizeEntriesForType(
  entries: JsonEntry[] | undefined,
  type: JsonEntryType
): JsonEntry[] {
  return (entries ?? []).map((entry) => normalizeEntryForType(entry, type));
}

export function jsonObjectToEntries(value?: Record<string, unknown>): JsonEntry[] {
  return Object.entries(value ?? {}).map(([key, entryValue]) => jsonValueToEntry(key, entryValue));
}

export class JsonEntryError extends Error {
  readonly row: string;
  readonly field: 'key' | 'value';

  constructor(message: string, row: string, field: 'key' | 'value') {
    super(message);
    this.row = row;
    this.field = field;
  }
}

export function buildJsonObject(entries?: JsonEntry[], prefix = ''): Record<string, unknown> {
  const jsonObject: Record<string, unknown> = {};
  const keys = new Set<string>();
  (entries ?? []).forEach((entry, index) => {
    const row = prefix + (index + 1);
    const key = normalize(entry.key);
    if (!key) {
      throw new JsonEntryError('请输入配置 key', row, 'key');
    }
    if (keys.has(key)) {
      throw new JsonEntryError('配置 key 不能重复', row, 'key');
    }
    keys.add(key);
    Object.defineProperty(jsonObject, key, {
      value: parseJsonEntryValue(entry, row),
      enumerable: true,
      configurable: true,
      writable: true
    });
  });
  return jsonObject;
}

function buildJsonArray(entries: JsonEntry[] | undefined, itemType: JsonEntryType, prefix: string): unknown[] {
  return (entries ?? []).map((entry, index) => (
    parseJsonEntryValue({ ...entry, type: itemType }, prefix + (index + 1))
  ));
}

export function parseJsonEntryValue(entry: JsonEntry, row = ''): unknown {
  const type = entry.type ?? 'STRING';
  if (type === 'NUMBER') {
    const normalized = normalize(entry.value);
    if (!normalized || !/^[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?$/.test(normalized)) {
      throw new JsonEntryError('请输入数字', row, 'value');
    }
    const numberValue = Number(normalized);
    if (!canSerializeJsonNumber(normalized, numberValue)) {
      const error = new JsonNumberPrecisionError();
      if (!row) throw error;
      throw new JsonEntryError(error.message, row, 'value');
    }
    return numberValue;
  }
  if (type === 'BOOLEAN') {
    if (entry.value !== 'true' && entry.value !== 'false') {
      throw new JsonEntryError('请选择布尔值', row, 'value');
    }
    return entry.value === 'true';
  }
  if (type === 'OBJECT') {
    return buildJsonObject(entry.children, row ? row + '.' : '');
  }
  if (type === 'ARRAY') {
    return buildJsonArray(entry.children, entry.arrayItemType ?? 'STRING', row ? row + '.' : '');
  }
  if (type === 'NULL') {
    return null;
  }
  return entry.value ?? '';
}

export function jsonValueToEntry(key: string | undefined, value: unknown): JsonEntry {
  const type = inferJsonEntryType(value);
  if (type === 'OBJECT') {
    return {
      key,
      type,
      children: Object.entries(value as Record<string, unknown>)
        .map(([childKey, childValue]) => jsonValueToEntry(childKey, childValue))
    };
  }
  if (type === 'ARRAY') {
    const values = value as unknown[];
    const arrayItemType = inferArrayItemType(values);
    return {
      key,
      type,
      arrayItemType,
      children: values.map((item) => jsonValueToArrayEntry(item, arrayItemType))
    };
  }
  if (type === 'BOOLEAN') {
    return {
      key,
      type,
      value: String(value)
    };
  }
  if (type === 'NUMBER') {
    return {
      key,
      type,
      value: String(value)
    };
  }
  if (type === 'NULL') {
    return {
      key,
      type
    };
  }
  return {
    key,
    type,
    value: typeof value === 'string' ? value : stringifyJsonValue(value)
  };
}

function jsonValueToArrayEntry(value: unknown, arrayItemType: JsonEntryType): JsonEntry {
  if (inferJsonEntryType(value) === arrayItemType) {
    return jsonValueToEntry(undefined, value);
  }
  return {
    type: 'STRING',
    value: stringifyJsonValue(value)
  };
}

function inferArrayItemType(values: unknown[]): JsonEntryType {
  if (values.length === 0) {
    return 'STRING';
  }
  const itemTypes = values.map(inferJsonEntryType);
  const [firstType] = itemTypes;
  return itemTypes.every((type) => type === firstType) ? firstType : 'STRING';
}

function inferJsonEntryType(value: unknown): JsonEntryType {
  if (value === null) {
    return 'NULL';
  }
  if (Array.isArray(value)) {
    return 'ARRAY';
  }
  if (typeof value === 'boolean') {
    return 'BOOLEAN';
  }
  if (typeof value === 'number') {
    return 'NUMBER';
  }
  if (typeof value === 'object') {
    return 'OBJECT';
  }
  return 'STRING';
}

function stringifyJsonValue(value: unknown) {
  if (typeof value === 'string') {
    return value;
  }
  const jsonValue = JSON.stringify(value);
  return jsonValue === undefined ? String(value) : jsonValue;
}

function normalize(value?: string) {
  const normalized = value?.trim();
  return normalized || undefined;
}


/** The structured array UI has one element type; preserve incompatible JSON instead of coercing it. */
export function hasMixedJsonArray(value: unknown): boolean {
  if (Array.isArray(value)) {
    const firstType = value.length > 0 ? inferJsonEntryType(value[0]) : undefined;
    return value.some((item) => inferJsonEntryType(item) !== firstType || hasMixedJsonArray(item));
  }
  if (value && typeof value === 'object') {
    return Object.values(value as Record<string, unknown>).some(hasMixedJsonArray);
  }
  return false;
}
