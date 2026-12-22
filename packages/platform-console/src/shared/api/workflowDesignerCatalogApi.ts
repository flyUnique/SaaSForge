import { metadataScopeField } from './metadataScopeContract';
import type {
  WorkflowDesignerCatalog,
  WorkflowDesignerCatalogReference,
  WorkflowDesignerCatalogScope
} from '../../entities/workflow/designerCatalogTypes';
import type { WorkflowTemplateScope } from '../../entities/workflow/types';
import { requestJson } from './httpClient';

const scopes: WorkflowDesignerCatalogScope[] = ['APP', 'GLOBAL'];

export async function getWorkflowDesignerCatalog(metadataScope: WorkflowTemplateScope): Promise<WorkflowDesignerCatalog> {
  return parseWorkflowDesignerCatalog(await requestJson<unknown>(`/workflows/designer/catalog?metadataScope=${metadataScope}`));
}

export function parseWorkflowDesignerCatalog(value: unknown): WorkflowDesignerCatalog {
  const raw = objectValue(value);
  return {
    nodeCapabilities: arrayValue(raw.nodeCapabilities).map((value) => {
      const item = objectValue(value);
      return { nodeType: enumValue(item.nodeType, ['START', 'END', 'FORM', 'APPROVAL', 'TOOL', 'AGENT', 'SANDBOX', 'CONDITION', 'LOOP', 'WAIT', 'FORK', 'JOIN', 'HTTP', 'SUB_WORKFLOW']),
        mode: item.mode == null ? null : enumValue<'SIGNAL' | 'DELAY' | 'UNTIL'>(item.mode, ['SIGNAL', 'DELAY', 'UNTIL']),
        available: booleanValue(item.available), unavailableReason: item.unavailableReason == null ? null : textValue(item.unavailableReason) };
    }),
    toolCapabilities: arrayValue(raw.toolCapabilities).map((value) => {
      const item = objectValue(value);
      return { capabilityCode: textValue(item.capabilityCode), capabilityVersion: positiveIntegerValue(item.capabilityVersion),
        available: booleanValue(item.available), unavailableReason: item.unavailableReason == null ? null : textValue(item.unavailableReason) };
    }),
    sandboxTemplates: arrayValue(raw.sandboxTemplates).map(referenceValue),
    sandboxProfiles: arrayValue(raw.sandboxProfiles).map(referenceValue),
    sandboxProviderRoutes: arrayValue(raw.sandboxProviderRoutes).map(referenceValue),
    loopReducerKeys: arrayValue(raw.loopReducerKeys).map(textValue)
  };
}

function referenceValue(value: unknown): WorkflowDesignerCatalogReference {
  const raw = objectValue(value);
  return {
    metadataScope: metadataScopeField(raw, scopes),
    code: textValue(raw.code),
    version: positiveIntegerValue(raw.version),
    displayName: textValue(raw.displayName)
  };
}

function objectValue(value: unknown): Record<string, unknown> {
  if (!value || typeof value !== 'object' || Array.isArray(value)) {
    throw invalidCatalog();
  }
  return value as Record<string, unknown>;
}

function arrayValue(value: unknown): unknown[] {
  if (!Array.isArray(value)) {
    throw invalidCatalog();
  }
  return value;
}

function textValue(value: unknown): string {
  if (typeof value !== 'string' || !value.trim()) {
    throw invalidCatalog();
  }
  return value.trim();
}

function positiveIntegerValue(value: unknown): number {
  if (typeof value !== 'number' || !Number.isSafeInteger(value) || value <= 0) {
    throw invalidCatalog();
  }
  return value;
}

function enumValue<T extends string>(value: unknown, accepted: T[]): T {
  if (typeof value !== 'string' || !accepted.includes(value as T)) {
    throw invalidCatalog();
  }
  return value as T;
}

function invalidCatalog(): Error {
  return new Error('Invalid workflow designer catalog');
}

function booleanValue(value: unknown): boolean {
  if (typeof value !== 'boolean') throw invalidCatalog();
  return value;
}
