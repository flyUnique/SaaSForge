import type {
  MessageType,
  ContextEnrichmentDefinition,
  NotificationMetadataOwnerScope,
  MessageEventRule,
  MessageTriggerKind,
  TriggerDefinition
} from '../../shared/api/notificationApi';
import { triggerEventPayloadVariables, triggerFields } from './triggerDefinitionFields';
import type { MessageEventRuleTemplateBindingFormItem } from './notificationTemplateModel';
import { parseTemplateBindings, normalizeTemplateBinding } from './notificationTemplateModel';
import type { RecipientStrategyFormItem } from './notificationRecipientModel';
import { parseRecipientStrategies } from './notificationRecipientModel';
import { optionalText } from './messageObjectValues';

export const notificationIntegerRule = {
  type: 'integer' as const,
  min: 0,
  max: 2_147_483_647,
  message: '请输入 0 到 2147483647 之间的整数'
};

export const notificationCatalogLabels = {
  triggers: '触发定义',
  lookups: '业务收件人',
  strategies: '收件人策略'
} as const;
export type NotificationCatalogKey = keyof typeof notificationCatalogLabels;
export type CatalogProgress = {
  loading: boolean;
  retry?: () => void;
  loadMore?: () => void;
};
export type NotificationCatalogState = {
  loading: boolean;
  errors: NotificationCatalogKey[];
  retry: () => void;
  templates?: CatalogProgress;
};

export type MessageEventRuleFormValues = {
  mqBindingCode: string | null;
  messageType?: MessageType;
  variables?: Record<string, string>;
  ownerScope: NotificationMetadataOwnerScope;
  presetKey?: string;
  ruleCode: string;
  ruleName: string;
  triggerSelection?: string;
  triggerKind: MessageTriggerKind;
  triggerCode: string;
  triggerSchemaVersion: number;
  triggerOutcome?: string;
  bizType?: string;
  bizId?: string;
  priority: number;
  rateLimitSeconds: number;
  templateBindings: MessageEventRuleTemplateBindingFormItem[];
  recipientStrategies: RecipientStrategyFormItem[];
  contextEnrichments: Array<{
    enricherType: string;
    idField: string;
    variables: string[];
  }>;
};

const defaultValues: MessageEventRuleFormValues = {
  mqBindingCode: null,
  ownerScope: 'TENANT',
  ruleCode: '',
  ruleName: '',
  triggerSelection: undefined,
  triggerKind: 'EVENT',
  triggerCode: '',
  triggerSchemaVersion: 1,
  priority: 100,
  rateLimitSeconds: 0,
  templateBindings: [{ channel: 'SMS', templateCode: '', required: true }],
  recipientStrategies: [{ strategyType: '', channels: ['SMS'], required: true, configPayload: {} }],
  contextEnrichments: []
};

export function initialCompositionValues(
  rule: MessageEventRule | null,
  ownerScope: NotificationMetadataOwnerScope,
  manual: boolean
): MessageEventRuleFormValues {
  if (!rule) {
    if (!manual) return { ...defaultValues, ownerScope };
    return {
      ...defaultValues,
      ownerScope,
      messageType: 'TRANSACTIONAL',
      variables: {},
      templateBindings: [{ channel: 'INBOX', templateCode: '', required: true }],
      recipientStrategies: [{ strategyType: '', channels: ['INBOX'], required: true, configPayload: {} }]
    };
  }
  const bindings = parseTemplateBindings(rule.templateBindings);
  const strategies = parseRecipientStrategies(rule.recipientStrategy);
  const contextEnrichments = parseContextEnrichments(rule.contextEnrichments);
  return {
    mqBindingCode: rule.mqBindingCode,
    ownerScope: rule.tenantId === null ? 'APP' : 'TENANT',
    ruleCode: rule.ruleCode,
    ruleName: rule.ruleName,
    triggerSelection: triggerSelectionValue({
      kind: rule.triggerKind,
      code: rule.triggerCode,
      schemaVersion: rule.triggerSchemaVersion,
      outcome: rule.triggerOutcome
    }),
    triggerKind: rule.triggerKind,
    triggerCode: rule.triggerCode,
    triggerSchemaVersion: rule.triggerSchemaVersion,
    triggerOutcome: rule.triggerOutcome,
    bizType: rule.bizType,
    bizId: rule.bizId,
    priority: rule.priority,
    rateLimitSeconds: parseRateLimitSeconds(rule.throttlePolicy),
    templateBindings: bindings.length > 0 ? bindings : [{ channel: 'SMS', templateCode: '', required: true }],
    recipientStrategies: strategies.length > 0 ? strategies : defaultValues.recipientStrategies,
    contextEnrichments
  };
}

export function rulePayload(
  values: MessageEventRuleFormValues,
  editingRule: boolean,
  recipientStrategiesPayload: RecipientStrategyFormItem[]
) {
  const contextEnrichmentsPayload = (values.contextEnrichments ?? []).flatMap((item) => {
    const enricherType = item.enricherType?.trim();
    const idField = item.idField?.trim();
    if (!enricherType || !idField) {
      return [];
    }
    return [
      {
        enricherType,
        idField,
        variables: [...new Set((item.variables ?? []).map((value) => value.trim()).filter(Boolean))],
        configPayload: {}
      }
    ];
  });
  const shared = {
    mqBindingCode: values.mqBindingCode ?? null,
    ownerScope: values.ownerScope,
    ruleName: values.ruleName.trim(),
    triggerKind: values.triggerKind,
    triggerCode: values.triggerCode.trim(),
    triggerSchemaVersion: values.triggerSchemaVersion,
    triggerOutcome: optionalText(values.triggerOutcome),
    bizType: optionalText(values.bizType),
    bizId: optionalText(values.bizId),
    priority: values.priority ?? 0,
    rateLimitSeconds: values.rateLimitSeconds ?? 0,
    templateBindings: values.templateBindings.map((item) => normalizeTemplateBinding(item)),
    recipientStrategies: recipientStrategiesPayload,
    contextEnrichments: contextEnrichmentsPayload
  };

  return editingRule
    ? shared
    : {
        ...shared,
        ruleCode: values.ruleCode.trim()
      };
}

export function defaultContextEnrichments(
  triggerDefinition: TriggerDefinition
): MessageEventRuleFormValues['contextEnrichments'] {
  return (triggerDefinition.availableContextEnrichers ?? []).flatMap((definition) => {
    const contextEnrichment = defaultContextEnrichment(definition, triggerDefinition);
    return contextEnrichment.idField ? [contextEnrichment] : [];
  });
}

export function defaultContextEnrichment(
  definition: ContextEnrichmentDefinition | undefined,
  triggerDefinition: TriggerDefinition
): MessageEventRuleFormValues['contextEnrichments'][number] {
  return {
    enricherType: definition?.enricherType ?? '',
    idField: defaultContextEnrichmentIdField(definition, triggerDefinition),
    variables: defaultContextEnrichmentVariables(definition)
  };
}

export function defaultContextEnrichmentIdField(
  definition: ContextEnrichmentDefinition | undefined,
  triggerDefinition: TriggerDefinition
) {
  const fieldNames = triggerFields(triggerDefinition).map((field) => field.fieldName);
  const requiredFields = definition?.requiredFields ?? [];
  return requiredFields.find((fieldName) => fieldNames.includes(fieldName)) ?? '';
}

export function defaultContextEnrichmentVariables(definition?: ContextEnrichmentDefinition) {
  return (definition?.variables ?? []).map((variable) => variable.fieldName);
}

export function contextEnrichmentOptions(triggerDefinition: TriggerDefinition) {
  return (triggerDefinition.availableContextEnrichers ?? []).map((definition) => ({
    label: `${definition.displayName} (${definition.enricherType})`,
    value: definition.enricherType
  }));
}

export function contextEnrichmentIdFieldOptions(
  definition: ContextEnrichmentDefinition | undefined,
  triggerDefinition: TriggerDefinition
) {
  const allowedFields = definition?.requiredFields ?? [];
  return triggerFields(triggerDefinition)
    .filter((field) => allowedFields.length === 0 || allowedFields.includes(field.fieldName))
    .map((field) => ({
      label: `${field.fieldName} · ${field.description || field.fieldType}`,
      value: field.fieldName
    }));
}

export function contextEnrichmentVariableOptions(definition?: ContextEnrichmentDefinition) {
  return (definition?.variables ?? []).map((variable) => ({
    label: `${variable.fieldName} · ${variable.description || variable.fieldType}`,
    value: variable.fieldName
  }));
}

export function triggerTemplateVariableNames(triggerDefinition: TriggerDefinition) {
  const names = new Set<string>();
  [
    ...triggerEventPayloadVariables(triggerDefinition),
    ...triggerDefinition.resolvedTemplateVariables,
    ...triggerDefinition.templateVariables
  ].forEach((field) => names.add(field.fieldName));
  return Array.from(names);
}

export function triggerSelectionValue(trigger: {
  kind: MessageTriggerKind | string;
  code: string;
  schemaVersion: number;
  outcome?: string | null;
}) {
  return `${trigger.kind}::${trigger.code}::${trigger.schemaVersion}::${trigger.outcome ?? ''}`;
}

function parseContextEnrichments(value?: string) {
  try {
    const parsed = JSON.parse(value || '[]') as unknown;
    if (!Array.isArray(parsed)) {
      return [];
    }
    return parsed.flatMap((item) => {
      if (!item || typeof item !== 'object' || Array.isArray(item)) {
        return [];
      }
      const raw = item as Record<string, unknown>;
      const enricherType = raw.enricherType;
      const idField = raw.idField;
      if (typeof enricherType !== 'string' || typeof idField !== 'string') {
        return [];
      }
      return [
        {
          enricherType,
          idField,
          variables: Array.isArray(raw.variables) ? raw.variables.map(String).filter(Boolean) : []
        }
      ];
    });
  } catch {
    return [];
  }
}

function parseRateLimitSeconds(value: string) {
  try {
    const parsed = JSON.parse(value) as unknown;
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
      const rateLimitSeconds = (parsed as Record<string, unknown>).rateLimitSeconds;
      if (typeof rateLimitSeconds === 'number' && Number.isFinite(rateLimitSeconds)) {
        return rateLimitSeconds;
      }
    }
  } catch {
    // fall through
  }
  return 0;
}

export function ruleSection(field: string) {
  if (field === 'templateBindings') return 'templates';
  if (field === 'recipientStrategies' || field === 'recipientStrategy') return 'recipients';
  if (
    [
      'trigger',
      'triggerKind',
      'triggerSelection',
      'triggerCode',
      'triggerSchemaVersion',
      'triggerOutcome',
      'contextEnrichments',
      'bizType',
      'bizId',
      'rateLimitSeconds'
    ].includes(field)
  )
    return 'trigger';
  return 'basic';
}
