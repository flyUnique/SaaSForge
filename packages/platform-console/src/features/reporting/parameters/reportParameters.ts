import type { ReportDefinitionPayload } from '../../../entities/reporting/definitionTypes';
import type { ReportScalar } from '../../../entities/reporting/formulaTypes';

import { parameterLabel } from './parameterLabels';

export type ReportParameterDefinition = ReportDefinitionPayload['parameters'][number];
export type ReportParameterInputs = Record<string, string>;
export type ReportParameterErrors = Record<string, string>;
export type ReportParameterParseResult = { successful: true; parameters: Record<string, ReportScalar>; errors: ReportParameterErrors } | { successful: false; errors: ReportParameterErrors };

export function reportScalarInput(value: ReportScalar | null | undefined): string {
  if (value?.type === 'DATETIME') {
    const date = new Date(value.value);
    if (!Number.isNaN(date.getTime())) return new Date(date.getTime() - date.getTimezoneOffset() * 60_000).toISOString().slice(0, -1);
  }
  return value === null || value === undefined || value.type === 'NULL' || value.type === 'ERROR' ? '' : String(value.value);
}

export function createReportParameterInputs(definitions: ReportParameterDefinition[], initial: Record<string, ReportScalar> = {}): ReportParameterInputs {
  return Object.fromEntries(definitions.map((parameter) => [parameter.parameterKey, reportScalarInput(initial[parameter.parameterKey] ?? parameter.defaultValue)]));
}

export function parseReportParameters(definitions: ReportParameterDefinition[], inputs: ReportParameterInputs): ReportParameterParseResult {
  const parameters: Record<string, ReportScalar> = {};
  const errors: ReportParameterErrors = {};
  for (const definition of definitions) {
    const key = definition.parameterKey;
    const input = inputs[key] ?? reportScalarInput(definition.defaultValue);
    const raw = input.trim();
    if (definition.valueType === 'NULL') { parameters[key] = { type: 'NULL' }; continue; }
    if (raw === '') {
      if (definition.required) errors[key] = `${definition.valueType === 'BOOLEAN' ? '请选择' : '请输入'} ${parameterLabel(key)}`;
      else if (definition.defaultValue != null && inputs[key] !== undefined) parameters[key] = { type: 'NULL' };
      continue;
    }
    switch (definition.valueType) {
      case 'NUMBER':
        if (!/^[+-]?(?:\d+\.?\d*|\.\d+)(?:[eE][+-]?\d+)?$/.test(raw) || !Number.isFinite(Number(raw))) errors[key] = `${key} 必须为有效数字`;
        else {
          const number = Number(raw);
          // Use the contract's decimal string form when a JS number cannot round-trip the typed value.
          parameters[key] = { type: 'NUMBER', value: String(number) === raw ? number : raw };
        }
        break;
      case 'BOOLEAN':
        if (raw !== 'true' && raw !== 'false') errors[key] = `${key} 请选择 true 或 false`;
        else parameters[key] = { type: 'BOOLEAN', value: raw === 'true' };
        break;
      case 'DATE':
        if (!validDate(raw)) errors[key] = `${key} 必须为有效日期`;
        else parameters[key] = { type: 'DATE', value: raw };
        break;
      case 'DATETIME': {
        const date = parseReportDateTime(raw);
        if (!date) errors[key] = `${key} 必须为有效日期时间`;
        else parameters[key] = { type: 'DATETIME', value: date.toISOString() };
        break;
      }
      case 'TEXT': parameters[key] = { type: 'TEXT', value: input }; break;
      default: errors[key] = `${key} 不支持此参数类型`;
    }
  }
  return Object.keys(errors).length === 0 ? { successful: true, parameters, errors } : { successful: false, errors };
}

export function parseReportDateTime(raw: string): Date | undefined {
  const match = /^(\d{4}-\d{2}-\d{2})T(\d{2}):(\d{2})(?::(\d{2})(\.\d{1,9})?)?(Z|[+-]\d{2}:\d{2})?$/.exec(raw);
  const date = new Date(raw);
  if (match === null || !validDate(match[1]) || Number(match[2]) > 23 || Number(match[3]) > 59 || Number(match[4] ?? 0) > 59 || !Number.isFinite(date.getTime())) return undefined;
  return date;
}

function validDate(raw: string): boolean {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(raw)) return false;
  const parsed = new Date(`${raw}T00:00:00Z`);
  return Number.isFinite(parsed.getTime()) && parsed.toISOString().slice(0, 10) === raw;
}
