import type { JsonEntry, JsonObjectIssue } from './jsonObjectEditorModel';
import { jsonSchemaSource } from '../../utils/jsonSchemaSource';
import { jsonSourceToEntry, jsonEntryToSource } from './jsonSourceEditorModel';

export type JsonSchema = Record<string, unknown>;
export function schemaObject(value: unknown): JsonSchema {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
    ? (value as JsonSchema)
    : {};
}
export function schemaType(schema: JsonSchema, entry?: JsonEntry): string | undefined {
  const types = typeof schema.type === 'string' ? [schema.type]
    : Array.isArray(schema.type) ? schema.type.filter((type): type is string => typeof type === 'string') : [];
  const matching = entry ? types.filter(type => entry.type === (type === 'integer' ? 'NUMBER' : type.toUpperCase())) : [];
  // A number branch also accepts fractions; integer remains a constraint only without that broader branch.
  return (matching.includes('number') ? 'number' : matching[0])
    ?? types.find(type => type !== 'null') ?? types[0];
}
export function schemaProperties(
  schema: JsonSchema
): Record<string, JsonSchema> {
  return Object.fromEntries(
    Object.entries(schemaObject(schema.properties)).map(([key, value]) => [
      key,
      schemaObject(value)
    ])
  );
}
export function schemaRequired(schema: JsonSchema): string[] {
  return Array.isArray(schema.required)
    ? schema.required.filter((key): key is string => typeof key === 'string')
    : [];
}
export function schemaVariants(schema: JsonSchema): JsonSchema[] {
  return Array.isArray(schema.oneOf)
    ? schema.oneOf
        .map(schemaObject)
        .filter((value) => schemaType(value) !== 'null')
    : [];
}
export function emptySchemaEntry(schema: JsonSchema, key?: string): JsonEntry {
  const type = schemaType(schema);
  if (schema.const !== undefined)
    return { ...schemaLiteralEntries(schema, 'const')[0], key };
  if (Array.isArray(schema.enum) && schema.enum.length)
    return { ...schemaLiteralEntries(schema, 'enum')[0], key };
  if (type === 'object') {
    const target = schemaVariants(schema)[0] ?? schema;
    const properties = schemaProperties(target);
    return {
      key,
      type: 'OBJECT',
      children: schemaRequired(target).map((name) =>
        emptySchemaEntry(properties[name] ?? {}, name)
      )
    };
  }
  if (type === 'array') return { key, type: 'ARRAY', children: [] };
  if (type === 'boolean') return { key, type: 'BOOLEAN', value: 'false' };
  if (type === 'null') return { key, type: 'NULL' };
  if (type === 'number' || type === 'integer')
    return { key, type: 'NUMBER', value: '' };
  return { key, type: 'STRING', value: '' };
}
export function literalEntry(value: unknown, key?: string): JsonEntry {
  if (value === null) return { key, type: 'NULL' };
  if (typeof value === 'object')
    return Array.isArray(value)
      ? {
          key,
          type: 'ARRAY',
          children: value.map((item) => literalEntry(item))
        }
      : {
          key,
          type: 'OBJECT',
          children: Object.entries(value).map(([name, item]) =>
            literalEntry(item, name)
          )
        };
  return {
    key,
    type:
      typeof value === 'boolean'
        ? 'BOOLEAN'
        : typeof value === 'number'
          ? 'NUMBER'
          : 'STRING',
    value: String(value)
  };
}
/** Basic authoring diagnostics. Server compilation remains authoritative for full Schema/provenance checks. */
export function schemaEntryErrors(
  schema: JsonSchema,
  entry: JsonEntry,
  path = ''
): string[] {
  return schemaEntryIssues(schema, entry, path).map(issue => issue.message);
}

/** Keep the editor path separate from display text. An object key may itself be "0" or contain dots. */
export function schemaEntryIssues(
  schema: JsonSchema,
  entry: JsonEntry,
  path = '',
  keys: JsonObjectIssue['path'] = []
): JsonObjectIssue[] {
  const errors: JsonObjectIssue[] = [];
  const issue = (text: string, field: JsonObjectIssue['field'] = 'value', target = keys) =>
    errors.push({ message: `${path ? `${path}: ` : ''}${text}`, field, path: target });
  const type = schemaType(schema, entry);
  try {
    jsonEntryToSource(entry);
  } catch {
    issue('存在未完成的 JSON 值');
    return errors;
  }
  if (
    schema.const !== undefined &&
    !jsonEntriesEqual(entry, schemaLiteralEntries(schema, 'const')[0])
  )
    issue('值必须符合 const');
  if (
    Array.isArray(schema.enum) &&
    !schemaLiteralEntries(schema, 'enum').some((value) =>
      jsonEntriesEqual(entry, value)
    )
  )
    issue('值不在枚举目录中');
  if (
    entry.type === 'NULL' &&
    (schema.type === 'null' ||
      (Array.isArray(schema.type) && schema.type.includes('null')))
  )
    return errors;
  if (
    type &&
    entry.type !== (type === 'integer' ? 'NUMBER' : type.toUpperCase())
  ) {
    const declared = Array.isArray(schema.type) ? schema.type.filter(value => typeof value === 'string').join(' / ') : type;
    issue(`类型必须为 ${declared}，原值已保留`, 'type');
    return errors;
  }
  if (entry.type === 'OBJECT') {
    const fields = schemaProperties(schema),
      children = entry.children ?? [];
    for (const key of schemaRequired(schema))
      if (!children.some((child) => child.key === key))
        issue(`缺少必填字段 ${key}`, 'add');
    for (const child of children) {
      if (
        child.key !== undefined &&
        Object.prototype.hasOwnProperty.call(fields, child.key)
      )
        errors.push(
          ...schemaEntryIssues(fields[child.key], child, `${path}.${child.key}`, [...keys, child.key])
        );
      else if (schema.additionalProperties === false)
        issue(`未声明字段 ${child.key ?? ''}，原值已保留`, 'key', [...keys, child.key ?? '']);
    }
    // Basic branch checks cannot prove oneOf exclusivity (e.g. boolean schemas, anyOf or $ref).
    // Composed-schema decisions remain with the authoritative server validator.
  }
  if (entry.type === 'ARRAY') {
    const children = entry.children ?? [];
    if (
      typeof schema.minItems === 'number' &&
      children.length < schema.minItems
    )
      issue(`至少需要 ${schema.minItems} 项`, 'add');
    if (
      typeof schema.maxItems === 'number' &&
      children.length > schema.maxItems
    )
      issue(`最多允许 ${schema.maxItems} 项`);
    children.forEach((child, index) =>
      errors.push(
        ...schemaEntryIssues(
          schemaObject(schema.items),
          child,
          `${path}[${index}]`,
          [...keys, index]
        )
      )
    );
  }
  if (entry.type === 'STRING') {
    const text = entry.value ?? '';
    if (
      typeof schema.minLength === 'number' &&
      [...text].length < schema.minLength
    )
      issue(`长度至少 ${schema.minLength}`);
    if (
      typeof schema.maxLength === 'number' &&
      [...text].length > schema.maxLength
    )
      issue(`长度最多 ${schema.maxLength}`);
    if (typeof schema.pattern === 'string') {
      try {
        if (!new RegExp(schema.pattern, 'u').test(text))
          issue(`格式必须符合 ${schema.pattern}`);
      } catch {
        /* Server owns dialect-specific regular expressions. */
      }
    }
  }
  if (entry.type === 'NUMBER') {
    const number = decimal(entry.value ?? '0');
    if (type === 'integer' && number.sign !== 0 && number.exponent < 0n)
      issue('必须填写整数');
    for (const [key, direction, exclusive] of [
      ['minimum', -1, false],
      ['maximum', 1, false],
      ['exclusiveMinimum', -1, true],
      ['exclusiveMaximum', 1, true]
    ] as const) {
      const bound = schema[key],
        exact = jsonSchemaSource(schema)?.children[key]?.literal;
      // Exact wire tokens take precedence; an unsafe already-parsed bound is left to server validation.
      if (
        typeof bound === 'number' &&
        (exact ||
          (Number.isFinite(bound) &&
            (!Number.isInteger(bound) || Number.isSafeInteger(bound))))
      ) {
        const token = exact ?? String(bound);
        const compared = compareDecimal(number, decimal(token));
        if (compared === direction || (exclusive && compared === 0))
          issue(`数值必须符合 ${key} ${token}`);
      }
    }
  }
  return errors;
}

function decimal(token: string) {
  const match = /^(-?)([0-9]+)(?:\.([0-9]+))?(?:[eE]([+-]?[0-9]+))?$/.exec(
    token.trim()
  )!;
  const fraction = match[3] ?? '',
    raw = (match[2] + fraction).replace(/^0+/, '');
  const digits = raw.replace(/0+$/, '') || '0';
  return {
    sign: raw ? (match[1] ? -1 : 1) : 0,
    digits,
    exponent:
      BigInt(match[4] ?? 0) -
      BigInt(fraction.length) +
      BigInt(raw.length - (raw ? digits.length : 0))
  };
}
function compareDecimal(
  left: ReturnType<typeof decimal>,
  right: ReturnType<typeof decimal>
) {
  if (left.sign !== right.sign) return left.sign < right.sign ? -1 : 1;
  if (!left.sign) return 0;
  const a = BigInt(left.digits.length) + left.exponent,
    b = BigInt(right.digits.length) + right.exponent;
  const length = Math.max(left.digits.length, right.digits.length),
    x = left.digits.padEnd(length, '0'),
    y = right.digits.padEnd(length, '0');
  return (a < b ? -1 : a > b ? 1 : x < y ? -1 : x > y ? 1 : 0) * left.sign;
}

export function jsonEntriesEqual(left: JsonEntry, right: JsonEntry): boolean {
  if (left.type !== right.type) return false;
  if (left.type === 'NUMBER') {
    try {
      return (
        compareDecimal(
          decimal(left.value ?? '0'),
          decimal(right.value ?? '0')
        ) === 0
      );
    } catch {
      return false;
    }
  }
  if (left.type === 'ARRAY' || left.type === 'OBJECT') {
    const a = left.children ?? [],
      b = right.children ?? [];
    return (
      a.length === b.length &&
      a.every((item, index) => {
        const other =
          left.type === 'ARRAY'
            ? b[index]
            : b.find((candidate) => candidate.key === item.key);
        return Boolean(other && jsonEntriesEqual(item, other));
      })
    );
  }
  return left.type === 'NULL' || left.value === right.value;
}

export function schemaLiteralEntries(
  schema: JsonSchema,
  keyword: 'enum' | 'const'
): JsonEntry[] {
  const source = jsonSchemaSource(schema)?.children[keyword];
  if (source)
    return keyword === 'const'
      ? [jsonSourceToEntry(source)]
      : source.entries.map((entry) => jsonSourceToEntry(entry.value));
  return keyword === 'const'
    ? [literalEntry(schema.const)]
    : (schema.enum as unknown[]).map((value) => literalEntry(value));
}
