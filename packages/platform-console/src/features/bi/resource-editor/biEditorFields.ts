export class BiFieldError extends Error {
  readonly field: string;

  constructor(field: string, message: string) {
    super(message);
    this.field = field;
  }
}

export function validateBiMetadata({ code, name, description }: { code?: string; name: string; description?: string }) {
  // An existing resource's code is read-only and is never part of a metadata update.
  if (code !== undefined && !/^[A-Z][A-Z0-9_]{0,63}$/.test(code.trim())) {
    throw new BiFieldError('code', '编码须以大写字母开头，只能包含大写字母、数字和下划线，最长 64 个字符');
  }
  if (!name.trim() || name.trim().length > 120) throw new BiFieldError('name', '名称需填写 1 到 120 个字符');
  if ((description?.trim().length ?? 0) > 500) throw new BiFieldError('description', '描述不能超过 500 个字符');
}
