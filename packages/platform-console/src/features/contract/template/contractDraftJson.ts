import { parseSignFieldDefinition, parseSignerDefinition } from '../../../shared/api/contractApi';
import type { ContractSignFieldDefinition, ContractSignerDefinition, JsonObject } from '../../../entities/contract/types';

function readJson(value: string, label: string): unknown {
  try {
    return JSON.parse(value);
  } catch {
    throw new Error(`${label}的 JSON 格式有误，请检查括号、引号和逗号。`);
  }
}

export function parseJsonObject(value: string, label: string): JsonObject {
  const parsed = readJson(value, label);
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error(`${label}必须是 JSON 对象`);
  return parsed as JsonObject;
}

/** The form serializes both incomplete structured input and hand-written JSON. Only the latter needs decoding. */
function readDefinitions<T>(value: string, label: string, decode?: (raw: unknown) => T): T[] {
  const rows = readJson(value, label);
  if (!Array.isArray(rows)) throw new Error(`${label}必须是 JSON 数组`);
  return rows.map((raw: unknown, index) => {
    try {
      if (!raw || typeof raw !== 'object' || Array.isArray(raw)) throw new Error();
      return decode ? decode(raw) : raw as T;
    } catch {
      throw new Error(`${label}第 ${index + 1} 项格式不正确，请检查必填字段和数据类型。`);
    }
  });
}

export function readDraftSigners(value: string, advanced: boolean) {
  return readDefinitions<ContractSignerDefinition>(value, '签署角色定义', advanced ? parseSignerDefinition : undefined);
}

export function readDraftFields(value: string, advanced: boolean) {
  return readDefinitions<ContractSignFieldDefinition>(value, '签署区域定义', advanced ? parseSignFieldDefinition : undefined);
}

export function draftInput<T>(decode: () => T, fallback: T) {
  try {
    return { value: decode(), error: undefined };
  } catch (reason) {
    return { value: fallback, error: reason instanceof Error ? reason.message : 'JSON 格式有误' };
  }
}
