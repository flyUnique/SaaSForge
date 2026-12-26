export function agentAliasError(input: string | undefined): string | undefined {
  const code = input?.trim();
  if (!code) return '请输入发布别名';
  if (Array.from(code).length > 80) return '发布别名最多 80 个字符';
}
