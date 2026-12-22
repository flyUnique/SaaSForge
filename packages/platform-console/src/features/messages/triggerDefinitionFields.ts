import type { MessageRecipientType, TriggerDefinition } from '../../shared/api/notificationApi';

export type TriggerFieldRecipientType = Exclude<MessageRecipientType, 'DINGTALK_GROUP'>;
export type TriggerFieldRecipientConfigValue = {
  recipientType: TriggerFieldRecipientType;
  recipientIdField: string;
  directAddressAllowed: boolean;
};

const recipientTypes: TriggerFieldRecipientType[] = [
  'SYS_USER', 'CUSTOMER', 'EXTERNAL_SUBJECT', 'EMAIL_ADDRESS', 'PHONE_NUMBER'
];

export function defaultTriggerFieldRecipientConfig(): TriggerFieldRecipientConfigValue {
  return { recipientType: 'SYS_USER', recipientIdField: '', directAddressAllowed: false };
}

export function normalizeTriggerFieldRecipientConfig(value: Record<string, unknown>): TriggerFieldRecipientConfigValue {
  if (value.recipientType !== undefined && !recipientTypes.includes(value.recipientType as TriggerFieldRecipientType)) {
    throw new Error('trigger-field-recipient-type-invalid');
  }
  return {
    recipientType: value.recipientType as TriggerFieldRecipientType | undefined ?? 'SYS_USER',
    recipientIdField: typeof value.recipientIdField === 'string' ? value.recipientIdField.trim() : '',
    directAddressAllowed: typeof value.directAddressAllowed === 'boolean' ? value.directAddressAllowed : false
  };
}

export function triggerFields(triggerDefinition?: TriggerDefinition) {
  return triggerDefinition?.fields ?? [];
}

export function triggerConditionFieldNames(triggerDefinition: TriggerDefinition) {
  return triggerDefinition.conditionFields.map((field) => field.fieldName);
}

export function triggerEventPayloadVariables(triggerDefinition: TriggerDefinition) {
  return triggerDefinition.eventPayloadVariables;
}
