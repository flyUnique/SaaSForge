/** Shared by the diagnostics form and the request builder. Exact matching preserves whitespace. */
export const diagnosticRulePath = /^\/(fields|tables)\/[0-9]{1,3}$/;
export const diagnosticRuleDigest = /^[0-9a-f]{64}$/;
export const maxOriginalPageIndex = 20_000;

function hasControlCharacter(value: string) {
  return Array.from(value).some(character => {
    const code = character.charCodeAt(0);
    return code < 32 || (code >= 127 && code <= 159);
  });
}

export function validDiagnosticFilterText(value: string) {
  return Boolean(value.trim()) && value.length <= 256 && !hasControlCharacter(value);
}

export function validDiagnosticPageId(value: string) {
  return value.length <= 200 && !hasControlCharacter(value);
}
