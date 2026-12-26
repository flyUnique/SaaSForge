import type { FormRule } from 'antd';
import { decimalParts } from '../../shared/utils/jsonNumber';
import { parseJsonSource } from '../../shared/utils/jsonSource';

export const sensitivePermissionRule: FormRule = ({ getFieldValue }) => ({
  async validator(_, value?: string) {
    if (getFieldValue('allowRawInput') && !value?.trim()) throw new Error('允许原文时必须声明敏感权限码');
  }
});

export function validTemperature(value: string) {
  const text = value.trim();
  if (!/^[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:e[+-]?\d+)?$/i.test(text)) return false;
  const { digits, power } = decimalParts(text);
  if (digits.startsWith('-') || !Number.isInteger(power)) return false;
  // Normalized digits have no leading or trailing zeros. Compare to 2 without rounding.
  const integerPlaces = digits.length + power;
  return integerPlaces <= 0 || (integerPlaces === 1 && digits <= '2');
}

export function validSchemaObject(value: string) {
  try {
    return parseJsonSource(value).literal.startsWith('{');
  } catch {
    return false;
  }
}

export const temperatureRule: FormRule = {
  async validator(_, value?: string) {
    if (!validTemperature(value ?? '')) throw new Error('temperature 必须介于 0 和 2');
  }
};

export const schemaObjectRule: FormRule = {
  async validator(_, value?: string) {
    if (!validSchemaObject(value ?? '')) throw new Error('请输入 JSON 对象');
  }
};
