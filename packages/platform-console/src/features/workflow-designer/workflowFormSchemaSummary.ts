export type WorkflowFormSchemaSummary = {
  formCode: string;
  schemaVersion: number;
  fields: WorkflowFormFieldSummary[];
};

export type WorkflowFormFieldSummary = {
  key: string;
  type: string;
  storage: string;
  label: string;
  required: boolean;
};

export function resolveWorkflowFormSchemaSummary(
  config: Record<string, unknown>
): WorkflowFormSchemaSummary | undefined {
  if (!isRecord(config.form)) {
    return undefined;
  }
  const form = config.form;
  const formCode = stringValue(form.formCode);
  const schemaVersion = numberValue(form.schemaVersion);
  if (!formCode || schemaVersion === undefined || !Array.isArray(form.fields)) {
    return undefined;
  }
  const fields = form.fields.flatMap((item) => {
    if (!isRecord(item)) {
      return [];
    }
    const key = stringValue(item.key);
    const type = stringValue(item.type);
    const storage = stringValue(item.storage);
    const label = stringValue(item.label);
    if (!key || !type || !storage || !label) {
      return [];
    }
    return [{
      key,
      type,
      storage,
      label,
      required: item.required === true
    }];
  });
  return {
    formCode,
    schemaVersion,
    fields
  };
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === 'object' && !Array.isArray(value);
}

function stringValue(value: unknown): string | undefined {
  return typeof value === 'string' && value.trim() ? value.trim() : undefined;
}

function numberValue(value: unknown): number | undefined {
  return typeof value === 'number' && Number.isFinite(value) ? value : undefined;
}
