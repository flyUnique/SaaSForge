import type { TriggerVariableDefinition } from '../../shared/api/notificationApi';
import { optionalText } from './messageObjectValues';

export type AttachmentVariableFields = {
  source?: 'STATIC_FILE' | 'CONTEXT_FILE';
  variableName?: string;
  bizTypeField?: string;
  bizIdField?: string;
  required?: boolean;
};

export function schemaWithTemplateVariables(
  current: Record<string, unknown>,
  templateValues: Array<string | undefined>,
  triggerVariables: TriggerVariableDefinition[],
  attachments: AttachmentVariableFields[] = []
) {
  const required = new Map(extractTemplateVariableNames(templateValues).map(name => [name, true]));
  for (const item of attachments) {
    if (item.source !== 'CONTEXT_FILE') continue;
    for (const field of [item.variableName, item.bizTypeField, item.bizIdField]) {
      const name = optionalText(field);
      if (name) required.set(name, required.get(name) === true || item.required !== false);
    }
  }
  if (required.size === 0) return current;
  const missing = [...required].filter(([name]) => !Object.prototype.hasOwnProperty.call(current, name));
  const defaults = missing.map(([name, isRequired]) => {
    const trigger = triggerVariables.find(field => field.fieldName === name);
    return [name, trigger ? triggerVariableSchemaEntry(trigger) : { type: 'string', required: isRequired }] as const;
  });
  return { ...current, ...Object.fromEntries(defaults) };
}

export function extractTemplateVariableNames(templateValues: Array<string | undefined>) {
  const names = new Set<string>();
  templateValues.forEach((value) => {
    const matches = (value ?? '').matchAll(/\{\{\s*([A-Za-z_][A-Za-z0-9_]*)\s*\}\}/g);
    Array.from(matches).forEach((match) => {
      names.add(match[1]);
    });
  });
  return [...names];
}

export function triggerVariableSchemaEntry(field: TriggerVariableDefinition) {
  return {
    type: field.fieldType.toLowerCase(),
    required: field.required,
    ...(field.description ? { description: field.description } : {})
  };
}
