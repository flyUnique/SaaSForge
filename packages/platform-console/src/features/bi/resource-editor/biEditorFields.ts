export class BiFieldError extends Error {
  readonly field: string;

  constructor(field: string, message: string) {
    super(message);
    this.field = field;
  }
}

export function biMetadataValues(initial?: { code?: string; name?: string; description?: string | null }) {
  return { code: initial?.code ?? '', name: initial?.name ?? '', description: initial?.description ?? '' };
}

export type BiMetadataValues = ReturnType<typeof biMetadataValues>;

export function biMetadataIssue({ code, name, description }: BiMetadataValues, creating: boolean) {
  // An existing resource's code is read-only and is never part of a metadata update.
  if (creating && !/^[A-Z][A-Z0-9_]{0,63}$/.test(code.trim())) {
    return new BiFieldError('code', '编码须以大写字母开头，只能包含大写字母、数字和下划线，最长 64 个字符');
  }
  if (!name.trim() || name.trim().length > 120) return new BiFieldError('name', '名称需填写 1 到 120 个字符');
  if (description.trim().length > 500) return new BiFieldError('description', '描述不能超过 500 个字符');
}
