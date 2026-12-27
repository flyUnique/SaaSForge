export function requiredAgentTags(label: string) {
  return {
    required: true,
    validator: async (_: unknown, values?: string[]) => {
      if (!values?.length) throw new Error(`请至少填写一项${label}`);
      if (values.some(value => !value.trim())) throw new Error(`${label}不能只包含空白字符`);
    }
  };
}

export function normalizeAgentTags(values: string[]) {
  return [...new Set(values.map(value => value.trim()))];
}
