export function renderPreviewTemplate(source: string, samples: Record<string, string> = {}) {
  return source.replace(/\{\{\s*([^{}]+?)\s*\}\}/g, (_match, expression: string) => {
    const variableName = expression.trim();
    if (Object.prototype.hasOwnProperty.call(samples, variableName)) {
      return samples[variableName];
    }
    return `「${variableName}」`;
  });
}
