import { longNumber } from './strictValues';
const INVALID_WORKFLOW_TEMPLATE = 'Invalid workflow template';
const INVALID_WORKFLOW_RUN = 'Invalid workflow run';

export function workflowTemplateObject(value: unknown): Record<string, unknown> {
  return object(value, INVALID_WORKFLOW_TEMPLATE);
}

export function workflowRunObject(value: unknown): Record<string, unknown> {
  return object(value, INVALID_WORKFLOW_RUN);
}

export function workflowTemplateRecord(value: unknown): Record<string, unknown> {
  return record(value, INVALID_WORKFLOW_TEMPLATE);
}

export function workflowRunRecord(value: unknown): Record<string, unknown> {
  return record(value, INVALID_WORKFLOW_RUN);
}

export function workflowTemplateArray(value: unknown): unknown[] {
  return array(value, INVALID_WORKFLOW_TEMPLATE);
}

export function workflowRunArray(value: unknown): unknown[] {
  return array(value, INVALID_WORKFLOW_RUN);
}

export function workflowTemplateText(value: unknown): string {
  return text(value, INVALID_WORKFLOW_TEMPLATE);
}

export function workflowRunText(value: unknown): string {
  return text(value, INVALID_WORKFLOW_RUN);
}

export function workflowTemplateOptionalText(value: unknown): string | undefined {
  return optionalText(value, INVALID_WORKFLOW_TEMPLATE);
}

export function workflowRunOptionalText(value: unknown): string | undefined {
  return optionalText(value, INVALID_WORKFLOW_RUN);
}

export function workflowTemplatePositiveInteger(value: unknown): number {
  return positiveInteger(value, INVALID_WORKFLOW_TEMPLATE);
}

export function workflowRunPositiveInteger(value: unknown): number {
  return positiveInteger(value, INVALID_WORKFLOW_RUN);
}

export function workflowRunNonNegativeInteger(value: unknown): number {
  return nonNegativeInteger(value, INVALID_WORKFLOW_RUN);
}

export function workflowTemplateOptionalPositiveInteger(value: unknown): number | undefined {
  if (value == null) {
    return undefined;
  }
  return positiveInteger(value, INVALID_WORKFLOW_TEMPLATE);
}

export function workflowRunOptionalPositiveInteger(value: unknown): number | undefined {
  if (value == null) {
    return undefined;
  }
  return positiveInteger(value, INVALID_WORKFLOW_RUN);
}

export function workflowTemplateBoolean(value: unknown): boolean {
  return booleanValue(value, INVALID_WORKFLOW_TEMPLATE);
}

export function workflowRunBoolean(value: unknown): boolean {
  return booleanValue(value, INVALID_WORKFLOW_RUN);
}

export function workflowTemplateEnum<T extends string>(value: unknown, allowedValues: T[]): T {
  return enumValue(value, allowedValues, INVALID_WORKFLOW_TEMPLATE);
}

export function workflowRunEnum<T extends string>(value: unknown, allowedValues: T[]): T {
  return enumValue(value, allowedValues, INVALID_WORKFLOW_RUN);
}

export { internalId as workflowRunId, optionalInternalId as workflowRunOptionalId } from './strictValues';

export function workflowRunCountMap(value: unknown): Record<string, number> {
  const raw = workflowRunRecord(value);
  return Object.fromEntries(
    Object.entries(raw).map(([key, item]) => [key, longNumber(item)])
  );
}

function object(value: unknown, errorMessage: string): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error(errorMessage);
  }
  return value as Record<string, unknown>;
}

function record(value: unknown, errorMessage: string): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw new Error(errorMessage);
  }
  return value as Record<string, unknown>;
}

function array(value: unknown, errorMessage: string): unknown[] {
  if (!Array.isArray(value)) {
    throw new Error(errorMessage);
  }
  return value;
}

function text(value: unknown, errorMessage: string): string {
  if (typeof value !== 'string' || value.trim() === '') {
    throw new Error(errorMessage);
  }
  return value;
}

function optionalText(value: unknown, errorMessage: string): string | undefined {
  if (value == null) {
    return undefined;
  }
  if (typeof value !== 'string') {
    throw new Error(errorMessage);
  }
  return value;
}

function positiveInteger(value: unknown, errorMessage: string): number {
  const parsedValue = parseInteger(value, errorMessage);
  if (parsedValue < 1) {
    throw new Error(errorMessage);
  }
  return parsedValue;
}

function nonNegativeInteger(value: unknown, errorMessage: string): number {
  const parsedValue = parseInteger(value, errorMessage);
  if (parsedValue < 0) {
    throw new Error(errorMessage);
  }
  return parsedValue;
}

function parseInteger(value: unknown, errorMessage: string): number {
  const parsedValue = typeof value === 'number' ? value : Number.NaN;
  if (!Number.isInteger(parsedValue) || !Number.isSafeInteger(parsedValue)) {
    throw new Error(errorMessage);
  }
  return parsedValue;
}

function booleanValue(value: unknown, errorMessage: string): boolean {
  if (typeof value !== 'boolean') {
    throw new Error(errorMessage);
  }
  return value;
}

function enumValue<T extends string>(value: unknown, allowedValues: T[], errorMessage: string): T {
  if (typeof value !== 'string' || !allowedValues.includes(value as T)) {
    throw new Error(errorMessage);
  }
  return value as T;
}
