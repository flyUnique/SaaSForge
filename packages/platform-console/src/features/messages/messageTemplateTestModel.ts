export type TemplateTestVariableType =
  | 'STRING'
  | 'LONG_ID'
  | 'DECIMAL'
  | 'BOOLEAN'
  | 'DATE'
  | 'DATETIME'
  | 'ENUM';

export type TemplateTestVariableField = {
  name: string;
  type: TemplateTestVariableType;
  required: boolean;
};

const VARIABLE_TYPES: TemplateTestVariableType[] = [
  'STRING',
  'LONG_ID',
  'DECIMAL',
  'BOOLEAN',
  'DATE',
  'DATETIME',
  'ENUM'
];

export function parseTemplateTestVariableSchema(schema: string): TemplateTestVariableField[] {
  let parsed: unknown;
  try {
    parsed = JSON.parse(schema);
  } catch {
    throw new Error('模板变量 Schema 不是有效 JSON');
  }
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    throw new Error('模板变量 Schema 必须是 JSON 对象');
  }
  return Object.entries(parsed as Record<string, unknown>).map(([name, definition]) => {
    if (!name.trim() || !definition || typeof definition !== 'object' || Array.isArray(definition)) {
      throw new Error(`变量 ${name || '（空名称）'} 定义无效`);
    }
    const raw = definition as Record<string, unknown>;
    const type = typeof raw.type === 'string' ? raw.type.toUpperCase() : '';
    if (!VARIABLE_TYPES.includes(type as TemplateTestVariableType) || typeof raw.required !== 'boolean') {
      throw new Error(`变量 ${name} 必须声明有效的 type 和 required`);
    }
    return { name, type: type as TemplateTestVariableType, required: raw.required };
  });
}

export function buildTemplateTestVariables(
  fields: TemplateTestVariableField[],
  fieldValues: Record<string, string | undefined>,
  advancedJson?: string
): Record<string, string> {
  const allowedNames = new Set(fields.map((field) => field.name));
  const variables: Record<string, string> = Object.create(null);
  for (const field of fields) {
    const value = Object.prototype.hasOwnProperty.call(fieldValues, field.name) ? fieldValues[field.name]?.trim() : undefined;
    if (value) {
      variables[field.name] = value;
    }
  }
  let advanced: unknown;
  try {
    advanced = JSON.parse(advancedJson?.trim() || '{}');
  } catch {
    throw new Error('高级变量不是有效 JSON');
  }
  if (!advanced || typeof advanced !== 'object' || Array.isArray(advanced)) {
    throw new Error('高级变量必须是 JSON 对象');
  }
  for (const [name, value] of Object.entries(advanced as Record<string, unknown>)) {
    if (!allowedNames.has(name)) {
      throw new Error(`变量 ${name} 未在模板 Schema 中声明`);
    }
    if (typeof value !== 'string') {
      throw new Error(`变量 ${name} 必须是字符串`);
    }
    if (variables[name] !== undefined && value.trim()) {
      throw new Error(`变量 ${name} 在常用输入和高级 JSON 中重复`);
    }
    if (value.trim()) {
      variables[name] = value.trim();
    }
  }
  return variables;
}
